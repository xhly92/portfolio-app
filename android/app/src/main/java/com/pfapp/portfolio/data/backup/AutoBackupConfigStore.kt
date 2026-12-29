package com.pfapp.portfolio.data.backup

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 自动备份配置（包含 WebDAV 账号密码与自动备份加密密码）。
 * 全部存进 Android Keystore 保护的 [EncryptedSharedPreferences]，绝不落明文。
 */
data class AutoBackupConfig(
    /** 每日自动备份（DailyGuardWorker 周期任务）总开关 */
    val enabled: Boolean = false,
    /** 自动备份加密密码（可空；配置了 WebDAV 时强烈建议填写） */
    val encryptionPassword: String = "",
    /** SAF 持久授权的目录 URI（OpenDocumentTree） */
    val safTreeUri: String? = null,
    /** 目录展示名（给用户看） */
    val safFolderLabel: String? = null,
    /** WebDAV 服务根地址（如 https://dav.jianguoyun.com/dav/） */
    val webDavUrl: String = "",
    val webDavUsername: String = "",
    val webDavPassword: String = "",
    val webDavRemoteDir: String = DEFAULT_WEBDAV_DIR,
    /** 上次自动备份成功时间戳（毫秒） */
    val lastAutoBackupAt: Long? = null,
    /** 上次自动备份结果摘要（用于设置页状态展示） */
    val lastAutoBackupStatus: String? = null,
    val lastAutoBackupOk: Boolean? = null,
    /** 是否启用安全存储（个别极老/定制 ROM Keystore 异常时会置 false） */
    val secureStorageAvailable: Boolean = true,
) {
    val hasSafTarget: Boolean get() = !safTreeUri.isNullOrBlank()
    val hasWebDavTarget: Boolean get() = webDavUrl.isNotBlank() && webDavUsername.isNotBlank() && webDavPassword.isNotBlank()
    val hasAnyTarget: Boolean get() = hasSafTarget || hasWebDavTarget
    val hasEncryptionPassword: Boolean get() = encryptionPassword.isNotBlank()

    companion object {
        const val DEFAULT_WEBDAV_DIR = "PortfolioBackups"
    }
}

@Singleton
class AutoBackupConfigStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        const val ENABLED = "enabled"
        const val ENCRYPTION_PASSWORD = "encryption_password"
        const val SAF_TREE_URI = "saf_tree_uri"
        const val SAF_FOLDER_LABEL = "saf_folder_label"
        const val WEBDAV_URL = "webdav_url"
        const val WEBDAV_USERNAME = "webdav_username"
        const val WEBDAV_PASSWORD = "webdav_password"
        const val WEBDAV_REMOTE_DIR = "webdav_remote_dir"
        const val LAST_AUTO_BACKUP_AT = "last_auto_backup_at"
        const val LAST_AUTO_BACKUP_STATUS = "last_auto_backup_status"
        const val LAST_AUTO_BACKUP_OK = "last_auto_backup_ok"
    }

    private val prefs: SharedPreferences? = runCatching {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "auto_backup_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }.getOrNull()

    private val _config = MutableStateFlow(readFromPrefs())
    val config: StateFlow<AutoBackupConfig> = _config.asStateFlow()

    fun current(): AutoBackupConfig = _config.value

    private fun readFromPrefs(): AutoBackupConfig {
        val p = prefs ?: return AutoBackupConfig(secureStorageAvailable = false)
        return AutoBackupConfig(
            enabled = p.getBoolean(Keys.ENABLED, false),
            encryptionPassword = p.getString(Keys.ENCRYPTION_PASSWORD, "").orEmpty(),
            safTreeUri = p.getString(Keys.SAF_TREE_URI, null)?.takeIf { it.isNotBlank() },
            safFolderLabel = p.getString(Keys.SAF_FOLDER_LABEL, null)?.takeIf { it.isNotBlank() },
            webDavUrl = p.getString(Keys.WEBDAV_URL, "").orEmpty(),
            webDavUsername = p.getString(Keys.WEBDAV_USERNAME, "").orEmpty(),
            webDavPassword = p.getString(Keys.WEBDAV_PASSWORD, "").orEmpty(),
            webDavRemoteDir = p.getString(Keys.WEBDAV_REMOTE_DIR, AutoBackupConfig.DEFAULT_WEBDAV_DIR)
                .orEmpty()
                .ifBlank { AutoBackupConfig.DEFAULT_WEBDAV_DIR },
            lastAutoBackupAt = p.getLong(Keys.LAST_AUTO_BACKUP_AT, -1L).takeIf { it > 0L },
            lastAutoBackupStatus = p.getString(Keys.LAST_AUTO_BACKUP_STATUS, null)?.takeIf { it.isNotBlank() },
            lastAutoBackupOk = if (p.contains(Keys.LAST_AUTO_BACKUP_OK)) p.getBoolean(Keys.LAST_AUTO_BACKUP_OK, false) else null,
            secureStorageAvailable = true,
        )
    }

    fun update(transform: (AutoBackupConfig) -> AutoBackupConfig): Boolean {
        val p = prefs ?: return false
        val next = transform(_config.value)
        p.edit().apply {
            putBoolean(Keys.ENABLED, next.enabled)
            putString(Keys.ENCRYPTION_PASSWORD, next.encryptionPassword)
            if (next.safTreeUri.isNullOrBlank()) remove(Keys.SAF_TREE_URI) else putString(Keys.SAF_TREE_URI, next.safTreeUri)
            if (next.safFolderLabel.isNullOrBlank()) remove(Keys.SAF_FOLDER_LABEL) else putString(Keys.SAF_FOLDER_LABEL, next.safFolderLabel)
            putString(Keys.WEBDAV_URL, next.webDavUrl.trim())
            putString(Keys.WEBDAV_USERNAME, next.webDavUsername.trim())
            putString(Keys.WEBDAV_PASSWORD, next.webDavPassword)
            putString(Keys.WEBDAV_REMOTE_DIR, next.webDavRemoteDir.trim().ifBlank { AutoBackupConfig.DEFAULT_WEBDAV_DIR })
            if (next.lastAutoBackupAt == null) remove(Keys.LAST_AUTO_BACKUP_AT) else putLong(Keys.LAST_AUTO_BACKUP_AT, next.lastAutoBackupAt)
            if (next.lastAutoBackupStatus.isNullOrBlank()) remove(Keys.LAST_AUTO_BACKUP_STATUS) else putString(Keys.LAST_AUTO_BACKUP_STATUS, next.lastAutoBackupStatus)
            if (next.lastAutoBackupOk == null) remove(Keys.LAST_AUTO_BACKUP_OK) else putBoolean(Keys.LAST_AUTO_BACKUP_OK, next.lastAutoBackupOk)
        }.apply()
        _config.value = next.copy(secureStorageAvailable = true)
        return true
    }

    fun recordResult(ok: Boolean, status: String, timestamp: Long? = null) {
        update { cur ->
            cur.copy(
                lastAutoBackupAt = if (ok) (timestamp ?: System.currentTimeMillis()) else cur.lastAutoBackupAt,
                lastAutoBackupStatus = status,
                lastAutoBackupOk = ok,
            )
        }
    }
}
