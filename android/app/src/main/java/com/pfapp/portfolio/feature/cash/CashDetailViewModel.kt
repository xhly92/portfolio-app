package com.pfapp.portfolio.feature.cash

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.data.local.portfolio.LocalStore
import com.pfapp.portfolio.domain.repository.LedgerRepository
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

data class CashDetailUiState(
    val loading: Boolean = true,
    val busy: Boolean = false,
    val page: LocalStore.PortfolioCashPage? = null,
    val errorMessage: String? = null,
)

@HiltViewModel
class CashDetailViewModel @Inject constructor(
    private val ledgerRepository: LedgerRepository,
    private val dataChangeBus: DataChangeBus,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val portfolioId: String = savedStateHandle.get<String>("portfolioId").orEmpty()

    private val _uiState = MutableStateFlow(CashDetailUiState())
    val uiState: StateFlow<CashDetailUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    init {
        load()
        viewModelScope.launch {
            dataChangeBus.events.collect { load(silent = true) }
        }
    }

    fun load(silent: Boolean = false) {
        if (portfolioId.isBlank()) {
            _uiState.update { it.copy(loading = false, errorMessage = "没有选中组合") }
            return
        }
        viewModelScope.launch {
            if (!silent) _uiState.update { it.copy(loading = true, errorMessage = null) }
            runCatching { ledgerRepository.cashPage(portfolioId) }
                .onSuccess { page ->
                    _uiState.update { it.copy(loading = false, page = page, errorMessage = null) }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(loading = false, errorMessage = if (e is AppError) e.userMessage() else (e.message ?: "加载失败"))
                    }
                }
        }
    }

    fun hint(text: String) {
        _messages.trySend(text)
    }

    fun addEntry(kind: String, amount: BigDecimal, tradeDate: String, note: String?) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            try {
                ledgerRepository.addCashEntry(portfolioId, kind, amount, tradeDate, note)
                _messages.trySend(if (kind == com.pfapp.portfolio.data.local.portfolio.PortfolioCashCalc.KIND_DEPOSIT) "已存入" else "已取出")
                load(silent = true)
            } catch (e: Exception) {
                _messages.trySend(e.message ?: "保存失败")
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    fun updateEntry(id: String, kind: String, amount: BigDecimal, tradeDate: String, note: String?) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            try {
                val ok = ledgerRepository.updateCashEntry(id, kind, amount, tradeDate, note)
                _messages.trySend(if (ok) "已保存" else "这笔流水已不存在，或不能修改")
                load(silent = true)
            } catch (e: Exception) {
                _messages.trySend(e.message ?: "保存失败")
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    fun deleteEntry(id: String) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            try {
                val ok = ledgerRepository.deleteCashEntry(id)
                _messages.trySend(if (ok) "已删除" else "这笔流水不能单独删除")
                load(silent = true)
            } catch (e: Exception) {
                _messages.trySend(e.message ?: "删除失败")
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }
}