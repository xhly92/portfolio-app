package com.pfapp.portfolio.feature.familyasset

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.domain.model.AppSettings
import com.pfapp.portfolio.domain.model.FamilyAssetCategory
import com.pfapp.portfolio.domain.model.FamilyAssetDraft
import com.pfapp.portfolio.domain.model.FamilyAssetItem
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import com.pfapp.portfolio.domain.model.FamilyAssetSnapshot
import com.pfapp.portfolio.domain.model.Fx
import com.pfapp.portfolio.domain.repository.FamilyAssetRepository
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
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
) {
    val hasContent: Boolean get() = summary != null
}

@HiltViewModel
class FamilyAssetViewModel @Inject constructor(
    private val repository: FamilyAssetRepository,
    private val settingsRepository: SettingsRepository,
    private val dataChangeBus: DataChangeBus,
    private val portfolioRepository: PortfolioRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FamilyAssetUiState())
    val uiState: StateFlow<FamilyAssetUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private var loadJob: Job? = null
    private var lastSettings = AppSettings()

    init {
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
            if (showLoading) _uiState.update { it.copy(loading = true, errorMessage = null) }
            val fx = runCatching { portfolioRepository.cachedFx(lastSettings.currency) }.getOrNull()
            // 先读本地缓存秒显（只在还没有内容时）
            if (_uiState.value.summary == null) {
                repoCache()?.let { cached ->
                    _uiState.update { it.copy(summary = cached, initialized = true, fx = fx ?: it.fx) }
                }
            }
            try {
                val res = repository.summary()
                val snaps = runCatching { repository.snapshots(6) }.getOrDefault(_uiState.value.snapshots)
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
                val res = repository.summary()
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