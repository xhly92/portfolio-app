package com.pfapp.portfolio.core.network

import com.pfapp.portfolio.data.api.AssetDetailOutDto
import com.pfapp.portfolio.data.api.AssetSearchOutDto
import com.pfapp.portfolio.data.api.PortfolioListOutDto
import com.pfapp.portfolio.data.api.AssetSectorUpdateDto
import com.pfapp.portfolio.data.api.HoldingCreateDto
import com.pfapp.portfolio.data.api.HoldingMutationOutDto
import com.pfapp.portfolio.data.api.HoldingUpdateDto
import com.pfapp.portfolio.data.api.MarketRefreshOutDto
import com.pfapp.portfolio.data.api.MarketRefreshRequestDto
import com.pfapp.portfolio.data.api.MarketStatusOutDto
import com.pfapp.portfolio.data.api.OverviewOutDto
import com.pfapp.portfolio.data.api.PortfolioCreateDto
import com.pfapp.portfolio.data.api.PortfolioOutDto
import com.pfapp.portfolio.data.api.PortfolioSummaryOutDto
import com.pfapp.portfolio.data.api.PortfolioUpdateDto
import com.pfapp.portfolio.data.api.SnapshotListOutDto
import com.pfapp.portfolio.data.api.SnapshotPointOutDto
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * 后端 v1.0.0 全部 18 个接口（见 docs/openapi.json）。
 * baseUrl 固定为占位 http://localhost/，真实地址由 DynamicBaseUrlInterceptor 重写。
 */
interface PortfolioApi {

    // 0 健康检查（免鉴权）
    @GET("healthz")
    suspend fun healthz(): Map<String, String>

    // 1-2 组合
    @GET("api/v1/portfolios")
    suspend fun listPortfolios(@Query("currency") currency: String): PortfolioListOutDto

    @POST("api/v1/portfolios")
    suspend fun createPortfolio(@Body body: PortfolioCreateDto): PortfolioOutDto

    // 3 全部资产聚合视图
    @GET("api/v1/portfolios/overview")
    suspend fun overview(@Query("currency") currency: String): OverviewOutDto

    // 4-5 改 / 删组合
    @PATCH("api/v1/portfolios/{id}")
    suspend fun updatePortfolio(@Path("id") id: String, @Body body: PortfolioUpdateDto): PortfolioOutDto

    @DELETE("api/v1/portfolios/{id}")
    suspend fun deletePortfolio(@Path("id") id: String)

    // 6-7 单组合汇总 / 强制刷新
    @GET("api/v1/portfolios/{id}/summary")
    suspend fun summary(@Path("id") id: String, @Query("currency") currency: String?): PortfolioSummaryOutDto

    @POST("api/v1/portfolios/{id}/refresh")
    suspend fun refreshPortfolio(@Path("id") id: String, @Query("currency") currency: String?): PortfolioSummaryOutDto

    // 8-9 快照
    @GET("api/v1/portfolios/{id}/snapshots")
    suspend fun snapshots(
        @Path("id") id: String,
        @Query("days") days: Int,
        @Query("currency") currency: String?,
    ): SnapshotListOutDto

    @POST("api/v1/portfolios/{id}/snapshots")
    suspend fun createSnapshot(@Path("id") id: String): SnapshotPointOutDto

    // 10-12 持仓
    @POST("api/v1/portfolios/{id}/holdings")
    suspend fun addHolding(@Path("id") portfolioId: String, @Body body: HoldingCreateDto): HoldingMutationOutDto

    @PUT("api/v1/portfolios/{id}/holdings/{hid}")
    suspend fun updateHolding(
        @Path("id") portfolioId: String,
        @Path("hid") holdingId: String,
        @Body body: HoldingUpdateDto,
    ): HoldingMutationOutDto

    @DELETE("api/v1/portfolios/{id}/holdings/{hid}")
    suspend fun deleteHolding(@Path("id") portfolioId: String, @Path("hid") holdingId: String)

    // 13-15 标的
    @GET("api/v1/assets/search")
    suspend fun searchAssets(
        @Query("q") q: String,
        @Query("limit") limit: Int = 20,
        @Query("with_quote") withQuote: Boolean = true,
    ): AssetSearchOutDto

    @GET("api/v1/assets/{symbolKey}")
    suspend fun assetDetail(@Path("symbolKey") symbolKey: String): AssetDetailOutDto

    @PATCH("api/v1/assets/{symbolKey}")
    suspend fun patchAssetSector(
        @Path("symbolKey") symbolKey: String,
        @Body body: AssetSectorUpdateDto,
    ): AssetDetailOutDto

    // 16-17 市场
    @GET("api/v1/market/status")
    suspend fun marketStatus(): MarketStatusOutDto

    @POST("api/v1/market/refresh")
    suspend fun refreshMarket(@Body body: MarketRefreshRequestDto = MarketRefreshRequestDto()): MarketRefreshOutDto
}