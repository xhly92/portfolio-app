package com.pfapp.portfolio.feature.aidiagnosis

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.domain.model.AiDiagnosisState
import com.pfapp.portfolio.domain.model.AppSettings
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AiDiagnosisUiState(
    val initialized: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val generating: Boolean = false,
    val unconfigured: Boolean = false,
    val selectedPortfolioId: String? = null,
    val portfolios: List<PortfolioBrief> = emptyList(),
    val displayCurrency: String = "USD",
    val state: AiDiagnosisState? = null,
    val errorMessage: String? = null,
    val actionError: String? = null,
)

@HiltViewModel
class AiDiagnosisViewModel @Inject constructor(
    private val portfolioRepository: PortfolioRepository,
    private val settingsRepository: SettingsRepository,
    private val dataChangeBus: DataChangeBus,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiDiagnosisUiState())
    val uiState: StateFlow<AiDiagnosisUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var lastSettings = AppSettings()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { s -> onSettings(s) }
        }
        viewModelScope.launch {
            // 持仓 / 组合增删改后静默刷新；结构是否变化由后端 hash 判定（GET 不消耗次数）
            dataChangeBus.events.collect { load(showLoading = false, silent = true) }
        }
    }

    private fun onSettings(s: AppSettings) {
        val prev = lastSettings
        lastSettings = s
        if (!s.loaded) return
        val switched = prev.loaded && prev.selectedPortfolioId != s.selectedPortfolioId
        val relevantChanged = !prev.loaded ||
            prev.baseUrl != s.baseUrl ||
            prev.currency != s.currency ||
            prev.hasToken != s.hasToken ||
            prev.selectedPortfolioId != s.selectedPortfolioId
        _uiState.update {
            it.copy(
                unconfigured = !s.configured,
                selectedPortfolioId = s.selectedPortfolioId,
                displayCurrency = s.currency,
                state = if (switched) null else it.state,
                actionError = if (switched) null else it.actionError,
            )
        }
        if (!s.configured) {
            loadJob?.cancel()
            _uiState.update {
                it.copy(initialized = true, loading = false, refreshing = false, generating = false, state = null, errorMessage = null)
            }
            return
        }
        if (relevantChanged) load(showLoading = switched || _uiState.value.state == null, silent = false)
    }

    private suspend fun resolveChips(currency: String): List<PortfolioBrief>? {
        portfolioRepository.portfolios(currency)?.let { return it }
        return try {
            portfolioRepository.overview(currency).data.portfolios
        } catch (e: AppError) {
            if (e is AppError.Unauthorized) throw e
            null
        }
    }

    private fun load(showLoading: Boolean, silent: Boolean) {
        val s = _uiState.value
        val pid = s.selectedPortfolioId
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (showLoading) _uiState.update { it.copy(loading = true, errorMessage = null) }
            try {
                val chips = resolveChips(s.displayCurrency) ?: _uiState.value.portfolios
                val st = portfolioRepository.aiDiagnosis(pid)
                if (_uiState.value.selectedPortfolioId == pid) {
                    _uiState.update {
                        it.copy(
                            initialized = true,
                            loading = false,
                            refreshing = false,
                            errorMessage = null,
                            portfolios = chips,
                            state = st,
                        )
                    }
                }
            } catch (e: AppError) {
                if (_uiState.value.selectedPortfolioId == pid) {
                    val keepOld = silent && _uiState.value.state != null
                    _uiState.update {
                        it.copy(
                            initialized = true,
                            loading = false,
                            refreshing = false,
                            errorMessage = if (keepOld) it.errorMessage else e.userMessage(),
                        )
                    }
                }
            }
        }
    }

    fun reload() = load(showLoading = _uiState.value.state == null, silent = false)

    fun refresh() {
        val s = _uiState.value
        if (s.refreshing || s.loading || s.generating || s.unconfigured) return
        _uiState.update { it.copy(refreshing = true) }
        load(showLoading = false, silent = false)
    }

    /** 切回本 Tab 时静默拉一次最新状态（不消耗次数） */
    fun onScreenShown() {
        val s = _uiState.value
        if (s.initialized && !s.unconfigured && !s.loading && !s.refreshing && !s.generating && s.errorMessage == null) {
            load(showLoading = false, silent = true)
        }
    }

    fun selectPortfolio(id: String?) {
        if (id == _uiState.value.selectedPortfolioId) return
        viewModelScope.launch { settingsRepository.setSelectedPortfolioId(id) }
    }

    fun generate(force: Boolean) {
        val s = _uiState.value
        if (s.generating || s.unconfigured) return
        val pid = s.selectedPortfolioId
        _uiState.update { it.copy(generating = true, actionError = null) }
        viewModelScope.launch {
            try {
                val st = portfolioRepository.generateAiDiagnosis(pid, force)
                if (_uiState.value.selectedPortfolioId == pid) {
                    _uiState.update {
                        it.copy(generating = false, state = st, errorMessage = null, initialized = true)
                    }
                } else {
                    _uiState.update { it.copy(generating = false) }
                }
            } catch (e: AppError) {
                if (_uiState.value.selectedPortfolioId == pid) {
                    _uiState.update { it.copy(generating = false, actionError = e.userMessage()) }
                } else {
                    _uiState.update { it.copy(generating = false) }
                }
            }
        }
    }

    fun clearActionError() {
        _uiState.update { it.copy(actionError = null) }
    }
}