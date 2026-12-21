package com.pfapp.portfolio.feature.holdingadd

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.format.parsePositiveDecimal
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.repository.AssetRepository
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import javax.inject.Inject

data class AddHoldingUiState(
    val portfolios: List<PortfolioBrief> = emptyList(),
    val portfolioId: String? = null,
    val existingSymbolKeys: Set<String> = emptySet(),
    val query: String = "",
    val searching: Boolean = false,
    val searchError: String? = null,
    val results: List<AssetOption> = emptyList(),
    val searched: Boolean = false,
    val selected: AssetOption? = null,
    val quantity: String = "",
    val avgCost: String = "",
    val submitting: Boolean = false,
    val submitError: String? = null,
) {
    val quantityValue: BigDecimal? get() = parsePositiveDecimal(quantity)
    val avgCostValue: BigDecimal? get() = parsePositiveDecimal(avgCost)
    val canSubmit: Boolean
        get() = portfolioId != null && selected != null && quantityValue != null && avgCostValue != null && !submitting
    val willMerge: Boolean get() = selected != null && selected.symbolKey in existingSymbolKeys
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class AddHoldingViewModel @Inject constructor(
    private val portfolioRepository: PortfolioRepository,
    private val assetRepository: AssetRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AddHoldingUiState())
    val uiState: StateFlow<AddHoldingUiState> = _uiState.asStateFlow()

    private val queryFlow = MutableStateFlow("")
    private var started = false

    init {
        viewModelScope.launch {
            queryFlow
                .debounce(300)
                .distinctUntilChanged()
                .collectLatest { q -> runSearch(q) }
        }
    }

    private suspend fun runSearch(q: String) {
        val trimmed = q.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(results = emptyList(), searching = false, searchError = null, searched = false) }
            return
        }
        if (trimmed.length > 32) {
            _uiState.update { it.copy(results = emptyList(), searching = false, searchError = "关键词最多 32 个字符", searched = true) }
            return
        }
        _uiState.update { it.copy(searching = true, searchError = null) }
        try {
            val res = assetRepository.search(trimmed)
            if (_uiState.value.query.trim() == trimmed) {
                _uiState.update { it.copy(results = res, searching = false, searched = true, searchError = null) }
            }
        } catch (e: AppError) {
            _uiState.update { it.copy(searching = false, searched = true, searchError = e.userMessage(), results = emptyList()) }
        }
    }

    /** 页面首次进入时调用一次：确定组合列表与默认选中的组合 */
    fun start(preferredPortfolioId: String?) {
        if (started) return
        started = true
        viewModelScope.launch {
            val currency = settingsRepository.settings.value.currency
            val briefs = portfolioRepository.portfolios(currency)
                ?: runCatching { portfolioRepository.overview(currency).data.portfolios }.getOrDefault(emptyList())
            val pid = preferredPortfolioId?.takeIf { id -> briefs.any { it.id == id } }
                ?: settingsRepository.settings.value.selectedPortfolioId?.takeIf { id -> briefs.any { it.id == id } }
                ?: briefs.firstOrNull()?.id
            _uiState.update { it.copy(portfolios = briefs, portfolioId = pid) }
            refreshExisting(pid, currency)
        }
    }

    private suspend fun refreshExisting(portfolioId: String?, currency: String) {
        if (portfolioId == null) return
        val sum = portfolioRepository.cachedSummary(portfolioId, currency)
            ?: runCatching { portfolioRepository.summary(portfolioId, currency).data }.getOrNull()
        _uiState.update { it.copy(existingSymbolKeys = sum?.holdings?.map { h -> h.symbolKey }?.toSet() ?: emptySet()) }
    }

    fun selectPortfolio(id: String) {
        if (_uiState.value.portfolioId == id) return
        _uiState.update { it.copy(portfolioId = id, existingSymbolKeys = emptySet()) }
        viewModelScope.launch { refreshExisting(id, settingsRepository.settings.value.currency) }
    }

    fun onQueryChange(value: String) {
        _uiState.update { it.copy(query = value, submitError = null) }
        queryFlow.value = value
    }

    fun retrySearch() {
        viewModelScope.launch { runSearch(_uiState.value.query) }
    }

    fun selectAsset(asset: AssetOption) {
        _uiState.update { it.copy(selected = asset, submitError = null) }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selected = null) }
    }

    fun onQuantityChange(value: String) {
        _uiState.update { it.copy(quantity = value, submitError = null) }
    }

    fun onAvgCostChange(value: String) {
        _uiState.update { it.copy(avgCost = value, submitError = null) }
    }

    fun submit(onSuccess: (Boolean) -> Unit) {
        val s = _uiState.value
        val pid = s.portfolioId ?: return
        val asset = s.selected ?: return
        val q = s.quantityValue ?: return
        val c = s.avgCostValue ?: return
        if (s.submitting) return
        _uiState.update { it.copy(submitting = true, submitError = null) }
        viewModelScope.launch {
            try {
                val merged = portfolioRepository.addHolding(pid, asset.symbolKey, q, c)
                _uiState.update { it.copy(submitting = false) }
                onSuccess(merged)
            } catch (e: AppError) {
                _uiState.update { it.copy(submitting = false, submitError = e.userMessage()) }
            }
        }
    }
}