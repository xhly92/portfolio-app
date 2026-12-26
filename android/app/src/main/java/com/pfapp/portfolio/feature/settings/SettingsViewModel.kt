package com.pfapp.portfolio.feature.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.backup.BackupException
import com.pfapp.portfolio.data.backup.BackupPreview
import com.pfapp.portfolio.data.backup.BackupRepository
import com.pfapp.portfolio.data.backup.ImportMode
import com.pfapp.portfolio.data.local.portfolio.LocalDataCounts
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

/** 导出请求：UI 收到后拉起 SAF「保存到文件」，用户选完目录再把 Uri 交回来。 */
data class ExportRequest(val fileName: String, val encrypted: Boolean)

data class SettingsUiState(
    val loaded: Boolean = false,
    val serverUrl: String = "",
    val hasToken: Boolean = false,
    val currency: String = "USD",
    val redUpGreenDown: Boolean = true,
    val themeMode: String = "system",
    val testing: Boolean = false,
    val testOk: Boolean? = null,
    val testMessage: String? = null,
    val refreshingAll: Boolean = false,
    val lastRefreshAt: Long? = null,

    // ---------- 数据与备份 ----------
    val localCounts: LocalDataCounts = LocalDataCounts(),
    val lastBackupAt: Long? = null,
    val backupBusy: Boolean = false,
    val showExportDialog: Boolean = false,
    /** 导入：加密文件需要先输密码 */
    val importNeedsPassword: Boolean = false,
    val importPasswordError: String? = null,
    /** 导入预检结果（确认覆盖/合并前展示） */
    val importPreview: BackupPreview? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val portfolioRepository: PortfolioRepository,
    private val marketRepository: MarketRepository,
    private val backupRepository: BackupRepository,
    private val dataChangeBus: DataChangeBus,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private val _exportRequest = MutableStateFlow<ExportRequest?>(null)
    val exportRequest: StateFlow<ExportRequest?> = _exportRequest.asStateFlow()

    private var pendingExportPassword: String? = null
    private var pendingImportUri: Uri? = null

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { s -> onSettings(s) }
        }
        refreshLocalCounts()
    }

    private fun onSettings(s: AppSettings) {
        if (!s.loaded) return
        _uiState.update { st ->
            st.copy(
                loaded = true,
                serverUrl = s.baseUrl.removeSuffix("/"),
                hasToken = s.hasToken,
                currency = s.currency,
                redUpGreenDown = s.redUpGreenDown,
                themeMode = s.themeMode,
                lastBackupAt = s.lastBackupAt,
            )
        }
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

    /** 连接配置已内置在安装包里，这里只做一次健康自检（无需用户填写任何东西） */
    fun testConnection() {
        if (_uiState.value.testing) return
        viewModelScope.launch {
            _uiState.update { it.copy(testing = true, testMessage = null, testOk = null) }
            val st = _uiState.value
            if (st.serverUrl.isBlank() || !st.hasToken) {
                _uiState.update { it.copy(testing = false, testOk = false, testMessage = "安装包里没有内置服务配置") }
                return@launch
            }
            try {
                marketRepository.healthz()
                val status = marketRepository.status()
                _uiState.update {
                    it.copy(
                        testing = false,
                        testOk = true,
                        testMessage = "连接正常：服务器在线，鉴权有效（服务器时间 ${MoneyFormatter.formatDateTime(status.serverTime)}）",
                    )
                }
            } catch (e: AppError) {
                _uiState.update {
                    it.copy(
                        testing = false,
                        testOk = false,
                        testMessage = when (e) {
                            AppError.Unauthorized -> "服务器可达，但内置凭证无效（服务器 Token 可能已更换，需重新打包）"
                            AppError.Network -> "无法连接服务器，请检查网络"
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
            _messages.trySend("本地缓存已清除（个人数据不受影响）")
        }
    }

    // ------------------------------------------------------------------ 数据与备份

    fun refreshLocalCounts() {
        viewModelScope.launch {
            val counts = runCatching { backupRepository.localCounts() }.getOrNull() ?: return@launch
            _uiState.update { it.copy(localCounts = counts) }
        }
    }

    fun onExportClick() {
        _uiState.update { it.copy(showExportDialog = true) }
    }

    fun dismissExportDialog() {
        _uiState.update { it.copy(showExportDialog = false) }
    }

    /** 弹窗里点「导出」：空密码 = 明文 JSON，非空 = 加密 .pfbackup */
    fun confirmExport(password: String) {
        pendingExportPassword = password.ifBlank { null }
        val encrypted = password.isNotBlank()
        _uiState.update { it.copy(showExportDialog = false) }
        _exportRequest.value = ExportRequest(backupRepository.suggestedFileName(encrypted), encrypted)
    }

    /** SAF 回调：uri 为 null 表示用户取消 */
    fun onExportUri(uri: Uri?) {
        val request = _exportRequest.value
        _exportRequest.value = null
        if (uri == null || request == null) {
            pendingExportPassword = null
            return
        }
        val password = pendingExportPassword
        pendingExportPassword = null
        viewModelScope.launch {
            _uiState.update { it.copy(backupBusy = true) }
            try {
                val result = backupRepository.exportTo(uri, password)
                settingsRepository.markBackedUp()
                _messages.trySend(
                    if (result.encrypted) {
                        "已导出加密备份（${result.bytes / 1024} KB），请牢记密码：忘记密码将无法恢复"
                    } else {
                        "已导出明文备份（${result.bytes / 1024} KB），内含全部个人财务数据，请妥善保存"
                    },
                )
                refreshLocalCounts()
            } catch (e: BackupException) {
                _messages.trySend(e.message ?: "导出失败")
            } catch (e: Exception) {
                _messages.trySend("导出失败：${e.message ?: "未知错误"}")
            } finally {
                _uiState.update { it.copy(backupBusy = false) }
            }
        }
    }

    /** 选择备份文件后进入预检（加密文件会先要求输密码） */
    fun onImportUri(uri: Uri?) {
        if (uri == null) return
        pendingImportUri = uri
        viewModelScope.launch {
            _uiState.update { it.copy(backupBusy = true) }
            try {
                val preview = backupRepository.readFromUri(uri, null)
                _uiState.update {
                    it.copy(backupBusy = false, importPreview = preview, importNeedsPassword = false, importPasswordError = null)
                }
            } catch (e: BackupException) {
                if (e.code == BackupException.Code.PASSWORD_REQUIRED) {
                    _uiState.update { it.copy(backupBusy = false, importNeedsPassword = true, importPasswordError = null) }
                } else {
                    _uiState.update { it.copy(backupBusy = false) }
                    _messages.trySend(e.message ?: "读取备份失败")
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(backupBusy = false) }
                _messages.trySend("读取备份失败：${e.message ?: "未知错误"}")
            }
        }
    }

    fun submitImportPassword(password: String) {
        val uri = pendingImportUri ?: return
        if (password.isBlank()) {
            _uiState.update { it.copy(importPasswordError = "请输入导出时设置的密码") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(backupBusy = true, importPasswordError = null) }
            try {
                val preview = backupRepository.readFromUri(uri, password)
                _uiState.update { it.copy(backupBusy = false, importPreview = preview, importNeedsPassword = false) }
            } catch (e: BackupException) {
                _uiState.update {
                    it.copy(
                        backupBusy = false,
                        importPasswordError = e.message ?: "解密失败",
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(backupBusy = false, importPasswordError = "解密失败：${e.message ?: "未知错误"}") }
            }
        }
    }

    fun dismissImportPassword() {
        _uiState.update { it.copy(importNeedsPassword = false, importPasswordError = null) }
        pendingImportUri = null
    }

    fun dismissImportPreview() {
        _uiState.update { it.copy(importPreview = null) }
    }

    /** 确认导入：覆盖恢复（重装默认）或合并导入 */
    fun confirmImport(mode: ImportMode) {
        val preview = _uiState.value.importPreview ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(backupBusy = true) }
            try {
                val counts = backupRepository.import(preview, mode)
                _uiState.update { it.copy(backupBusy = false, importPreview = null, localCounts = counts) }
                portfolioRepository.invalidateAll()
                dataChangeBus.notifyChanged()
                _messages.trySend("导入完成：${counts.portfolios} 个组合 / ${counts.holdings} 条持仓 / ${counts.familyItems} 项家庭资产")
            } catch (e: BackupException) {
                _uiState.update { it.copy(backupBusy = false) }
                _messages.trySend(e.message ?: "导入失败")
            } catch (e: Exception) {
                _uiState.update { it.copy(backupBusy = false) }
                _messages.trySend("导入失败：${e.message ?: "未知错误"}")
            }
        }
    }

    }
