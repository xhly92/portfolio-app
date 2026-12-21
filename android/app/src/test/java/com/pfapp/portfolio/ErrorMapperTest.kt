package com.pfapp.portfolio

import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.ErrorMapper
import com.pfapp.portfolio.core.network.userMessage
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

class ErrorMapperTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun httpException(code: Int, body: String = ""): HttpException =
        HttpException(Response.error<Any>(code, body.toResponseBody("application/json".toMediaType())))

    @Test
    fun unauthorized_hasFixedMessage() {
        val e = ErrorMapper.from(httpException(401, """{"detail":"未授权"}"""), json)
        assertEquals(AppError.Unauthorized, e)
        assertTrue(e.userMessage().contains("Token"))
    }

    @Test
    fun notFound_readsChineseDetail() {
        val e = ErrorMapper.from(httpException(404, """{"detail":"组合不存在"}"""), json)
        assertEquals(AppError.NotFound("组合不存在"), e)
        assertEquals("组合不存在", e.userMessage())
    }

    @Test
    fun notFound_withoutBody_fallsBack() {
        val e = ErrorMapper.from(httpException(404), json)
        assertEquals(AppError.NotFound("资源不存在"), e)
    }

    @Test
    fun validation_readsFastApiErrorArray() {
        val body = """{"detail":[{"loc":["body","quantity"],"msg":"输入应大于 0","type":"value_error"},{"loc":["body","avg_cost"],"msg":"字段必填","type":"missing"}]}"""
        val e = ErrorMapper.from(httpException(422, body), json)
        assertEquals(AppError.Validation("quantity: 输入应大于 0；avg_cost: 字段必填"), e)
    }

    @Test
    fun validation_stripsBodyPrefixInLoc() {
        val body = """{"detail":[{"loc":["body"],"msg":"请求体格式错误","type":"value_error"}]}"""
        val e = ErrorMapper.from(httpException(422, body), json)
        assertEquals(AppError.Validation("请求体格式错误"), e)
    }

    @Test
    fun serverError_withEmptyBody_keepsCode() {
        val e = ErrorMapper.from(httpException(500), json)
        assertEquals(AppError.Server("服务器错误（500）"), e)
    }

    @Test
    fun serverError_withDetail_usesDetail() {
        val e = ErrorMapper.from(httpException(502, """{"detail":"行情源不可用"}"""), json)
        assertEquals(AppError.Server("行情源不可用"), e)
    }

    @Test
    fun ioException_mapsToNetwork() {
        val e = ErrorMapper.from(IOException("timeout"), json)
        assertEquals(AppError.Network, e)
        assertTrue(e.userMessage().contains("网络"))
    }

    @Test
    fun unknownException_mapsToUnknown() {
        val e = ErrorMapper.from(IllegalStateException("boom"), json)
        assertEquals(AppError.Unknown("boom"), e)
        assertEquals("boom", e.userMessage())
        assertEquals("发生未知错误", AppError.Unknown(null).userMessage())
    }

    @Test
    fun parseDetail_handlesBlankAndInvalidJson() {
        assertNull(ErrorMapper.parseDetail("", json))
        assertNull(ErrorMapper.parseDetail("not json", json))
        assertNull(ErrorMapper.parseDetail("""{"other":1}""", json))
        assertEquals("接口错误", ErrorMapper.parseDetail("""{"detail":"接口错误"}""", json))
    }
}