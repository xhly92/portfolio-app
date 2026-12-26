package com.pfapp.portfolio.core.network

import com.pfapp.portfolio.data.api.AssetDetailOutDto
import com.pfapp.portfolio.data.api.AssetSearchOutDto
import com.pfapp.portfolio.data.api.FeedOutDto
import com.pfapp.portfolio.data.api.FamilyAssetItemDto
import com.pfapp.portfolio.data.api.FamilyAssetItemOutDto
import com.pfapp.portfolio.data.api.FamilyAssetSnapshotListOutDto
import com.pfapp.portfolio.data.api.MonthlyChangesOutDto
import com.pfapp.portfolio.data.api.NetWorthBackfillOutDto
import com.pfapp.portfolio.data.api.NetWorthBackfillRequestDto
import com.pfapp.portfolio.data.api.NetWorthSeriesOutDto
import com.pfapp.portfolio.data.api.FamilyAssetSummaryOutDto
import com.pfapp.portfolio.data.api.InsightsOutDto
import com.pfapp.portfolio.data.api.PortfolioListOutDto
import com.pfapp.portfolio.data.api.AssetSectorUpdateDto
import com.pfapp.portfolio.data.api.ContentFeedInDto
import com.pfapp.portfolio.data.api.HoldingCreateDto
import com.pfapp.portfolio.data.api.HoldingMutationOutDto
import com.pfapp.portfolio.data.api.HoldingUpdateDto
import com.pfapp.portfolio.data.api.MarketRefreshOutDto
import com.pfapp.portfolio.data.api.MarketRefreshRequestDto
import com.pfapp.portfolio.data.api.MarketStatusOutDto
import com.pfapp.portfolio.data.api.OverviewOutDto
import com.pfapp.portfolio.data.api.PerformanceCurveOutDto
import com.pfapp.portfolio.data.api.PortfolioCreateDto
import com.pfapp.portfolio.data.api.PortfolioOutDto
import com.pfapp.portfolio.data.api.PortfolioSummaryOutDto
import com.pfapp.portfolio.data.api.PortfolioUpdateDto
import com.pfapp.portfolio.data.api.SnapshotListOutDto
import com.pfapp.portfolio.data.api.SnapshotPointOutDto
import com.pfapp.portfolio.data.api.TranslateRequestDto
import com.pfapp.portfolio.data.api.TranslateResponseDto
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

    // 收益走势曲线（日/周/月/年；portfolio_id 传 null 表示全部资产）
    @GET("api/v1/portfolios/performance/curve")
    suspend fun performanceCurve(
        @Query("range") range: String,
        @Query("portfolio_id") portfolioId: String?,
        @Query("currency") currency: String?,
    ): PerformanceCurveOutDto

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

    // ---------- 资讯 / 评级 / 分红 / 动态流 ----------

    /** 单标的洞察：新闻、评级趋势与评级动作、分红、风险提示 */
    @GET("api/v1/assets/{symbolKey}/insights")
    suspend fun assetInsights(@Path("symbolKey") symbolKey: String): InsightsOutDto


    /** 无状态动态流：只上传前 N 大重仓的 symbol_key，服务端不碰任何个人数据 */
    @POST("api/v1/content/feed")
    suspend fun contentFeed(@Body body: ContentFeedInDto): FeedOutDto

    /** 文章页整页翻译：批量把英文文本译成中文（后端统一走资讯翻译词表与缓存） */
    @POST("api/v1/translate")
    suspend fun translate(@Body body: TranslateRequestDto): TranslateResponseDto

    // ---------- 家庭资产 ----------

    @GET("api/v1/family-assets/summary")
    suspend fun familyAssetSummary(): FamilyAssetSummaryOutDto

    @POST("api/v1/family-assets/items")
    suspend fun createFamilyAssetItem(@Body body: FamilyAssetItemDto): FamilyAssetItemOutDto

    @PUT("api/v1/family-assets/items/{id}")
    suspend fun updateFamilyAssetItem(@Path("id") id: String, @Body body: FamilyAssetItemDto): FamilyAssetItemOutDto

    @DELETE("api/v1/family-assets/items/{id}")
    suspend fun deleteFamilyAssetItem(@Path("id") id: String)

    @GET("api/v1/family-assets/snapshots")
    suspend fun familyAssetSnapshots(@Query("limit") limit: Int = 24): FamilyAssetSnapshotListOutDto

    /** 补写「今天」的净资产点位（打开时间轴时调用，幂等） */
    @POST("api/v1/family-assets/networth-snapshot")
    suspend fun familyNetWorthTodaySnapshot(): NetWorthBackfillOutDto

    /** 净资产时间轴：range = 1M / 3M / 6M / 1Y / ALL */
    @GET("api/v1/family-assets/networth-series")
    suspend fun familyNetWorthSeries(@Query("range") range: String = "6M"): NetWorthSeriesOutDto

    @GET("api/v1/family-assets/monthly-changes")
    suspend fun familyMonthlyChanges(@Query("months") months: Int = 12): MonthlyChangesOutDto

    @POST("api/v1/family-assets/networth-backfill")
    suspend fun familyNetWorthBackfill(@Body body: NetWorthBackfillRequestDto): NetWorthBackfillOutDto

    @DELETE("api/v1/family-assets/networth-series/{date}")
    suspend fun familyNetWorthDeletePoint(@Path("date") date: String)

    // ---------- 本地化：一次性迁移导出 ----------

    /** 后端把全部个人表打包成备份 JSON（Schema v1），用于迁入手机本地（后端 v2.8.0+）。 */
    @GET("api/v1/backup/export")
    suspend fun exportBackup(): okhttp3.ResponseBody
}
