package com.pfapp.portfolio.feature.holdingdetail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.domain.model.AssetDetail
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.repository.AssetRepository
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
import java.math.BigDecimal
import javax.inject.Inject

data class HoldingDetailUiState(
    val loading: Boolean = true,
    val holding: HoldingBasic? = null,
    val portfolioName: String? = null,
    val detail: AssetDetail? = null,
    val detailError: String? = null,
    val displayCurrency: String = "USD",
    val errorMessage: String? = null,
    val busy: Boolean = false,
)

@HiltViewModel
class HoldingDetailViewModel @Inject constructor(
    private val portfolioRepository: PortfolioRepository,
    private val assetRepository: AssetRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val portfolioId: String = savedStateHandle.get<String>("portfolioId") ?: ""
    private val holdingId: String = savedStateHandle.get<String>("holdingId") ?: ""

    private val _uiState = MutableStateFlow(HoldingDetailUiState())
    val uiState: StateFlow<HoldingDetailUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, errorMessage = null) }
            val currency = settingsRepository.settings.value.currency
            _uiState.update { it.copy(displayCurrency = currency) }
            try {
                val sum = portfolioRepository.cachedSummary(portfolioId, currency)
                    ?: portfolioRepository.summary(portfolioId, currency).data
                val h = sum.holdings.firstOrNull { it.id == holdingId }
                if (h == null) {
                    _uiState.update { it.copy(loading = false, errorMessage = "持仓不存在或已删除") }
                } else {
                    _uiState.update {
                        it.copy(loading = false, holding = h, portfolioName = sum.portfolio.name, errorMessage = null)
                    }
                    loadDetail(h.symbolKey)
                }
            } catch (e: AppError) {
                _uiState.update { it.copy(loading = false, errorMessage = e.userMessage()) }
            }
        }
    }

    private fun loadDetail(symbolKey: String) {
        viewModelScope.launch {
            try {
                val d = assetRepository.detail(symbolKey)
                _uiState.update { it.copy(detail = d, detailError = null) }
            } catch (e: AppError) {
                _uiState.update { it.copy(detailError = e.userMessage()) }
            }
        }
    }

    /** quantity / avgCost 传 null 表示该字段不变 */
    fun updateHolding(quantity: BigDecimal?, avgCost: BigDecimal?, onDone: () -> Unit) {
        if (_uiState.value.busy || (quantity == null && avgCost == null)) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            try {
                portfolioRepository.updateHolding(portfolioId, holdingId, quantity, avgCost)
                refreshFromSummary()
                _messages.trySend("已保存修改")
                onDone()
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun refreshFromSummary() {
        val currency = settingsRepository.settings.value.currency
        val sum = runCatching { portfolioRepository.summary(portfolioId, currency).data }.getOrNull() ?: return
        val h = sum.holdings.firstOrNull { it.id == holdingId } ?: return
        _uiState.update { it.copy(holding = h, portfolioName = sum.portfolio.name) }
    }

    fun deleteHolding(onDeleted: () -> Unit) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            try {
                portfolioRepository.deleteHolding(portfolioId, holdingId)
                onDeleted()
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    fun updateSector(sector: String, onDone: () -> Unit) {
        val symbolKey = _uiState.value.holding?.symbolKey ?: return
        val trimmed = sector.trim()
        if (trimmed.isEmpty() || trimmed.length > 64) {
            _messages.trySend("行业名称需为 1–64 个字符")
            return
        }
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            try {
                val d = assetRepository.patchSector(symbolKey, trimmed)
                _uiState.update { it.copy(detail = d) }
                _messages.trySend("行业已更新")
                onDone()
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }
}