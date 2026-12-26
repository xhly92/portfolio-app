package com.pfapp.portfolio.data.backup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest

/** 备份文件可能有问题的统一异常（UI 直接展示 message）。 */
class BackupException(message: String, val code: Code) : Exception(message) {
    enum class Code { BAD_FORMAT, UNSUPPORTED_VERSION, CHECKSUM_MISMATCH, PASSWORD_REQUIRED, DECRYPT_FAILED, EMPTY, IO }
}

/**
 * 备份 JSON 的编解码与 sha256 校验。
 *
 * 校验值算法必须与后端 `services/backup_service.py::checksum_of` 完全一致：
 * 对 `data` 段做「键排序 + 无空白 + UTF-8」的规范化 JSON，再取 sha256 十六进制。
 * 因此这里用 JsonElement 树做规范化，而不是把对象重新序列化（避免默认值/字段顺序差异）。
 */
object BackupSerializer {

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val compact: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(file: BackupFile): String = json.encodeToString(BackupFile.serializer(), withChecksum(file))

    fun encodeCompact(file: BackupFile): String = compact.encodeToString(BackupFile.serializer(), file)

    /** 补上/覆盖 checksum 字段（依据 data 段计算）。 */
    fun withChecksum(file: BackupFile): BackupFile {
        val dataJson = json.encodeToJsonElement(BackupData.serializer(), file.data)
        return file.copy(checksum = sha256Of(dataJson))
    }

    fun parse(text: String): BackupFile {
        val file = try {
            json.decodeFromString(BackupFile.serializer(), text)
        } catch (e: Exception) {
            throw BackupException("备份文件解析失败：不是有效的备份 JSON", BackupException.Code.BAD_FORMAT)
        }
        if (file.format != BackupSchema.FORMAT) {
            throw BackupException("不是本 App 的备份文件（format=${file.format}）", BackupException.Code.BAD_FORMAT)
        }
        if (file.schemaVersion !in 1..BackupSchema.SCHEMA_VERSION) {
            throw BackupException(
                "备份版本 v${file.schemaVersion} 高于当前 App 支持的 v${BackupSchema.SCHEMA_VERSION}，请升级 App",
                BackupException.Code.UNSUPPORTED_VERSION,
            )
        }
        return file
    }

    /**
     * 校验文件内 checksum 是否与 data 段匹配。
     * 返回 null 表示文件里没有 checksum（老文件/手工构造），由调用方决定是否放行。
     */
    fun verifyChecksum(text: String): Boolean? {
        val root = try {
            json.parseToJsonElement(text) as? JsonObject ?: return null
        } catch (e: Exception) {
            throw BackupException("备份文件解析失败：不是有效的备份 JSON", BackupException.Code.BAD_FORMAT)
        }
        val expected = (root["checksum"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val data = root["data"] ?: return null
        return expected == sha256Of(data)
    }

    fun sha256Of(data: BackupData): String =
        sha256Of(json.encodeToJsonElement(BackupData.serializer(), data))

    fun sha256Of(element: JsonElement): String {
        val text = canonical(element)
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return "sha256:" + digest.joinToString("") { "%02x".format(it) }
    }

    /** 规范化 JSON：对象键排序、无空白、字符串转义规则与 Python json.dumps 对齐。 */
    fun canonical(element: JsonElement): String {
        val sb = StringBuilder()
        write(element, sb)
        return sb.toString()
    }

    private fun write(element: JsonElement, sb: StringBuilder) {
        when (element) {
            is JsonObject -> {
                sb.append('{')
                element.keys.sorted().forEachIndexed { index, key ->
                    if (index > 0) sb.append(',')
                    writeString(key, sb)
                    sb.append(':')
                    write(element.getValue(key), sb)
                }
                sb.append('}')
            }

            is JsonArray -> {
                sb.append('[')
                element.forEachIndexed { index, item ->
                    if (index > 0) sb.append(',')
                    write(item, sb)
                }
                sb.append(']')
            }

            is JsonPrimitive -> {
                if (element is JsonNull) {
                    sb.append("null")
                } else if (element.isString) {
                    writeString(element.content, sb)
                } else {
                    sb.append(element.content)
                }
            }

            else -> sb.append("null")
        }
    }

    private fun writeString(value: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (ch.code < 0x20) sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
            }
        }
        sb.append('"')
    }
}