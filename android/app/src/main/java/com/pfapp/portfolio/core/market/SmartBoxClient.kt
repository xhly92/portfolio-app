package com.pfapp.portfolio.core.market

import com.pfapp.portfolio.domain.model.AssetOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.regex.Pattern
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * 手机直连「腾讯 SmartBox 搜索联想」：输入代码 / 中文名 / 拼音都能联想出标的。
 *
 * 为什么不再走自己的服务端：搜索只是一次公开联想接口调用，不涉及任何个人信息，
 * 断网或服务器没配置时也应该能搜索、能记账；还能顺带用自己的本地标的目录做合并与排序。
 *
 * 返回格式（GBK）：
 * ```
 * v_hint="sh~600519~贵州茅台~gzmt~GP-A^us~AAPL~苹果~pg~GP^hk~00700~腾讯控股~txkg~GP"
 * ```
 * 字段依次是 市场 ~ 代码 ~ 名称 ~ 拼音 ~ 类型；`v_hint="N"` 表示没结果。
 */
@Singleton
class SmartBoxClient @Inject constructor(
    @Named("external") private val http: OkHttpClient,
) {
    /** 直连腾讯联想。失败返回空列表（搜索不可用不该挡住手填记账）。 */
    suspend fun search(query: String, limit: Int = 20): List<AssetOption> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()
        runCatching {
            val url = "$SMARTBOX_URL?v=2&t=all&c=1&q=${URLEncoder.encode(q, "UTF-8")}"
            val request = Request.Builder()
                .url(url)
                .header("Referer", "https://finance.qq.com")
                .header("User-Agent", USER_AGENT)
                .build()
            val text = http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                val bytes = resp.body?.bytes() ?: return@use ""
                // 腾讯联想是 GBK；偶尔返回 UTF-8，用替换字符判断后重试
                val gbk = String(bytes, GB18030)
                if (gbk.contains('\uFFFD')) String(bytes, Charsets.UTF_8) else gbk
            }
            parse(text).take(limit)
        }.getOrDefault(emptyList())
    }

    /** 纯函数：解析联想结果，便于单测。只保留 A 股 / 美股 / 港股的股票与场内基金。 */
    internal fun parse(rawText: String): List<AssetOption> {
        val inner = HINT.findAll(rawText).firstOrNull()?.groupValues?.getOrNull(1) ?: return emptyList()
        val decoded = unescapeUnicode(inner)
        if (decoded.isBlank() || decoded.trim() == "N") return emptyList()
        val out = LinkedHashMap<String, AssetOption>()
        decoded.split("^").forEach { entry ->
            val parts = entry.replace('\uFF5E', '~').split("~")
            if (parts.size < 5) return@forEach
            val marketRaw = parts[0].trim().lowercase()
            val code = parts[1].trim()
            val name = parts[2].trim()
            val pinyin = parts[3].trim().takeIf { it.isNotEmpty() && it != "*" }?.lowercase()
            val typeRaw = parts[4].trim().uppercase()

            val option = when (marketRaw) {
                "sh", "sz", "bj" -> {
                    val assetType = when (typeRaw) {
                        "GP-A" -> "STOCK"
                        "ETF", "LOF" -> "ETF"
                        else -> null // 指数、债券、场外基金不纳入
                    } ?: return@forEach
                    if (code.length != 6 || code.any { !it.isDigit() }) return@forEach
                    option("CN:$code", code, "CN", assetType, name, pinyin, "CNY")
                }

                "us" -> {
                    if (typeRaw != "GP") return@forEach
                    val ticker = code.substringBefore('.').takeIf { '.' in code }?.let { head ->
                        if (code.substringAfter('.').lowercase() in US_SUFFIXES) head else code
                    } ?: code
                    val symbol = ticker.uppercase()
                    if (!TICKER.matches(symbol)) return@forEach
                    val assetType = if (name.contains("etf", true) || name.contains("基金")) "ETF" else "STOCK"
                    option("US:$symbol", symbol, "US", assetType, name, pinyin, "USD")
                }

                // 港股原来是「不支持」；现在本地能按 HKD 折算了，顺手支持上
                "hk" -> {
                    val assetType = when (typeRaw) {
                        "GP", "GP-H" -> "STOCK"
                        "ETF", "LOF" -> "ETF"
                        else -> null
                    } ?: return@forEach
                    val digits = code.filter { it.isDigit() }
                    if (digits.isEmpty() || digits.length > 5) return@forEach
                    val padded = digits.padStart(5, '0')
                    option("HK:$padded", padded, "HK", assetType, name, pinyin, "HKD")
                }

                else -> null
            } ?: return@forEach
            out.putIfAbsent(option.symbolKey, option)
        }
        return out.values.toList()
    }

    /**
     * 手填兜底：把用户输入当作代码解析。
     *
     * - `CN:600519` / `US:AAPL` / `HK:00700` 走显式前缀；
     * - 6 位纯数字 → A 股；4–5 位纯数字 → 港股（左补 0 到 5 位）；字母代码 → 美股。
     *
     * 名称先用代码占位，等下一次取价时由行情里的正式名称覆盖。
     */
    fun manualCandidate(input: String): AssetOption? {
        val raw = input.trim().uppercase()
        if (raw.isEmpty()) return null
        if (raw.contains(':')) {
            val market = raw.substringBefore(':')
            val code = raw.substringAfter(':').trim()
            return when (market) {
                "CN" -> if (code.length == 6 && code.all { it.isDigit() }) {
                    option("CN:$code", code, "CN", "STOCK", code, null, "CNY")
                } else null

                "US" -> if (TICKER.matches(code)) {
                    option("US:$code", code, "US", "STOCK", code, null, "USD")
                } else null

                "HK" -> if (code.length in 1..5 && code.all { it.isDigit() }) {
                    val padded = code.padStart(5, '0')
                    option("HK:$padded", padded, "HK", "STOCK", padded, null, "HKD")
                } else null

                else -> null
            }
        }
        return when {
            raw.length == 6 && raw.all { it.isDigit() } ->
                option("CN:$raw", raw, "CN", "STOCK", raw, null, "CNY")

            raw.length in 3..5 && raw.all { it.isDigit() } -> {
                // 港股代码最多 5 位，用户通常不补前导 0（700 = 00700）
                val padded = raw.padStart(5, '0')
                option("HK:$padded", padded, "HK", "STOCK", padded, null, "HKD")
            }

            TICKER.matches(raw) ->
                option("US:$raw", raw, "US", "STOCK", raw, null, "USD")

            else -> null
        }
    }

    /** 手填结果统一叫「手填 600519」：列表里一眼看出这是代码兜底，不是正式标的名称；
     *  真正入库的名称会在下一次取价时被行情里的正式名称覆盖。 */
    fun manualName(option: AssetOption): String = "手填 ${option.symbol}"

    private fun option(
        symbolKey: String,
        symbol: String,
        market: String,
        assetType: String,
        name: String,
        pinyin: String?,
        currency: String,
    ) = AssetOption(
        symbolKey = symbolKey,
        symbol = symbol,
        market = market,
        assetType = assetType,
        name = name,
        pinyin = pinyin,
        currency = currency,
        lastPrice = null,
        prevClose = null,
        pctChg = null,
    )

    /** `\u8d35\u5dde` 这类转义还原成中文（腾讯偶尔会把名称转义） */
    internal fun unescapeUnicode(text: String): String {
        val matcher = UNICODE.matcher(text)
        val sb = StringBuilder()
        var last = 0
        while (matcher.find()) {
            sb.append(text, last, matcher.start())
            val codePoint = matcher.group(1)!!.toInt(16)
            sb.append(codePoint.toChar())
            last = matcher.end()
        }
        sb.append(text, last, text.length)
        return sb.toString()
    }

    companion object {
        private const val SMARTBOX_URL = "https://smartbox.gtimg.cn/s3/"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36"

        private val GB18030: Charset = Charset.forName("GB18030")
        private val HINT = Regex("""v_hint="(.*)"""", setOf(RegexOption.DOT_MATCHES_ALL))
        private val UNICODE = Pattern.compile("""\\u([0-9a-fA-F]{4})""")
        private val TICKER = Regex("^[A-Z][A-Z0-9.\\-]{0,15}$")
        private val US_SUFFIXES = setOf("oq", "n", "am", "a", "p", "d", "e", "k", "o")
    }
}