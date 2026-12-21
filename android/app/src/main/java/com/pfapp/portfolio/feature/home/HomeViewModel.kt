package com.pfapp.portfolio.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.domain.model.Allocation
import com.pfapp.portfolio.domain.model.AppSettings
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
) {
    val hasContent: Boolean get() = overview != null || summary != null
    val holdings: List<HoldingBasic> get() = overview?.holdings ?: summary?.holdings ?: emptyList()
    val todayPnl: List<TodayPnl> get() = overview?.todayPnl ?: summary?.todayPnl ?: emptyList()
    val totalValue: BigDecimal get() = overview?.totalValue ?: summary?.totalValue ?: BigDecimal.ZERO
    val totalPnl: BigDecimal get() = overview?.totalPnl ?: summary?.totalPnl ?: BigDecimal.ZERO
    val totalPnlPct: BigDecimal get() = overview?.totalPnlPct ?: summary?.totalPnlPct ?: BigDecimal.ZERO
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
    private var lastSettings = AppSettings()
    private var pollFailures = 0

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
            _uiState.update {
                it.copy(initialized = true, loading = false, overview = null, summary = null, errorMessage = null)
            }
            return
        }
        if (relevantChanged) load(showLoading = true, silent = false)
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
                    val chips = portfolioRepository.portfolios(currency) ?: _uiState.value.portfolios
                    _uiState.update {
                        it.copy(
                            initialized = true, loading = false, unconfigured = false, errorMessage = null,
                            syncInterrupted = false,
                            overview = null, summary = res.data, portfolios = chips,
                            fromCache = res.fromCache, cacheSavedAt = res.savedAt, marketOpen = res.data.marketOpen,
                        )
                    }
                }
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
        if (s.initialized && !s.unconfigured && !s.loading && !s.refreshing) load(showLoading = false, silent = true)
    }

    fun selectPortfolio(id: String?) {
        if (id == _uiState.value.selectedPortfolioId) return
        viewModelScope.launch { settingsRepository.setSelectedPortfolioId(id) }
    }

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
                    _uiState.update {
                        it.copy(
                            summary = sum, overview = null, fromCache = false,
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
        }
    }

    /** 前台轮询触发：仅盘中、有内容、空闲时静默拉取一次（只调 GET，不调 refresh） */
    fun pollOnce() {
        val s = _uiState.value
        if (s.unconfigured || s.loading || s.refreshing || !s.marketOpen || s.errorMessage != null) return
        load(showLoading = false, silent = true)
    }
}