package com.pfapp.portfolio.feature.transactions

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.TransactionDraft
import com.pfapp.portfolio.domain.model.TransactionsPage
import com.pfapp.portfolio.domain.repository.AssetRepository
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

data class TransactionsUiState(
    val loading: Boolean = true,
    val busy: Boolean = false,
    val page: TransactionsPage? = null,
    /** 空串 = 全部；否则是 BUY / SELL / DIVIDEND / FEE */
    val filter: String = "",
    /** 从持仓详情进来时只看这个标的；空 = 整个组合 */
    val symbolFilter: String = "",
    val errorMessage: String? = null,
)

@HiltViewModel
class TransactionsViewModel @Inject constructor(
    private val ledgerRepository: LedgerRepository,
    private val assetRepository: AssetRepository,
    private val dataChangeBus: DataChangeBus,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val portfolioId: String = savedStateHandle.get<String>("portfolioId") ?: ""
    private val symbolFilter: String = savedStateHandle.get<String>("symbolKey") ?: ""

    /** 从持仓详情「买入 / 卖出 / 分红」直接进来时预选的 side（BUY / SELL / DIVIDEND / FEE） */
    val presetSide: String = savedStateHandle.get<String>("side") ?: ""

    private val _uiState = MutableStateFlow(TransactionsUiState(symbolFilter = symbolFilter))
    val uiState: StateFlow<TransactionsUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    init {
        reload()
        viewModelScope.launch {
            dataChangeBus.events.collect { reload(silent = true) }
        }
    }

    fun reload(silent: Boolean = false) {
        if (portfolioId.isBlank()) {
            _uiState.update { it.copy(loading = false, errorMessage = "没有选中组合") }
            return
        }
        viewModelScope.launch {
            if (!silent) _uiState.update { it.copy(loading = true, errorMessage = null) }
            try {
                val page = ledgerRepository.transactionsPage(portfolioId)
                _uiState.update { it.copy(loading = false, page = page, errorMessage = null) }
            } catch (e: AppError) {
                _uiState.update { it.copy(loading = false, errorMessage = e.userMessage()) }
            } catch (e: Exception) {
                _uiState.update { it.copy(loading = false, errorMessage = e.message ?: "加载失败") }
            }
        }
    }

    /** 面板里搜索新标的（本机目录 + 联想 + 手填兜底） */
    suspend fun searchSymbols(q: String): List<AssetOption> =
        runCatching { assetRepository.search(q, limit = 8) }.getOrDefault(emptyList())

    fun setFilter(side: String) {
        _uiState.update { it.copy(filter = side) }
    }

    /** 记一笔 / 改一笔；成功后回调关闭面板，失败只提示不关闭（避免用户白填） */
    fun save(symbolKey: String, draft: TransactionDraft, editingId: String?, onDone: () -> Unit) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            try {
                if (editingId == null) ledgerRepository.recordTransaction(portfolioId, symbolKey, draft)
                else ledgerRepository.updateTransaction(editingId, draft)
                _messages.trySend(if (editingId == null) "已记录这笔${draft.sideLabel()}" else "已更新这笔流水")
                onDone()
                reload(silent = true)
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } catch (e: Exception) {
                _messages.trySend(e.message ?: "保存失败")
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            try {
                ledgerRepository.deleteTransaction(id)
                _messages.trySend("已删除，数字已按剩余流水重算")
                reload(silent = true)
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } catch (e: Exception) {
                _messages.trySend(e.message ?: "删除失败")
            }
        }
    }

    fun setOpening(value: BigDecimal) {
        viewModelScope.launch {
            try {
                ledgerRepository.setLedgerOpening(portfolioId, value)
                _messages.trySend("期初已实现盈亏已更新")
                reload(silent = true)
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } catch (e: Exception) {
                _messages.trySend(e.message ?: "保存失败")
            }
        }
    }

    private fun TransactionDraft.sideLabel(): String = when (side) {
        "BUY" -> "买入"
        "SELL" -> "卖出"
        "DIVIDEND" -> "分红"
        "FEE" -> "费用"
        "SPLIT" -> "拆股"
        else -> "流水"
    }
}