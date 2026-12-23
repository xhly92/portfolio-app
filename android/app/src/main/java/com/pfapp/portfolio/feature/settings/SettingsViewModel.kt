package com.pfapp.portfolio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.normalizeBaseUrl
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.domain.model.AppSettings
import com.pfapp.portfolio.domain.repository.MarketRepository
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
import javax.inject.Inject

data class SettingsUiState(
    val loaded: Boolean = false,
    val savedBaseUrl: String = "",
    val baseUrlInput: String = "",
    val hasToken: Boolean = false,
    val tokenInput: String = "",
    val currency: String = "USD",
    val redUpGreenDown: Boolean = true,
    val themeMode: String = "system",
    val testing: Boolean = false,
    val testOk: Boolean? = null,
    val testMessage: String? = null,
    val refreshingAll: Boolean = false,
    val lastRefreshAt: Long? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val portfolioRepository: PortfolioRepository,
    private val marketRepository: MarketRepository,
    private val dataChangeBus: DataChangeBus,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { s -> onSettings(s) }
        }
    }

    private fun onSettings(s: AppSettings) {
        if (!s.loaded) return
        _uiState.update { st ->
            val urlChanged = !st.loaded || st.savedBaseUrl != s.baseUrl
            st.copy(
                loaded = true,
                savedBaseUrl = s.baseUrl,
                baseUrlInput = if (urlChanged) s.baseUrl else st.baseUrlInput,
                hasToken = s.hasToken,
                currency = s.currency,
                redUpGreenDown = s.redUpGreenDown,
                themeMode = s.themeMode,
            )
        }
    }

    fun onBaseUrlChange(v: String) {
        _uiState.update { it.copy(baseUrlInput = v, testMessage = null, testOk = null) }
    }

    fun onTokenChange(v: String) {
        _uiState.update { it.copy(tokenInput = v, testMessage = null, testOk = null) }
    }

    fun onCurrencyChange(v: String) {
        viewModelScope.launch { settingsRepository.setCurrency(v) }
    }

    fun onRedUpGreenDownChange(v: Boolean) {
        viewModelScope.launch { settingsRepository.setRedUpGreenDown(v) }
    }

    fun onThemeModeChange(v: String) {
        viewModelScope.launch { settingsRepository.setThemeMode(v) }
    }

    /** 校验并保存输入框里的服务器地址与 Token；地址发生变化时清空本地缓存。返回是否成功。 */
    private suspend fun persistConnection(): Boolean {
        val st = _uiState.value
        val raw = st.baseUrlInput.trim()
        if (raw.isEmpty()) {
            _messages.trySend("请先填写服务器地址")
            return false
        }
        val normalized = normalizeBaseUrl(raw)
        if (normalized == null) {
            _messages.trySend("服务器地址格式不正确，例如 http://192.168.1.10:8000")
            return false
        }
        val changed = settingsRepository.setBaseUrl(normalized)
        if (changed) portfolioRepository.invalidateAll()
        if (st.tokenInput.isNotBlank()) {
            settingsRepository.setToken(st.tokenInput)
            _uiState.update { it.copy(tokenInput = "") }
        }
        _uiState.update { it.copy(baseUrlInput = normalized) }
        return true
    }

    fun save() {
        viewModelScope.launch {
            if (persistConnection()) _messages.trySend("已保存")
        }
    }

    fun testConnection() {
        if (_uiState.value.testing) return
        viewModelScope.launch {
            _uiState.update { it.copy(testing = true, testMessage = null, testOk = null) }
            try {
                if (!persistConnection()) {
                    _uiState.update { it.copy(testing = false) }
                    return@launch
                }
                marketRepository.healthz()
                val status = marketRepository.status()
                _uiState.update {
                    it.copy(
                        testing = false,
                        testOk = true,
                        testMessage = "连接成功：服务器在线，Token 有效（服务器时间 ${MoneyFormatter.formatDateTime(status.serverTime)}）",
                    )
                }
            } catch (e: AppError) {
                _uiState.update {
                    it.copy(
                        testing = false,
                        testOk = false,
                        testMessage = when (e) {
                            AppError.Unauthorized -> "服务器可达，但 Token 无效或未填写"
                            AppError.Network -> "无法连接服务器，请检查地址与网络"
                            else -> e.userMessage()
                        },
                    )
                }
            }
        }
    }

    fun refreshAll() {
        if (_uiState.value.refreshingAll) return
        viewModelScope.launch {
            _uiState.update { it.copy(refreshingAll = true) }
            try {
                val res = marketRepository.refreshAll(null)
                portfolioRepository.invalidateAll()
                dataChangeBus.notifyChanged()
                val msg = if (res.failed.isEmpty()) "已刷新 ${res.updated} 个标的" else "已刷新 ${res.updated} 个，失败：${res.failed.joinToString()}"
                _uiState.update { it.copy(lastRefreshAt = System.currentTimeMillis()) }
                _messages.trySend(msg)
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } finally {
                _uiState.update { it.copy(refreshingAll = false) }
            }
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            portfolioRepository.invalidateAll()
            dataChangeBus.notifyChanged()
            _messages.trySend("本地缓存已清除")
        }
    }
}