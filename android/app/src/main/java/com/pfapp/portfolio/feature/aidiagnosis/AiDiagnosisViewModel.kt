package com.pfapp.portfolio.feature.aidiagnosis

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.repository.AiDiagnosisRunner
import com.pfapp.portfolio.data.repository.AiGeneration
import com.pfapp.portfolio.domain.model.AiDiagnosisState
import com.pfapp.portfolio.domain.model.AppSettings
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AiDiagnosisUiState(
    val initialized: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val generating: Boolean = false,
    /** 本次生成开始的时间戳：用来说明「已经等了多久」，切页面回来也能对上 */
    val generatingSince: Long? = null,
    val unconfigured: Boolean = false,
    val selectedPortfolioId: String? = null,
    val portfolios: List<PortfolioBrief> = emptyList(),
    val displayCurrency: String = "USD",
    val state: AiDiagnosisState? = null,
    val errorMessage: String? = null,
    val actionError: String? = null,
)

@HiltViewModel
class AiDiagnosisViewModel @Inject constructor(
    private val portfolioRepository: PortfolioRepository,
    private val settingsRepository: SettingsRepository,
    private val dataChangeBus: DataChangeBus,
    private val aiRunner: AiDiagnosisRunner,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiDiagnosisUiState())
    val uiState: StateFlow<AiDiagnosisUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var lastSettings = AppSettings()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { s -> onSettings(s) }
        }
        viewModelScope.launch {
            // 持仓 / 组合增删改后静默刷新；结构是否变化由后端 hash 判定（GET 不消耗次数）
            dataChangeBus.events.collect { load(showLoading = false, silent = true) }
        }
        // 生成任务跑在应用级作用域（AiDiagnosisRunner），这里只订阅状态：
        // 用户切 Tab / 退后台 / 页面重建都不影响生成，回来还能看到进度与结果
        viewModelScope.launch {
            aiRunner.generation.collect { onGeneration(it) }
        }
    }

    private fun onGeneration(g: AiGeneration) {
        val key = AiDiagnosisRunner.scopeKey(_uiState.value.selectedPortfolioId)
        when (g) {
            is AiGeneration.Running -> {
                val mine = g.scopeKey == key
                _uiState.update {
                    it.copy(
                        generating = mine,
                        generatingSince = if (mine) g.startedAt else null,
                        actionError = if (mine) null else it.actionError,
                    )
                }
            }

            is AiGeneration.Done -> {
                _uiState.update { cur ->
                    if (g.scopeKey != AiDiagnosisRunner.scopeKey(cur.selectedPortfolioId)) {
                        // 别的范围生成完了：报告已落本地库，这里不覆盖当前页
                        return@update cur.copy(generating = false, generatingSince = null)
                    }
                    val currentAt = cur.state?.report?.createdAt
                    val doneAt = g.state.report?.createdAt
                    val newer = cur.state?.report == null || (doneAt != null && (currentAt == null || doneAt > currentAt))
                    if (newer) {
                        cur.copy(
                            generating = false,
                            generatingSince = null,
                            state = g.state,
                            errorMessage = null,
                            actionError = null,
                            initialized = true,
                        )
                    } else {
                        cur.copy(generating = false, generatingSince = null)
                    }
                }
            }

            is AiGeneration.Failed -> {
                _uiState.update { cur ->
                    if (g.scopeKey != AiDiagnosisRunner.scopeKey(cur.selectedPortfolioId)) {
                        cur.copy(generating = false, generatingSince = null)
                    } else {
                        cur.copy(generating = false, generatingSince = null, actionError = g.message)
                    }
                }
            }

            AiGeneration.Idle -> _uiState.update { it.copy(generating = false, generatingSince = null) }
        }
    }

    private fun onSettings(s: AppSettings) {
        val prev = lastSettings
        lastSettings = s
        if (!s.loaded) return
        val switched = prev.loaded && prev.selectedPortfolioId != s.selectedPortfolioId
        val relevantChanged = !prev.loaded ||
            prev.baseUrl != s.baseUrl ||
            prev.currency != s.currency ||
            prev.hasToken != s.hasToken ||
            prev.selectedPortfolioId != s.selectedPortfolioId
        _uiState.update {
            // 范围切换后，「生成中」要按新范围重算：别的范围内的生成不该污染当前页的按钮状态
            val running = aiRunner.generation.value as? AiGeneration.Running
            val myKey = AiDiagnosisRunner.scopeKey(s.selectedPortfolioId)
            val mine = running?.scopeKey == myKey
            it.copy(
                unconfigured = !s.configured,
                selectedPortfolioId = s.selectedPortfolioId,
                displayCurrency = s.currency,
                state = if (switched) null else it.state,
                actionError = if (switched) null else it.actionError,
                generating = mine,
                generatingSince = if (mine) running?.startedAt else null,
            )
        }
        if (!s.configured) {
            loadJob?.cancel()
            _uiState.update {
                it.copy(initialized = true, loading = false, refreshing = false, generating = false, state = null, errorMessage = null)
            }
            return
        }
        if (relevantChanged) load(showLoading = switched || _uiState.value.state == null, silent = false)
    }

    private suspend fun resolveChips(currency: String): List<PortfolioBrief>? {
        portfolioRepository.portfolios(currency)?.let { return it }
        return try {
            portfolioRepository.overview(currency).data.portfolios
        } catch (e: AppError) {
            if (e is AppError.Unauthorized) throw e
            null
        }
    }

    private fun load(showLoading: Boolean, silent: Boolean) {
        val s = _uiState.value
        val pid = s.selectedPortfolioId
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (showLoading) _uiState.update { it.copy(loading = true, errorMessage = null) }
            try {
                val chips = resolveChips(s.displayCurrency) ?: _uiState.value.portfolios
                val st = portfolioRepository.aiDiagnosis(pid)
                if (_uiState.value.selectedPortfolioId == pid) {
                    _uiState.update {
                        it.copy(
                            initialized = true,
                            loading = false,
                            refreshing = false,
                            errorMessage = null,
                            portfolios = chips,
                            state = st,
                        )
                    }
                }
            } catch (e: AppError) {
                if (_uiState.value.selectedPortfolioId == pid) {
                    val keepOld = silent && _uiState.value.state != null
                    _uiState.update {
                        it.copy(
                            initialized = true,
                            loading = false,
                            refreshing = false,
                            errorMessage = if (keepOld) it.errorMessage else e.userMessage(),
                        )
                    }
                }
            }
        }
    }

    fun reload() = load(showLoading = _uiState.value.state == null, silent = false)

    fun refresh() {
        val s = _uiState.value
        if (s.refreshing || s.loading || s.generating || s.unconfigured) return
        _uiState.update { it.copy(refreshing = true) }
        load(showLoading = false, silent = false)
    }

    /** 切回本 Tab 时静默拉一次最新状态（不消耗次数） */
    fun onScreenShown() {
        val s = _uiState.value
        if (s.initialized && !s.unconfigured && !s.loading && !s.refreshing && !s.generating && s.errorMessage == null) {
            load(showLoading = false, silent = true)
        }
    }

    fun selectPortfolio(id: String?) {
        if (id == _uiState.value.selectedPortfolioId) return
        viewModelScope.launch { settingsRepository.setSelectedPortfolioId(id) }
    }

    fun generate(force: Boolean) {
        val s = _uiState.value
        if (s.generating || s.unconfigured) return
        _uiState.update { it.copy(actionError = null) }
        // 先把进程顶成前台服务，再交给应用级 Runner 干活：
        // 只有这样退到后台/切页面时，系统才不会冻结进程或掐掉这条要等几十秒的请求
        AiDiagnosisService.start(appContext)
        aiRunner.start(s.selectedPortfolioId, force)
    }

    fun clearActionError() {
        aiRunner.clearFailure()
        _uiState.update { it.copy(actionError = null) }
    }
}