package com.pfapp.portfolio.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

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
    @SerialName("today_pnl") val todayPnl: String? = null,
    @SerialName("today_pnl_pct") val todayPnlPct: String? = null,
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
    @SerialName("today_pnl") val todayPnl: List<TodayPnlOutDto> = emptyList(),
    @SerialName("health_score") val healthScore: Int? = null,
    @SerialName("health_grade") val healthGrade: String? = null,
)

@Serializable
data class PortfolioOutDto(
    val id: String = "",
    val name: String = "",
    @SerialName("base_currency") val baseCurrency: String = "CNY",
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
)

@Serializable
data class PortfolioUpdateDto(
    val name: String? = null,
    @SerialName("base_currency") val baseCurrency: String? = null,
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