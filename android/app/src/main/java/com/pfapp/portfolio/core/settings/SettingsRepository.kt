package com.pfapp.portfolio.core.settings

import com.pfapp.portfolio.core.network.RuntimeConfig
import com.pfapp.portfolio.core.network.normalizeBaseUrl
import com.pfapp.portfolio.domain.model.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 合并 DataStore（baseUrl / currency / 配色 / 选中组合）与 TokenStore，对外暴露唯一的 StateFlow<AppSettings>，
 * 并同步更新 RuntimeConfig（OkHttp 拦截器读它）。
 */
@Singleton
class SettingsRepository @Inject constructor(
    private val settingsStore: SettingsStore,
    private val tokenStore: TokenStore,
    private val runtimeConfig: RuntimeConfig,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    init {
        val token = tokenStore.get()
        runtimeConfig.token = token
        _settings.update { it.copy(hasToken = !token.isNullOrBlank()) }

        scope.launch {
            settingsStore.data.collect { stored ->
                _settings.update {
                    it.copy(
                        loaded = true,
                        baseUrl = stored.baseUrl,
                        currency = stored.currency,
                        redUpGreenDown = stored.redUpGreenDown,
                        themeMode = stored.themeMode,
                        selectedPortfolioId = stored.selectedPortfolioId,
                    )
                }
                runtimeConfig.baseUrl = stored.baseUrl.toHttpUrlOrNull() ?: RuntimeConfig.PLACEHOLDER_BASE_URL
            }
        }
    }

    /** 保存服务器地址；返回是否发生了变化（变化时调用方应清缓存） */
    suspend fun setBaseUrl(raw: String): Boolean {
        val normalized = normalizeBaseUrl(raw) ?: return false
        val previous = _settings.value.baseUrl
        if (normalized == previous) return false
        _settings.update { it.copy(baseUrl = normalized) }
        runtimeConfig.baseUrl = normalized.toHttpUrlOrNull() ?: RuntimeConfig.PLACEHOLDER_BASE_URL
        settingsStore.setBaseUrl(normalized)
        return true
    }

    suspend fun setToken(raw: String?) {
        val trimmed = raw?.trim()?.ifEmpty { null }
        tokenStore.set(trimmed)
        runtimeConfig.token = trimmed
        _settings.update { it.copy(hasToken = trimmed != null) }
    }

    suspend fun setCurrency(value: String) {
        val v = value.uppercase()
        _settings.update { it.copy(currency = v) }
        settingsStore.setCurrency(v)
    }

    suspend fun setRedUpGreenDown(value: Boolean) {
        _settings.update { it.copy(redUpGreenDown = value) }
        settingsStore.setRedUpGreenDown(value)
    }

    suspend fun setThemeMode(value: String) {
        val mode = value.lowercase().takeIf { it in setOf("system", "light", "dark") } ?: "system"
        _settings.update { it.copy(themeMode = mode) }
        settingsStore.setThemeMode(mode)
    }

    suspend fun setSelectedPortfolioId(id: String?) {
        _settings.update { it.copy(selectedPortfolioId = id) }
        settingsStore.setSelectedPortfolioId(id)
    }
}