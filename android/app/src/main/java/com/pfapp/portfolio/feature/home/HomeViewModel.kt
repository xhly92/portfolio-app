package com.pfapp.portfolio.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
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
) {
    val hasContent: Boolean get() = overview != null || summary != null
    val holdings: List<HoldingBasic> get() = overview?.holdings ?: summary?.holdings ?: emptyList()
    val todayPnl: List<TodayPnl> get() = overview?.todayPnl ?: summary?.todayPnl ?: emptyList()
    val totalValue: BigDecimal get() = overview?.totalValue ?: summary?.totalValue ?: BigDecimal.ZERO
    val totalPnl: BigDecimal get() = overview?.totalPnl ?: summary?.totalPnl ?: BigDecimal.ZERO
    val totalPnlPct: BigDecimal get() = overview?.totalPnlPct ?: summary?.totalPnlPct ?: BigDecimal.ZERO
    val realizedPnl: BigDecimal get() = realizedPnlOverride ?: overview?.realizedPnl ?: summary?.realizedPnl ?: BigDecimal.ZERO
    val fx: Fx? get() = overview?.fx ?: summary?.fx
    val selectedName: String? get() = summary?.portfolio?.name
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
                unconfigured = !s.configured,
                displayCurrency = s.currency,
                selectedPortfolioId = s.selectedPortfolioId,
                realizedPnlOverride = if (prev.selectedPortfolioId != s.selectedPortfolioId) null else it.realizedPnlOverride,
            )
        }
        if (!s.configured) {
            loadJob?.cancel()
            feedJob?.cancel()
            _uiState.update {
                it.copy(
                    initialized = true, loading = false, overview = null, summary = null, errorMessage = null,
                    feedItems = emptyList(), feedLoading = false, feedError = null, feedLoadedAt = 0L,
                )
            }
            return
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
            val selectedId = s.selectedPortfolioId
            try {
                if (selectedId == null) {
                    val res = portfolioRepository.overview(currency)
                    pollFailures = 0
                    _uiState.update {
                        it.copy(
                            initialized = true, loading = false, unconfigured = false, errorMessage = null,
                            syncInterrupted = false,
                            overview = res.data, summary = null, portfolios = res.data.portfolios,
                            fromCache = res.fromCache, cacheSavedAt = res.savedAt, marketOpen = res.data.marketOpen,
                        )
                    }
                } else {
                    val res = portfolioRepository.summary(selectedId, currency)
                    pollFailures = 0
                    val chips = resolveChips(currency) ?: _uiState.value.portfolios
                    _uiState.update {
                        it.copy(
                            initialized = true, loading = false, unconfigured = false, errorMessage = null,
                            syncInterrupted = false,
                            overview = null, summary = res.data, portfolios = chips,
                            fromCache = res.fromCache, cacheSavedAt = res.savedAt, marketOpen = res.data.marketOpen,
                        )
                    }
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
        if (s.initialized && !s.unconfigured && !s.loading && !s.refreshing) {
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
        if (s.unconfigured || !s.initialized) return
        if (s.selectedPortfolioId != null && s.summary == null && !force) return
        if (force) {
            feedJob?.cancel()
        } else {
            if (s.feedLoading) return
            if (s.feedLoadedAt > 0L && System.currentTimeMillis() - s.feedLoadedAt < FEED_TTL_MS) return
        }
        feedJob = viewModelScope.launch {
            _uiState.update { it.copy(feedLoading = true, feedError = null) }
            try {
                // 一次拉取 150 条：保证「社区」筛选能直接展示 50+ 条社区帖（后端上限 200）
                val feed = portfolioRepository.feed(s.selectedPortfolioId, s.displayCurrency, limit = 150)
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
                            feedError = e.userMessage(),
                            feedLoadedAt = System.currentTimeMillis(),
                        )
                    }
                }
            }
        }
    }

    fun selectPortfolio(id: String?) {
        if (id == _uiState.value.selectedPortfolioId) return
        _uiState.update { it.copy(realizedPnlOverride = null) }
        viewModelScope.launch { settingsRepository.setSelectedPortfolioId(id) }
    }

    /**
     * 保存当前选中组合的「已实现盈亏」：输入为展示币种金额，按汇率换算成组合基准币种提交。
     * 先立即更新本地状态刷新 UI（不阻塞），再在后台线程写后端；成功后静默拉取最新汇总校正，失败则回滚并提示。
     */
    fun saveRealizedPnl(displayValue: BigDecimal) {
        val s = _uiState.value
        val pid = s.selectedPortfolioId ?: return
        val summary = s.summary ?: return
        val display = s.displayCurrency
        val base = summary.portfolio.baseCurrency
        val fx = s.fx?.usdCny ?: BigDecimal.ONE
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
        if (s.refreshing || s.loading || s.unconfigured) return
        viewModelScope.launch {
            _uiState.update { it.copy(refreshing = true) }
            try {
                if (s.selectedPortfolioId == null) {
                    val (res, refreshResult) = portfolioRepository.refreshOverview(s.displayCurrency)
                    _uiState.update {
                        it.copy(
                            overview = res.data, summary = null, portfolios = res.data.portfolios,
                            fromCache = false, cacheSavedAt = res.savedAt, marketOpen = res.data.marketOpen,
                            errorMessage = null, syncInterrupted = false, initialized = true,
                        )
                    }
                    val msg = if (refreshResult.failed.isEmpty()) {
                        "已刷新 ${refreshResult.updated} 个标的"
                    } else {
                        "已刷新 ${refreshResult.updated} 个，失败：${refreshResult.failed.joinToString()}"
                    }
                    _messages.trySend(msg)
                } else {
                    val sum = portfolioRepository.refreshSummary(s.selectedPortfolioId, s.displayCurrency)
                    val chips = resolveChips(s.displayCurrency) ?: _uiState.value.portfolios
                    _uiState.update {
                        it.copy(
                            summary = sum, overview = null, portfolios = chips, fromCache = false,
                            cacheSavedAt = System.currentTimeMillis(), marketOpen = sum.marketOpen,
                            errorMessage = null, syncInterrupted = false, initialized = true,
                        )
                    }
                    _messages.trySend("已刷新")
                }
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
        if (s.unconfigured || s.loading || s.refreshing || !s.marketOpen || s.errorMessage != null) return
        load(showLoading = false, silent = true)
    }

    companion object {
        /** 动态流新鲜期：5 分钟 */
        private const val FEED_TTL_MS = 5 * 60 * 1000L
    }
}