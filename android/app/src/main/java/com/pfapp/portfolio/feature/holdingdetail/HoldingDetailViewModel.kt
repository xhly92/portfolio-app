package com.pfapp.portfolio.feature.holdingdetail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.repository.OptimisticPatcher
import com.pfapp.portfolio.domain.model.AssetDetail
import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.model.Insights
import com.pfapp.portfolio.domain.model.TransactionDraft
import com.pfapp.portfolio.domain.model.TransactionsPage
import com.pfapp.portfolio.domain.repository.AssetRepository
import com.pfapp.portfolio.domain.repository.LedgerRepository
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
    val portfolioId: String = "",
    val holding: HoldingBasic? = null,
    val portfolioName: String? = null,
    val detail: AssetDetail? = null,
    val detailError: String? = null,
    val displayCurrency: String = "USD",
    /** 本机汇率组：USD/CNY + HKD/CNY，乐观重算展示金额时用 */
    val fx: FxRates = FxRates(usdCny = BigDecimal.ONE),
    val errorMessage: String? = null,
    val busy: Boolean = false,
    // 资讯洞察（评级 / 分红 / 相关新闻 / 风险提示），独立加载，不阻塞主信息
    val insights: Insights? = null,
    val insightsLoading: Boolean = false,
    val insightsError: String? = null,
    // 快捷记一笔：本页直接开面板，记完立刻结算，不用跳流水页
    val ledgerPage: TransactionsPage? = null,
    /** 面板打开时预选的 side（BUY / SELL / DIVIDEND / FEE）；null 表示面板关着 */
    val ledgerSide: String? = null,
    val ledgerBusy: Boolean = false,
    /** 卖出全部后持仓行已被结算删掉：给一个「已清仓」的空态，而不是「持仓不存在」 */
    val soldOut: Boolean = false,
    /** 极简记账模式：不展示资讯洞察（也不发那次请求） */
    val minimalMode: Boolean = false,
)

@HiltViewModel
class HoldingDetailViewModel @Inject constructor(
    private val portfolioRepository: PortfolioRepository,
    private val assetRepository: AssetRepository,
    private val ledgerRepository: LedgerRepository,
    private val settingsRepository: SettingsRepository,
    private val dataChangeBus: DataChangeBus,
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
        viewModelScope.launch {
            // 后台同步失败提示
            dataChangeBus.messages.collect { _messages.trySend(it) }
        }
        viewModelScope.launch {
            // 持仓后台同步完成/回滚后，静默用最新数据校正页面（失败则回到服务端真实状态）
            dataChangeBus.events.collect { refreshFromSummary() }
        }
        viewModelScope.launch {
            // 极简记账模式：关掉资讯区，也不再打那一次洞察请求
            settingsRepository.settings.collect { s ->
                val wasMinimal = _uiState.value.minimalMode
                _uiState.update { it.copy(minimalMode = s.minimalMode) }
                if (!s.minimalMode && wasMinimal) loadInsights()
            }
        }
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, errorMessage = null, portfolioId = portfolioId) }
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
                        it.copy(
                            loading = false,
                            holding = h,
                            portfolioName = sum.portfolio.name,
                            fx = FxRates(sum.fx.usdCny, sum.fx.hkdCny),
                            errorMessage = null,
                        )
                    }
                    loadDetail(h.symbolKey)
                    if (!_uiState.value.minimalMode) loadInsights(h.symbolKey)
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

    /** 拉取该标的的评级 / 分红 / 新闻 / 风险提示；失败只在洞察区显示重试，不影响上方行情与持仓信息 */
    fun loadInsights(symbolKeyArg: String? = null) {
        val symbolKey = symbolKeyArg ?: _uiState.value.holding?.symbolKey ?: return
        if (symbolKey.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(insightsLoading = true, insightsError = null) }
            try {
                val ins = assetRepository.insights(symbolKey)
                _uiState.update { it.copy(insights = ins, insightsLoading = false, insightsError = null) }
            } catch (e: AppError) {
                _uiState.update { it.copy(insightsLoading = false, insightsError = e.userMessage()) }
            }
        }
    }

    /** quantity / avgCost 传 null 表示该字段不变。乐观更新：本地立即重算刷新，后端请求在后台线程同步 */
    fun updateHolding(quantity: BigDecimal?, avgCost: BigDecimal?, onDone: () -> Unit) {
        val h = _uiState.value.holding ?: return
        if (_uiState.value.busy || (quantity == null && avgCost == null)) return
        val newQty = quantity ?: h.quantity
        val newAvg = avgCost ?: h.avgCost
        // 1) 立即本地重算并刷新 UI，不等网络
        val patched = OptimisticPatcher.patchHolding(
            h,
            newQty,
            newAvg,
            _uiState.value.displayCurrency,
            _uiState.value.fx,
        )
        _uiState.update { it.copy(holding = patched) }
        _messages.trySend("已保存修改")
        onDone()
        // 2) 注册 overlay 并后台异步 PUT（不阻塞 UI；完成后由 DataChangeBus 触发静默校正）
        portfolioRepository.updateHolding(
            portfolioId = portfolioId,
            holdingId = holdingId,
            symbolKey = h.symbolKey,
            oldQuantity = h.quantity,
            oldAvgCost = h.avgCost,
            newQuantity = newQty,
            newAvgCost = newAvg,
        )
    }

    private suspend fun refreshFromSummary() {
        val currency = settingsRepository.settings.value.currency
        val sum = runCatching { portfolioRepository.summary(portfolioId, currency).data }.getOrNull() ?: return
        val h = sum.holdings.firstOrNull { it.id == holdingId }
        if (h == null) {
            // 卖出全部 / 删除后：持仓行已经不存在了，给「已清仓」而不是含糊的消失
            _uiState.update { it.copy(holding = null, soldOut = true, loading = false, errorMessage = null) }
            return
        }
        _uiState.update {
            it.copy(holding = h, soldOut = false, portfolioName = sum.portfolio.name, fx = FxRates(sum.fx.usdCny, sum.fx.hkdCny))
        }
        if (_uiState.value.ledgerSide != null) reloadLedgerPage()
    }

    /** 快捷记一笔：打开面板（顺带把该组合的台账上下文拉好，面板才能做超仓校验和精确预览） */
    fun openLedger(side: String) {
        _uiState.update { it.copy(ledgerSide = side) }
        if (_uiState.value.ledgerPage == null) reloadLedgerPage()
    }

    fun closeLedger() {
        _uiState.update { it.copy(ledgerSide = null) }
    }

    private fun reloadLedgerPage() {
        viewModelScope.launch {
            val page = runCatching { ledgerRepository.transactionsPage(portfolioId) }.getOrNull() ?: return@launch
            _uiState.update { it.copy(ledgerPage = page) }
        }
    }

    /** 记一笔（本页面板提交）：成功后页面由 DataChangeBus 静默校正，卖出全部会自动变「已清仓」 */
    fun saveTransaction(
        symbolKey: String,
        draft: TransactionDraft,
        editingId: String?,
        meta: AssetOption? = null,
        onDone: () -> Unit,
    ) {
        if (_uiState.value.ledgerBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(ledgerBusy = true) }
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
                _messages.trySend(if (editingId == null) "已记一笔" else "已更新这笔流水")
                _uiState.update { it.copy(ledgerSide = null) }
                onDone()
                reloadLedgerPage()
                refreshFromSummary()
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } catch (e: Exception) {
                _messages.trySend(e.message ?: "保存失败")
            } finally {
                _uiState.update { it.copy(ledgerBusy = false) }
            }
        }
    }

    /** 面板里搜索新标的（本机目录 + 联想 + 手填兜底） */
    suspend fun searchSymbols(q: String): List<AssetOption> =
        runCatching { assetRepository.search(q, limit = 8) }.getOrDefault(emptyList())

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