package com.pfapp.portfolio.data.repository

import com.pfapp.portfolio.core.event.AuthEventBus
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AiDiagnosisApi
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.ErrorMapper
import com.pfapp.portfolio.core.network.PortfolioApi
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.data.api.AiDiagnosisGenerateInDto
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
import com.pfapp.portfolio.domain.model.AiDiagnosisState
import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.Cached
import com.pfapp.portfolio.domain.model.Feed
import com.pfapp.portfolio.domain.model.MarketRefreshResult
import com.pfapp.portfolio.domain.model.Overview
import com.pfapp.portfolio.domain.model.PerformanceCurve
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.PortfolioSummary
import com.pfapp.portfolio.domain.model.SnapshotPoint
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
class PortfolioRepositoryImpl @Inject constructor(
    private val api: PortfolioApi,
    private val aiApi: AiDiagnosisApi,
    private val cache: PayloadCache,
    private val json: Json,
    private val authEventBus: AuthEventBus,
    private val dataChangeBus: DataChangeBus,
    @IoDispatcher private val io: CoroutineDispatcher,
) : PortfolioRepository {

    private object Keys {
        fun overview(currency: String) = "overview:$currency"
        fun summary(portfolioId: String, currency: String) = "summary:$portfolioId:$currency"
        fun portfolios(currency: String) = "portfolios:$currency"
    }

    /** 应用级 IO 作用域：即使用户已经返回上一页 / 页面 ViewModel 销毁，后台写请求也会继续跑完 */
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 尚未同步到后端的持仓增改操作（内存 overlay，供 summary/overview 读取时叠加） */
    private val pendingOps = CopyOnWriteArrayList<HoldingOp>()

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
        val ops = pendingOps.toList()
        if (ops.isNotEmpty()) {
            // 有未完成的后台写请求：先展示本地缓存 + overlay，避免读到写入前的旧数据或重复叠加
            val hit = cache.get(key, OverviewOutDto.serializer())
            if (hit != null) {
                return@withContext Cached(
                    OptimisticPatcher.patchOverview(hit.first.toDomain(), ops),
                    fromCache = false, // 本地乐观数据，不是离线回退缓存，不显示“网络不可用”横幅
                    savedAt = hit.second,
                )
            }
        }
        try {
            val dto = call { api.overview(currency) }
            val savedAt = System.currentTimeMillis()
            saveOverview(currency, dto, savedAt)
            Cached(OptimisticPatcher.patchOverview(dto.toDomain(), ops), fromCache = false, savedAt = savedAt)
        } catch (e: AppError) {
            if (e is AppError.Unauthorized) throw e
            val hit = cache.get(key, OverviewOutDto.serializer()) ?: throw e
            Cached(
                OptimisticPatcher.patchOverview(hit.first.toDomain(), pendingOps.toList()),
                fromCache = true,
                savedAt = hit.second,
            )
        }
    }

    override suspend fun summary(portfolioId: String, currency: String): Cached<PortfolioSummary> = withContext(io) {
        val key = Keys.summary(portfolioId, currency)
        val ops = pendingOps.filter { it.portfolioId == portfolioId }
        if (ops.isNotEmpty()) {
            val hit = cache.get(key, PortfolioSummaryOutDto.serializer())
            if (hit != null) {
                return@withContext Cached(
                    OptimisticPatcher.patchSummary(hit.first.toDomain(), ops),
                    fromCache = false, // 本地乐观数据，不是离线回退缓存，不显示“网络不可用”横幅
                    savedAt = hit.second,
                )
            }
        }
        try {
            val dto = call { api.summary(portfolioId, currency) }
            val savedAt = System.currentTimeMillis()
            cache.put(key, PortfolioSummaryOutDto.serializer(), dto)
            Cached(OptimisticPatcher.patchSummary(dto.toDomain(), ops), fromCache = false, savedAt = savedAt)
        } catch (e: AppError) {
            if (e is AppError.Unauthorized) throw e
            val hit = cache.get(key, PortfolioSummaryOutDto.serializer()) ?: throw e
            Cached(
                OptimisticPatcher.patchSummary(hit.first.toDomain(), pendingOps.filter { it.portfolioId == portfolioId }),
                fromCache = true,
                savedAt = hit.second,
            )
        }
    }

    override suspend fun refreshOverview(currency: String): Pair<Cached<Overview>, MarketRefreshResult> = withContext(io) {
        val ops = pendingOps.toList()
        val refresh = call { api.refreshMarket(MarketRefreshRequestDto()) }.toDomain()
        val dto = call { api.overview(currency) }
        val savedAt = System.currentTimeMillis()
        saveOverview(currency, dto, savedAt)
        Cached(OptimisticPatcher.patchOverview(dto.toDomain(), ops), fromCache = false, savedAt = savedAt) to refresh
    }

    override suspend fun refreshSummary(portfolioId: String, currency: String): PortfolioSummary = withContext(io) {
        val ops = pendingOps.filter { it.portfolioId == portfolioId }
        val dto = call { api.refreshPortfolio(portfolioId, currency) }
        cache.put(Keys.summary(portfolioId, currency), PortfolioSummaryOutDto.serializer(), dto)
        OptimisticPatcher.patchSummary(dto.toDomain(), ops)
    }

    override suspend fun snapshots(portfolioId: String, days: Int, currency: String): List<SnapshotPoint> = withContext(io) {
        call { api.snapshots(portfolioId, days, currency) }.points.map { it.toDomain() }
    }

    override suspend fun createSnapshot(portfolioId: String): SnapshotPoint = withContext(io) {
        call { api.createSnapshot(portfolioId) }.toDomain()
    }

    override suspend fun performanceCurve(portfolioId: String?, range: String, currency: String): PerformanceCurve =
        withContext(io) {
            call { api.performanceCurve(range, portfolioId, currency) }.toDomain()
        }

    override suspend fun createPortfolio(name: String, baseCurrency: String, realizedPnl: BigDecimal?) = withContext(io) {
        call {
            api.createPortfolio(
                PortfolioCreateDto(
                    name = name,
                    baseCurrency = baseCurrency,
                    realizedPnl = realizedPnl?.toPlainString(),
                ),
            )
        }
        cache.deleteByPrefix("overview:")
        cache.deleteByPrefix("portfolios:")
        Unit
    }

    override suspend fun updatePortfolio(id: String, name: String?, baseCurrency: String?, realizedPnl: BigDecimal?) = withContext(io) {
        call {
            api.updatePortfolio(
                id,
                PortfolioUpdateDto(
                    name = name,
                    baseCurrency = baseCurrency,
                    realizedPnl = realizedPnl?.toPlainString(),
                ),
            )
        }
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

    override fun addHolding(portfolioId: String, asset: AssetOption, quantity: BigDecimal, avgCost: BigDecimal) {
        val op = HoldingOp.Add(portfolioId, asset, quantity, avgCost)
        pendingOps.add(op)
        dataChangeBus.notifyChanged()
        syncScope.launch {
            executeOp(op) {
                call {
                    api.addHolding(
                        portfolioId,
                        HoldingCreateDto(
                            symbolKey = asset.symbolKey,
                            quantity = quantity.toPlainString(),
                            avgCost = avgCost.toPlainString(),
                        ),
                    )
                }
            }
        }
    }

    override fun updateHolding(
        portfolioId: String,
        holdingId: String,
        symbolKey: String,
        oldQuantity: BigDecimal,
        oldAvgCost: BigDecimal,
        newQuantity: BigDecimal,
        newAvgCost: BigDecimal,
    ) {
        val op = HoldingOp.Update(
            portfolioId = portfolioId,
            holdingId = holdingId,
            symbolKey = symbolKey,
            oldQuantity = oldQuantity,
            oldAvgCost = oldAvgCost,
            newQuantity = newQuantity,
            newAvgCost = newAvgCost,
        )
        pendingOps.add(op)
        dataChangeBus.notifyChanged()
        syncScope.launch {
            executeOp(op) {
                call {
                    api.updateHolding(
                        portfolioId,
                        holdingId,
                        HoldingUpdateDto(
                            quantity = newQuantity.toPlainString(),
                            avgCost = newAvgCost.toPlainString(),
                        ),
                    )
                }
            }
        }
    }

    /** 后台执行写请求：完成后移除 overlay、失效相关缓存并通知页面静默重拉；失败则回滚并提示 */
    private suspend fun executeOp(op: HoldingOp, block: suspend () -> Unit) {
        try {
            block()
            pendingOps.remove(op)
            invalidateHoldingCaches(op.portfolioId)
            dataChangeBus.notifyChanged()
        } catch (e: AppError) {
            pendingOps.remove(op)
            invalidateHoldingCaches(op.portfolioId)
            dataChangeBus.notifyMessage("保存失败：${e.userMessage()}")
            dataChangeBus.notifyChanged()
        } catch (e: Exception) {
            pendingOps.remove(op)
            invalidateHoldingCaches(op.portfolioId)
            dataChangeBus.notifyMessage("保存失败：${e.message ?: "网络异常"}")
            dataChangeBus.notifyChanged()
        }
    }

    private suspend fun invalidateHoldingCaches(portfolioId: String) {
        cache.deleteByPrefix("summary:$portfolioId:")
        cache.deleteByPrefix("overview:")
        cache.deleteByPrefix("portfolios:")
    }

    override suspend fun deleteHolding(portfolioId: String, holdingId: String) {
        withContext(io) {
            call { api.deleteHolding(portfolioId, holdingId) }
            cache.deleteByPrefix("summary:$portfolioId:")
            cache.deleteByPrefix("overview:")
        }
    }

    override suspend fun cachedSummary(portfolioId: String, currency: String): PortfolioSummary? = withContext(io) {
        val base = cache.get(Keys.summary(portfolioId, currency), PortfolioSummaryOutDto.serializer())?.first?.toDomain()
            ?: return@withContext null
        OptimisticPatcher.patchSummary(base, pendingOps.filter { it.portfolioId == portfolioId })
    }

    override suspend fun portfolios(currency: String): List<PortfolioBrief>? = withContext(io) {
        cache.get(Keys.portfolios(currency), PortfolioListOutDto.serializer())?.first?.items?.map { it.toDomain() }
    }

    override suspend fun invalidateAll() {
        pendingOps.clear()
        cache.clear()
    }

    override suspend fun feed(portfolioId: String?, currency: String, limit: Int, offset: Int): Feed = withContext(io) {
        val dto = call {
            if (portfolioId == null) api.overviewFeed(currency = currency, limit = limit, offset = offset)
            else api.portfolioFeed(id = portfolioId, currency = currency, limit = limit, offset = offset)
        }
        dto.toDomain()
    }

    override suspend fun aiDiagnosis(portfolioId: String?): AiDiagnosisState = withContext(io) {
        call { aiApi.state(portfolioId) }.toDomain()
    }

    override suspend fun generateAiDiagnosis(portfolioId: String?, force: Boolean): AiDiagnosisState =
        withContext(io) {
            call {
                aiApi.generate(AiDiagnosisGenerateInDto(portfolioId = portfolioId, force = force))
            }.toDomain()
        }
}