package com.pfapp.portfolio.data.repository

import com.pfapp.portfolio.core.event.AuthEventBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.ErrorMapper
import com.pfapp.portfolio.core.network.PortfolioApi
import com.pfapp.portfolio.data.api.HoldingCreateDto
import com.pfapp.portfolio.data.api.HoldingUpdateDto
import com.pfapp.portfolio.data.api.MarketRefreshRequestDto
import com.pfapp.portfolio.data.api.OverviewOutDto
import com.pfapp.portfolio.data.api.PortfolioCreateDto
import com.pfapp.portfolio.data.api.PortfolioListOutDto
import com.pfapp.portfolio.data.api.PortfolioSummaryOutDto
import com.pfapp.portfolio.data.api.PortfolioUpdateDto
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.data.local.PayloadCache
import com.pfapp.portfolio.data.mapper.toDomain
import com.pfapp.portfolio.domain.model.Cached
import com.pfapp.portfolio.domain.model.MarketRefreshResult
import com.pfapp.portfolio.domain.model.Overview
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.PortfolioSummary
import com.pfapp.portfolio.domain.model.SnapshotPoint
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PortfolioRepositoryImpl @Inject constructor(
    private val api: PortfolioApi,
    private val cache: PayloadCache,
    private val json: Json,
    private val authEventBus: AuthEventBus,
    @IoDispatcher private val io: CoroutineDispatcher,
) : PortfolioRepository {

    private object Keys {
        fun overview(currency: String) = "overview:$currency"
        fun summary(portfolioId: String, currency: String) = "summary:$portfolioId:$currency"
        fun portfolios(currency: String) = "portfolios:$currency"
    }

    /** 统一异常翻译：HttpException/IOException → AppError；401 同时广播给 AuthEventBus */
    private suspend fun <T> call(block: suspend () -> T): T =
        try {
            block()
        } catch (t: Throwable) {
            val e = ErrorMapper.from(t, json)
            if (e is AppError.Unauthorized) authEventBus.notifyUnauthorized()
            throw e
        }

    private suspend fun saveOverview(currency: String, dto: OverviewOutDto, savedAt: Long) {
        cache.put(Keys.overview(currency), OverviewOutDto.serializer(), dto)
        cache.put(
            Keys.portfolios(currency),
            PortfolioListOutDto.serializer(),
            PortfolioListOutDto(displayCurrency = dto.displayCurrency, fx = dto.fx, items = dto.portfolios),
        )
    }

    override suspend fun overview(currency: String): Cached<Overview> = withContext(io) {
        val key = Keys.overview(currency)
        try {
            val dto = call { api.overview(currency) }
            val savedAt = System.currentTimeMillis()
            saveOverview(currency, dto, savedAt)
            Cached(dto.toDomain(), fromCache = false, savedAt = savedAt)
        } catch (e: AppError) {
            if (e is AppError.Unauthorized) throw e
            val hit = cache.get(key, OverviewOutDto.serializer()) ?: throw e
            Cached(hit.first.toDomain(), fromCache = true, savedAt = hit.second)
        }
    }

    override suspend fun summary(portfolioId: String, currency: String): Cached<PortfolioSummary> = withContext(io) {
        val key = Keys.summary(portfolioId, currency)
        try {
            val dto = call { api.summary(portfolioId, currency) }
            val savedAt = System.currentTimeMillis()
            cache.put(key, PortfolioSummaryOutDto.serializer(), dto)
            Cached(dto.toDomain(), fromCache = false, savedAt = savedAt)
        } catch (e: AppError) {
            if (e is AppError.Unauthorized) throw e
            val hit = cache.get(key, PortfolioSummaryOutDto.serializer()) ?: throw e
            Cached(hit.first.toDomain(), fromCache = true, savedAt = hit.second)
        }
    }

    override suspend fun refreshOverview(currency: String): Pair<Cached<Overview>, MarketRefreshResult> = withContext(io) {
        val refresh = call { api.refreshMarket(MarketRefreshRequestDto()) }.toDomain()
        val dto = call { api.overview(currency) }
        val savedAt = System.currentTimeMillis()
        saveOverview(currency, dto, savedAt)
        Cached(dto.toDomain(), fromCache = false, savedAt = savedAt) to refresh
    }

    override suspend fun refreshSummary(portfolioId: String, currency: String): PortfolioSummary = withContext(io) {
        val dto = call { api.refreshPortfolio(portfolioId, currency) }
        cache.put(Keys.summary(portfolioId, currency), PortfolioSummaryOutDto.serializer(), dto)
        dto.toDomain()
    }

    override suspend fun snapshots(portfolioId: String, days: Int, currency: String): List<SnapshotPoint> = withContext(io) {
        call { api.snapshots(portfolioId, days, currency) }.points.map { it.toDomain() }
    }

    override suspend fun createSnapshot(portfolioId: String): SnapshotPoint = withContext(io) {
        call { api.createSnapshot(portfolioId) }.toDomain()
    }

    override suspend fun createPortfolio(name: String, baseCurrency: String) = withContext(io) {
        call { api.createPortfolio(PortfolioCreateDto(name = name, baseCurrency = baseCurrency)) }
        cache.deleteByPrefix("overview:")
        cache.deleteByPrefix("portfolios:")
        Unit
    }

    override suspend fun updatePortfolio(id: String, name: String?, baseCurrency: String?) = withContext(io) {
        call { api.updatePortfolio(id, PortfolioUpdateDto(name = name, baseCurrency = baseCurrency)) }
        cache.deleteByPrefix("summary:$id:")
        cache.deleteByPrefix("overview:")
        cache.deleteByPrefix("portfolios:")
        Unit
    }

    override suspend fun deletePortfolio(id: String) = withContext(io) {
        call { api.deletePortfolio(id) }
        cache.deleteByPrefix("summary:$id:")
        cache.deleteByPrefix("overview:")
        cache.deleteByPrefix("portfolios:")
        Unit
    }

    override suspend fun addHolding(
        portfolioId: String,
        symbolKey: String,
        quantity: BigDecimal,
        avgCost: BigDecimal,
    ): Boolean = withContext(io) {
        val res = call {
            api.addHolding(
                portfolioId,
                HoldingCreateDto(symbolKey = symbolKey, quantity = quantity.toPlainString(), avgCost = avgCost.toPlainString()),
            )
        }
        cache.deleteByPrefix("summary:$portfolioId:")
        res.merged
    }

    override suspend fun updateHolding(portfolioId: String, holdingId: String, quantity: BigDecimal?, avgCost: BigDecimal?) {
        withContext(io) {
            call {
                api.updateHolding(
                    portfolioId,
                    holdingId,
                    HoldingUpdateDto(quantity = quantity?.toPlainString(), avgCost = avgCost?.toPlainString()),
                )
            }
            cache.deleteByPrefix("summary:$portfolioId:")
        }
    }

    override suspend fun deleteHolding(portfolioId: String, holdingId: String) {
        withContext(io) {
            call { api.deleteHolding(portfolioId, holdingId) }
            cache.deleteByPrefix("summary:$portfolioId:")
        }
    }

    override suspend fun cachedSummary(portfolioId: String, currency: String): PortfolioSummary? = withContext(io) {
        cache.get(Keys.summary(portfolioId, currency), PortfolioSummaryOutDto.serializer())?.first?.toDomain()
    }

    override suspend fun portfolios(currency: String): List<PortfolioBrief>? = withContext(io) {
        cache.get(Keys.portfolios(currency), PortfolioListOutDto.serializer())?.first?.items?.map { it.toDomain() }
    }

    override suspend fun invalidateAll() {
        cache.clear()
    }
}