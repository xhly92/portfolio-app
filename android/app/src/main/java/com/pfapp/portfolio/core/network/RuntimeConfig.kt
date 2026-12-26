package com.pfapp.portfolio.core.network

import com.pfapp.portfolio.BuildConfig
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 内置连接配置：地址与访问凭证在打包时写进 BuildConfig，装好即用，用户不需要在界面里填写。
 * - 地址见 `app/build.gradle.kts` 的 `API_BASE_URL`（默认指向已部署后端，可用 local.properties 的
 *   `pf.apiBaseUrl` 覆盖成本机/局域网地址调试）
 * - Token 见 `API_TOKEN`（构建机 local.properties 的 `pf.apiToken` 或环境变量 `PF_API_TOKEN`，不入库）
 */
object BuiltInConnection {
    private val PLACEHOLDER: HttpUrl = "http://localhost/".toHttpUrl()

    /** 归一化后的后端地址文本（空串表示构建时没配） */
    val baseUrlText: String = BuildConfig.API_BASE_URL.trim().let { raw ->
        if (raw.isEmpty()) "" else normalizeBaseUrl(raw) ?: ""
    }

    val baseUrl: HttpUrl = baseUrlText.toHttpUrlOrNull() ?: PLACEHOLDER

    /** 内置 Token；为空表示构建时未注入，界面会提示「服务未配置」 */
    val token: String? = BuildConfig.API_TOKEN.trim().ifBlank { null }

    val hasToken: Boolean get() = token != null

    /** 展示用：去掉末尾 "/" 的地址 */
    val displayUrl: String get() = baseUrlText.removeSuffix("/")
}

/** 运行时的连接配置：默认取内置值（设置页已不再提供修改入口），OkHttp 拦截器只读这里，不做 IO */
@Singleton
class RuntimeConfig @Inject constructor() {
    @Volatile
    var baseUrl: HttpUrl = BuiltInConnection.baseUrl

    @Volatile
    var token: String? = BuiltInConnection.token
}

/** 把 Retrofit 占位 host 重写成内置的后端地址（只改 scheme/host/port，路径原样保留） */
@Singleton
class DynamicBaseUrlInterceptor @Inject constructor(private val runtime: RuntimeConfig) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val base = runtime.baseUrl
        val url = request.url.newBuilder()
            .scheme(base.scheme)
            .host(base.host)
            .port(base.port)
            .build()
        return chain.proceed(request.newBuilder().url(url).build())
    }
}

/** 统一加 Authorization: Bearer <token>；/healthz 不加。Token 为构建期内置（[RuntimeConfig.token]）。 */
@Singleton
class AuthInterceptor @Inject constructor(
    private val runtime: RuntimeConfig,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = runtime.token
        if (token.isNullOrBlank() || request.url.encodedPath == "/healthz") {
            return chain.proceed(request)
        }
        return chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
    }
}

/** 归一化服务器地址：去空白、补 scheme、补结尾 "/"；无法解析返回 null */
fun normalizeBaseUrl(raw: String): String? {
    var t = raw.trim()
    if (t.isEmpty()) return null
    if (!t.startsWith("http://", ignoreCase = true) && !t.startsWith("https://", ignoreCase = true)) {
        t = "http://$t"
    }
    if (!t.endsWith("/")) t += "/"
    val url = t.toHttpUrlOrNull() ?: return null
    if (url.host.isBlank()) return null
    return url.toString()
}