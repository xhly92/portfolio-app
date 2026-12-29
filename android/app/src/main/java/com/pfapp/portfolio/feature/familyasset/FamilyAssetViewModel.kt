package com.pfapp.portfolio.feature.familyasset

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.perf.PerfLogger
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.local.portfolio.CashbookCalc
import com.pfapp.portfolio.domain.model.AppSettings
import com.pfapp.portfolio.domain.model.FamilyAssetCategory
import com.pfapp.portfolio.domain.model.FamilyAssetDraft
import com.pfapp.portfolio.domain.model.FamilyAssetItem
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import com.pfapp.portfolio.domain.model.FamilyAssetSnapshot
import com.pfapp.portfolio.domain.model.Fx
import com.pfapp.portfolio.domain.repository.CashbookRepository
import com.pfapp.portfolio.domain.repository.FamilyAssetRepository
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

data class FamilyAssetUiState(
    val initialized: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val saving: Boolean = false,
    val unconfigured: Boolean = false,
    val summary: FamilyAssetSummary? = null,
    val fromCache: Boolean = false,
    val cacheSavedAt: Long = 0L,
    val errorMessage: String? = null,
    val snapshots: List<FamilyAssetSnapshot> = emptyList(),
    /** 汇率（读本地缓存，不额外打接口）：展示在净资产卡里的一行说明文字 */
    val fx: Fx? = null,
    /** 本月日常收支汇总（资产页「本月收支」入口卡） */
    val cashbook: CashbookCalc.MonthSummary? = null,
    /** 本月支出最多的分类 */
    val cashbookTop: CashbookCalc.CategoryStat? = null,
) {
    val hasContent: Boolean get() = summary != null
}

@HiltViewModel
class FamilyAssetViewModel @Inject constructor(
    private val repository: FamilyAssetRepository,
    private val settingsRepository: SettingsRepository,
    private val dataChangeBus: DataChangeBus,
    private val portfolioRepository: PortfolioRepository,
    private val cashbookRepository: CashbookRepository,
    private val perfLogger: PerfLogger,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FamilyAssetUiState())
    val uiState: StateFlow<FamilyAssetUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private var loadJob: Job? = null
    private var lastSettings = AppSettings()

    init {
        perfLogger.log("FamilyAssetVM init")
        viewModelScope.launch {
            settingsRepository.settings.collect { onSettings(it) }
        }
        viewModelScope.launch {
            // 条目增删改（含其它页面触发的变更）后静默重拉
            dataChangeBus.events.collect {
                val s = _uiState.value
                if (s.initialized && !s.loading) load(showLoading = false, silent = true)
            }
        }
        viewModelScope.launch {
            // 行情刷新（首页下拉 / 盘中轮询 / 其它页强刷）：投资按实时市值计，总资产跟着同一份新行情一起重算
            dataChangeBus.quoteUpdates.collect {
                val s = _uiState.value
                // 自己发起的加载 / 刷新还在跑时由那条链路收尾，避免取消重来（summary 内部刷价也会广播）
                if (s.initialized && !s.loading && !s.refreshing && loadJob?.isActive != true) {
                    load(showLoading = false, silent = true)
                }
            }
        }
    }

    private fun onSettings(s: AppSettings) {
        val prev = lastSettings
        lastSettings = s
        if (!s.loaded) return
        val relevantChanged = !prev.loaded || prev.baseUrl != s.baseUrl || prev.hasToken != s.hasToken
        // 资产数据全部来自本机 Room，没配服务器也照样展示；服务端只在汇率/行情直连失败时才体现为「上次同步时间」
        _uiState.update { it.copy(unconfigured = false) }
        if (relevantChanged) load(showLoading = true, silent = false)
    }

    private fun load(showLoading: Boolean, silent: Boolean) {
        val s = _uiState.value
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            perfLogger.traceSuspend("FamilyAsset.load") { loadInternal(showLoading, silent) }
        }
    }

    private suspend fun loadInternal(showLoading: Boolean, silent: Boolean) {
            if (showLoading) _uiState.update { it.copy(loading = true, errorMessage = null) }
            val fx = perfLogger.traceSuspend("FamilyAsset.cachedFx") {
                runCatching { portfolioRepository.cachedFx(lastSettings.currency) }.getOrNull()
            }
            // 本月日常收支（入口卡）：直读本机 Room，纯本地计算
            val cashRows = runCatching { cashbookRepository.transactions() }.getOrDefault(emptyList())
            val now = LocalDate.now()
            // 本月汇总/分类排行属于业务计算，放后台线程算完再回主线程写状态
            val cashPair = withContext(Dispatchers.Default) {
                perfLogger.trace("FamilyAsset.cashCalc") {
                    CashbookCalc.summary(cashRows, now.year, now.monthValue) to
                        CashbookCalc.rank(cashRows, CashbookCalc.DIRECTION_EXPENSE, now.year, now.monthValue)
                            .firstOrNull()
                }
            }
            _uiState.update { it.copy(cashbook = cashPair.first, cashbookTop = cashPair.second) }
            // 先读本地缓存秒显（只在还没有内容时）
            if (_uiState.value.summary == null) {
                repoCache()?.let { cached ->
                    _uiState.update { it.copy(summary = cached, initialized = true, fx = fx ?: it.fx) }
                }
            }
            try {
                val res = perfLogger.traceSuspend("FamilyAsset.summary") { repository.summary() }
                val snaps = perfLogger.traceSuspend("FamilyAsset.snapshots") {
                    runCatching { repository.snapshots(6) }.getOrDefault(_uiState.value.snapshots)
                }
                _uiState.update {
                    it.copy(
                        initialized = true,
                        loading = false,
                        unconfigured = false,
                        errorMessage = null,
                        summary = res.data,
                        snapshots = snaps,
                        fromCache = res.fromCache,
                        cacheSavedAt = res.savedAt,
                        fx = fx ?: it.fx,
                    )
                }
            } catch (e: AppError) {
                if (silent && _uiState.value.summary != null) {
                    _uiState.update { it.copy(loading = false) }
                } else {
                    _uiState.update {
                        it.copy(loading = false, initialized = true, errorMessage = e.userMessage())
                    }
                }
            }
    }

    private suspend fun repoCache(): FamilyAssetSummary? = runCatching { repository.cachedSummary() }.getOrNull()

    fun reload() = load(showLoading = _uiState.value.summary == null, silent = false)

    /** 页面重新可见（从明细/趋势页返回、切回 Tab）时静默拉一次 */
    fun onScreenShown() {
        val s = _uiState.value
        if (s.initialized && !s.loading && !s.refreshing) {
            load(showLoading = false, silent = true)
        }
    }

    fun refresh() {
        val s = _uiState.value
        if (s.refreshing || s.loading) return
        viewModelScope.launch {
            _uiState.update { it.copy(refreshing = true) }
            try {
                // 下拉刷新：跳过行情 1 分钟节流强刷一次（刷新成功会广播行情更新，首页组合市值同步重算）
                val res = repository.summary(force = true)
                val fx = runCatching { portfolioRepository.cachedFx(lastSettings.currency) }.getOrNull()
                _uiState.update {
                    it.copy(
                        summary = res.data,
                        fromCache = res.fromCache,
                        cacheSavedAt = res.savedAt,
                        errorMessage = null,
                        initialized = true,
                        fx = fx ?: it.fx,
                    )
                }
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } finally {
                _uiState.update { it.copy(refreshing = false) }
            }
        }
    }

    /** 新增（editingId == null）或整条替换一个条目；成功后静默重拉汇总 */
    fun saveItem(editingId: String?, draft: FamilyAssetDraft) {
        if (_uiState.value.saving) return
        viewModelScope.launch {
            _uiState.update { it.copy(saving = true) }
            try {
                if (editingId == null) {
                    repository.createItem(draft)
                } else {
                    repository.updateItem(editingId, draft)
                }
                _messages.trySend(if (editingId == null) "已添加" else "已保存")
                load(showLoading = false, silent = true)
            } catch (e: AppError) {
                _messages.trySend("保存失败：${e.userMessage()}")
            } finally {
                _uiState.update { it.copy(saving = false) }
            }
        }
    }

    /** 固收到期：把这条改成一笔现金（本金 + 到期利息），净资产不变、条目仍在，可再编辑改回。 */
    fun rollIntoCash(item: FamilyAssetItem) {
        if (_uiState.value.saving) return
        viewModelScope.launch {
            _uiState.update { it.copy(saving = true) }
            try {
                // 利息必须取「原币种」口径：matureInterest 是人民币折算值，直接和美元/港币本金相加会凭空放大
                val interest = item.matureInterestNative ?: BigDecimal.ZERO
                val total = item.amount.add(interest)
                val note = buildString {
                    append(item.maturityDate?.toString() ?: "到期")
                    append(" 到期转入现金（本金 ")
                    append(item.amount.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString())
                    if (interest.signum() > 0) {
                        append(" + 利息 ")
                        append(interest.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString())
                    }
                    append("）")
                }
                repository.updateItem(
                    item.id,
                    FamilyAssetDraft(
                        category = FamilyAssetCategory.CASH,
                        name = item.name,
                        amount = total,
                        currency = item.currency,
                        note = note,
                    ),
                )
                _messages.trySend("已转入现金：${item.name}")
                load(showLoading = false, silent = true)
            } catch (e: AppError) {
                _messages.trySend("转入现金失败：${e.userMessage()}")
            } finally {
                _uiState.update { it.copy(saving = false) }
            }
        }
    }

    /** 顶部/条目提示（例如点了只读的组合现金镜像条目） */
    fun hint(text: String) {
        _messages.trySend(text)
    }

    fun deleteItem(id: String) {
        if (_uiState.value.saving) return
        viewModelScope.launch {
            _uiState.update { it.copy(saving = true) }
            try {
                repository.deleteItem(id)
                _messages.trySend("已删除")
                load(showLoading = false, silent = true)
            } catch (e: AppError) {
                _messages.trySend("删除失败：${e.userMessage()}")
            } finally {
                _uiState.update { it.copy(saving = false) }
            }
        }
    }
}