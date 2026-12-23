package com.pfapp.portfolio.feature.health

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.domain.model.Allocation
import com.pfapp.portfolio.domain.model.AppSettings
import com.pfapp.portfolio.domain.model.Health
import com.pfapp.portfolio.domain.model.Overview
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.PortfolioSummary
import com.pfapp.portfolio.domain.model.SnapshotPoint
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
import javax.inject.Inject

data class HealthUiState(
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
    val snapshotDays: Int = 90,
    val snapshots: List<SnapshotPoint> = emptyList(),
    val snapshotsLoading: Boolean = false,
    val snapshotsError: String? = null,
) {
    val hasContent: Boolean get() = overview != null || summary != null
    val health: Health? get() = overview?.health ?: summary?.health
    val allocation: Allocation? get() = overview?.allocation ?: summary?.allocation
    val totalValue: BigDecimal get() = overview?.totalValue ?: summary?.totalValue ?: BigDecimal.ZERO
    val holdingsCount: Int get() = overview?.holdings?.size ?: summary?.holdings?.size ?: 0
    val canShowSnapshots: Boolean get() = selectedPortfolioId != null && summary != null

    /** 列表内没有持仓（空组合/空账户）时健康分为 null，也没有可体检的内容 */
    val isEmptyPortfolio: Boolean get() = holdingsCount == 0
}

@HiltViewModel
class HealthViewModel @Inject constructor(
    private val portfolioRepository: PortfolioRepository,
    private val settingsRepository: SettingsRepository,
    private val dataChangeBus: DataChangeBus,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HealthUiState())
    val uiState: StateFlow<HealthUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private var loadJob: Job? = null
    private var snapshotJob: Job? = null
    private var lastSettings = AppSettings()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { s -> onSettings(s) }
        }
        viewModelScope.launch {
            dataChangeBus.events.collect { load(showLoading = false, silent = true) }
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
            )
        }
        if (!s.configured) {
            loadJob?.cancel()
            _uiState.update { it.copy(initialized = true, loading = false, overview = null, summary = null, errorMessage = null) }
            return
        }
        if (relevantChanged) load(showLoading = true, silent = false)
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
                    _uiState.update {
                        it.copy(
                            initialized = true, loading = false, unconfigured = false, errorMessage = null,
                            overview = res.data, summary = null, portfolios = res.data.portfolios,
                            fromCache = res.fromCache, cacheSavedAt = res.savedAt, marketOpen = res.data.marketOpen,
                            snapshots = emptyList(), snapshotsError = null, snapshotsLoading = false,
                        )
                    }
                } else {
                    val res = portfolioRepository.summary(selectedId, currency)
                    val chips = resolveChips(currency) ?: _uiState.value.portfolios
                    _uiState.update {
                        it.copy(
                            initialized = true, loading = false, unconfigured = false, errorMessage = null,
                            overview = null, summary = res.data, portfolios = chips,
                            fromCache = res.fromCache, cacheSavedAt = res.savedAt, marketOpen = res.data.marketOpen,
                        )
                    }
                    loadSnapshots(selectedId, currency, _uiState.value.snapshotDays)
                }
            } catch (e: AppError) {
                if (!silent) {
                    _uiState.update { it.copy(loading = false, initialized = true, errorMessage = e.userMessage()) }
                }
            }
        }
    }

    fun reload() = load(showLoading = !_uiState.value.hasContent, silent = false)

    /** 页面重新可见时调用（从详情页返回、切回 Tab）：静默拉一次最新数据 */
    fun onScreenShown() {
        val s = _uiState.value
        if (s.initialized && !s.unconfigured && !s.loading && !s.refreshing) load(showLoading = false, silent = true)
    }

    fun selectPortfolio(id: String?) {
        if (id == _uiState.value.selectedPortfolioId) return
        viewModelScope.launch { settingsRepository.setSelectedPortfolioId(id) }
    }

    fun selectDays(days: Int) {
        if (days == _uiState.value.snapshotDays) return
        _uiState.update { it.copy(snapshotDays = days) }
        val s = _uiState.value
        val pid = s.selectedPortfolioId ?: return
        reloadSnapshots(pid, s.displayCurrency, days)
    }

    private fun reloadSnapshots(portfolioId: String, currency: String, days: Int) {
        viewModelScope.launch { loadSnapshots(portfolioId, currency, days) }
    }

    private suspend fun loadSnapshots(portfolioId: String, currency: String, days: Int) {
        snapshotJob?.cancel()
        try {
            _uiState.update { it.copy(snapshotsLoading = true, snapshotsError = null) }
            val points = portfolioRepository.snapshots(portfolioId, days, currency)
            // 防止用户已切走组合/周期导致旧结果覆盖新状态
            val cur = _uiState.value
            if (cur.selectedPortfolioId == portfolioId && cur.snapshotDays == days) {
                _uiState.update { it.copy(snapshots = points, snapshotsLoading = false, snapshotsError = null) }
            }
        } catch (e: AppError) {
            _uiState.update { it.copy(snapshotsLoading = false, snapshotsError = e.userMessage()) }
        }
    }

    fun recordSnapshot() {
        val s = _uiState.value
        val pid = s.selectedPortfolioId ?: return
        viewModelScope.launch {
            try {
                portfolioRepository.createSnapshot(pid)
                _messages.trySend("已记录今日快照")
                loadSnapshots(pid, s.displayCurrency, s.snapshotDays)
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            }
        }
    }

    fun refresh() {
        val s = _uiState.value
        if (s.refreshing || s.loading || s.unconfigured) return
        viewModelScope.launch {
            _uiState.update { it.copy(refreshing = true) }
            try {
                if (s.selectedPortfolioId == null) {
                    val (res, result) = portfolioRepository.refreshOverview(s.displayCurrency)
                    _uiState.update {
                        it.copy(
                            overview = res.data, summary = null, portfolios = res.data.portfolios, fromCache = false,
                            cacheSavedAt = res.savedAt, marketOpen = res.data.marketOpen, errorMessage = null, initialized = true,
                        )
                    }
                    val msg = if (result.failed.isEmpty()) "已刷新 ${result.updated} 个标的" else "已刷新 ${result.updated} 个，失败：${result.failed.joinToString()}"
                    _messages.trySend(msg)
                } else {
                    val sum = portfolioRepository.refreshSummary(s.selectedPortfolioId, s.displayCurrency)
                    val chips = resolveChips(s.displayCurrency) ?: _uiState.value.portfolios
                    _uiState.update {
                        it.copy(
                            summary = sum, overview = null, portfolios = chips, fromCache = false, cacheSavedAt = System.currentTimeMillis(),
                            marketOpen = sum.marketOpen, errorMessage = null, initialized = true,
                        )
                    }
                    _messages.trySend("已刷新")
                    loadSnapshots(s.selectedPortfolioId, s.displayCurrency, s.snapshotDays)
                }
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } finally {
                _uiState.update { it.copy(refreshing = false) }
            }
        }
    }

    fun pollOnce() {
        val s = _uiState.value
        if (s.unconfigured || s.loading || s.refreshing || !s.marketOpen || s.errorMessage != null) return
        load(showLoading = false, silent = true)
    }
}