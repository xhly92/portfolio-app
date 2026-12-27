package com.pfapp.portfolio.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.local.portfolio.LocalCalc
import com.pfapp.portfolio.domain.model.Allocation
import com.pfapp.portfolio.domain.model.AppSettings
import com.pfapp.portfolio.domain.model.FeedItem
import com.pfapp.portfolio.domain.model.Fx
import com.pfapp.portfolio.domain.model.Health
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.model.Overview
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
    // 「持仓动态」流：与行情轮询解耦，只在进入页面 / 下拉刷新 / 重试时请求（5 分钟节流）
    val feedItems: List<FeedItem> = emptyList(),
    val feedLoading: Boolean = false,
    val feedError: String? = null,
    val feedLoadedAt: Long = 0L,
    // 已实现盈亏乐观更新覆盖值（展示币种）；保存成功后用服务端最新数据替换并清空
    val realizedPnlOverride: BigDecimal? = null,
    /** 选中「全部组合」聚合视角（只在本次进程内有效，不落盘，避免删组合后残留指向虚拟 id） */
    val allSelected: Boolean = false,
    /** 极简记账模式：隐藏持仓动态 / AI 入口，只留账本 */
    val minimalMode: Boolean = false,
) {
    val hasContent: Boolean get() = overview != null || summary != null
    val holdings: List<HoldingBasic> get() = overview?.holdings ?: summary?.holdings ?: emptyList()
    val todayPnl: List<TodayPnl> get() = overview?.todayPnl ?: summary?.todayPnl ?: emptyList()
    val totalValue: BigDecimal get() = overview?.totalValue ?: summary?.totalValue ?: BigDecimal.ZERO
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

    /** 动态流的作用域：全部组合传 null（服务端按「全部」聚合），否则按组合 id */
    val feedScopeId: String? get() = if (allSelected) null else effectivePortfolioId
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val portfolioRepository: PortfolioRepository,
    private val settingsRepository: SettingsRepository,
    private val dataChangeBus: DataChangeBus,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private var loadJob: Job? = null
    private var feedJob: Job? = null
    private var lastSettings = AppSettings()
    private var pollFailures = 0

    init {
        // v1.36.13 首页秒开：先用本机缓存把内容铺上（不发任何网络请求），网络回来后再静默替换
        viewModelScope.launch { primeFromLocalCache() }
        viewModelScope.launch {
            settingsRepository.settings.collect { s -> onSettings(s) }
        }
        viewModelScope.launch {
            dataChangeBus.events.collect {
                // 持仓/组合被增删改：把动态流标记为过期，主数据拉完后自动重拉一次
                feedJob?.cancel()
                _uiState.update { it.copy(feedLoadedAt = 0L, feedLoading = false) }
                load(showLoading = false, silent = true)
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
        val cachedFeed = runCatching { portfolioRepository.cachedFeed(pid, FEED_LIMIT) }.getOrNull()
        if (cachedSummary == null && cachedFeed == null) return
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
                feedItems = cachedFeed?.data?.items ?: st.feedItems,
                feedLoadedAt = cachedFeed?.savedAt ?: st.feedLoadedAt,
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
        val minimalTurnedOn = !prev.minimalMode && s.minimalMode
        _uiState.update {
            it.copy(
                // 本地化之后首页只读本机库：没配服务器也照样出数字，所以这里恒为 false
                // （服务端只在「持仓动态」这种非核心模块里用到，那里单独判断）
                unconfigured = false,
                displayCurrency = s.currency,
                selectedPortfolioId = s.selectedPortfolioId,
                minimalMode = s.minimalMode,
                realizedPnlOverride = if (prev.selectedPortfolioId != s.selectedPortfolioId) null else it.realizedPnlOverride,
            )
        }
        if (minimalTurnedOn) {
            // 极简模式：连动态流一起停掉，不再为非核心模块打网络
            feedJob?.cancel()
            _uiState.update { it.copy(feedItems = emptyList(), feedLoading = false, feedError = null, feedLoadedAt = 0L) }
        }
        if (relevantChanged) {
            // 切换组合 / 切换展示币种：旧动态流不再适用，清空后随主数据拉取自动重拉
            feedJob?.cancel()
            _uiState.update { it.copy(feedItems = emptyList(), feedLoading = false, feedError = null, feedLoadedAt = 0L) }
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
                val res = portfolioRepository.summary(targetId, currency)
                pollFailures = 0
                _uiState.update {
                    it.copy(
                        initialized = true, loading = false, errorMessage = null,
                        syncInterrupted = false,
                        overview = null, summary = res.data, portfolios = chips,
                        fromCache = res.fromCache, cacheSavedAt = res.savedAt, marketOpen = res.data.marketOpen,
                    )
                }
                // 首次拿到主数据（或动态流被标记过期）后补拉一次动态流；轮询不会触发（feedLoadedAt 非 0）
                if (_uiState.value.feedLoadedAt == 0L) loadFeed(force = false)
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
            // 5 分钟节流：回首页时若动态流还很新就不再请求
            loadFeed(force = false)
        }
    }

    /**
     * 拉取「持仓动态」流（新闻 / 评级 / 分红 / 风险）。
     * 与 30s 行情轮询完全解耦；force=false 时同一份组合 + 币种 5 分钟内不重复请求。
     */
    fun loadFeed(force: Boolean) {
        val s = _uiState.value
        if (!s.initialized) return
        // 极简记账模式：首页不展示动态，也完全不请求（省流量、省电、少一堆与记账无关的接口）
        if (s.minimalMode) {
            if (s.feedItems.isNotEmpty() || s.feedLoading || s.feedError != null) {
                _uiState.update { it.copy(feedItems = emptyList(), feedLoading = false, feedError = null) }
            }
            return
        }
        // 持仓动态是**唯一**还需要服务端的模块（无状态接口去抓新闻 / 社区 / 评级）：
        // 没配服务器时静默跳过，本机缓存照旧展示，不弹错误、不摆重试区。
        if (!lastSettings.configured) {
            _uiState.update { it.copy(feedLoading = false, feedError = null) }
            return
        }
        // 「全部组合」用 null 作用域（服务端按全部持仓聚合）；单组合用自己的 id
        val pid = s.feedScopeId ?: return
        if (s.summary == null && !force) return
        if (force) {
            feedJob?.cancel()
        } else {
            if (s.feedLoading) return
            if (s.feedLoadedAt > 0L && System.currentTimeMillis() - s.feedLoadedAt < FEED_TTL_MS) return
        }
        feedJob = viewModelScope.launch {
            // 1) 本地缓存先顶上：进页面秒出上次的新闻/社区，不用干等网络（离网也能看）
            if (_uiState.value.feedItems.isEmpty()) {
                val cached = runCatching { portfolioRepository.cachedFeed(pid, FEED_LIMIT) }.getOrNull()
                if (cached != null) {
                    _uiState.update {
                        if (it.feedItems.isEmpty()) it.copy(feedItems = cached.data.items, feedError = null) else it
                    }
                    // 缓存还新鲜（TTL 内）就不用再打网络
                    if (!force && System.currentTimeMillis() - cached.savedAt < FEED_TTL_MS) {
                        _uiState.update { it.copy(feedLoadedAt = cached.savedAt, feedLoading = false) }
                        return@launch
                    }
                }
            }
            // 2) 后台刷新：只有当前还没有内容时才显示整块 loading，避免有缓存时页面跳动
            _uiState.update { it.copy(feedLoading = it.feedItems.isEmpty(), feedError = null) }
            try {
                // 一次要 150 条：保证「社区」筛选能直接展示 50+ 条社区帖。
                // 服务端单页上限 100，仓库层会自动按页拉齐，这里按业务需要写就行
                val feed = portfolioRepository.feed(pid, s.displayCurrency, limit = FEED_LIMIT)
                _uiState.update {
                    it.copy(
                        feedItems = feed.items,
                        feedLoading = false,
                        feedError = null,
                        feedLoadedAt = System.currentTimeMillis(),
                    )
                }
            } catch (e: AppError) {
                if (e is AppError.Unauthorized) {
                    _uiState.update { it.copy(feedLoading = false) }
                } else {
                    _uiState.update {
                        it.copy(
                            feedLoading = false,
                            // 已经有（缓存）内容时不要拿错误条把它顶掉
                            feedError = if (it.feedItems.isEmpty()) e.userMessage() else null,
                            feedLoadedAt = System.currentTimeMillis(),
                        )
                    }
                }
            }
        }
    }

    fun selectPortfolio(id: String) {
        val s = _uiState.value
        val all = id == LocalCalc.ALL_PORTFOLIO_ID
        if (all && s.allSelected) return
        if (!all && !s.allSelected && id == s.selectedPortfolioId) return
        _uiState.update { it.copy(realizedPnlOverride = null, allSelected = all) }
        // 「全部组合」是虚拟聚合视角，不写进设置（删组合后不会残留指向不存在的 id）
        if (!all) viewModelScope.launch { settingsRepository.setSelectedPortfolioId(id) }
        // 立即按新视角重拉（保留秒开的内容，不整页转圈）
        feedJob?.cancel()
        _uiState.update { it.copy(feedItems = emptyList(), feedLoading = false, feedError = null, feedLoadedAt = 0L) }
        load(showLoading = false, silent = true)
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
                _messages.trySend("已刷新")
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } finally {
                _uiState.update { it.copy(refreshing = false) }
            }
            // 下拉刷新后同步刷新动态流（失败不打扰，保留旧内容）
            loadFeed(force = true)
        }
    }

    /** 前台轮询触发：仅盘中、有内容、空闲时静默拉取一次（只调 GET，不调 refresh） */
    fun pollOnce() {
        val s = _uiState.value
        if (s.loading || s.refreshing || !s.marketOpen || s.errorMessage != null) return
        load(showLoading = false, silent = true)
    }

    companion object {
        /** 动态流一次要多少条：保证「社区」筛选能直接展示 50+ 条社区帖 */
        private const val FEED_LIMIT = 150

        /** 动态流新鲜期：10 分钟。命中本地缓存时直接展示、不打网络 */
        private const val FEED_TTL_MS = 10 * 60 * 1000L
    }
}