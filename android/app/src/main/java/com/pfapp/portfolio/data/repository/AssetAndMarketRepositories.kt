package com.pfapp.portfolio.data.repository

import com.pfapp.portfolio.core.event.AuthEventBus
import com.pfapp.portfolio.core.market.DirectQuoteClient
import com.pfapp.portfolio.core.market.SmartBoxClient
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.ErrorMapper
import com.pfapp.portfolio.core.network.PortfolioApi
import com.pfapp.portfolio.data.api.MarketRefreshRequestDto
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.data.local.portfolio.LocalAssetInfo
import com.pfapp.portfolio.data.local.portfolio.LocalStore
import com.pfapp.portfolio.data.local.portfolio.toQuoteUpdate
import com.pfapp.portfolio.data.mapper.toDomain
import com.pfapp.portfolio.domain.model.AssetDetail
import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.Insights
import com.pfapp.portfolio.domain.model.MarketRefreshResult
import com.pfapp.portfolio.domain.model.MarketStatusSnapshot
import com.pfapp.portfolio.domain.repository.AssetRepository
import com.pfapp.portfolio.domain.repository.MarketRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

private suspend fun <T> apiCall(json: Json, authEventBus: AuthEventBus, block: suspend () -> T): T =
    try {
        block()
    } catch (t: Throwable) {
        val e = ErrorMapper.from(t, json)
        if (e is AppError.Unauthorized) authEventBus.notifyUnauthorized()
        throw e
    }

/**
 * 标的搜索 / 详情 / 行业：**全部手机直连 + 本机库**，不再经过服务端。
 *
 * - 搜索：腾讯 SmartBox 联想 + 本机标的目录合并去重，再按「代码精确 → 代码前缀 → 拼音 → 名称」排序；
 *   输入长得像代码时追加一条「手填」兜底，断网或冷门标的也能直接记账；
 * - 详情：读 `local_assets`，本地没有就先直连取一次价补进来；
 * - 手改行业：直接写 `local_assets.sector` 并标 `sectorSource = "manual"`，随备份一起走。
 *
 * 只有「资讯 / 估值（insights）」留给服务端，它需要抓第三方内容。
 */
@Singleton
class AssetRepositoryImpl @Inject constructor(
    private val api: PortfolioApi,
    private val directQuoteClient: DirectQuoteClient,
    private val smartBox: SmartBoxClient,
    private val localStore: LocalStore,
    private val json: Json,
    private val authEventBus: AuthEventBus,
    @IoDispatcher private val io: CoroutineDispatcher,
) : AssetRepository {

    override suspend fun search(q: String, limit: Int): List<AssetOption> = withContext(io) {
        val query = q.trim()
        if (query.isEmpty()) return@withContext emptyList()

        val local = runCatching { localStore.searchLocalAssets(query, limit) }.getOrDefault(emptyList())
            .map { it.toOption() }
        val remote = smartBox.search(query, limit)

        // 合并去重：本机目录先占位（它带行业与最后已知价），远端命中同名 symbolKey 时覆盖名称/拼音
        val merged = LinkedHashMap<String, AssetOption>()
        local.forEach { merged[it.symbolKey] = it }
        remote.forEach { merged[it.symbolKey] = it }
        val ranked = merged.values
            .sortedWith(compareBy({ rank(it, query) }, { it.symbolKey }))
            .take(limit)
            .toMutableList()

        // 手填兜底：输入像代码时永远给一条（已有同名结果就不重复）
        val manual = smartBox.manualCandidate(query)
        if (manual != null && ranked.none { it.symbolKey == manual.symbolKey }) {
            ranked += manual.copy(name = smartBox.manualName(manual))
        }

        // 顺手把能取到的价格填上（一次批量请求，失败就算了，价格不是搜索的必要条件）
        if (ranked.isNotEmpty()) {
            val quotes = runCatching { directQuoteClient.quotes(ranked.map { it.symbolKey }) }
                .getOrDefault(emptyMap())
            if (quotes.isNotEmpty()) {
                return@withContext ranked.map { item ->
                    val quote = quotes[item.symbolKey] ?: return@map item
                    val prev = quote.prevClose
                    val pct = if (prev != null && prev.signum() > 0) {
                        quote.price.subtract(prev).multiply(BigDecimal(100))
                            .divide(prev, java.math.MathContext(34))
                    } else null
                    item.copy(
                        name = quote.name?.takeIf { it.isNotBlank() && !item.name.startsWith("手填 ") } ?: item.name,
                        lastPrice = quote.price,
                        prevClose = prev,
                        pctChg = pct,
                        currency = quote.currency,
                    )
                }
            }
        }
        ranked
    }

    override suspend fun detail(symbolKey: String): AssetDetail = withContext(io) {
        val key = symbolKey.uppercase()
        val info = localStore.assetInfo(key) ?: refreshOne(key)
        info?.toDetail()
            ?: AssetDetail(
                symbolKey = key,
                symbol = key.substringAfter(':'),
                market = key.substringBefore(':'),
                assetType = "STOCK",
                name = key.substringAfter(':'),
                pinyin = null,
                currency = defaultCurrency(key),
                sector = null,
                sectorSource = null,
                lastPrice = null,
                prevClose = null,
                pctChg = null,
                priceTs = null,
                priceSource = null,
                stale = true,
            )
    }

    override suspend fun patchSector(symbolKey: String, sector: String): AssetDetail = withContext(io) {
        val key = symbolKey.uppercase()
        // 本地还没有这条标的（比如从服务端镜像时代留下来的持仓）时，先补一条再改行业
        if (localStore.assetInfo(key) == null) refreshOne(key)
        val patched = localStore.patchAssetSector(key, sector.trim())
            ?: throw AppError.NotFound("本机没有这个标的的档案，无法保存行业")
        patched.toDetail()
    }

    override suspend fun insights(symbolKey: String): Insights = withContext(io) {
        apiCall(json, authEventBus) { api.assetInsights(symbolKey) }.toDomain()
    }

    /** 本机没有档案时直连取一次价并落库（拿不到就返回 null，展示层按「无数据」处理） */
    private suspend fun refreshOne(symbolKey: String): LocalAssetInfo? {
        val quote = runCatching { directQuoteClient.quotes(listOf(symbolKey)) }
            .getOrDefault(emptyMap())[symbolKey] ?: return null
        return runCatching {
            localStore.upsertAssetMeta(
                symbolKey = symbolKey,
                market = symbolKey.substringBefore(':'),
                assetType = "STOCK",
                name = quote.name ?: symbolKey.substringAfter(':'),
                currency = quote.currency,
                lastPrice = quote.price,
                prevClose = quote.prevClose,
                priceTs = quote.ts?.toString(),
                priceSource = "direct",
            )
        }.getOrNull()
    }

    /** 平台排序：代码精确 → 代码前缀 → 拼音/名称前缀 → 其他（与后端口径一致） */
    private fun rank(item: AssetOption, query: String): Int {
        val q = query.lowercase()
        val symbol = item.symbol.lowercase()
        val name = item.name.lowercase()
        val pinyin = item.pinyin?.lowercase().orEmpty()
        return when {
            symbol == q -> 0
            symbol.startsWith(q) -> 1
            pinyin == q || (pinyin.isNotEmpty() && pinyin.startsWith(q)) -> 2
            name.startsWith(q) -> 3
            name.contains(q) -> 4
            else -> 5
        }
    }

    private fun defaultCurrency(symbolKey: String): String = when (symbolKey.substringBefore(':').uppercase()) {
        "CN" -> "CNY"
        "HK" -> "HKD"
        else -> "USD"
    }

    private fun LocalAssetInfo.toOption(): AssetOption = AssetOption(
        symbolKey = symbolKey,
        symbol = symbolKey.substringAfter(':'),
        market = market.ifBlank { symbolKey.substringBefore(':') }.uppercase(),
        assetType = assetType.ifBlank { "STOCK" }.uppercase(),
        name = name.ifBlank { symbolKey.substringAfter(':') },
        pinyin = pinyin,
        currency = currency.ifBlank { defaultCurrency(symbolKey) },
        lastPrice = lastPrice,
        prevClose = prevClose,
        pctChg = pctOf(lastPrice, prevClose),
    )

    private fun LocalAssetInfo.toDetail(): AssetDetail = AssetDetail(
        symbolKey = symbolKey,
        symbol = symbolKey.substringAfter(':'),
        market = market.ifBlank { symbolKey.substringBefore(':') }.uppercase(),
        assetType = assetType.ifBlank { "STOCK" }.uppercase(),
        name = name.ifBlank { symbolKey.substringAfter(':') },
        pinyin = pinyin,
        currency = currency.ifBlank { defaultCurrency(symbolKey) },
        sector = sector,
        sectorSource = sectorSource,
        lastPrice = lastPrice,
        prevClose = prevClose,
        pctChg = pctOf(lastPrice, prevClose),
        priceTs = runCatching { priceTs?.let { Instant.parse(it.replace("+00:00", "Z")) } }.getOrNull(),
        priceSource = priceSource,
        stale = lastPrice == null,
    )

    private fun pctOf(last: BigDecimal?, prev: BigDecimal?): BigDecimal? {
        if (last == null || prev == null || prev.signum() <= 0) return null
        return last.subtract(prev).multiply(BigDecimal(100))
            .divide(prev, java.math.MathContext(34))
            .setScale(2, java.math.RoundingMode.HALF_UP)
    }
}

@Singleton
class MarketRepositoryImpl @Inject constructor(
    private val api: PortfolioApi,
    private val directQuoteClient: com.pfapp.portfolio.core.market.DirectQuoteClient,
    private val localReadModel: com.pfapp.portfolio.data.local.portfolio.LocalReadModel,
    private val localStore: com.pfapp.portfolio.data.local.portfolio.LocalStore,
    private val settingsStore: com.pfapp.portfolio.core.settings.SettingsStore,
    private val json: Json,
    private val authEventBus: AuthEventBus,
    @IoDispatcher private val io: CoroutineDispatcher,
) : MarketRepository {

    override suspend fun healthz() {
        withContext(io) { apiCall(json, authEventBus) { api.healthz() } }
    }

    override suspend fun status(): MarketStatusSnapshot = withContext(io) {
        apiCall(json, authEventBus) { api.marketStatus() }.toDomain()
    }

    /**
     * 「立即刷新全部行情」：手机直连行情源批量取价（腾讯行情 + 腾讯外汇），写进本地库，
     * 不再让服务器代拉。返回更新条数 / 取不到价的标的 / 汇率是否更新。
     */
    override suspend fun refreshAll(portfolioId: String?): MarketRefreshResult = withContext(io) {
        val keys = localReadModel.symbolKeys(portfolioId)
        val quotes = directQuoteClient.quotes(keys)
        val updated = localStore.applyQuotes(quotes.values.map { it.toQuoteUpdate() })
        val fx = runCatching { directQuoteClient.fxRates() }.getOrNull()
        if (fx != null && fx.hasUsd) {
            runCatching { settingsStore.setLastFx(fx.usdCny.stripTrailingZeros().toPlainString()) }
        }
        if (fx != null && fx.hasHkd) {
            runCatching { settingsStore.setLastFxHkd(fx.hkdCny.stripTrailingZeros().toPlainString()) }
        }
        MarketRefreshResult(
            updated = updated,
            failed = keys.filterNot { quotes.containsKey(it) },
            fxUpdated = fx?.hasUsd == true,
        )
    }
}