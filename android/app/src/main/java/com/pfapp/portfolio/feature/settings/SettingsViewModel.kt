package com.pfapp.portfolio.feature.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.lock.AppLockManager
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.perf.PerfLogger
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.backup.AutoBackupConfig
import com.pfapp.portfolio.data.backup.AutoBackupConfigStore
import com.pfapp.portfolio.data.backup.AutoBackupManager
import com.pfapp.portfolio.data.backup.AutoBackupScheduler
import com.pfapp.portfolio.data.backup.BackupException
import com.pfapp.portfolio.data.backup.BackupPreview
import com.pfapp.portfolio.data.backup.BackupReminderPolicy
import com.pfapp.portfolio.data.backup.BackupRepository
import com.pfapp.portfolio.data.backup.ImportMode
import com.pfapp.portfolio.data.backup.RemoteBackupFile
import com.pfapp.portfolio.data.backup.WebDavClient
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
    val appLockEnabled: Boolean = false,
    val appLockGraceSeconds: Int = 30,
    val minimalMode: Boolean = false,
    /** 收支默认联动家庭现金 */
    val cashbookLinkCash: Boolean = true,
    /** 诊断性能日志采集开关 */
    val perfLogEnabled: Boolean = false,
    val testing: Boolean = false,
    val testOk: Boolean? = null,
    val testMessage: String? = null,
    val refreshingAll: Boolean = false,
    val lastRefreshAt: Long? = null,

    // ---------- 数据与备份 ----------
    val localCounts: LocalDataCounts = LocalDataCounts(),
    val lastBackupAt: Long? = null,
    val lastDataModifiedAt: Long? = null,
    val backupReminder: BackupReminderPolicy.Status = BackupReminderPolicy.Status(false),
    val backupBusy: Boolean = false,
    val showExportDialog: Boolean = false,
    /** 导入：加密文件需要先输密码 */
    val importNeedsPassword: Boolean = false,
    val importPasswordError: String? = null,
    /** 导入预检结果（确认覆盖/合并前展示） */
    val importPreview: BackupPreview? = null,
    // ---------- 自动备份 / WebDAV ----------
    val autoBackup: AutoBackupConfig = AutoBackupConfig(),
    val autoBackupBusy: Boolean = false,
    val webDavTesting: Boolean = false,
    val webDavTestOk: Boolean? = null,
    val webDavTestMessage: String? = null,
    val webDavFiles: List<RemoteBackupFile>? = null,
    val webDavListBusy: Boolean = false,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val portfolioRepository: PortfolioRepository,
    private val marketRepository: MarketRepository,
    private val backupRepository: BackupRepository,
    private val autoBackupConfigStore: AutoBackupConfigStore,
    private val autoBackupManager: AutoBackupManager,
    private val autoBackupScheduler: AutoBackupScheduler,
    private val webDavClient: WebDavClient,
    private val appLockManager: AppLockManager,
    private val dataChangeBus: DataChangeBus,
    private val perfLogger: PerfLogger,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private val _exportRequest = MutableStateFlow<ExportRequest?>(null)
    val exportRequest: StateFlow<ExportRequest?> = _exportRequest.asStateFlow()

    private var pendingExportPassword: String? = null
    private var pendingImportUri: Uri? = null
    private var pendingWebDavFile: String? = null

    init {
        perfLogger.log("SettingsVM init")
        viewModelScope.launch {
            settingsRepository.settings.collect { s -> onSettings(s) }
        }
        viewModelScope.launch {
            autoBackupConfigStore.config.collect { cfg ->
                _uiState.update { it.copy(autoBackup = cfg) }
            }
        }
        refreshLocalCounts()
    }

    private fun computeReminder(
        counts: LocalDataCounts,
        lastBackupAt: Long?,
        lastModifiedAt: Long?,
    ): BackupReminderPolicy.Status = BackupReminderPolicy.evaluate(
        hasData = !counts.isEmpty,
        lastBackupAt = lastBackupAt,
        lastDataModifiedAt = lastModifiedAt,
        nowMs = System.currentTimeMillis(),
    )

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
                appLockEnabled = s.appLockEnabled,
                appLockGraceSeconds = s.appLockGraceSeconds,
                minimalMode = s.minimalMode,
                cashbookLinkCash = s.cashbookLinkCash,
                perfLogEnabled = s.perfLogEnabled,
                lastBackupAt = s.lastBackupAt,
                lastDataModifiedAt = s.lastDataModifiedAt,
                backupReminder = computeReminder(st.localCounts, s.lastBackupAt, s.lastDataModifiedAt),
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

    fun setAppLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) appLockManager.markUnlocked()
            settingsRepository.setAppLockEnabled(enabled)
            _messages.trySend(if (enabled) "已开启应用锁" else "已关闭应用锁")
        }
    }

    fun onAppLockGraceChange(seconds: Int) {
        viewModelScope.launch { settingsRepository.setAppLockGraceSeconds(seconds) }
    }

    /** 极简记账模式：只留账本（隐藏动态资讯 / AI 入口），随时可关 */
    fun setMinimalMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setMinimalMode(enabled)
            _messages.trySend(if (enabled) "已开启极简记账模式" else "已关闭极简记账模式")
        }
    }

    /** 收支默认是否联动家庭现金 */
    fun setCashbookLinkCash(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setCashbookLinkCash(enabled)
            _messages.trySend(if (enabled) "记收支会同步加减现金" else "记收支不动现金余额了")
        }
    }

    /** 供 UI 在开启应用锁前验证系统生物识别/锁屏密码可用性并拉起验证 */
    fun canUseAppLock(): Boolean = appLockManager.canAuthenticate()

    fun promptAppLockVerification(
        activity: androidx.fragment.app.FragmentActivity,
        enabling: Boolean,
    ) {
        appLockManager.prompt(
            activity = activity,
            title = if (enabling) "开启应用锁" else "关闭应用锁",
            subtitle = "请先验证指纹、面容或系统锁屏密码",
            onSuccess = { setAppLockEnabled(enabling) },
            onError = { msg -> _messages.trySend(msg) },
        )
    }

    fun showMessage(msg: String) {
        _messages.trySend(msg)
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
            val counts = perfLogger.traceSuspend("Settings.localCounts") {
                runCatching { backupRepository.localCounts() }.getOrNull()
            } ?: return@launch
            _uiState.update {
                it.copy(
                    localCounts = counts,
                    backupReminder = computeReminder(counts, it.lastBackupAt, it.lastDataModifiedAt),
                )
            }
        }
    }

    /** 诊断日志采集开关：打开后 PerfLogger 立即开始记录，复现卡顿后可在设置页分享日志 */
    fun setPerfLogEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setPerfLogEnabled(enabled)
            _messages.trySend(if (enabled) "诊断日志采集已开启，复现卡顿后可在下方分享日志" else "诊断日志采集已关闭")
        }
    }

    /** 最近一次采集的日志文件（用于设置页分享） */
    fun latestPerfLogFile(): java.io.File? = perfLogger.latestLogFile()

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
        pendingWebDavFile = null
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
        val uri = pendingImportUri
        val webDavFile = pendingWebDavFile
        if (uri == null && webDavFile == null) return
        if (password.isBlank()) {
            _uiState.update { it.copy(importPasswordError = "请输入导出时设置的密码") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(backupBusy = true, importPasswordError = null) }
            try {
                val preview = if (webDavFile != null) {
                    autoBackupManager.downloadWebDavPreview(webDavFile, password)
                } else {
                    backupRepository.readFromUri(uri!!, password)
                }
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
        pendingWebDavFile = null
    }

    // ------------------------------------------------------------------ 自动备份 / WebDAV

    fun setAutoBackupEnabled(enabled: Boolean) {
        val ok = autoBackupConfigStore.update { it.copy(enabled = enabled) }
        if (!ok) _messages.trySend("当前设备安全存储不可用，无法保存自动备份配置")
    }

    fun onAutoBackupFolderPicked(uri: Uri?) {
        if (uri == null) return
        runCatching { autoBackupManager.saveSafFolder(uri) }
            .onSuccess { label -> _messages.trySend("已设置自动备份目录：$label") }
            .onFailure { _messages.trySend("目录授权失败：${it.message ?: "请换一个文件夹重试"}") }
    }

    fun clearAutoBackupFolder() {
        autoBackupManager.clearSafFolder()
        _messages.trySend("已清除本机自动备份目录")
    }

    fun saveAutoBackupConfig(
        encryptionPassword: String,
        webDavUrl: String,
        webDavUsername: String,
        webDavPassword: String,
        webDavRemoteDir: String,
    ) {
        val trimmedUrl = webDavUrl.trim()
        if (trimmedUrl.isNotEmpty() && WebDavClient.normalizeBaseUrl(trimmedUrl) == null) {
            _messages.trySend("WebDAV 地址需以 http:// 或 https:// 开头")
            return
        }
        val ok = autoBackupConfigStore.update {
            it.copy(
                encryptionPassword = encryptionPassword,
                webDavUrl = trimmedUrl,
                webDavUsername = webDavUsername.trim(),
                webDavPassword = webDavPassword,
                webDavRemoteDir = webDavRemoteDir.trim().ifBlank { AutoBackupConfig.DEFAULT_WEBDAV_DIR },
            )
        }
        if (!ok) {
            _messages.trySend("当前设备安全存储不可用，无法保存凭证")
        } else {
            val warn = if (trimmedUrl.startsWith("http://", ignoreCase = true)) "（提示：明文 HTTP，建议改用 HTTPS）" else ""
            _messages.trySend("自动备份配置已加密保存$warn")
        }
    }

    fun testWebDav(url: String, username: String, password: String, remoteDir: String) {
        if (_uiState.value.webDavTesting) return
        val probe = AutoBackupConfig(
            webDavUrl = url.trim(),
            webDavUsername = username.trim(),
            webDavPassword = password,
            webDavRemoteDir = remoteDir.trim().ifBlank { AutoBackupConfig.DEFAULT_WEBDAV_DIR },
        )
        if (!probe.hasWebDavTarget) {
            _uiState.update { it.copy(webDavTestOk = false, webDavTestMessage = "请填写完整的 WebDAV 地址、用户名和应用密码") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(webDavTesting = true, webDavTestOk = null, webDavTestMessage = null) }
            try {
                val msg = webDavClient.testConnection(probe)
                _uiState.update { it.copy(webDavTesting = false, webDavTestOk = true, webDavTestMessage = msg) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        webDavTesting = false,
                        webDavTestOk = false,
                        webDavTestMessage = e.message ?: "连接失败",
                    )
                }
            }
        }
    }

    fun runAutoBackupNow() {
        if (_uiState.value.autoBackupBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(autoBackupBusy = true) }
            val result = autoBackupManager.runAutoBackup(force = true)
            _uiState.update { it.copy(autoBackupBusy = false) }
            _messages.trySend(result.summary)
            refreshLocalCounts()
        }
    }

    fun openWebDavRestoreList() {
        if (_uiState.value.webDavListBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(webDavListBusy = true) }
            try {
                val files = autoBackupManager.listWebDavBackups()
                _uiState.update { it.copy(webDavListBusy = false, webDavFiles = files) }
                if (files.isEmpty()) _messages.trySend("WebDAV 目录下暂无备份文件")
            } catch (e: Exception) {
                _uiState.update { it.copy(webDavListBusy = false) }
                _messages.trySend(e.message ?: "获取 WebDAV 列表失败")
            }
        }
    }

    fun dismissWebDavRestoreList() {
        _uiState.update { it.copy(webDavFiles = null) }
    }

    fun selectWebDavFile(file: RemoteBackupFile) {
        pendingImportUri = null
        pendingWebDavFile = file.name
        val savedPw = autoBackupConfigStore.current().encryptionPassword.ifBlank { null }
        viewModelScope.launch {
            _uiState.update { it.copy(backupBusy = true, webDavFiles = null) }
            try {
                val preview = autoBackupManager.downloadWebDavPreview(file.name, savedPw)
                _uiState.update {
                    it.copy(backupBusy = false, importPreview = preview, importNeedsPassword = false, importPasswordError = null)
                }
            } catch (e: BackupException) {
                if (e.code == BackupException.Code.PASSWORD_REQUIRED || e.code == BackupException.Code.DECRYPT_FAILED) {
                    _uiState.update {
                        it.copy(
                            backupBusy = false,
                            importNeedsPassword = true,
                            importPasswordError = if (savedPw != null) "已存密码解密失败，请手动输入" else null,
                        )
                    }
                } else {
                    _uiState.update { it.copy(backupBusy = false) }
                    _messages.trySend(e.message ?: "下载备份失败")
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(backupBusy = false) }
                _messages.trySend("下载备份失败：${e.message ?: "网络异常"}")
            }
        }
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
                // 导入恢复整体完成后再触发一次改动即备份（导入过程中不逐笔触发）
                runCatching { autoBackupScheduler.onDataChanged() }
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
