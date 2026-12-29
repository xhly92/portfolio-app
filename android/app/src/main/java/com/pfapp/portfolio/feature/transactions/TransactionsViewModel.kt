package com.pfapp.portfolio.feature.transactions

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.data.local.portfolio.StatementCsv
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
    /** 上次分红选的去向（面板默认记住）：CASH / REINVEST */
    val dividendMode: String = com.pfapp.portfolio.data.local.portfolio.PortfolioCashCalc.MODE_CASH,
)

/** Snackbar 消息：可带一个动作按钮（目前只有「删除 → 撤销」用）。 */
data class UiMessage(
    val text: String,
    val actionLabel: String? = null,
    val onAction: (suspend () -> Unit)? = null,
)

@HiltViewModel
class TransactionsViewModel @Inject constructor(
    private val ledgerRepository: LedgerRepository,
    private val assetRepository: AssetRepository,
    private val dataChangeBus: DataChangeBus,
    private val settingsStore: com.pfapp.portfolio.core.settings.SettingsStore,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val portfolioId: String = savedStateHandle.get<String>("portfolioId") ?: ""
    private val symbolFilter: String = savedStateHandle.get<String>("symbolKey") ?: ""

    /** 从持仓详情「买入 / 卖出 / 分红」直接进来时预选的 side（BUY / SELL / DIVIDEND / FEE） */
    val presetSide: String = savedStateHandle.get<String>("side") ?: ""

    private val _uiState = MutableStateFlow(TransactionsUiState(symbolFilter = symbolFilter))
    val uiState: StateFlow<TransactionsUiState> = _uiState.asStateFlow()

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    init {
        reload()
        viewModelScope.launch {
            val mode = runCatching { settingsStore.lastDividendMode() }
                .getOrDefault(com.pfapp.portfolio.data.local.portfolio.PortfolioCashCalc.MODE_CASH)
            _uiState.update { it.copy(dividendMode = mode) }
        }
        viewModelScope.launch {
            dataChangeBus.events.collect { reload(silent = true) }
        }
    }

    /** 只提示不写数据（例如点了分红再投资自动生成的买入行） */
    fun hint(text: String) {
        _messages.trySend(UiMessage(text))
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

    /** 记一笔 / 改一笔；成功后回调关闭面板，失败只提示不关闭（避免用户白填）。
     * [meta] 是搜索到的新标的（名称 / 类型 / 参考价），只有新建且库里没有该标的时才会用到。 */
    fun save(
        symbolKey: String,
        draft: TransactionDraft,
        editingId: String?,
        meta: AssetOption? = null,
        onDone: () -> Unit,
    ) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            try {
                if (editingId == null) {
                    ledgerRepository.recordTransaction(
                        portfolioId = portfolioId,
                        symbolKey = symbolKey,
                        draft = draft,
                        assetName = meta?.name,
                        assetType = meta?.assetType,
                        assetPrice = meta?.lastPrice,
                    )
                } else {
                    ledgerRepository.updateTransaction(editingId, draft)
                }
                if (draft.side == "DIVIDEND" && !draft.dividendMode.isNullOrBlank()) {
                    runCatching { settingsStore.setDividendMode(draft.dividendMode) }
                    _uiState.update { it.copy(dividendMode = draft.dividendMode ?: it.dividendMode) }
                }
                _messages.trySend(UiMessage(if (editingId == null) "已记录这笔${draft.sideLabel()}" else "已更新这笔流水"))
                onDone()
                reload(silent = true)
            } catch (e: AppError) {
                _messages.trySend(UiMessage(e.userMessage()))
            } catch (e: Exception) {
                _messages.trySend(UiMessage(e.message ?: "保存失败"))
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            try {
                ledgerRepository.deleteTransaction(id)
                _messages.trySend(
                    UiMessage("已删除，数字已按剩余流水重算", actionLabel = "撤销") { undoDelete(id) },
                )
                reload(silent = true)
            } catch (e: AppError) {
                _messages.trySend(UiMessage(e.userMessage()))
            } catch (e: Exception) {
                _messages.trySend(UiMessage(e.message ?: "删除失败"))
            }
        }
    }

    /** Snackbar「撤销」：把刚删的那一笔原样插回（id / 排序不变）再重算；期间数据变过就提示手动补记。 */
    suspend fun undoDelete(id: String) {
        try {
            val ok = ledgerRepository.undoDeleteTransaction(id)
            _messages.trySend(
                UiMessage(if (ok) "已撤销删除，数字已恢复" else "撤销不了：数据已变动，请手动补记这一笔"),
            )
            if (ok) reload(silent = true)
        } catch (e: AppError) {
            _messages.trySend(UiMessage(e.userMessage()))
        } catch (e: Exception) {
            _messages.trySend(UiMessage(e.message ?: "撤销失败"))
        }
    }

    fun setOpening(value: BigDecimal) {
        viewModelScope.launch {
            try {
                ledgerRepository.setLedgerOpening(portfolioId, value)
                _messages.trySend(UiMessage("期初已实现盈亏已更新"))
                reload(silent = true)
            } catch (e: AppError) {
                _messages.trySend(UiMessage(e.userMessage()))
            } catch (e: Exception) {
                _messages.trySend(UiMessage(e.message ?: "保存失败"))
            }
        }
    }

    /** 导出 CSV 对账单用的内容（文件名 + 全文），由界面拿去走系统「另存为」。 */
    data class Statement(val fileName: String, val content: String)

    /** 当前组合的对账单：持仓段 + 未归档流水段，Excel 直接可开（明细见 [StatementCsv]）。 */
    fun buildStatement(): Statement? {
        val page = _uiState.value.page ?: return null
        return Statement(
            fileName = StatementCsv.fileName(page),
            content = StatementCsv.build(page),
        )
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