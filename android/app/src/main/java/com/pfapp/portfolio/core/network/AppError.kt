package com.pfapp.portfolio.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import retrofit2.HttpException
import java.io.IOException

/**
 * 统一的业务异常类型。继承 Exception 以便 repository 直接 `throw e`、ViewModel 用 `catch (e: AppError)`。
 * 只表达“给用户看的错误类别 + 中文文案”，不含敏感信息。
 */
sealed class AppError(message: String? = null) : Exception(message) {
    data object Unauthorized : AppError()
    data class NotFound(override val message: String) : AppError(message)
    data class Validation(override val message: String) : AppError(message)
    data class Server(override val message: String) : AppError(message)
    data object Network : AppError()
    data class Unknown(override val message: String?) : AppError(message)
}

fun AppError.userMessage(): String = when (this) {
    AppError.Unauthorized -> "鉴权失败：内置访问凭证与服务器不一致，需要重新打包安装"
    is AppError.NotFound -> message
    is AppError.Validation -> message
    is AppError.Server -> message
    AppError.Network -> "网络不可用，请检查网络连接"
    is AppError.Unknown -> message ?: "发生未知错误"
}

object ErrorMapper {

    fun from(t: Throwable, json: Json): AppError {
        // 页面退出 / 切 Tab 时协程被取消，OkHttp 会抛 IOException("Canceled") 之类的取消异常，
        // 这不是网络故障：原样往上抛，别翻译成「网络不可用，请检查网络连接」。
        if (t is CancellationException) throw t
        return when (t) {
            is AppError -> t
            is HttpException -> fromHttp(t, json)
            is IOException -> AppError.Network
            else -> AppError.Unknown(t.message)
        }
    }

    private fun fromHttp(e: HttpException, json: Json): AppError {
        val code = e.code()
        val detail = readDetail(e, json)
        return when (code) {
            401 -> AppError.Unauthorized
            404 -> AppError.NotFound(detail ?: "资源不存在")
            422 -> AppError.Validation(detail ?: "参数校验失败")
            else -> AppError.Server(detail ?: "服务器错误（$code）")
        }
    }

    /** 解析 {"detail": "中文提示"} 或 {"detail": [{"loc": [...], "msg": "...", "type": "..."}]} */
    fun readDetail(e: HttpException, json: Json): String? {
        val body = runCatching { e.response()?.errorBody()?.string() }.getOrNull() ?: return null
        return parseDetail(body, json)
    }

    fun parseDetail(body: String, json: Json): String? {
        if (body.isBlank()) return null
        val root: JsonElement = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return null
        val detail = (root as? JsonObject)?.get("detail") ?: return null
        return detailToString(detail)
    }

    private fun detailToString(detail: JsonElement): String? = when (detail) {
        is JsonPrimitive -> detail.contentOrNull
        is JsonArray -> detail.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull (el as? JsonPrimitive)?.contentOrNull
            val msg = (obj["msg"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val loc = (obj["loc"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val field = loc?.lastOrNull()
            if (field != null && field != "body" && field != "query" && field != "path") "$field: $msg" else msg
        }.joinToString("；").ifBlank { null }
        is JsonObject -> null
        else -> null
    }
}