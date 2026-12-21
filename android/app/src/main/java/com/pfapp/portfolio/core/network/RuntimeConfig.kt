package com.pfapp.portfolio.core.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Singleton

/** 运行时可变的连接配置：设置页修改后立即生效，OkHttp 拦截器只读这里，不做 IO */
@Singleton
class RuntimeConfig @Inject constructor() {
    @Volatile
    var baseUrl: HttpUrl = PLACEHOLDER_BASE_URL

    @Volatile
    var token: String? = null

    companion object {
        val PLACEHOLDER_BASE_URL: HttpUrl = "http://localhost/".toHttpUrl()
    }
}

/** 把 Retrofit 占位 host 重写成用户配置的服务器地址（只改 scheme/host/port，路径原样保留） */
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

/** 统一加 Authorization: Bearer <token>；/healthz 不加 */
@Singleton
class AuthInterceptor @Inject constructor(private val runtime: RuntimeConfig) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = runtime.token
        if (token.isNullOrBlank() || request.url.encodedPath == "/healthz") {
            return chain.proceed(request)
        }
        return chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
    }
}

/** 归一化用户输入的服务器地址：去空白、补 scheme、补结尾 "/"；无法解析返回 null */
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