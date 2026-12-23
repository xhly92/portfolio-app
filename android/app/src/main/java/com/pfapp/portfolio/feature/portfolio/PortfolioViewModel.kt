package com.pfapp.portfolio.feature.portfolio

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PortfolioManageUiState(
    val loading: Boolean = false,
    val name: String = "",
    val baseCurrency: String = "CNY",
    val saving: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class PortfolioViewModel @Inject constructor(
    private val portfolioRepository: PortfolioRepository,
    private val settingsRepository: SettingsRepository,
    private val dataChangeBus: DataChangeBus,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val editingId: String? = savedStateHandle.get<String>("portfolioId")?.takeIf { it.isNotBlank() }
    val isEdit: Boolean get() = editingId != null

    private val _uiState = MutableStateFlow(PortfolioManageUiState())
    val uiState: StateFlow<PortfolioManageUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    init {
        if (editingId != null) loadExisting()
    }

    private fun loadExisting() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            val currency = settingsRepository.settings.value.currency
            val briefs = portfolioRepository.portfolios(currency)
                ?: runCatching { portfolioRepository.overview(currency).data.portfolios }.getOrNull()
                ?: emptyList()
            val hit = briefs.firstOrNull { it.id == editingId }
            _uiState.update {
                it.copy(
                    loading = false,
                    name = hit?.name ?: "",
                    baseCurrency = hit?.baseCurrency ?: "CNY",
                )
            }
        }
    }

    fun onNameChange(value: String) {
        if (value.length <= 64) _uiState.update { it.copy(name = value, error = null) }
    }

    fun onBaseCurrencyChange(value: String) {
        _uiState.update { it.copy(baseCurrency = value) }
    }

    fun save(onDone: (message: String) -> Unit) {
        val s = _uiState.value
        if (s.saving) return
        val name = s.name.trim()
        if (name.isEmpty()) {
            _uiState.update { it.copy(error = "请填写组合名称") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(saving = true, error = null) }
            try {
                if (editingId == null) {
                    portfolioRepository.createPortfolio(name, s.baseCurrency, null)
                    dataChangeBus.notifyChanged()
                    _uiState.update { it.copy(saving = false) }
                    onDone("已创建组合")
                } else {
                    portfolioRepository.updatePortfolio(editingId, name, s.baseCurrency, null)
                    dataChangeBus.notifyChanged()
                    _uiState.update { it.copy(saving = false) }
                    onDone("已保存修改")
                }
            } catch (e: AppError) {
                _uiState.update { it.copy(saving = false, error = e.userMessage()) }
            }
        }
    }

    fun delete(onDone: (message: String) -> Unit) {
        val id = editingId ?: return
        if (_uiState.value.saving) return
        viewModelScope.launch {
            _uiState.update { it.copy(saving = true, error = null) }
            try {
                portfolioRepository.deletePortfolio(id)
                if (settingsRepository.settings.value.selectedPortfolioId == id) {
                    settingsRepository.setSelectedPortfolioId(null)
                }
                dataChangeBus.notifyChanged()
                _uiState.update { it.copy(saving = false) }
                onDone("已删除组合")
            } catch (e: AppError) {
                _uiState.update { it.copy(saving = false, error = e.userMessage()) }
            }
        }
    }
}