package com.pfapp.portfolio.core.settings

import com.pfapp.portfolio.core.network.BuiltInConnection
import com.pfapp.portfolio.core.network.RuntimeConfig
import com.pfapp.portfolio.domain.model.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 对外暴露唯一的 StateFlow<AppSettings>：连接配置（服务器地址 / Token）来自打包时的内置值，
 * 其余用户偏好（币种 / 配色 / 外观 / 选中组合）存 DataStore；同时把连接配置写进 RuntimeConfig 供 OkHttp 拦截器读。
 */
@Singleton
class SettingsRepository @Inject constructor(
    private val settingsStore: SettingsStore,
    private val runtimeConfig: RuntimeConfig,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    init {
        runtimeConfig.baseUrl = BuiltInConnection.baseUrl
        runtimeConfig.token = BuiltInConnection.token
        _settings.update {
            it.copy(baseUrl = BuiltInConnection.baseUrlText, hasToken = BuiltInConnection.hasToken)
        }

        scope.launch {
            settingsStore.data.collect { stored ->
                _settings.update {
                    it.copy(
                        loaded = true,
                        currency = stored.currency,
                        redUpGreenDown = stored.redUpGreenDown,
                        themeMode = stored.themeMode,
                        selectedPortfolioId = stored.selectedPortfolioId,
                        lastBackupAt = stored.lastBackupAt,
                        lastDataModifiedAt = stored.lastDataModifiedAt,
                        appLockEnabled = stored.appLockEnabled,
                        appLockGraceSeconds = stored.appLockGraceSeconds,
                        minimalMode = stored.minimalMode,
                        cashbookLinkCash = stored.cashbookLinkCash,
                        cashbookLastCashId = stored.cashbookLastCashId,
                        perfLogEnabled = stored.perfLogEnabled,
                    )
                }
            }
        }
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

    suspend fun markBackedUp(at: Long = System.currentTimeMillis()) {
        _settings.update { it.copy(lastBackupAt = at) }
        settingsStore.setLastBackupAt(at)
    }

    suspend fun markDataModified(at: Long = System.currentTimeMillis()) {
        _settings.update { it.copy(lastDataModifiedAt = at) }
        settingsStore.setLastDataModifiedAt(at)
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        _settings.update { it.copy(appLockEnabled = enabled) }
        settingsStore.setAppLockEnabled(enabled)
    }

    suspend fun setAppLockGraceSeconds(seconds: Int) {
        val safe = seconds.coerceAtLeast(0)
        _settings.update { it.copy(appLockGraceSeconds = safe) }
        settingsStore.setAppLockGraceSeconds(safe)
    }

    suspend fun setMinimalMode(enabled: Boolean) {
        _settings.update { it.copy(minimalMode = enabled) }
        settingsStore.setMinimalMode(enabled)
    }

    /** 收支默认是否联动家庭现金（记一笔面板里的开关只影响当笔，这个是默认值） */
    suspend fun setCashbookLinkCash(enabled: Boolean) {
        _settings.update { it.copy(cashbookLinkCash = enabled) }
        settingsStore.setCashbookLinkCash(enabled)
    }

    /** 记住上次记账用过的现金条目 id：下次打开「记一笔」默认选中它 */
    suspend fun setCashbookLastCashId(itemId: String?) {
        _settings.update { it.copy(cashbookLastCashId = itemId?.ifBlank { null }) }
        settingsStore.setCashbookLastCashId(itemId)
    }

    /** 诊断性能日志采集开关（默认关）：PerfLogger 订阅 settings 后会立即开始/停止采集 */
    suspend fun setPerfLogEnabled(enabled: Boolean) {
        _settings.update { it.copy(perfLogEnabled = enabled) }
        settingsStore.setPerfLogEnabled(enabled)
    }
}