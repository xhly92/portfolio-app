package com.pfapp.portfolio.feature.holdingdetail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.repository.OptimisticPatcher
import com.pfapp.portfolio.domain.model.AssetDetail
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.model.Insights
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
    val fxUsdCny: BigDecimal = BigDecimal.ONE,
    val errorMessage: String? = null,
    val busy: Boolean = false,
    // 资讯洞察（评级 / 分红 / 相关新闻 / 风险提示），独立加载，不阻塞主信息
    val insights: Insights? = null,
    val insightsLoading: Boolean = false,
    val insightsError: String? = null,
)

@HiltViewModel
class HoldingDetailViewModel @Inject constructor(
    private val portfolioRepository: PortfolioRepository,
    private val assetRepository: AssetRepository,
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
                        it.copy(
                            loading = false,
                            holding = h,
                            portfolioName = sum.portfolio.name,
                            fxUsdCny = sum.fx.usdCny,
                            errorMessage = null,
                        )
                    }
                    loadDetail(h.symbolKey)
                    loadInsights(h.symbolKey)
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
            _uiState.value.fxUsdCny,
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
        val h = sum.holdings.firstOrNull { it.id == holdingId } ?: return
        _uiState.update {
            it.copy(holding = h, portfolioName = sum.portfolio.name, fxUsdCny = sum.fx.usdCny)
        }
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