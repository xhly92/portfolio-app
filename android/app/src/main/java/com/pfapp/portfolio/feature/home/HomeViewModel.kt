package com.pfapp.portfolio.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.perf.PerfLogger
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.local.portfolio.LocalCalc
import com.pfapp.portfolio.domain.model.Allocation
import com.pfapp.portfolio.domain.model.AppSettings
import com.pfapp.portfolio.domain.model.Fx
import com.pfapp.portfolio.domain.model.Health
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.model.Overview
import com.pfapp.portfolio.domain.model.PerformanceCurve
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.PortfolioSummary
import com.pfapp.portfolio.domain.model.TodayPnl
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import javax.inject.Inject

data class HomeUiState(
    val initialized: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val unconfigured: Boolean = false,
    val displayCurrency: String = "USD",
    val selectedPortfolioId: String? = null,
    val portfolios: List<PortfolioBrief> = emptyList(),
    val overview: Overview? = null,
    val summary: PortfolioSummary? = null,
    val fromCache: Boolean = false,
    val cacheSavedAt: Long = 0L,
    val marketOpen: Boolean = false,
    val errorMessage: String? = null,
    val syncInterrupted: Boolean = false,
    // 已实现盈亏乐观更新覆盖值（展示币种）；保存成功后用服务端最新数据替换并清空
    val realizedPnlOverride: BigDecimal? = null,
    /** 选中「全部组合」聚合视角（只在本次进程内有效，不落盘，避免删组合后残留指向虚拟 id） */
    val allSelected: Boolean = false,
    /** 极简记账模式：隐藏 AI 入口，只留账本 */
    val minimalMode: Boolean = false,
    /** 首页收益走势卡：区间 week / month / quarter / year / all */
    val curveRange: String = "month",
    /** 首页收益走势卡的曲线（本机快照口径，已剔除加减仓） */
    val curve: PerformanceCurve? = null,
    val curveLoading: Boolean = false,
) {
    val hasContent: Boolean get() = overview != null || summary != null
    val holdings: List<HoldingBasic> get() = overview?.holdings ?: summary?.holdings ?: emptyList()
    val todayPnl: List<TodayPnl> get() = overview?.todayPnl ?: summary?.todayPnl ?: emptyList()
    val totalValue: BigDecimal get() = overview?.totalValue ?: summary?.totalValue ?: BigDecimal.ZERO
    /** 组合现金（展示币种，仅单组合 / 全部组合的本地汇总带这个数） */
    val cashBalance: BigDecimal get() = summary?.cashBalance ?: BigDecimal.ZERO
    /** 主数字：总资产净值 = 持仓市值 + 组合现金（收益公式仍按持仓口径） */
    val netAssetValue: BigDecimal get() = summary?.netAssetValue ?: totalValue
    val totalPnl: BigDecimal get() = overview?.totalPnl ?: summary?.totalPnl ?: BigDecimal.ZERO
    val totalPnlPct: BigDecimal get() = overview?.totalPnlPct ?: summary?.totalPnlPct ?: BigDecimal.ZERO
    val realizedPnl: BigDecimal get() = realizedPnlOverride ?: overview?.realizedPnl ?: summary?.realizedPnl ?: BigDecimal.ZERO
    val fx: Fx? get() = overview?.fx ?: summary?.fx
    val selectedName: String? get() =
        if (allSelected) LocalCalc.ALL_PORTFOLIO_NAME else summary?.portfolio?.name

    /** 组合切换条里至少要两个组合，才值得给「全部组合」入口 */
    val canShowAll: Boolean get() = portfolios.size > 1

    /**
     * 首页只管一个视角：选中「全部组合」时是跨组合聚合（只读），否则是单个组合；
     * 设置里没选过（首次安装 / 选中组合被删）时，落到列表里第一个组合。
     */
    val effectivePortfolioId: String? get() = when {
        allSelected && portfolios.isNotEmpty() -> LocalCalc.ALL_PORTFOLIO_ID
        else -> selectedPortfolioId ?: portfolios.firstOrNull()?.id
    }
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val portfolioRepository: PortfolioRepository,
    private val settingsRepository: SettingsRepository,
    private val dataChangeBus: DataChangeBus,
    private val perfLogger: PerfLogger,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private var loadJob: Job? = null
    private var curveJob: Job? = null
    private var lastSettings = AppSettings()
    private var pollFailures = 0

    init {
        perfLogger.log("HomeVM init")
        // v1.36.13 首页秒开：先用本机缓存把内容铺上（不发任何网络请求），网络回来后再静默替换
        viewModelScope.launch { perfLogger.traceSuspend("Home.primeCache") { primeFromLocalCache() } }
        viewModelScope.launch {
            settingsRepository.settings.collect { s -> onSettings(s) }
        }
        viewModelScope.launch {
            dataChangeBus.events.collect {
                // 持仓/组合被增删改：静默重拉一次主数据
                load(showLoading = false, silent = true)
            }
        }
        viewModelScope.launch {
            // 行情刷新（资产页下拉等）：组合市值按新价重算，和资产页的总资产保持同步
            dataChangeBus.quoteUpdates.collect {
                val st = _uiState.value
                // 自己发起的刷新 / 拉取正在跑时由那条链路收尾，避免中途取消重来（summary 内部刷价也会广播）
                if (st.initialized && !st.refreshing && !st.loading && loadJob?.isActive != true) {
                    load(showLoading = false, silent = true)
                }
            }
        }
        viewModelScope.launch {
            // 持仓后台同步失败等提示，用首页 snackbar 展示
            dataChangeBus.messages.collect { _messages.trySend(it) }
        }
    }

    /**
     * 首页秒开（v1.36.13）：进页面先只读本机缓存——组合 chips + 选中组合的汇总 + 上次的持仓动态，
     * 一次性把 UI 铺满并将 [HomeUiState.initialized] 置真，这样进来不会出现整页转圈、也没有「从空到满」的跳动。
     * 真正的网络请求仍由 [load] 发起，回来后静默覆盖（loading 不会再触发转圈，因为已有内容）。
     */
    private suspend fun primeFromLocalCache() {
        // 等 DataStore 首帧读完，拿到用户上次选中的组合与展示币种
        val s = runCatching { settingsRepository.settings.first { it.loaded } }.getOrNull() ?: return
        val cachedChips = runCatching { portfolioRepository.portfolios(s.currency) }.getOrNull()
        val pid = s.selectedPortfolioId ?: cachedChips?.firstOrNull()?.id ?: return
        val cachedSummary = runCatching { portfolioRepository.cachedSummary(pid, s.currency) }.getOrNull()
        if (cachedSummary == null) return
        _uiState.update { st ->
            // 已经有内容（例如走到这里时网络已先回来）就别覆盖
            if (st.hasContent) st else st.copy(
                initialized = true,
                loading = false,
                displayCurrency = s.currency,
                selectedPortfolioId = s.selectedPortfolioId,
                portfolios = cachedChips ?: st.portfolios,
                summary = cachedSummary,
                overview = null,
                // 缓存只是让内容先出来，不当成「离线」：fromCache 仍由网络结果决定，避免一进来就顶一条离线横幅
                fromCache = false,
                cacheSavedAt = 0L,
                marketOpen = cachedSummary?.marketOpen ?: false,
            )
        }
    }

    private fun onSettings(s: AppSettings) {
        val prev = lastSettings
        lastSettings = s
        if (!s.loaded) return
        val relevantChanged = !prev.loaded ||
            prev.baseUrl != s.baseUrl ||
            prev.currency != s.currency ||
            prev.hasToken != s.hasToken ||
            prev.selectedPortfolioId != s.selectedPortfolioId
        _uiState.update {
            it.copy(
                // 本地化之后首页只读本机库：没配服务器也照样出数字，所以这里恒为 false
                unconfigured = false,
                displayCurrency = s.currency,
                selectedPortfolioId = s.selectedPortfolioId,
                minimalMode = s.minimalMode,
                realizedPnlOverride = if (prev.selectedPortfolioId != s.selectedPortfolioId) null else it.realizedPnlOverride,
            )
        }
        if (relevantChanged) {
            // 切换组合 / 切换展示币种：旧曲线口径已不对，先清掉再按新口径重拉主数据（成功后 loadCurve）
            _uiState.update { it.copy(curve = null) }
            load(showLoading = true, silent = false)
        }
    }

    /**
     * 筛选条 chips：优先读本地缓存；写操作（增删改组合）会让 `portfolios:*` 缓存失效，
     * 此时借 overview 接口回源一次把最新列表补回来，避免一直显示旧的 chips。
     * 返回 null 表示回源失败（非 401），调用方保留内存里的旧列表；401 继续上抛。
     */
    private suspend fun resolveChips(currency: String): List<PortfolioBrief>? {
        portfolioRepository.portfolios(currency)?.let { return it }
        return try {
            portfolioRepository.overview(currency).data.portfolios
        } catch (e: AppError) {
            if (e is AppError.Unauthorized) throw e
            null
        }
    }

    /** 非静默失败的展示方式：showLoading=true 时显示整页 loading；silent=true 是轮询/后台刷新，失败不计入 errorMessage */
    fun load(showLoading: Boolean, silent: Boolean) {
        val s = _uiState.value
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (showLoading) _uiState.update { it.copy(loading = true, errorMessage = null) }
            val currency = s.displayCurrency
            try {
                // 首页只按「单个视角」取数：先拿组合 chips，再取「选中组合 ?: 全部组合 / 第一个组合」的汇总
                val chips = resolveChips(currency) ?: _uiState.value.portfolios
                // 只剩一个组合时「全部组合」没有意义，自动回落到单组合视角
                if (chips.size <= 1 && _uiState.value.allSelected) _uiState.update { it.copy(allSelected = false) }
                val targetId = s.effectivePortfolioId ?: chips.firstOrNull()?.id
                if (targetId == null) {
                    // 一个组合都还没有：交给页面显示「新建组合」引导
                    _uiState.update {
                        it.copy(
                            initialized = true, loading = false, errorMessage = null,
                            syncInterrupted = false, marketOpen = false,
                            overview = null, summary = null, portfolios = emptyList(),
                        )
                    }
                    return@launch
                }
                val res = perfLogger.traceSuspend("Home.summary") {
                    portfolioRepository.summary(targetId, currency)
                }
                pollFailures = 0
                _uiState.update {
                    it.copy(
                        initialized = true, loading = false, errorMessage = null,
                        syncInterrupted = false,
                        overview = null, summary = res.data, portfolios = chips,
                        fromCache = res.fromCache, cacheSavedAt = res.savedAt, marketOpen = res.data.marketOpen,
                    )
                }
                // 首页「收益走势」卡：组合/币种/区间 任一变化都跟着刷新（本机快照 + 流水现金流口径）
                loadCurve()
            } catch (e: AppError) {
                if (silent) {
                    pollFailures++
                    if (pollFailures >= 3) _uiState.update { it.copy(syncInterrupted = true) }
                } else {
                    _uiState.update { it.copy(loading = false, initialized = true, errorMessage = e.userMessage()) }
                }
            }
        }
    }

    fun reload() = load(showLoading = !_uiState.value.hasContent, silent = false)

    /** 页面重新可见时调用（从详情页返回、切回 Tab）：静默拉一次最新数据 */
    fun onScreenShown() {
        val s = _uiState.value
        if (s.initialized && !s.loading && !s.refreshing) {
            load(showLoading = false, silent = true)
        }
    }

    fun selectPortfolio(id: String) {
        val s = _uiState.value
        val all = id == LocalCalc.ALL_PORTFOLIO_ID
        if (all && s.allSelected) return
        if (!all && !s.allSelected && id == s.selectedPortfolioId) return
        _uiState.update { it.copy(realizedPnlOverride = null, allSelected = all, curve = null) }
        // 「全部组合」是虚拟聚合视角，不写进设置（删组合后不会残留指向不存在的 id）
        if (!all) viewModelScope.launch { settingsRepository.setSelectedPortfolioId(id) }
        // 立即按新视角重拉（保留秒开的内容，不整页转圈）
        load(showLoading = false, silent = true)
    }

    /**
     * 首页「收益走势」卡：按当前组合视角（全部组合走聚合曲线）/ 展示币种 / 区间 读本机曲线。
     * 失败静默（卡片保留空/旧曲线），不弹错——首页其他内容仍然可用。
     */
    private fun loadCurve() {
        val st = _uiState.value
        val targetId = st.effectivePortfolioId
        if (targetId == null) {
            _uiState.update { it.copy(curve = null, curveLoading = false) }
            return
        }
        val pid = targetId.takeIf { it != LocalCalc.ALL_PORTFOLIO_ID }
        val range = st.curveRange
        val currency = st.displayCurrency
        curveJob?.cancel()
        curveJob = viewModelScope.launch {
            if (_uiState.value.curve == null) _uiState.update { it.copy(curveLoading = true) }
            try {
                val curve = perfLogger.traceSuspend("Home.curve") {
                    portfolioRepository.performanceCurve(pid, range, currency)
                }
                _uiState.update { cur ->
                    // 防止切区间/切币种后旧响应把新状态覆盖
                    if (cur.curveRange == range && cur.displayCurrency == currency) {
                        cur.copy(curve = curve, curveLoading = false)
                    } else cur
                }
            } catch (e: AppError) {
                _uiState.update { it.copy(curveLoading = false) }
            }
        }
    }

    /** 首页收益走势卡切换区间（周 / 月 / 季 / 年 / 全部） */
    fun selectCurveRange(range: String) {
        if (_uiState.value.curveRange == range) return
        _uiState.update { it.copy(curveRange = range) }
        loadCurve()
    }

    /**
     * 保存当前选中组合的「已实现盈亏」：输入为展示币种金额，按汇率换算成组合基准币种提交。
     * 先立即更新本地状态刷新 UI（不阻塞），再在后台线程写后端；成功后静默拉取最新汇总校正，失败则回滚并提示。
     */
    fun saveRealizedPnl(displayValue: BigDecimal) {
        val s = _uiState.value
        if (s.allSelected) {
            _messages.trySend("「全部组合」是各组合的合计，请切到具体组合里改已实现盈亏")
            return
        }
        val pid = s.effectivePortfolioId ?: return
        val summary = s.summary ?: return
        val display = s.displayCurrency
        val base = summary.portfolio.baseCurrency
        // 没有汇率时按 1:1（宁可不换算，也不能乘 0 把金额抹平）
        val fx = s.fx?.usdCny?.takeIf { it.signum() > 0 } ?: BigDecimal.ONE
        val baseValue = when {
            display == base -> displayValue
            display == "USD" && base == "CNY" -> displayValue * fx
            display == "CNY" && base == "USD" -> divideFx(displayValue, fx)
            else -> displayValue
        }.setScale(6, RoundingMode.HALF_UP)
        val oldDisplay = s.realizedPnl
        val delta = displayValue - oldDisplay
        // 1) 立即刷新 UI：总资产净值不变（只算当前持仓）；已实现盈亏与累计总收益/收益率按差额一起更新
        _uiState.update { st ->
            val newSummary = st.summary?.takeIf { it.portfolio.id == pid }?.let { sm ->
                sm.copy(
                    realizedPnl = displayValue,
                    portfolio = sm.portfolio.copy(realizedPnl = baseValue),
                    totalPnl = sm.totalPnl + delta,
                    totalPnlPct = pnlPct(sm.totalPnl + delta, sm.totalCost),
                )
            }
            st.copy(
                realizedPnlOverride = displayValue,
                summary = newSummary ?: st.summary,
                portfolios = st.portfolios.map { b ->
                    if (b.id == pid) b.copy(
                        realizedPnl = displayValue,
                        realizedPnlBase = baseValue,
                        totalPnl = b.totalPnl + delta,
                        totalPnlPct = pnlPct(b.totalPnl + delta, b.totalCost),
                    ) else b
                },
            )
        }
        viewModelScope.launch {
            // 2) 后台写后端
            try {
                portfolioRepository.updatePortfolio(pid, null, null, baseValue)
            } catch (e: AppError) {
                _uiState.update { it.copy(realizedPnlOverride = null) }
                _messages.trySend("保存失败：${e.userMessage()}")
                return@launch
            }
            _messages.trySend("已实现盈亏已保存")
            // 3) 写成功后静默拉取最新数据校正（失败也保留乐观值）
            val res = runCatching { portfolioRepository.summary(pid, display) }.getOrNull()
            if (res != null) {
                val chips = runCatching { resolveChips(display) }.getOrNull() ?: _uiState.value.portfolios
                _uiState.update {
                    it.copy(
                        summary = res.data, overview = null, portfolios = chips,
                        realizedPnlOverride = null,
                        fromCache = res.fromCache, cacheSavedAt = res.savedAt, marketOpen = res.data.marketOpen,
                    )
                }
            }
        }
    }

    private fun divideFx(amount: BigDecimal, fx: BigDecimal): BigDecimal =
        if (fx.signum() == 0) amount else amount.divide(fx, MathContext(34, RoundingMode.HALF_UP))

    private fun pnlPct(pnl: BigDecimal, cost: BigDecimal): BigDecimal =
        if (cost.signum() > 0) pnl.multiply(BigDecimal("100")).divide(cost, MathContext(34, RoundingMode.HALF_UP)).setScale(2, RoundingMode.HALF_UP)
        else BigDecimal.ZERO

    fun refresh() {
        val s = _uiState.value
        if (s.refreshing || s.loading) return
        val pid = s.effectivePortfolioId
        if (pid == null) {
            _messages.trySend("还没有组合，先新建一个组合")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(refreshing = true) }
            try {
                val sum = portfolioRepository.refreshSummary(pid, s.displayCurrency)
                val chips = resolveChips(s.displayCurrency) ?: _uiState.value.portfolios
                _uiState.update {
                    it.copy(
                        summary = sum, overview = null, portfolios = chips, fromCache = false,
                        cacheSavedAt = System.currentTimeMillis(), marketOpen = sum.marketOpen,
                        errorMessage = null, syncInterrupted = false, initialized = true,
                    )
                }
                loadCurve()
                _messages.trySend("已刷新")
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } finally {
                _uiState.update { it.copy(refreshing = false) }
            }
        }
    }

    /** 前台轮询触发：仅盘中、有内容、空闲时静默拉取一次（只调 GET，不调 refresh） */
    fun pollOnce() {
        val s = _uiState.value
        if (s.loading || s.refreshing || !s.marketOpen || s.errorMessage != null) return
        load(showLoading = false, silent = true)
    }

}