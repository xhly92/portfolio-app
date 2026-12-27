package com.pfapp.portfolio.data.backup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.net.URLDecoder
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/** 远端 WebDAV 备份文件元信息。 */
data class RemoteBackupFile(
    val name: String,
    val href: String,
    val sizeBytes: Long,
    val lastModified: String?,
)

/**
 * 轻量级 WebDAV 客户端（零额外依赖，复用 `@Named("external") OkHttpClient`，绝不携带 App 内置 API Token）。
 * 兼容坚果云、Nextcloud、群晖/威联通 NAS、Alist 等标准 WebDAV 服务。
 */
@Singleton
class WebDavClient @Inject constructor(
    @Named("external") private val http: OkHttpClient,
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val binMedia = "application/octet-stream".toMediaType()
    private val xmlMedia = "application/xml; charset=utf-8".toMediaType()

    /** 测试连通性与凭证：对根目录发 PROPFIND Depth 0。 */
    suspend fun testConnection(config: AutoBackupConfig): String = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(config.webDavUrl)
            ?: throw BackupException("WebDAV 地址格式不正确（需以 http:// 或 https:// 开头）", BackupException.Code.IO)
        val auth = Credentials.basic(config.webDavUsername.trim(), config.webDavPassword)
        val req = Request.Builder()
            .url(baseUrl)
            .header("Authorization", auth)
            .header("Depth", "0")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(xmlMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            when (resp.code) {
                200, 207 -> {
                    val dir = normalizeRemoteDir(config.webDavRemoteDir)
                    val warn = if (baseUrl.startsWith("http://", ignoreCase = true)) "（注意：当前为明文 HTTP，建议改用 HTTPS）" else ""
                    "连接成功，远端目录：/$dir$warn"
                }
                401, 403 -> throw BackupException("认证失败（HTTP ${resp.code}），请检查用户名和应用密码", BackupException.Code.IO)
                404 -> throw BackupException("地址不存在（HTTP 404），请检查 WebDAV 地址", BackupException.Code.IO)
                else -> throw BackupException("连接失败（HTTP ${resp.code}）", BackupException.Code.IO)
            }
        }
    }

    /** 幂等创建备份子目录并上传文件。 */
    suspend fun uploadBackup(config: AutoBackupConfig, fileName: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val dirUrl = buildDirUrl(config)
        val auth = Credentials.basic(config.webDavUsername.trim(), config.webDavPassword)
        ensureCollection(dirUrl, auth)
        val targetUrl = dirUrl + fileName
        val media = if (fileName.endsWith(".json", ignoreCase = true)) jsonMedia else binMedia
        val req = Request.Builder()
            .url(targetUrl)
            .header("Authorization", auth)
            .put(bytes.toRequestBody(media))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw BackupException("WebDAV 上传失败（HTTP ${resp.code}）", BackupException.Code.IO)
            }
        }
    }

    /** 列出远端目录下的备份文件（按文件名倒序，最新的在前）。 */
    suspend fun listBackups(config: AutoBackupConfig): List<RemoteBackupFile> = withContext(Dispatchers.IO) {
        val dirUrl = buildDirUrl(config)
        val auth = Credentials.basic(config.webDavUsername.trim(), config.webDavPassword)
        val req = Request.Builder()
            .url(dirUrl)
            .header("Authorization", auth)
            .header("Depth", "1")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(xmlMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 404) return@withContext emptyList()
            if (resp.code == 401 || resp.code == 403) {
                throw BackupException("WebDAV 认证失败（HTTP ${resp.code}）", BackupException.Code.IO)
            }
            if (resp.code != 200 && resp.code != 207) {
                throw BackupException("获取 WebDAV 备份列表失败（HTTP ${resp.code}）", BackupException.Code.IO)
            }
            val xml = resp.body?.string().orEmpty()
            parsePropfindBackupList(xml)
        }
    }

    /** 下载指定备份文件内容（UTF-8 文本）。 */
    suspend fun downloadBackup(config: AutoBackupConfig, fileName: String): String = withContext(Dispatchers.IO) {
        val targetUrl = buildDirUrl(config) + fileName
        val auth = Credentials.basic(config.webDavUsername.trim(), config.webDavPassword)
        val req = Request.Builder()
            .url(targetUrl)
            .header("Authorization", auth)
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw BackupException("WebDAV 下载失败（HTTP ${resp.code}）", BackupException.Code.IO)
            }
            resp.body?.string() ?: throw BackupException("下载到的备份内容为空", BackupException.Code.EMPTY)
        }
    }

    /** 删除远端文件（滚动清理旧自动备份用）。 */
    suspend fun deleteBackup(config: AutoBackupConfig, fileName: String) = withContext(Dispatchers.IO) {
        val targetUrl = buildDirUrl(config) + fileName
        val auth = Credentials.basic(config.webDavUsername.trim(), config.webDavPassword)
        val req = Request.Builder()
            .url(targetUrl)
            .header("Authorization", auth)
            .delete()
            .build()
        http.newCall(req).execute().use {
            // 204/200/404 均视为已不存在，不抛错以免影响备份主流程
        }
    }

    private fun ensureCollection(dirUrl: String, auth: String) {
        val req = Request.Builder()
            .url(dirUrl)
            .header("Authorization", auth)
            .method("MKCOL", ByteArray(0).toRequestBody(null))
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                // 201 Created / 405 Method Not Allowed（目录已存在）/ 301 / 200 都可继续
                resp.code
            }
        }
    }

    private fun buildDirUrl(config: AutoBackupConfig): String {
        val baseUrl = normalizeBaseUrl(config.webDavUrl)
            ?: throw BackupException("WebDAV 地址格式不正确", BackupException.Code.IO)
        val dir = normalizeRemoteDir(config.webDavRemoteDir)
        return if (dir.isEmpty()) baseUrl else "$baseUrl$dir/"
    }

    companion object {
        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8" ?><propfind xmlns="DAV:"><prop><displayname/><getcontentlength/><getlastmodified/><resourcetype/></prop></propfind>"""

        private val RESPONSE_BLOCK = Regex("<(?:[a-zA-Z0-9_-]+:)?response\\b[^>]*>(.*?)</(?:[a-zA-Z0-9_-]+:)?response>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val HREF_TAG = Regex("<(?:[a-zA-Z0-9_-]+:)?href[^>]*>(.*?)</(?:[a-zA-Z0-9_-]+:)?href>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val LEN_TAG = Regex("<(?:[a-zA-Z0-9_-]+:)?getcontentlength[^>]*>(.*?)</(?:[a-zA-Z0-9_-]+:)?getcontentlength>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val MOD_TAG = Regex("<(?:[a-zA-Z0-9_-]+:)?getlastmodified[^>]*>(.*?)</(?:[a-zA-Z0-9_-]+:)?getlastmodified>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val BACKUP_FILE_NAME = Regex("^portfolio-(?:auto|backup|manual)-.+\\.(?:pfbackup|json)$", RegexOption.IGNORE_CASE)

        fun normalizeBaseUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
                return null
            }
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            if (uri.host.isNullOrBlank()) return null
            return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
        }

        fun normalizeRemoteDir(raw: String): String =
            raw.trim().trim('/').replace(Regex("/+"), "/")

        /** 纯函数：从 WebDAV PROPFIND XML 响应里提取备份文件列表（最新在前）。 */
        fun parsePropfindBackupList(xml: String): List<RemoteBackupFile> {
            if (xml.isBlank()) return emptyList()
            val files = ArrayList<RemoteBackupFile>()
            RESPONSE_BLOCK.findAll(xml).forEach { match ->
                val block = match.groupValues[1]
                val href = HREF_TAG.find(block)?.groupValues?.get(1)?.trim() ?: return@forEach
                if (href.endsWith("/")) return@forEach
                val rawName = href.substringAfterLast('/')
                val name = runCatching { URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName)
                if (!BACKUP_FILE_NAME.matches(name)) return@forEach
                val size = LEN_TAG.find(block)?.groupValues?.get(1)?.trim()?.toLongOrNull() ?: 0L
                val modified = MOD_TAG.find(block)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                files.add(RemoteBackupFile(name = name, href = href, sizeBytes = size, lastModified = modified))
            }
            return files.sortedByDescending { it.name }
        }

        /** 纯函数：从一批文件名里挑出需要清理的旧自动备份（只动 `portfolio-auto-*`，绝不删手动备份）。 */
        fun selectAutoBackupsToPrune(names: List<String>, keepLatest: Int): List<String> {
            val autoOnly = names.filter { it.startsWith("portfolio-auto-", ignoreCase = true) }.sortedDescending()
            return if (autoOnly.size <= keepLatest) emptyList() else autoOnly.drop(keepLatest)
        }
    }
}
