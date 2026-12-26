package com.pfapp.portfolio.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// 与 docs/openapi.json 的 schema 同名；字段给默认值以容忍后端新增/省略字段。
// 所有数值字段在 JSON 里都是字符串，这里保持 String，由 DtoMappers 统一转 BigDecimal。

@Serializable
data class FxDto(
    @SerialName("usd_cny") val usdCny: String = "0",
    val date: String = "",
    val source: String = "",
)

@Serializable
data class MarketStatusItemOutDto(
    val market: String = "",
    val label: String = "",
    @SerialName("is_open") val isOpen: Boolean = false,
)

@Serializable
data class MarketStatusOutDto(
    val fx: FxDto = FxDto(),
    @SerialName("market_status") val marketStatus: List<MarketStatusItemOutDto> = emptyList(),
    @SerialName("server_time") val serverTime: String? = null,
)

@Serializable
data class TodayPnlOutDto(
    val market: String = "",
    val label: String = "",
    val currency: String = "USD",
    val amount: String = "0",
    @SerialName("amount_display") val amountDisplay: String = "0",
    val pct: String = "0",
)

@Serializable
data class WarningOutDto(
    val code: String = "",
    val level: String = "yellow",
    val title: String = "",
    val message: String = "",
    val symbols: List<String> = emptyList(),
    val deducted: Int = 0,
)

@Serializable
data class HealthOutDto(
    val score: Int? = null,
    val grade: String? = null,
    @SerialName("grade_label") val gradeLabel: String? = null,
    val warnings: List<WarningOutDto> = emptyList(),
)

@Serializable
data class AllocationItemOutDto(
    val key: String = "",
    val label: String = "",
    val weight: String = "0",
    val value: String = "0",
    @SerialName("is_open") val isOpen: Boolean? = null,
)

@Serializable
data class AllocationOutDto(
    @SerialName("by_asset_type") val byAssetType: List<AllocationItemOutDto> = emptyList(),
    @SerialName("by_market") val byMarket: List<AllocationItemOutDto> = emptyList(),
    @SerialName("by_currency") val byCurrency: List<AllocationItemOutDto> = emptyList(),
    @SerialName("by_sector") val bySector: List<AllocationItemOutDto> = emptyList(),
)

@Serializable
data class HoldingViewDto(
    val id: String? = null,
    @SerialName("symbol_key") val symbolKey: String = "",
    val symbol: String = "",
    val market: String = "",
    @SerialName("asset_type") val assetType: String = "STOCK",
    val name: String = "",
    val currency: String = "USD",
    val sector: String? = null,
    val quantity: String = "0",
    @SerialName("avg_cost") val avgCost: String = "0",
    @SerialName("last_price") val lastPrice: String = "0",
    @SerialName("prev_close") val prevClose: String? = null,
    @SerialName("price_ts") val priceTs: String? = null,
    @SerialName("price_source") val priceSource: String? = null,
    val stale: Boolean = false,
    @SerialName("market_value") val marketValue: String = "0",
    @SerialName("market_value_display") val marketValueDisplay: String = "0",
    val weight: String = "0",
    val pnl: String = "0",
    @SerialName("pnl_display") val pnlDisplay: String = "0",
    @SerialName("pnl_pct") val pnlPct: String = "0",
    @SerialName("today_change") val todayChange: String? = null,
    @SerialName("today_pnl") val todayPnl: String? = null,
    @SerialName("today_pnl_pct") val todayPnlPct: String? = null,
    @SerialName("today_pnl_display") val todayPnlDisplay: String? = null,
    @SerialName("today_contribution_pct") val todayContributionPct: String? = null,
)

@Serializable
data class PortfolioBriefOutDto(
    val id: String = "",
    val name: String = "",
    @SerialName("base_currency") val baseCurrency: String = "CNY",
    @SerialName("holdings_count") val holdingsCount: Int = 0,
    @SerialName("total_value") val totalValue: String = "0",
    @SerialName("total_cost") val totalCost: String = "0",
    @SerialName("total_pnl") val totalPnl: String = "0",
    @SerialName("total_pnl_pct") val totalPnlPct: String = "0",
    @SerialName("realized_pnl") val realizedPnl: String = "0",
    @SerialName("realized_pnl_base") val realizedPnlBase: String = "0",
    @SerialName("today_pnl") val todayPnl: List<TodayPnlOutDto> = emptyList(),
    @SerialName("health_score") val healthScore: Int? = null,
    @SerialName("health_grade") val healthGrade: String? = null,
)

@Serializable
data class PortfolioOutDto(
    val id: String = "",
    val name: String = "",
    @SerialName("base_currency") val baseCurrency: String = "CNY",
    @SerialName("realized_pnl") val realizedPnl: String = "0",
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
data class PortfolioListOutDto(
    @SerialName("display_currency") val displayCurrency: String = "CNY",
    val fx: FxDto = FxDto(),
    val items: List<PortfolioBriefOutDto> = emptyList(),
)

@Serializable
data class OverviewOutDto(
    @SerialName("display_currency") val displayCurrency: String = "USD",
    val fx: FxDto = FxDto(),
    @SerialName("market_status") val marketStatus: List<MarketStatusItemOutDto> = emptyList(),
    @SerialName("total_value") val totalValue: String = "0",
    @SerialName("total_cost") val totalCost: String = "0",
    @SerialName("total_pnl") val totalPnl: String = "0",
    @SerialName("total_pnl_pct") val totalPnlPct: String = "0",
    @SerialName("realized_pnl") val realizedPnl: String = "0",
    @SerialName("prev_value_display") val prevValueDisplay: String = "0",
    @SerialName("today_pnl") val todayPnl: List<TodayPnlOutDto> = emptyList(),
    val health: HealthOutDto = HealthOutDto(),
    val allocation: AllocationOutDto = AllocationOutDto(),
    val holdings: List<HoldingViewDto> = emptyList(),
    val portfolios: List<PortfolioBriefOutDto> = emptyList(),
    @SerialName("generated_at") val generatedAt: String? = null,
)

@Serializable
data class PortfolioSummaryOutDto(
    val portfolio: PortfolioOutDto = PortfolioOutDto(),
    @SerialName("display_currency") val displayCurrency: String = "USD",
    val fx: FxDto = FxDto(),
    @SerialName("market_status") val marketStatus: List<MarketStatusItemOutDto> = emptyList(),
    @SerialName("total_value") val totalValue: String = "0",
    @SerialName("total_cost") val totalCost: String = "0",
    @SerialName("total_pnl") val totalPnl: String = "0",
    @SerialName("total_pnl_pct") val totalPnlPct: String = "0",
    @SerialName("realized_pnl") val realizedPnl: String = "0",
    @SerialName("prev_value_display") val prevValueDisplay: String = "0",
    @SerialName("today_pnl") val todayPnl: List<TodayPnlOutDto> = emptyList(),
    val health: HealthOutDto = HealthOutDto(),
    val allocation: AllocationOutDto = AllocationOutDto(),
    val holdings: List<HoldingViewDto> = emptyList(),
    @SerialName("generated_at") val generatedAt: String? = null,
)

@Serializable
data class SnapshotPointOutDto(
    val date: String = "",
    @SerialName("total_value") val totalValue: String = "0",
    @SerialName("total_cost") val totalCost: String = "0",
    val pnl: String = "0",
    @SerialName("pnl_pct") val pnlPct: String = "0",
)

@Serializable
data class SnapshotListOutDto(
    @SerialName("portfolio_id") val portfolioId: String = "",
    val currency: String = "CNY",
    val points: List<SnapshotPointOutDto> = emptyList(),
)

@Serializable
data class AssetSearchItemOutDto(
    @SerialName("symbol_key") val symbolKey: String = "",
    val symbol: String = "",
    val market: String = "",
    @SerialName("asset_type") val assetType: String = "STOCK",
    val name: String = "",
    val pinyin: String? = null,
    val currency: String = "USD",
    @SerialName("last_price") val lastPrice: String? = null,
    @SerialName("prev_close") val prevClose: String? = null,
    @SerialName("pct_chg") val pctChg: String? = null,
)

@Serializable
data class AssetSearchOutDto(
    val items: List<AssetSearchItemOutDto> = emptyList(),
)

@Serializable
data class AssetDetailOutDto(
    @SerialName("symbol_key") val symbolKey: String = "",
    val symbol: String = "",
    val market: String = "",
    @SerialName("asset_type") val assetType: String = "STOCK",
    val name: String = "",
    val pinyin: String? = null,
    val currency: String = "USD",
    val sector: String? = null,
    @SerialName("sector_source") val sectorSource: String? = null,
    @SerialName("last_price") val lastPrice: String? = null,
    @SerialName("prev_close") val prevClose: String? = null,
    @SerialName("pct_chg") val pctChg: String? = null,
    @SerialName("price_ts") val priceTs: String? = null,
    @SerialName("price_source") val priceSource: String? = null,
    val stale: Boolean = false,
)

@Serializable
data class MarketRefreshOutDto(
    val updated: Int = 0,
    val sources: Map<String, String> = emptyMap(),
    val failed: List<String> = emptyList(),
    @SerialName("fx_updated") val fxUpdated: Boolean = false,
    val fx: FxDto? = null,
)

@Serializable
data class HoldingOutDto(
    val id: String = "",
    @SerialName("portfolio_id") val portfolioId: String = "",
    @SerialName("symbol_key") val symbolKey: String = "",
    val quantity: String = "0",
    @SerialName("avg_cost") val avgCost: String = "0",
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class HoldingMutationOutDto(
    val holding: HoldingOutDto = HoldingOutDto(),
    val merged: Boolean = false,
)

// ---------- 请求体 ----------

@Serializable
data class PortfolioCreateDto(
    val name: String,
    @SerialName("base_currency") val baseCurrency: String? = null,
    @SerialName("realized_pnl") val realizedPnl: String? = null,
)

@Serializable
data class PortfolioUpdateDto(
    val name: String? = null,
    @SerialName("base_currency") val baseCurrency: String? = null,
    @SerialName("realized_pnl") val realizedPnl: String? = null,
)

@Serializable
data class HoldingCreateDto(
    @SerialName("symbol_key") val symbolKey: String,
    val quantity: String,
    @SerialName("avg_cost") val avgCost: String,
)

@Serializable
data class HoldingUpdateDto(
    val quantity: String? = null,
    @SerialName("avg_cost") val avgCost: String? = null,
)

@Serializable
data class MarketRefreshRequestDto(
    @SerialName("portfolio_id") val portfolioId: String? = null,
)

@Serializable
data class AssetSectorUpdateDto(
    val sector: String,
)

// ---------- 资讯 / 评级 / 分红 / 动态流 ----------

@Serializable
data class NewsItemOutDto(
    val id: String = "",
    val kind: String = "news",
    val title: String = "",
    val summary: String? = null,
    val source: String? = null,
    val url: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("symbol_key") val symbolKey: String? = null,
)

@Serializable
data class NewsBlockOutDto(
    val available: Boolean = false,
    val reason: String? = null,
    val source: String? = null,
    val items: List<NewsItemOutDto> = emptyList(),
)

@Serializable
data class RatingPeriodOutDto(
    val period: String = "",
    @SerialName("strong_buy") val strongBuy: Int = 0,
    val buy: Int = 0,
    val hold: Int = 0,
    val sell: Int = 0,
    @SerialName("strong_sell") val strongSell: Int = 0,
)

@Serializable
data class RatingActionOutDto(
    val date: String? = null,
    val firm: String? = null,
    @SerialName("from_grade") val fromGrade: String? = null,
    @SerialName("to_grade") val toGrade: String? = null,
    val action: String = "change",
    val title: String? = null,
    val url: String? = null,
)

@Serializable
data class RatingBlockOutDto(
    val available: Boolean = false,
    val reason: String? = null,
    val source: String? = null,
    val periods: List<RatingPeriodOutDto> = emptyList(),
    val actions: List<RatingActionOutDto> = emptyList(),
)

@Serializable
data class DividendItemOutDto(
    @SerialName("ex_date") val exDate: String? = null,
    @SerialName("pay_date") val payDate: String? = null,
    val amount: String = "0",
)

@Serializable
data class DividendBlockOutDto(
    val available: Boolean = false,
    val reason: String? = null,
    val source: String? = null,
    val currency: String? = null,
    val frequency: String? = null,
    @SerialName("ttm_amount") val ttmAmount: String? = null,
    @SerialName("yield_pct") val yieldPct: String? = null,
    val items: List<DividendItemOutDto> = emptyList(),
)

@Serializable
data class AlertOutDto(
    val code: String = "",
    val level: String = "yellow",
    val title: String = "",
    val message: String = "",
    val symbols: List<String> = emptyList(),
    val source: String = "alert",
)

@Serializable
data class InsightsOutDto(
    @SerialName("symbol_key") val symbolKey: String = "",
    val market: String = "",
    @SerialName("as_of") val asOf: String? = null,
    val news: NewsBlockOutDto = NewsBlockOutDto(),
    val rating: RatingBlockOutDto = RatingBlockOutDto(),
    val dividends: DividendBlockOutDto = DividendBlockOutDto(),
    val warnings: List<AlertOutDto> = emptyList(),
)

@Serializable
data class FeedItemOutDto(
    val id: String = "",
    val kind: String = "news",
    val title: String = "",
    val summary: String? = null,
    val source: String? = null,
    val url: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("symbol_key") val symbolKey: String? = null,
    val level: String? = null,
    val sentiment: SentimentOutDto? = null,
)

/** 新闻情绪（后端本地词表自算）：label = 利多 / 中性 / 利空 */
@Serializable
data class SentimentOutDto(
    val label: String? = null,
    val score: Double? = null,
)

@Serializable
data class FeedOutDto(
    val scope: String = "",
    @SerialName("as_of") val asOf: String? = null,
    val items: List<FeedItemOutDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

// ---------- 文章页整页翻译 ----------

@Serializable
data class TranslateRequestDto(
    val texts: List<String> = emptyList(),
)

@Serializable
data class TranslateResponseDto(
    val translations: List<String> = emptyList(),
)

// ---------- 家庭资产 ----------

@Serializable
data class FamilyAssetItemOutDto(
    val id: String = "",
    val category: String = "",
    val name: String = "",
    val amount: String = "0",
    val currency: String = "CNY",
    @SerialName("amount_cny") val amountCny: String = "0",
    val note: String? = null,
    @SerialName("sub_type") val subType: String? = null,
    @SerialName("annual_rate") val annualRate: String? = null,
    @SerialName("annual_interest") val annualInterest: String? = null,
    @SerialName("maturity_date") val maturityDate: String? = null,
    @SerialName("days_to_maturity") val daysToMaturity: Int? = null,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("term_days") val termDays: Int? = null,
    @SerialName("mature_interest") val matureInterest: String? = null,
    @SerialName("metal_kind") val metalKind: String? = null,
    @SerialName("metal_form") val metalForm: String? = null,
    val grams: String? = null,
    @SerialName("unit_price") val unitPrice: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class FamilyAssetFixedStatsOutDto(
    @SerialName("weighted_rate") val weightedRate: String? = null,
    @SerialName("annual_interest") val annualInterest: String = "0",
    @SerialName("due_in_90d") val dueIn90d: String = "0",
    @SerialName("next_maturity") val nextMaturity: String? = null,
    @SerialName("rated_amount") val ratedAmount: String = "0",
    @SerialName("total_interest") val totalInterest: String = "0",
    @SerialName("interest_count") val interestCount: Int = 0,
)

@Serializable
data class FamilyAssetCategoryOutDto(
    val key: String = "",
    val label: String = "",
    val value: String = "0",
    val weight: String = "0",
    val count: Int = 0,
    @SerialName("is_auto") val isAuto: Boolean = false,
    @SerialName("is_liability") val isLiability: Boolean = false,
)

@Serializable
data class FamilyAssetInvestmentOutDto(
    val value: String = "0",
    @SerialName("portfolios_count") val portfoliosCount: Int = 0,
)

@Serializable
data class FamilyAssetHintsOutDto(
    @SerialName("big_asset_without_liability") val bigAssetWithoutLiability: Boolean = false,
)

@Serializable
data class FamilyAssetSummaryOutDto(
    val currency: String = "CNY",
    @SerialName("total_assets") val totalAssets: String = "0",
    @SerialName("total_liabilities") val totalLiabilities: String = "0",
    @SerialName("net_worth") val netWorth: String = "0",
    @SerialName("debt_ratio") val debtRatio: String = "0",
    @SerialName("month_delta") val monthDelta: String? = null,
    @SerialName("month_delta_pct") val monthDeltaPct: String? = null,
    @SerialName("month_label") val monthLabel: String = "",
    @SerialName("updated_at") val updatedAt: String? = null,
    val investment: FamilyAssetInvestmentOutDto = FamilyAssetInvestmentOutDto(),
    val categories: List<FamilyAssetCategoryOutDto> = emptyList(),
    val items: List<FamilyAssetItemOutDto> = emptyList(),
    val hints: FamilyAssetHintsOutDto = FamilyAssetHintsOutDto(),
    @SerialName("fixed_stats") val fixedStats: FamilyAssetFixedStatsOutDto = FamilyAssetFixedStatsOutDto(),
)

@Serializable
data class FamilyAssetItemDto(
    val category: String,
    val name: String,
    val amount: String,
    val currency: String = "CNY",
    val note: String? = null,
    @SerialName("sub_type") val subType: String? = null,
    @SerialName("annual_rate") val annualRate: String? = null,
    @SerialName("maturity_date") val maturityDate: String? = null,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("metal_kind") val metalKind: String? = null,
    @SerialName("metal_form") val metalForm: String? = null,
    val grams: String? = null,
    @SerialName("unit_price") val unitPrice: String? = null,
)

@Serializable
data class FamilyAssetSnapshotOutDto(
    val month: String = "",
    @SerialName("total_assets") val totalAssets: String = "0",
    @SerialName("total_liabilities") val totalLiabilities: String = "0",
    @SerialName("net_worth") val netWorth: String = "0",
    val delta: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
data class FamilyAssetSnapshotListOutDto(
    val currency: String = "CNY",
    val points: List<FamilyAssetSnapshotOutDto> = emptyList(),
)

// ---------- 收益走势（日 / 周 / 月 / 年） ----------

@Serializable
data class PerformancePointOutDto(
    val label: String = "",
    val value: String = "0",
    @SerialName("return_pct") val returnPct: String = "0",
)

@Serializable
data class PerformanceCurveOutDto(
    @SerialName("portfolio_id") val portfolioId: String? = null,
    val range: String = "month",
    val currency: String = "CNY",
    val points: List<PerformancePointOutDto> = emptyList(),
    @SerialName("base_value") val baseValue: String = "0",
    @SerialName("range_return") val rangeReturn: String = "0",
    @SerialName("range_return_pct") val rangeReturnPct: String = "0",
    @SerialName("start_date") val startDate: String = "",
    @SerialName("end_date") val endDate: String = "",
    val estimated: Boolean = true,
)

// ---------- AI 诊断 ----------

@Serializable
data class AiRiskOutDto(
    val level: String = "info",
    val title: String = "",
    val detail: String = "",
)

@Serializable
data class AiSuggestionOutDto(
    val stage: String? = null,
    val title: String = "",
    val detail: String = "",
)

@Serializable
data class AiDimensionOutDto(
    val id: String = "",
    val name: String = "",
    val score: Double = 0.0,
    val weight: Double = 0.0,
    val weighted: Double = 0.0,
    val status: String = "",
    val problems: String = "",
    val basis: String = "",
    @SerialName("info_gap") val infoGap: String = "",
)

@Serializable
data class AiRiskItemOutDto(
    val priority: String = "month",
    val risk: String = "",
    val impact: String = "",
    val trigger: String = "",
)

@Serializable
data class AiReportOutDto(
    val id: String = "",
    val headline: String = "",
    val summary: String = "",
    val overview: String = "",
    @SerialName("total_score") val totalScore: Double? = null,
    val grade: String? = null,
    val dimensions: List<AiDimensionOutDto> = emptyList(),
    @SerialName("risk_list") val riskList: List<AiRiskItemOutDto> = emptyList(),
    @SerialName("info_gaps") val infoGaps: List<String> = emptyList(),
    val risks: List<AiRiskOutDto> = emptyList(),
    val suggestions: List<AiSuggestionOutDto> = emptyList(),
    val watch: List<String> = emptyList(),
    val disclaimer: String = "",
    @SerialName("health_score") val healthScore: Int? = null,
    @SerialName("prompt_version") val promptVersion: String = "",
    val model: String = "",
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
data class AiQuotaOutDto(
    val limit: Int = 0, // 0 = 不限次数
    val used: Int = 0,
    val remaining: Int = 0,
    @SerialName("resets_at") val resetsAt: String? = null,
)

@Serializable
data class AiDiagnosisStateOutDto(
    val enabled: Boolean = false,
    val scope: String = "all",
    @SerialName("portfolio_id") val portfolioId: String? = null,
    @SerialName("portfolio_name") val portfolioName: String = "",
    @SerialName("can_generate") val canGenerate: Boolean = false,
    val reason: String? = null,
    @SerialName("input_hash") val inputHash: String = "",
    @SerialName("is_cached") val isCached: Boolean = false,
    @SerialName("is_stale") val isStale: Boolean = false,
    val report: AiReportOutDto? = null,
    val quota: AiQuotaOutDto = AiQuotaOutDto(),
)

@Serializable
data class AiDiagnosisGenerateInDto(
    @SerialName("portfolio_id") val portfolioId: String? = null,
    val force: Boolean = false,
)
// 注：v1.36.0 起不再调用旧的有状态生成接口，本 DTO 仅保留给备份/兼容代码引用。

// ---------- 家庭净资产时间轴（日快照 / 区间序列 / 月度变化 / 补录） ----------

@Serializable
data class NetWorthPointOutDto(
    val date: String = "",
    val month: String = "",
    @SerialName("total_assets") val totalAssets: String = "0",
    @SerialName("total_liabilities") val totalLiabilities: String = "0",
    @SerialName("net_worth") val netWorth: String = "0",
    val delta: String? = null,
    @SerialName("delta_pct") val deltaPct: String? = null,
    val source: String = "actual",
)

@Serializable
data class NetWorthSummaryOutDto(
    @SerialName("first_date") val firstDate: String? = null,
    @SerialName("last_date") val lastDate: String? = null,
    val first: String? = null,
    val last: String? = null,
    val change: String? = null,
    @SerialName("change_pct") val changePct: String? = null,
    val max: String? = null,
    val min: String? = null,
    @SerialName("max_drawdown") val maxDrawdown: String? = null,
    @SerialName("avg_monthly_change") val avgMonthlyChange: String? = null,
    val months: Int = 0,
)

@Serializable
data class NetWorthSeriesOutDto(
    val currency: String = "CNY",
    val range: String = "6M",
    val granularity: String = "month",
    val points: List<NetWorthPointOutDto> = emptyList(),
    val summary: NetWorthSummaryOutDto = NetWorthSummaryOutDto(),
)

@Serializable
data class MonthlyChangeOutDto(
    val month: String = "",
    val date: String = "",
    @SerialName("net_worth") val netWorth: String = "0",
    @SerialName("total_assets") val totalAssets: String = "0",
    @SerialName("total_liabilities") val totalLiabilities: String = "0",
    val delta: String? = null,
    @SerialName("delta_pct") val deltaPct: String? = null,
    @SerialName("change_by") val changeBy: Map<String, String?>? = null,
    val source: String = "actual",
)

@Serializable
data class MonthlyChangesOutDto(
    val currency: String = "CNY",
    val items: List<MonthlyChangeOutDto> = emptyList(),
)

@Serializable
data class NetWorthBackfillRequestDto(
    val month: String,
    @SerialName("net_worth") val netWorth: String? = null,
    @SerialName("total_assets") val totalAssets: String? = null,
    @SerialName("total_liabilities") val totalLiabilities: String? = null,
)

@Serializable
data class NetWorthBackfillOutDto(
    val month: String = "",
    val date: String = "",
    @SerialName("net_worth") val netWorth: String = "0",
    @SerialName("total_assets") val totalAssets: String = "0",
    @SerialName("total_liabilities") val totalLiabilities: String = "0",
    val source: String = "manual",
)

// ---------- 无状态接口（本地化后：动态流 / AI 诊断只传 symbol_key 与脱敏比例） ----------

@Serializable
data class ContentFeedInDto(
    @SerialName("symbol_keys") val symbolKeys: List<String> = emptyList(),
    val limit: Int = 20,
    val offset: Int = 0,
)

@Serializable
data class AiAnalyzeInDto(
    val payload: JsonObject = JsonObject(emptyMap()),
    val scope: String = "overview",
)

@Serializable
data class AiAnalyzeOutDto(
    val report: AiReportOutDto = AiReportOutDto(),
    @SerialName("generated_at") val generatedAt: String? = null,
    val model: String = "",
    @SerialName("prompt_version") val promptVersion: String = "",
    @SerialName("tokens_in") val tokensIn: Int = 0,
    @SerialName("tokens_out") val tokensOut: Int = 0,
)