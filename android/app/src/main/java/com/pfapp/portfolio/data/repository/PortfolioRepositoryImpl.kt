package com.pfapp.portfolio.data.repository

import com.pfapp.portfolio.core.event.AuthEventBus
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AiDiagnosisApi
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.ErrorMapper
import com.pfapp.portfolio.core.network.PortfolioApi
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.data.api.AiAnalyzeInDto
import com.pfapp.portfolio.data.api.AiReportOutDto
import com.pfapp.portfolio.data.api.ContentFeedInDto
import com.pfapp.portfolio.data.api.FeedOutDto
import com.pfapp.portfolio.data.api.FxDto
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
import com.pfapp.portfolio.core.settings.SettingsStore
import com.pfapp.portfolio.core.market.DirectQuoteClient
import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.core.market.FxRefreshPolicy
import com.pfapp.portfolio.data.local.portfolio.AiPayloadBuilder
import com.pfapp.portfolio.data.local.portfolio.LocalAiReportEntity
import com.pfapp.portfolio.data.local.portfolio.LocalCalc
import com.pfapp.portfolio.data.local.portfolio.LocalFormat
import com.pfapp.portfolio.data.local.portfolio.LocalReadModel
import com.pfapp.portfolio.data.local.portfolio.LocalSnapshots
import com.pfapp.portfolio.data.local.portfolio.LocalStore
import com.pfapp.portfolio.data.local.portfolio.toQuoteUpdate
import com.pfapp.portfolio.data.mapper.toDomain
import com.pfapp.portfolio.data.mapper.toDto
import com.pfapp.portfolio.domain.model.AiDiagnosisState
import com.pfapp.portfolio.domain.model.AiQuota
import com.pfapp.portfolio.domain.model.AiReport
import com.pfapp.portfolio.domain.model.Allocation
import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.Cached
import com.pfapp.portfolio.domain.model.Feed
import com.pfapp.portfolio.domain.model.FeedItem
import com.pfapp.portfolio.domain.model.Fx
import com.pfapp.portfolio.domain.model.Health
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
class PortfolioRepositoryImpl @Inject constructor(
    private val api: PortfolioApi,
    private val aiApi: AiDiagnosisApi,
    private val cache: PayloadCache,
    private val localStore: LocalStore,
    private val localReadModel: LocalReadModel,
    private val localSnapshots: LocalSnapshots,
    private val aiPayloadBuilder: AiPayloadBuilder,
    private val directQuoteClient: DirectQuoteClient,
    private val settingsStore: SettingsStore,
    private val json: Json,
    private val authEventBus: AuthEventBus,
    private val dataChangeBus: DataChangeBus,
    @IoDispatcher private val io: CoroutineDispatcher,
) : PortfolioRepository {

    private object Keys {
        fun overview(currency: String) = "overview:$currency"
        /** 最近一次见到的汇率：首页只拉单个组合后，资产页要显示汇率就靠这个键，不额外打接口 */
        fun fx(currency: String) = "fx:$currency"
        fun summary(portfolioId: String, currency: String) = "summary:$portfolioId:$currency"
        fun portfolios(currency: String) = "portfolios:$currency"
    }

    /** 价格镜像节流：1 分钟内不重复打服务端 */
    private val SYNC_TTL_MS = 60_000L

    /** 动态流只上传市值前 12 的标的代码（后端上限 300、实际取前 12 聚合） */
    private val FEED_SYMBOL_LIMIT = 12

    /** 服务端 content-feed 单页上限：超过会 422「limit: Input should be less than or equal to 100」 */
    private val FEED_PAGE_MAX = 100

    /** 客户端一次最多翻多少条（首页要 150 条来保证「社区」筛选有 50+ 帖） */
    private val FEED_MAX_ITEMS = 500

    /** 分页拉取的页数上限，防止服务端 has_more 异常时死循环 */
    private val FEED_MAX_PAGES = 6
    @Volatile private var lastSyncAt = 0L
    @Volatile private var lastSyncOk = false
    @Volatile private var lastSyncMillis = 0L

    /** 应用级 IO 作用域：即使用户已经返回上一页 / 页面 ViewModel 销毁，后台写请求也会继续跑完 */
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 本机数据是否已标记为「唯一事实源」（只需成功标记一次，之后不再读 DataStore） */
    @Volatile private var ownedMarked = false

    private suspend fun markOwned() {
        if (ownedMarked) return
        if (runCatching { settingsStore.markLocalDataOwned() }.isSuccess) ownedMarked = true
    }

    /** 尚未同步到后端的持仓增改操作（内存 overlay，供 summary/overview 读取时叠加） */
    private val pendingOps = CopyOnWriteArrayList<HoldingOp>()

    /** 统一异常翻译：HttpException/IOException → AppError；401 同时广播给 AuthEventBus */
    private suspend fun <T> call(block: suspend () -> T): T =
        try {
            block()
        } catch (t: Throwable) {
            // 协程被取消时（页面退出 / 切 Tab）Retrofit 会以 IOException("Canceled") 收尾，
            // 先确保协程还活着：已取消就按取消处理，不要误报成「网络不可用」
            currentCoroutineContext().ensureActive()
            val e = ErrorMapper.from(t, json)
            if (e is AppError.Unauthorized) authEventBus.notifyUnauthorized()
            throw e
        }

    private suspend fun saveOverview(currency: String, dto: OverviewOutDto, savedAt: Long) {
        cache.put(Keys.overview(currency), OverviewOutDto.serializer(), dto)
        cache.put(Keys.fx(currency), FxDto.serializer(), dto.fx)
        rememberFx(currency, dto.fx.usdCny)
        cache.put(
            Keys.portfolios(currency),
            PortfolioListOutDto.serializer(),
            PortfolioListOutDto(displayCurrency = dto.displayCurrency, fx = dto.fx, items = dto.portfolios),
        )
    }

    /** 记住最后已知汇率：断网时本地库要靠它把美元 / 港币资产折成人民币（只写一次，避免每 30s 轮询都落盘） */
    private suspend fun rememberFx(currency: String, usdCny: String) {
        val value = usdCny.toBigDecimalOrNull() ?: return
        if (value.signum() <= 0) return
        val text = value.stripTrailingZeros().toPlainString()
        if (runCatching { settingsStore.lastFxUsdCny() }.getOrNull() == text) return
        runCatching { settingsStore.setLastFx(text) }
    }

    /** 「全部组合」是虚拟聚合视角：取价范围要变成「所有持仓」，其余组合按自身 id 取。 */
    private fun syncScopeId(portfolioId: String): String? =
        if (portfolioId == LocalCalc.ALL_PORTFOLIO_ID) null else portfolioId

    /** 本机换算用的汇率组（USD/CNY + HKD/CNY）：都来自 SettingsStore，不额外打接口 */
    private suspend fun localFxRates(): FxRates = FxRates(
        usdCny = runCatching { settingsStore.lastFxUsdCny()?.toBigDecimalOrNull() }.getOrNull()
            ?: BigDecimal.ZERO,
        hkdCny = runCatching { settingsStore.lastFxHkdCny()?.toBigDecimalOrNull() }.getOrNull()
            ?: BigDecimal.ZERO,
    )

    override suspend fun overview(currency: String): Cached<Overview> = withContext(io) {
        val key = Keys.overview(currency)
        val ops = pendingOps.toList()
        val localBriefs = localReadModel.briefs(currency, localFxRates())
        val owned = runCatching { settingsStore.localDataOwned() }.getOrDefault(false)
        // 本机已接管个人数据（或本地已有数据）：概览只由本地库 + 直连行情拼，不再问服务端要组合/持仓
        if (owned || localBriefs.isNotEmpty()) {
            if (localBriefs.isNotEmpty()) markOwned()
            return@withContext Cached(
                localOverview(currency, localBriefs),
                fromCache = false,
                savedAt = localReadModel.latestSyncMillis(),
            )
        }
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
            runCatching { localStore.mirrorOverview(dto) }
            Cached(OptimisticPatcher.patchOverview(dto.toDomain(), ops), fromCache = false, savedAt = savedAt)
        } catch (e: AppError) {
            if (e is AppError.Unauthorized) throw e
            val hit = cache.get(key, OverviewOutDto.serializer())
            if (hit != null) {
                return@withContext Cached(
                    OptimisticPatcher.patchOverview(hit.first.toDomain(), pendingOps.toList()),
                    fromCache = true,
                    savedAt = hit.second,
                )
            }
            // 离线且没有接口缓存：用本地库的组合清单拼一个只够「管理页 / 选组合」用的概览
            val localBriefs = localReadModel.briefs(currency, localFxRates())
            if (localBriefs.isEmpty()) {
                // 阶段 6：服务端已不提供个人数据（404）。全新安装「没有组合」是正常状态，
                // 交给首页空状态（可新建组合 / 导入备份），不要再弹「加载失败」。
                if (e is AppError.NotFound) {
                    return@withContext Cached(localOverview(currency, localBriefs), fromCache = false, savedAt = 0L)
                }
                throw e
            }
            Cached(localOverview(currency, localBriefs), fromCache = true, savedAt = localReadModel.latestSyncMillis())
        }
    }

    /** 本地概览：只保留「组合清单 + 合计」够用的字段，健康分/风险交给 AI 诊断接口，不在这里伪造 */
    private suspend fun localOverview(currency: String, localBriefs: List<PortfolioBrief>): Overview {
        val sum = localBriefs.fold(BigDecimal.ZERO) { acc, b -> acc.add(b.totalValue) }
        val cost = localBriefs.fold(BigDecimal.ZERO) { acc, b -> acc.add(b.totalCost) }
        val realizedSum = localBriefs.fold(BigDecimal.ZERO) { acc, b -> acc.add(b.realizedPnl) }
        // 口径与后端一致：(市值 + 已实现盈亏) - 持仓成本
        val pnl = sum.add(realizedSum).subtract(cost)
        val fx = cachedFxValue(currency)
        return Overview(
            displayCurrency = currency,
            fx = Fx(fx, "", "local", runCatching { settingsStore.lastFxHkdCny()?.toBigDecimalOrNull() }.getOrNull() ?: BigDecimal.ZERO),
            marketStatus = emptyList(),
            totalValue = sum,
            totalCost = cost,
            totalPnl = pnl,
            totalPnlPct = if (cost.signum() == 0) BigDecimal.ZERO
            else pnl.multiply(BigDecimal(100)).divide(cost, java.math.MathContext(34)),
            todayPnl = emptyList(),
            health = Health(null, null, null, emptyList()),
            allocation = Allocation(emptyList(), emptyList(), emptyList(), emptyList()),
            holdings = emptyList(),
            portfolios = localBriefs,
            generatedAt = null,
            realizedPnl = realizedSum,
        )
    }

    private suspend fun cachedFxValue(currency: String): BigDecimal =
        cachedFx(currency)?.usdCny?.takeIf { it.signum() > 0 }
            ?: runCatching { settingsStore.lastFxUsdCny()?.toBigDecimalOrNull() }.getOrNull()
            ?: BigDecimal.ZERO

    /**
     * 首页 / 详情页的数据源：**手机本地库**。数字全部由 [LocalCalc] 用本机数据算出来。
     * 服务端在这条路径上只做一件事——把最新价格、汇率、标的元数据镜像下来（v2.8.0 独立行情接口上线前，
     * 暂借同一个 summary 接口取价），失败就继续用最后已知价，不阻塞展示、不弹错误。
     */
    override suspend fun summary(portfolioId: String, currency: String): Cached<PortfolioSummary> = withContext(io) {
        val ops = pendingOps.filter { it.portfolioId == portfolioId }
        val syncOk = syncPortfolioSnapshot(syncScopeId(portfolioId), currency, force = false)
        val local = localReadModel.summary(portfolioId, currency, localFxRates())
        if (local != null) {
            markOwned()
            // 本机日采样：每天第一次读到首页数据时补一条当天净值点位（同日幂等覆盖）
            runCatching { localSnapshots.samplePortfolios(localFxRates()) }
            return@withContext Cached(
                OptimisticPatcher.patchSummary(local, ops),
                fromCache = !syncOk,
                savedAt = lastSyncMillis,
            )
        }
        // 本机还没有这个组合：只有当本机从未接管过个人数据（全新安装 / 还没导入备份）时才去服务端兜一次
        if (portfolioId == LocalCalc.ALL_PORTFOLIO_ID ||
            runCatching { settingsStore.localDataOwned() }.getOrDefault(false)
        ) {
            throw AppError.NotFound(
                if (portfolioId == LocalCalc.ALL_PORTFOLIO_ID) "还没有组合" else "组合不存在",
            )
        }
        try {
            val dto = call { api.summary(portfolioId, currency) }
            val savedAt = System.currentTimeMillis()
            cache.put(Keys.summary(portfolioId, currency), PortfolioSummaryOutDto.serializer(), dto)
            cache.put(Keys.fx(currency), FxDto.serializer(), dto.fx)
            rememberFx(currency, dto.fx.usdCny)
            runCatching { localStore.mirrorSummary(dto) }
            lastSyncOk = true
            lastSyncMillis = savedAt
            Cached(OptimisticPatcher.patchSummary(dto.toDomain(), ops), fromCache = false, savedAt = savedAt)
        } catch (e: AppError) {
            if (e is AppError.Unauthorized) throw e
            val hit = cache.get(Keys.summary(portfolioId, currency), PortfolioSummaryOutDto.serializer()) ?: throw e
            Cached(
                OptimisticPatcher.patchSummary(hit.first.toDomain(), ops),
                fromCache = true,
                savedAt = hit.second,
            )
        }
    }

    /**
     * 刷新价格与汇率：**手机直连行情源**（腾讯行情 + 腾讯外汇，失败退 Frankfurter），不经过自己的服务器。
     * 个人数据（组合/持仓/成本）本机说了算，这里不再从服务端镜像。
     */
    private suspend fun syncPortfolioSnapshot(
        /** null = 全部组合（「全部」视角取所有持仓标的的价） */
        portfolioId: String?,
        currency: String,
        force: Boolean,
        forceFx: Boolean = false,
    ): Boolean {
        val now = System.currentTimeMillis()
        if (!force && now - lastSyncAt < SYNC_TTL_MS) return lastSyncOk
        lastSyncAt = now

        var ok = false
        val keys = runCatching { localReadModel.symbolKeys(portfolioId) }.getOrDefault(emptyList())
        if (keys.isNotEmpty()) {
            val quotes = runCatching { directQuoteClient.quotes(keys) }.getOrDefault(emptyMap())
            if (quotes.isNotEmpty()) {
                runCatching { localStore.applyQuotes(quotes.values.map { it.toQuoteUpdate() }) }
                ok = true
            }
        }
        // 汇率每天只刷一次：今天已经取过就沿用本机缓存，不再请求行情源（手动刷新不受限）
        val fxDue = forceFx || runCatching {
            FxRefreshPolicy.shouldRefresh(settingsStore.lastFxAtMillis(), now)
        }.getOrDefault(true)
        if (fxDue) {
            val rates = runCatching { directQuoteClient.fxRates() }.getOrNull()
            if (rates != null && (rates.hasUsd || rates.hasHkd)) {
                if (rates.hasUsd) {
                    runCatching { settingsStore.setLastFx(rates.usdCny.stripTrailingZeros().toPlainString()) }
                }
                if (rates.hasHkd) {
                    runCatching { settingsStore.setLastFxHkd(rates.hkdCny.stripTrailingZeros().toPlainString()) }
                }
                ok = true
            }
        }
        lastSyncOk = ok
        if (ok) lastSyncMillis = System.currentTimeMillis()
        return ok
    }

    override suspend fun refreshOverview(currency: String): Pair<Cached<Overview>, MarketRefreshResult> = withContext(io) {
        val ops = pendingOps.toList()
        val refresh = call { api.refreshMarket(MarketRefreshRequestDto()) }.toDomain()
        val dto = call { api.overview(currency) }
        val savedAt = System.currentTimeMillis()
        saveOverview(currency, dto, savedAt)
        runCatching { localStore.mirrorOverview(dto) }
        Cached(OptimisticPatcher.patchOverview(dto.toDomain(), ops), fromCache = false, savedAt = savedAt) to refresh
    }

    override suspend fun refreshSummary(portfolioId: String, currency: String): PortfolioSummary = withContext(io) {
        val ops = pendingOps.filter { it.portfolioId == portfolioId }
        // 下拉刷新 / 立即刷新：手机直连行情源取最新价 + 汇率，再镜像一次服务端刚写入的持仓，最后用本地数据出数
        syncPortfolioSnapshot(syncScopeId(portfolioId), currency, force = true)
        lastSyncAt = System.currentTimeMillis()
        val local = localReadModel.summary(portfolioId, currency, localFxRates())
            ?: run {
                // 「全部组合」没有服务端兜底：真的一个组合都没有时直接报「还没有组合」
                if (portfolioId == LocalCalc.ALL_PORTFOLIO_ID) throw AppError.NotFound("还没有组合")
                return@withContext OptimisticPatcher.patchSummary(
                    call { api.summary(portfolioId, currency) }.toDomain(),
                    ops,
                )
            }
        OptimisticPatcher.patchSummary(local, ops)
    }

    // 阶段 6：点位只来自本机日采样，不再回服务端兜底（服务端个人表删除后兜底只会白等超时）
    override suspend fun snapshots(portfolioId: String, days: Int, currency: String): List<SnapshotPoint> = withContext(io) {
        localSnapshots.portfolioSnapshots(portfolioId, days, currency)
    }

    override suspend fun createSnapshot(portfolioId: String): SnapshotPoint = withContext(io) {
        // 手动「立即采样」：写今天的点位（CNY/USD 两列都写），再把这条读回来
        localSnapshots.samplePortfolios(localFxRates())
        localSnapshots.portfolioSnapshots(portfolioId, 1, "USD").lastOrNull()
            ?: SnapshotPoint(
                date = localSnapshots.today(),
                totalValue = BigDecimal.ZERO,
                totalCost = BigDecimal.ZERO,
                pnl = BigDecimal.ZERO,
                pnlPct = BigDecimal.ZERO,
            )
    }

    override suspend fun performanceCurve(portfolioId: String?, range: String, currency: String): PerformanceCurve =
        withContext(io) {
            // 纯本机曲线：没攒到点位就返回空曲线，界面提示「还没有足够的历史点位」，不再等服务端
            localSnapshots.portfolioCurve(portfolioId, range, currency, localFxRates())
        }

    override suspend fun createPortfolio(name: String, baseCurrency: String, realizedPnl: BigDecimal?) = withContext(io) {
        // 阶段 5：个人数据只写本机 Room，服务端不再参与
        localStore.createPortfolio(name, baseCurrency, realizedPnl)
        runCatching { settingsStore.markLocalDataOwned() }
        cache.deleteByPrefix("overview:")
        cache.deleteByPrefix("portfolios:")
        dataChangeBus.notifyChanged()
        Unit
    }

    override suspend fun updatePortfolio(id: String, name: String?, baseCurrency: String?, realizedPnl: BigDecimal?) = withContext(io) {
        // 改币种 / 手改已实现盈亏要连带换算期初，所以把当前汇率一起交给本地库
        localStore.updatePortfolio(id, name, baseCurrency, realizedPnl, localFxRates())
        cache.deleteByPrefix("summary:$id:")
        cache.deleteByPrefix("overview:")
        cache.deleteByPrefix("portfolios:")
        dataChangeBus.notifyChanged()
        Unit
    }

    override suspend fun deletePortfolio(id: String) = withContext(io) {
        localStore.deletePortfolio(id)
        cache.deleteByPrefix("summary:$id:")
        cache.deleteByPrefix("overview:")
        cache.deleteByPrefix("portfolios:")
        dataChangeBus.notifyChanged()
        Unit
    }

    override fun addHolding(portfolioId: String, asset: AssetOption, quantity: BigDecimal, avgCost: BigDecimal) {
        syncScope.launch {
            try {
                localStore.addHolding(
                    portfolioId = portfolioId,
                    symbolKey = asset.symbolKey,
                    market = asset.market,
                    assetType = asset.assetType,
                    name = asset.name,
                    currency = asset.currency,
                    lastPrice = asset.lastPrice,
                    prevClose = asset.prevClose,
                    quantity = quantity,
                    avgCost = avgCost,
                    fx = localFxRates(),
                )
                runCatching { settingsStore.markLocalDataOwned() }
                invalidateHoldingCaches(portfolioId)
                dataChangeBus.notifyChanged()
            } catch (e: Exception) {
                dataChangeBus.notifyMessage("保存失败：${e.message ?: "本机写入异常"}")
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
        syncScope.launch {
            try {
                val ok = localStore.updateHolding(
                    holdingId,
                    newQuantity,
                    newAvgCost,
                    fx = localFxRates(),
                )
                invalidateHoldingCaches(portfolioId)
                if (!ok) dataChangeBus.notifyMessage("这条持仓已经不存在了，下拉刷新后可重试")
                dataChangeBus.notifyChanged()
            } catch (e: Exception) {
                dataChangeBus.notifyMessage("保存失败：${e.message ?: "本机写入异常"}")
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
        // 持仓变了 → 动态流要抓的标的集合也变了，别让首页继续展示旧标的的新闻
        cache.deleteByPrefix("feed:")
    }

    override suspend fun deleteHolding(portfolioId: String, holdingId: String) {
        withContext(io) {
            val ok = localStore.deleteHoldingById(
                holdingId,
                fx = localFxRates(),
            )
            cache.deleteByPrefix("summary:$portfolioId:")
            cache.deleteByPrefix("overview:")
            cache.deleteByPrefix("portfolios:")
            cache.deleteByPrefix("feed:")
            if (!ok) throw AppError.NotFound("这条持仓已经不存在了，下拉刷新后可重试")
            dataChangeBus.notifyChanged()
        }
    }

    override suspend fun cachedSummary(portfolioId: String, currency: String): PortfolioSummary? = withContext(io) {
        val base = cache.get(Keys.summary(portfolioId, currency), PortfolioSummaryOutDto.serializer())?.first?.toDomain()
            ?: localReadModel.summary(portfolioId, currency, localFxRates())
            ?: return@withContext null
        OptimisticPatcher.patchSummary(base, pendingOps.filter { it.portfolioId == portfolioId })
    }

    /** 组合筛选条同样读本地库（写操作会让本地镜像立即更新，不需要再回源接口） */
    override suspend fun portfolios(currency: String): List<PortfolioBrief>? = withContext(io) {
        localReadModel.briefs(currency, localFxRates()).takeIf { it.isNotEmpty() }
            ?: cache.get(Keys.portfolios(currency), PortfolioListOutDto.serializer())?.first?.items?.map { it.toDomain() }
    }

    override suspend fun cachedFx(currency: String): Fx? = withContext(io) {
        cache.get(Keys.fx(currency), FxDto.serializer())?.first?.toDomain()
            ?: cache.get(Keys.overview(currency), OverviewOutDto.serializer())?.first?.fx?.toDomain()
            // 本地化之后汇率由手机直连行情源取得，只落在 SettingsStore；资产页那颗「USD/CNY」靠它显示
            ?: runCatching {
                val usd = settingsStore.lastFxUsdCny()?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
                val hkd = settingsStore.lastFxHkdCny()?.toBigDecimalOrNull() ?: BigDecimal.ZERO
                usd?.let { Fx(usdCny = it, date = "", source = "direct", hkdCny = hkd) }
            }.getOrNull()
    }

    override suspend fun invalidateAll() {
        pendingOps.clear()
        cache.clear()
    }

    /**
     * 动态流：**无状态**接口。手机上只按市值挑出前 12 个标的代码发给服务端，
     * 服务端据此抓新闻/社区帖，全程不接触持仓数量、金额和组合结构。
     *
     * 服务端单页上限 100 条（超过直接 422 `limit: Input should be less than or equal to 100`），
     * 所以这边统一兜住：要 ≤100 就一页；要更多就按 100 一页分页拉齐并去重，
     * 页面不用关心服务端上限，也不会再把 422 当「动态加载失败」弹给用户。
     */
    override suspend fun feed(portfolioId: String?, currency: String, limit: Int, offset: Int): Feed = withContext(io) {
        val symbols = localReadModel.topSymbols(FEED_SYMBOL_LIMIT)
        val want = limit.coerceIn(1, FEED_MAX_ITEMS)
        if (symbols.isEmpty()) {
            Feed(scope = if (portfolioId == null) "all" else "portfolio", asOf = null, items = emptyList(), hasMore = false)
        } else {
            val result = if (want <= FEED_PAGE_MAX) {
                call {
                    api.contentFeed(
                        ContentFeedInDto(symbolKeys = symbols, limit = want, offset = offset.coerceAtLeast(0)),
                    )
                }.toDomain()
            } else {
                val first = call {
                    api.contentFeed(
                        ContentFeedInDto(
                            symbolKeys = symbols,
                            limit = minOf(FEED_PAGE_MAX, want),
                            offset = offset.coerceAtLeast(0),
                        ),
                    )
                }.toDomain()
                val merged = LinkedHashMap<String, FeedItem>()
                first.items.forEach { merged[feedKey(it)] = it }
                var cursor = offset.coerceAtLeast(0) + first.items.size
                var hasMore = first.hasMore && first.items.size >= FEED_PAGE_MAX
                var pages = 1
                while (merged.size < want && hasMore && pages < FEED_MAX_PAGES) {
                    val page = call {
                        api.contentFeed(
                            ContentFeedInDto(
                                symbolKeys = symbols,
                                limit = minOf(FEED_PAGE_MAX, want - merged.size),
                                offset = cursor,
                            ),
                        )
                    }.toDomain()
                    pages += 1
                    page.items.forEach { merged[feedKey(it)] = it }
                    cursor += page.items.size
                    // 这一页没给满 / 没有更多了：收工，别把空页当无限翻
                    hasMore = page.hasMore && page.items.size >= FEED_PAGE_MAX
                }
                Feed(scope = first.scope, asOf = first.asOf, items = merged.values.toList(), hasMore = hasMore)
            }
            // 落本地缓存：下次进首页先拿它秒出内容（离网也能看上次的新闻），再静默刷新
            if (offset == 0 && result.items.isNotEmpty()) {
                runCatching { cache.put(feedCacheKey(portfolioId, want), FeedOutDto.serializer(), result.toDto()) }
            }
            result
        }
    }

    /** 动态流本地缓存：key 只跟「哪个组合 + 要多少条」有关（币种只影响展示折算，不影响内容） */
    override suspend fun cachedFeed(portfolioId: String?, limit: Int): Cached<Feed>? = withContext(io) {
        val want = limit.coerceIn(1, FEED_MAX_ITEMS)
        val hit = cache.get(feedCacheKey(portfolioId, want), FeedOutDto.serializer()) ?: return@withContext null
        val feed = runCatching { hit.first.toDomain() }.getOrNull() ?: return@withContext null
        if (feed.items.isEmpty()) return@withContext null
        Cached(feed, fromCache = true, savedAt = hit.second)
    }

    private fun feedCacheKey(portfolioId: String?, limit: Int): String =
        "feed:${portfolioId ?: "all"}:$limit"

    private fun feedKey(item: FeedItem): String =
        item.id.ifBlank { "${item.kind}|${item.url}|${item.title}" }

    /** 读本地最新一份 AI 报告（服务端不再存报告，首页与 AI 页都从本机同一个地方读）。 */
    override suspend fun aiDiagnosis(portfolioId: String?): AiDiagnosisState = withContext(io) {
        val scopeKey = aiScopeKey(portfolioId)
        val row = localStore.latestAiReport(scopeKey)
        val report = row?.let { decodeAiReport(it.reportJson) }
        AiDiagnosisState(
            enabled = true,
            scope = if (portfolioId == null) "overview" else "portfolio",
            portfolioName = localReadModel.portfolioName(portfolioId),
            canGenerate = true,
            reason = null,
            isCached = report != null,
            isStale = false,
            report = report,
            // 本地化后不限次数，配额恒为 0（AI 页按 limit<=0 显示「不限次数」）
            quota = AiQuota(limit = 0, used = 0, remaining = 0),
        )
    }

    override suspend fun generateAiDiagnosis(portfolioId: String?, force: Boolean): AiDiagnosisState =
        withContext(io) {
            val fx = localFxRates()
            val built = aiPayloadBuilder.build(portfolioId, fx)
                ?: throw AppError.Validation("这个范围里还没有持仓，先添加持仓再做 AI 体检")

            // 结构没变就不重复调用大模型：直接复用本地报告
            if (!force) {
                val cached = localStore.latestAiReport(built.scopeKey)
                val report = cached?.takeIf { it.inputHash == built.inputHash }?.let { decodeAiReport(it.reportJson) }
                if (report != null) {
                    return@withContext AiDiagnosisState(
                        enabled = true,
                        scope = built.scope,
                        portfolioName = built.portfolioName,
                        canGenerate = true,
                        reason = null,
                        isCached = true,
                        isStale = false,
                        report = report,
                        quota = AiQuota(limit = 0, used = 0, remaining = 0),
                    )
                }
            }

            val out = call { aiApi.analyze(AiAnalyzeInDto(payload = built.payload, scope = built.scope)) }
            val now = LocalFormat.nowIso()
            // analyze 接口不返回 id / created_at（服务端不落库），在手机上补齐，界面上要显示「生成时间」
            val stored = out.report.copy(
                id = out.report.id.ifBlank { UUID.randomUUID().toString() },
                createdAt = out.report.createdAt ?: now,
            )
            val report = stored.toDomain()
            runCatching {
                localStore.saveAiReport(
                    LocalAiReportEntity(
                        id = UUID.randomUUID().toString(),
                        scopeKey = built.scopeKey,
                        portfolioId = portfolioId,
                        inputHash = built.inputHash,
                        inputJson = built.payload.toString(),
                        reportJson = json.encodeToString(AiReportOutDto.serializer(), stored),
                        healthScore = stored.healthScore,
                        model = out.model,
                        promptVersion = out.promptVersion,
                        tokensIn = out.tokensIn,
                        tokensOut = out.tokensOut,
                        createdAt = now,
                    ),
                )
                markOwned()
            }

            AiDiagnosisState(
                enabled = true,
                scope = built.scope,
                portfolioName = built.portfolioName,
                canGenerate = true,
                reason = null,
                isCached = false,
                isStale = false,
                report = report,
                quota = AiQuota(limit = 0, used = 0, remaining = 0),
            )
        }

    private fun aiScopeKey(portfolioId: String?): String =
        if (portfolioId == null) "overview" else "portfolio:$portfolioId"

    private fun decodeAiReport(raw: String): AiReport? =
        runCatching { json.decodeFromString(AiReportOutDto.serializer(), raw).toDomain() }.getOrNull()
}