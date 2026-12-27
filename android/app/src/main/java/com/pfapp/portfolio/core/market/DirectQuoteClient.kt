package com.pfapp.portfolio.core.market

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.math.BigDecimal
import java.net.URLEncoder
import java.nio.charset.Charset
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * 手机直连行情源：价格与汇率都由手机自己取，**不经过自己的服务器**。
 *
 * 数据源（与后端 `providers/tencent.py` 同一套，方便和旧数据对齐）：
 * - 股票：`https://qt.gtimg.cn/q=usNVDA,sh600519,hk00700`（GBK，一次请求可批量）
 * - 汇率：`https://qt.gtimg.cn/q=whUSDCNY` / `whHKDCNY`，失败再退到 `https://api.frankfurter.dev/v1/latest`
 *
 * 解析口径（腾讯）：
 * - A 股：`[1]` 名称、`[3]` 现价、`[4]` 昨收、`[30]` 时间 `yyyyMMddHHmmss`（北京时间）
 * - 美股：`[1]` 中文名、`[3]` 现价、`[4]` 昨收、`[30]` 时间（纽约时间）、`[35]` 币种
 * - 港股：`[1]` 名称、`[3]` 现价、`[4]` 昨收、`[30]` 时间 `yyyy/MM/dd HH:mm:ss`（香港时间）
 */
@Singleton
class DirectQuoteClient @Inject constructor(
    @Named("external") private val http: OkHttpClient,
) {
    data class Quote(
        val symbolKey: String,
        val name: String?,
        val price: BigDecimal,
        val prevClose: BigDecimal?,
        val currency: String,
        val ts: Instant?,
    )

    private val gbk: Charset = Charset.forName("GB18030")

    /** 批量取价；单个代码取不到就跳过，不抛异常（行情失败不能影响界面）。 */
    suspend fun quotes(symbolKeys: List<String>): Map<String, Quote> = withContext(Dispatchers.IO) {
        val codeToSymbol = LinkedHashMap<String, String>()
        val codes = ArrayList<String>()
        symbolKeys.forEach { key ->
            val code = toTencentCode(key) ?: return@forEach
            val lower = code.lowercase()
            if (codeToSymbol.containsKey(lower)) return@forEach
            codeToSymbol[lower] = key
            codes.add(code)
        }
        if (codes.isEmpty()) return@withContext emptyMap()
        val out = LinkedHashMap<String, Quote>()
        codes.chunked(MAX_PER_REQUEST).forEach { batch ->
            val text = runCatching { getText(QUOTE_URL + batch.joinToString(",", transform = ::encodeCode)) }.getOrNull()
                ?: return@forEach
            out.putAll(parseQuotes(text, codeToSymbol))
        }
        out
    }

    /** USD/CNY：先腾讯外汇，失败再用 Frankfurter（ECB 参考价，兜底用）。 */
    suspend fun usdCny(): BigDecimal? = withContext(Dispatchers.IO) {
        tencentFx("USDCNY") ?: runCatching { frankfurterFx("USD") }.getOrNull()
    }

    /** HKD/CNY：同样先腾讯外汇，失败再用 Frankfurter；港股要折成 CNY/USD 时全靠这条。 */
    suspend fun hkdCny(): BigDecimal? = withContext(Dispatchers.IO) {
        tencentFx("HKDCNY") ?: runCatching { frankfurterFx("HKD") }.getOrNull()
    }

    /**
     * 一次取齐换算要用的汇率组。两条各自独立取，哪条失败就留空（该币种退回原值，不猜）。
     */
    suspend fun fxRates(): FxRates = withContext(Dispatchers.IO) {
        FxRates(
            usdCny = usdCny() ?: BigDecimal.ZERO,
            hkdCny = hkdCny() ?: BigDecimal.ZERO,
        )
    }

    private fun tencentFx(pair: String): BigDecimal? = runCatching {
        parseFx(getText(QUOTE_URL + "wh$pair"))
    }.getOrNull()?.takeIf { it.signum() > 0 }

    // ---------------- 内部实现 ----------------

    private fun encodeCode(code: String): String = URLEncoder.encode(code, "UTF-8")

    private fun getText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Referer", "https://finance.qq.com")
            .header("User-Agent", USER_AGENT)
            .build()
        http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val bytes = resp.body?.bytes() ?: error("empty body")
            return String(bytes, gbk)
        }
    }

    internal fun parseQuotes(text: String, codeToSymbol: Map<String, String>): Map<String, Quote> {
        val result = LinkedHashMap<String, Quote>()
        text.split(";").forEach { chunk ->
            val trimmed = chunk.trim()
            if (!trimmed.contains("=")) return@forEach
            val rawName = trimmed.substringBefore("=").trim().removePrefix("v_")
            val symbolKey = codeToSymbol[rawName.lowercase()] ?: return@forEach
            val value = trimmed.substringAfter("=").trim().trim('"')
            if (value.isEmpty()) return@forEach
            val f = value.split("~")
            if (f.size < 33) return@forEach
            val price = f.getOrNull(3)?.toBigDecimalOrNull() ?: return@forEach
            val prevClose = f.getOrNull(4)?.toBigDecimalOrNull()
            if (price.signum() <= 0) return@forEach
            val market = symbolKey.substringBefore(":").uppercase()
            val name = f[1].trim().replace(CN_PREFIX, "")
            val currency = when (market) {
                "CN" -> "CNY"
                "HK" -> "HKD"
                else -> f.getOrNull(35)?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: "USD"
            }
            result[symbolKey] = Quote(
                symbolKey = symbolKey,
                name = name.takeIf { it.isNotEmpty() },
                price = price,
                prevClose = prevClose,
                currency = currency,
                ts = parseTs(market, f.getOrNull(30).orEmpty()),
            )
        }
        return result
    }

    internal fun parseFx(text: String): BigDecimal? {
        // v_whUSDCNY="310~美元人民币~USDCNY~6.6817~0~20261225...~6.6785~..."
        val value = text.substringAfter('=', "").trim().trim('"').trimEnd(';')
        if (value.isEmpty()) return null
        return value.split("~").getOrNull(3)?.toBigDecimalOrNull()
    }

    private fun frankfurterFx(base: String): BigDecimal? {
        val request = Request.Builder()
            .url(FRANKFURTER_URL_TEMPLATE.format(base))
            .header("User-Agent", USER_AGENT)
            .build()
        http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null
            return JSONObject(body).optJSONObject("rates")?.optString("CNY")?.toBigDecimalOrNull()
        }
    }

    private fun parseTs(market: String, raw: String): Instant? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return runCatching {
            when (market) {
                "CN" -> LocalDateTime.parse(text, CN_FMT).atZone(SHANGHAI).toInstant()
                "HK" -> LocalDateTime.parse(text, HK_FMT).atZone(HONG_KONG).toInstant()
                else -> LocalDateTime.parse(text, US_FMT).atZone(NEW_YORK).toInstant()
            }
        }.getOrNull()
    }

    /** symbol_key → 腾讯代码；映射不了返回 null（例如北交所）。 */
    fun toTencentCode(symbolKey: String): String? {
        val market = symbolKey.substringBefore(":").uppercase()
        val symbol = symbolKey.substringAfter(":", "")
        if (symbol.isEmpty()) return null
        return when (market) {
            "US" -> "us" + symbol.uppercase()
            "CN" -> {
                if (symbol.length != 6 || !symbol.all { it.isDigit() }) return null
                when (symbol[0]) {
                    in "659" -> "sh$symbol"
                    in "0123" -> "sz$symbol"
                    else -> null // 北交所暂不支持
                }
            }
            "HK" -> {
                val digits = symbol.filter { it.isDigit() }
                if (digits.isEmpty() || digits.length > 5) null else "hk" + digits.padStart(5, '0')
            }
            else -> null
        }
    }

    private companion object {
        const val QUOTE_URL = "https://qt.gtimg.cn/q="
        /** 兜底汇率：%s 填基准币种（USD / HKD），目标币固定 CNY */
        const val FRANKFURTER_URL_TEMPLATE = "https://api.frankfurter.dev/v1/latest?base=%s&symbols=CNY"
        const val MAX_PER_REQUEST = 50
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) PFApp/1.34"
        val CN_PREFIX = Regex("^(XD|XR|DR)")
        val SHANGHAI: ZoneId = ZoneId.of("Asia/Shanghai")
        val HONG_KONG: ZoneId = ZoneId.of("Asia/Hong_Kong")
        val NEW_YORK: ZoneId = ZoneId.of("America/New_York")
        val CN_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
        val US_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val HK_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss")
    }
}