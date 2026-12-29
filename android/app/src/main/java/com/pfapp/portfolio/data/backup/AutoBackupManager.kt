package com.pfapp.portfolio.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.local.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class AutoBackupRunResult(
    val ok: Boolean,
    val summary: String,
    val safSaved: Boolean = false,
    val webDavUploaded: Boolean = false,
    val hadError: Boolean = false,
)

/**
 * 自动备份编排器：
 * - 生成一次备份字节流（可选 AES-256-GCM 加密 `.pfbackup`）；
 * - 按配置写入「SAF 持久化授权目录」与/或「WebDAV 云端目录」；
 * - 各自执行滚动清理（只保留最近 [MAX_KEEP_AUTO_BACKUPS] 份 `portfolio-auto-*`，绝不删手动备份）；
 * - 一个目标失败不阻断另一个目标，并将清晰结果写入 [AutoBackupConfigStore]。
 */
@Singleton
class AutoBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configStore: AutoBackupConfigStore,
    private val backupRepository: BackupRepository,
    private val webDavClient: WebDavClient,
    private val settingsRepository: SettingsRepository,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    /** 持久化保存 OpenDocumentTree 授权，返回可读文件夹名。 */
    fun saveSafFolder(uri: Uri): String {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        val label = extractFolderLabel(uri)
        configStore.update { it.copy(safTreeUri = uri.toString(), safFolderLabel = label) }
        return label
    }

    fun clearSafFolder() {
        val old = configStore.current().safTreeUri
        if (!old.isNullOrBlank()) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags)
            }
        }
        configStore.update { it.copy(safTreeUri = null, safFolderLabel = null) }
    }

    /** 「立即备份」按钮 / 每日 DailyGuardWorker 入口：受「每日自动备份」开关控制（force=true 跳过）。 */
    suspend fun runAutoBackup(force: Boolean = false): AutoBackupRunResult = withContext(io) {
        val config = configStore.current()
        if (!force && !config.enabled) {
            return@withContext AutoBackupRunResult(ok = false, summary = "自动备份未开启")
        }
        runBackupOnce()
    }

    /** 「改动即备份」入口（AutoBackupScheduler 调用）：常开，只看是否配了备份目标，与每日开关无关。 */
    suspend fun runAutoBackupForChange(): AutoBackupRunResult = withContext(io) {
        runBackupOnce()
    }

    private suspend fun runBackupOnce(): AutoBackupRunResult {
        val config = configStore.current()
        if (!config.hasAnyTarget) {
            val msg = "未设置备份目录或 WebDAV"
            configStore.recordResult(ok = false, status = msg)
            return AutoBackupRunResult(ok = false, summary = msg, hadError = true)
        }
        val counts = backupRepository.localCounts()
        if (counts.isEmpty) {
            return AutoBackupRunResult(ok = true, summary = "本机暂无数据，跳过自动备份")
        }

        val password = config.encryptionPassword.ifBlank { null }
        val encrypted = password != null
        val fileName = backupRepository.autoBackupFileName(encrypted)
        val (bytes, _) = try {
            backupRepository.buildBackupBytes(password)
        } catch (e: Exception) {
            val msg = "生成备份失败：${e.message ?: "未知错误"}"
            configStore.recordResult(ok = false, status = msg)
            return AutoBackupRunResult(ok = false, summary = msg, hadError = true)
        }

        val parts = ArrayList<String>()
        var safOk = false
        var webDavOk = false
        var hadError = false

        if (config.hasSafTarget) {
            try {
                writeToSafFolder(Uri.parse(config.safTreeUri!!), fileName, bytes, encrypted)
                safOk = true
                parts.add("目录成功")
            } catch (e: Exception) {
                hadError = true
                parts.add("目录失败：${e.message ?: "无权限"}")
            }
        }

        if (config.hasWebDavTarget) {
            try {
                webDavClient.uploadBackup(config, fileName, bytes)
                pruneWebDav(config)
                webDavOk = true
                parts.add("WebDAV 成功")
            } catch (e: Exception) {
                hadError = true
                parts.add("WebDAV 失败：${e.message ?: "网络异常"}")
            }
        }

        val anyOk = safOk || webDavOk
        val now = System.currentTimeMillis()
        val status = parts.joinToString(" · ") + if (encrypted) "（已加密）" else "（明文）"
        configStore.recordResult(ok = anyOk && !hadError, status = status, timestamp = if (anyOk) now else null)
        if (anyOk) {
            runCatching { settingsRepository.markBackedUp(now) }
        }
        return AutoBackupRunResult(
            ok = anyOk,
            summary = status,
            safSaved = safOk,
            webDavUploaded = webDavOk,
            hadError = hadError,
        )
    }

    suspend fun listWebDavBackups(): List<RemoteBackupFile> = withContext(io) {
        val config = configStore.current()
        if (!config.hasWebDavTarget) {
            throw BackupException("请先填写并保存 WebDAV 配置", BackupException.Code.IO)
        }
        webDavClient.listBackups(config)
    }

    suspend fun downloadWebDavPreview(fileName: String, password: String?): BackupPreview = withContext(io) {
        val config = configStore.current()
        val text = webDavClient.downloadBackup(config, fileName)
        backupRepository.parse(text, password)
    }

    private fun writeToSafFolder(treeUri: Uri, fileName: String, bytes: ByteArray, encrypted: Boolean) {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val mime = if (encrypted) "application/octet-stream" else "application/json"
        val created = DocumentsContract.createDocument(context.contentResolver, parentUri, mime, fileName)
            ?: throw BackupException("无法在所选目录创建文件（可能授权已失效）", BackupException.Code.IO)
        val out = context.contentResolver.openOutputStream(created)
            ?: throw BackupException("无法打开目录输出流", BackupException.Code.IO)
        out.use { it.write(bytes) }
        pruneSafFolder(treeUri)
    }

    private fun pruneSafFolder(treeUri: Uri) {
        runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            )
            val nameToDocId = LinkedHashMap<String, String>()
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx) ?: continue
                    val id = cursor.getString(idIdx) ?: continue
                    nameToDocId[name] = id
                }
            }
            val toDelete = WebDavClient.selectAutoBackupsToPrune(nameToDocId.keys.toList(), MAX_KEEP_AUTO_BACKUPS)
            toDelete.forEach { name ->
                val id = nameToDocId[name] ?: return@forEach
                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            }
        }
    }

    private suspend fun pruneWebDav(config: AutoBackupConfig) {
        runCatching {
            val existing = webDavClient.listBackups(config).map { it.name }
            val toDelete = WebDavClient.selectAutoBackupsToPrune(existing, MAX_KEEP_AUTO_BACKUPS)
            toDelete.forEach { name -> webDavClient.deleteBackup(config, name) }
        }
    }

    private fun extractFolderLabel(uri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        return docId.substringAfter(':', docId).ifBlank { "已选目录" }
    }

    companion object {
        /** 改动即备份开启后，一天内可能产生多份，保留数放宽到 30（手动备份仍绝不动） */
        const val MAX_KEEP_AUTO_BACKUPS = 30
    }
}
