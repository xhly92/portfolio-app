package com.pfapp.portfolio.feature.performance

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.domain.model.PerformanceCurve
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PerformanceUiState(
    val loading: Boolean = true,
    val errorMessage: String? = null,
    val portfolioId: String? = null,
    val portfolioName: String? = null,
    val currency: String = "USD",
    val range: String = "month",
    val curve: PerformanceCurve? = null,
)

/** 收益走势页：日/周/月/年 四档切换；portfolioId 为空表示「全部资产」。 */
@HiltViewModel
class PerformanceViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val portfolioRepository: PortfolioRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val portfolioId: String? = savedStateHandle.get<String>("portfolioId")?.takeIf { it.isNotBlank() }

    private val _uiState = MutableStateFlow(
        PerformanceUiState(
            portfolioId = portfolioId,
            portfolioName = if (portfolioId == null) "全部资产" else null,
        )
    )
    val uiState: StateFlow<PerformanceUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var started = false

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { s ->
                _uiState.update { it.copy(currency = s.currency) }
                if (s.loaded && !started) {
                    started = true
                    resolveName(s.currency)
                    load()
                }
            }
        }
    }

    private fun resolveName(currency: String) {
        val pid = portfolioId ?: return
        viewModelScope.launch {
            val name = runCatching { portfolioRepository.portfolios(currency) }
                .getOrNull()?.firstOrNull { it.id == pid }?.name
            if (name != null) _uiState.update { it.copy(portfolioName = name) }
        }
    }

    private fun load() {
        val s = _uiState.value
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, errorMessage = null) }
            try {
                val curve = portfolioRepository.performanceCurve(portfolioId, s.range, s.currency)
                _uiState.update {
                    // 防止切换区间/币种后旧响应覆盖新状态
                    if (it.range == curve.range && it.currency == curve.currency) {
                        it.copy(loading = false, errorMessage = null, curve = curve)
                    } else {
                        it
                    }
                }
            } catch (e: AppError) {
                if (_uiState.value.range == s.range) {
                    _uiState.update { it.copy(loading = false, curve = null, errorMessage = e.userMessage()) }
                }
            }
        }
    }

    fun selectRange(range: String) {
        if (range == _uiState.value.range) return
        _uiState.update { it.copy(range = range, curve = null, errorMessage = null) }
        load()
    }

    fun retry() = load()
}