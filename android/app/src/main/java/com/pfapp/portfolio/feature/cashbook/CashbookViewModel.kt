package com.pfapp.portfolio.feature.cashbook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.perf.PerfLogger
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.local.portfolio.CashbookCalc
import com.pfapp.portfolio.domain.repository.CashAccount
import com.pfapp.portfolio.domain.repository.CashbookRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject

/** 一条带动作的提示（删除后可撤销），与流水页的 UiMessage 同构，但独立定义避免跨页面互相引用。 */
data class CashbookMessage(
    val text: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
)

data class CashbookUiState(
    val year: Int = LocalDate.now().year,
    val month: Int = LocalDate.now().monthValue,
    val loading: Boolean = true,
    val saving: Boolean = false,
    val report: CashbookCalc.MonthReport? = null,
    val rows: List<CashbookCalc.Tx> = emptyList(),
    val groups: List<CashbookCalc.DateGroup> = emptyList(),
    val cashItems: List<CashAccount> = emptyList(),
    /** 当前「亲情卡」现金条目的 id 集合：明细行副标题带「亲情卡」、月报小计都靠它判断 */
    val kinshipCashIds: Set<String> = emptySet(),
    /** 当月支出归属汇总（自己 / 家庭 / 其中亲情卡） */
    val ownership: CashbookCalc.OwnershipSummary = CashbookCalc.OwnershipSummary(),
    /** 设置里的默认值：记一笔面板打开时用它初始化开关 */
    val linkCashDefault: Boolean = true,
    /** 上次记账用过的现金条目：面板打开时优先选中它 */
    val lastCashItemId: String? = null,
) {
    val summary: CashbookCalc.MonthSummary get() = report?.summary ?: CashbookCalc.MonthSummary(year, month)

    val hasRows: Boolean get() = rows.isNotEmpty()

    /** 不允许翻到未来的月份（未来的收支没有意义，也容易把「本月」看错）。 */
    val canGoNext: Boolean
        get() {
            val now = LocalDate.now()
            return year < now.year || (year == now.year && month < now.monthValue)
        }

    /** 是否正在看本月（用于「本月」标签与「较上月」对比的展示） */
    val isCurrentMonth: Boolean
        get() {
            val now = LocalDate.now()
            return year == now.year && month == now.monthValue
        }
}

/**
 * 收支页 ViewModel：全部数据来自本机 Room（`local_cash_tx` + 家庭现金条目），零网络请求。
 *
 * 写操作后自己重读一遍；同时订阅 DataChangeBus，感知其它页面的改动（比如在资产页把某张现金卡
 * 设为亲情卡 / 新增现金条目后切回收支页，现金 chips 与「亲情卡」小计要立刻更新）。
 * 自己提交时 saving=true 会跳过事件触发的重复读取。
 */
@HiltViewModel
class CashbookViewModel @Inject constructor(
    private val repository: CashbookRepository,
    private val settingsRepository: SettingsRepository,
    private val dataChangeBus: DataChangeBus,
    private val perfLogger: PerfLogger,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CashbookUiState())
    val uiState: StateFlow<CashbookUiState> = _uiState.asStateFlow()

    private val _messages = Channel<CashbookMessage>(Channel.BUFFERED)
    val messages: Flow<CashbookMessage> = _messages.receiveAsFlow()

    private var allTxs: List<CashbookCalc.Tx> = emptyList()

    init {
        perfLogger.log("CashbookVM init")
        viewModelScope.launch {
            settingsRepository.settings.collect { s ->
                if (!s.loaded) return@collect
                if (_uiState.value.linkCashDefault != s.cashbookLinkCash ||
                    _uiState.value.lastCashItemId != s.cashbookLastCashId
                ) {
                    _uiState.update {
                        it.copy(
                            linkCashDefault = s.cashbookLinkCash,
                            lastCashItemId = s.cashbookLastCashId,
                        )
                    }
                }
            }
        }
        load(silent = false)
        viewModelScope.launch {
            dataChangeBus.events.collect {
                if (!_uiState.value.saving) load(silent = true)
            }
        }
    }

    /** 某个月的展示切片：月报 / 当月流水 / 按日分组 / 归属汇总（纯计算，放后台线程算） */
    private data class MonthSlice(
        val report: CashbookCalc.MonthReport,
        val rows: List<CashbookCalc.Tx>,
        val groups: List<CashbookCalc.DateGroup>,
        val ownership: CashbookCalc.OwnershipSummary,
    )

    private fun computeMonth(
        txs: List<CashbookCalc.Tx>,
        year: Int,
        month: Int,
        kinshipIds: Set<String>,
    ): MonthSlice {
        val rows = CashbookCalc.monthRows(txs, year, month)
        return MonthSlice(
            report = CashbookCalc.report(txs, year, month),
            rows = rows,
            groups = CashbookCalc.groupByDate(rows),
            ownership = CashbookCalc.ownership(txs, year, month, kinshipIds),
        )
    }

    fun load(silent: Boolean = true) {
        viewModelScope.launch {
            perfLogger.traceSuspend("Cashbook.load") { loadInternal(silent) }
        }
    }

    private suspend fun loadInternal(silent: Boolean) {
            if (!silent) _uiState.update { it.copy(loading = true) }
            val txs = runCatching { repository.transactions() }.getOrDefault(emptyList())
            val cash = runCatching { repository.cashItems() }.getOrDefault(emptyList())
            val kinshipIds = cash.filter { it.isKinship }.map { it.id }.toSet()
            allTxs = txs
            val cur = _uiState.value
            // 业务汇总计算放后台线程，主线程只负责把结果写回界面状态
            val slice = withContext(Dispatchers.Default) {
                perfLogger.trace("Cashbook.computeMonth") {
                    computeMonth(txs, cur.year, cur.month, kinshipIds)
                }
            }
            _uiState.update { state ->
                state.copy(
                    loading = false,
                    report = slice.report,
                    rows = slice.rows,
                    groups = slice.groups,
                    cashItems = cash,
                    kinshipCashIds = kinshipIds,
                    ownership = slice.ownership,
                )
            }
    }

    fun prevMonth() = shiftMonth(-1)

    fun nextMonth() {
        if (!_uiState.value.canGoNext) return
        shiftMonth(1)
    }

    /** 月份下拉里的「回到本月」：直接跳回当前自然月并重算切片 */
    fun backToCurrentMonth() {
        val now = LocalDate.now()
        val s = _uiState.value
        if (s.year == now.year && s.month == now.monthValue) return
        _uiState.update { it.copy(year = now.year, month = now.monthValue) }
        reloadMonth()
    }

    private fun shiftMonth(delta: Int) {
        val s = _uiState.value
        var y = s.year
        var m = s.month
        if (delta > 0) {
            if (!s.canGoNext) return
            if (m == 12) { y += 1; m = 1 } else m += 1
        } else {
            if (m == 1) { y -= 1; m = 12 } else m -= 1
        }
        _uiState.update { it.copy(year = y, month = m) }
        reloadMonth()
    }

    private fun reloadMonth() {
        val s = _uiState.value
        viewModelScope.launch {
            val slice = withContext(Dispatchers.Default) {
                computeMonth(allTxs, s.year, s.month, s.kinshipCashIds)
            }
            _uiState.update {
                it.copy(
                    report = slice.report,
                    rows = slice.rows,
                    groups = slice.groups,
                    ownership = slice.ownership,
                )
            }
        }
    }

    /** 全部流水（面板里做「疑似重复」判断用） */
    fun allRows(): List<CashbookCalc.Tx> = allTxs

    fun submit(
        editingId: String?,
        direction: String,
        amount: BigDecimal,
        category: String,
        date: LocalDate,
        note: String?,
        cashItemId: String?,
        tag: String = CashbookCalc.TAG_SELF,
    ) {
        if (_uiState.value.saving) return
        // 收入不参与归属，一律按「自己」落库
        val normalizedTag = if (direction == CashbookCalc.DIRECTION_INCOME) {
            CashbookCalc.TAG_SELF
        } else {
            CashbookCalc.canonicalTag(tag)
        }
        viewModelScope.launch {
            _uiState.update { it.copy(saving = true) }
            val ok = runCatching {
                if (editingId == null) {
                    repository.add(direction, amount, category, date, note, cashItemId, normalizedTag)
                    true
                } else {
                    repository.update(editingId, direction, amount, category, date, note, cashItemId, normalizedTag)
                }
            }.getOrDefault(false)
            _uiState.update { it.copy(saving = false) }
            // 保存成功不再弹提示（列表与月报即时刷新就是反馈），只在失败时提示
            if (!ok) {
                _messages.trySend(CashbookMessage("没记上，稍后再试"))
                return@launch
            }
            // 记住这笔用的现金条目：下次打开面板默认就选中它（关掉联动的笔不动记忆）
            if (!cashItemId.isNullOrBlank()) {
                _uiState.update { it.copy(lastCashItemId = cashItemId) }
                runCatching { settingsRepository.setCashbookLastCashId(cashItemId) }
            }
            // 记账日期可能不在当前查看的月份：跟着跳到那一月，免得「记完看不见」
            if (date.year != _uiState.value.year || date.monthValue != _uiState.value.month) {
                _uiState.update { it.copy(year = date.year, month = date.monthValue) }
            }
            load(silent = true)
        }
    }

    fun delete(tx: CashbookCalc.Tx) {
        viewModelScope.launch {
            val ok = runCatching { repository.delete(tx.id) }.getOrDefault(false)
            if (!ok) {
                _messages.trySend(CashbookMessage("删除失败，稍后再试"))
                return@launch
            }
            _messages.trySend(
                CashbookMessage(
                    text = "已删除这一笔",
                    actionLabel = "撤销",
                    onAction = {
                        viewModelScope.launch {
                            val restored = runCatching { repository.undoDelete(tx.id) }.getOrDefault(false)
                            _messages.trySend(
                                CashbookMessage(if (restored) "已撤销删除" else "撤销不了，请手动再记一笔"),
                            )
                            if (restored) load(silent = true)
                        }
                    },
                ),
            )
            load(silent = true)
        }
    }
}