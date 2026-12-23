package com.pfapp.portfolio.core.network

import com.pfapp.portfolio.data.api.AiDiagnosisGenerateInDto
import com.pfapp.portfolio.data.api.AiDiagnosisStateOutDto
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

/**
 * AI 诊断两条接口。单独一个 Retrofit 实例（读超时 75s），因为生成要等大模型返回（5~30s），
 * 不能用全局的 15s 读超时。
 */
interface AiDiagnosisApi {

    /** 读状态与当前报告（不消耗每日次数） */
    @GET("api/v1/ai-diagnosis")
    suspend fun state(@Query("portfolio_id") portfolioId: String?): AiDiagnosisStateOutDto

    /** 生成诊断（同结构缓存命中不扣次数；force=true 强制重写并扣次数） */
    @POST("api/v1/ai-diagnosis")
    suspend fun generate(@Body body: AiDiagnosisGenerateInDto): AiDiagnosisStateOutDto
}