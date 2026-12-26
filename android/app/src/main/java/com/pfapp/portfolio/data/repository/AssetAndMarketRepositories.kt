package com.pfapp.portfolio.data.repository

import com.pfapp.portfolio.core.event.AuthEventBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.ErrorMapper
import com.pfapp.portfolio.core.network.PortfolioApi
import com.pfapp.portfolio.data.api.AssetSectorUpdateDto
import com.pfapp.portfolio.data.api.MarketRefreshRequestDto
import com.pfapp.portfolio.data.local.IoDispatcher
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

@Singleton
class AssetRepositoryImpl @Inject constructor(
    private val api: PortfolioApi,
    private val json: Json,
    private val authEventBus: AuthEventBus,
    @IoDispatcher private val io: CoroutineDispatcher,
) : AssetRepository {

    override suspend fun search(q: String, limit: Int): List<AssetOption> = withContext(io) {
        apiCall(json, authEventBus) { api.searchAssets(q = q, limit = limit, withQuote = true) }
            .items.map { it.toDomain() }
    }

    override suspend fun detail(symbolKey: String): AssetDetail = withContext(io) {
        apiCall(json, authEventBus) { api.assetDetail(symbolKey) }.toDomain()
    }

    override suspend fun patchSector(symbolKey: String, sector: String): AssetDetail = withContext(io) {
        apiCall(json, authEventBus) { api.patchAssetSector(symbolKey, AssetSectorUpdateDto(sector)) }.toDomain()
    }

    override suspend fun insights(symbolKey: String): Insights = withContext(io) {
        apiCall(json, authEventBus) { api.assetInsights(symbolKey) }.toDomain()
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
        val fx = directQuoteClient.usdCny()
        if (fx != null && fx.signum() > 0) {
            runCatching { settingsStore.setLastFx(fx.stripTrailingZeros().toPlainString()) }
        }
        MarketRefreshResult(
            updated = updated,
            failed = keys.filterNot { quotes.containsKey(it) },
            fxUpdated = fx != null,
        )
    }
}