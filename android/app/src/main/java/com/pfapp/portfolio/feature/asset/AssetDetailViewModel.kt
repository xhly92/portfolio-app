package com.pfapp.portfolio.feature.asset

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.domain.model.AssetDetail
import com.pfapp.portfolio.domain.model.Insights
import com.pfapp.portfolio.domain.repository.AssetRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AssetDetailUiState(
    val loading: Boolean = true,
    val detail: AssetDetail? = null,
    val errorMessage: String? = null,
    val busy: Boolean = false,
    // 资讯洞察（评级 / 分红 / 相关新闻 / 风险提示），独立加载，不阻塞主信息
    val insights: Insights? = null,
    val insightsLoading: Boolean = false,
    val insightsError: String? = null,
    /** 极简记账模式：不展示资讯洞察（也不发那次请求） */
    val minimalMode: Boolean = false,
)

@HiltViewModel
class AssetDetailViewModel @Inject constructor(
    private val assetRepository: AssetRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val symbolKey: String = savedStateHandle.get<String>("symbolKey") ?: ""

    private val _uiState = MutableStateFlow(AssetDetailUiState())
    val uiState: StateFlow<AssetDetailUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    /** 资讯洞察是否已经请求过（同一实例只自动补一次） */
    private var insightsRequested = false

    init {
        viewModelScope.launch {
            // 极简记账模式：关掉资讯区，也不再打那一次洞察请求
            settingsRepository.settings.collect { s ->
                if (!s.loaded) return@collect
                val wasMinimal = _uiState.value.minimalMode
                _uiState.update { it.copy(minimalMode = s.minimalMode) }
                if (!s.minimalMode && (!insightsRequested || wasMinimal)) loadInsights()
            }
        }
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, errorMessage = null) }
            try {
                val d = assetRepository.detail(symbolKey)
                _uiState.update { it.copy(loading = false, detail = d, errorMessage = null) }
            } catch (e: AppError) {
                _uiState.update { it.copy(loading = false, errorMessage = e.userMessage()) }
            }
        }
        // 极简记账模式不请求资讯；设置还没从 DataStore 读出来时也先等一等，
        // 等 settings 读到「已加载 + 非极简」再由上面那个 collect 补这一次（避免开极简后仍打一次 /insights）
        val s = settingsRepository.settings.value
        if (s.loaded && !s.minimalMode) loadInsights()
    }

    /** 拉取该标的的评级 / 分红 / 新闻 / 风险提示；失败只在洞察区显示重试，不影响上方行情与标的信息 */
    fun loadInsights() {
        if (symbolKey.isBlank()) return
        insightsRequested = true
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

    fun updateSector(sector: String, onDone: () -> Unit) {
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