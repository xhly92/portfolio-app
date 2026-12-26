package com.pfapp.portfolio.core.network

import com.pfapp.portfolio.data.api.AiAnalyzeInDto
import com.pfapp.portfolio.data.api.AiAnalyzeOutDto
import retrofit2.http.Body
import retrofit2.http.POST

/**
 * AI 诊断：本地化之后只走**无状态**分析接口 —— 手机端在本地脱下敏（只有比例、收益率、
 * 持仓代码），服务端代调大模型后直接把报告返回，不读也不写任何个人表。
 *
 * 单独一个 Retrofit 实例（读超时 75s），因为要等大模型返回（5~30s），不能用全局 15s 读超时。
 */
interface AiDiagnosisApi {

    @POST("api/v1/ai-diagnosis/analyze")
    suspend fun analyze(@Body body: AiAnalyzeInDto): AiAnalyzeOutDto
}