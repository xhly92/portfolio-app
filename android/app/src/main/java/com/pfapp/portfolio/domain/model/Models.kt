package com.pfapp.portfolio.domain.model

import java.math.BigDecimal
import java.time.Instant

data class Fx(
    val usdCny: BigDecimal,
    val date: String,
    val source: String,
)

data class MarketStatus(
    val market: String,
    val label: String,
    val isOpen: Boolean,
)

data class TodayPnl(
    val market: String,
    val label: String,
    val currency: String,
    val amount: BigDecimal,
    val amountDisplay: BigDecimal,
    val pct: BigDecimal,
)

data class Warning(
    val code: String,
    val level: String,
    val title: String,
    val message: String,
    val symbols: List<String>,
    val deducted: Int,
)

data class Health(
    val score: Int?,
    val grade: String?,
    val gradeLabel: String?,
    val warnings: List<Warning>,
)

data class AllocationSlice(
    val key: String,
    val label: String,
    val weight: BigDecimal,
    val value: BigDecimal,
    val isOpen: Boolean? = null,
)

data class Allocation(
    val byAssetType: List<AllocationSlice>,
    val byMarket: List<AllocationSlice>,
    val byCurrency: List<AllocationSlice>,
    val bySector: List<AllocationSlice>,
)

data class HoldingBasic(
    val id: String?,
    val symbolKey: String,
    val symbol: String,
    val market: String,
    val assetType: String,
    val name: String,
    val currency: String,
    val sector: String?,
    val quantity: BigDecimal,
    val avgCost: BigDecimal,
    val lastPrice: BigDecimal,
    val prevClose: BigDecimal?,
    val priceTs: Instant?,
    val priceSource: String?,
    val stale: Boolean,
    val marketValue: BigDecimal,
    val marketValueDisplay: BigDecimal,
    val weight: BigDecimal,
    val pnl: BigDecimal,
    val pnlDisplay: BigDecimal,
    val pnlPct: BigDecimal,
    val todayPnl: BigDecimal?,
    val todayPnlPct: BigDecimal?,
)

data class PortfolioBrief(
    val id: String,
    val name: String,
    val baseCurrency: String,
    val holdingsCount: Int,
    val totalValue: BigDecimal,
    val totalCost: BigDecimal,
    val totalPnl: BigDecimal,
    val totalPnlPct: BigDecimal,
    val todayPnl: List<TodayPnl>,
    val healthScore: Int?,
    val healthGrade: String?,
)

data class PortfolioInfo(
    val id: String,
    val name: String,
    val baseCurrency: String,
    val createdAt: Instant?,
)

data class Overview(
    val displayCurrency: String,
    val fx: Fx,
    val marketStatus: List<MarketStatus>,
    val totalValue: BigDecimal,
    val totalCost: BigDecimal,
    val totalPnl: BigDecimal,
    val totalPnlPct: BigDecimal,
    val todayPnl: List<TodayPnl>,
    val health: Health,
    val allocation: Allocation,
    val holdings: List<HoldingBasic>,
    val portfolios: List<PortfolioBrief>,
    val generatedAt: Instant?,
) {
    val marketOpen: Boolean get() = marketStatus.any { it.isOpen }
}

data class PortfolioSummary(
    val portfolio: PortfolioInfo,
    val displayCurrency: String,
    val fx: Fx,
    val marketStatus: List<MarketStatus>,
    val totalValue: BigDecimal,
    val totalCost: BigDecimal,
    val totalPnl: BigDecimal,
    val totalPnlPct: BigDecimal,
    val todayPnl: List<TodayPnl>,
    val health: Health,
    val allocation: Allocation,
    val holdings: List<HoldingBasic>,
    val generatedAt: Instant?,
) {
    val marketOpen: Boolean get() = marketStatus.any { it.isOpen }
}

data class SnapshotPoint(
    val date: String,
    val totalValue: BigDecimal,
    val totalCost: BigDecimal,
    val pnl: BigDecimal,
    val pnlPct: BigDecimal,
)

data class AssetOption(
    val symbolKey: String,
    val symbol: String,
    val market: String,
    val assetType: String,
    val name: String,
    val pinyin: String?,
    val currency: String,
    val lastPrice: BigDecimal?,
    val prevClose: BigDecimal?,
    val pctChg: BigDecimal?,
)

data class AssetDetail(
    val symbolKey: String,
    val symbol: String,
    val market: String,
    val assetType: String,
    val name: String,
    val pinyin: String?,
    val currency: String,
    val sector: String?,
    val sectorSource: String?,
    val lastPrice: BigDecimal?,
    val prevClose: BigDecimal?,
    val pctChg: BigDecimal?,
    val priceTs: Instant?,
    val priceSource: String?,
    val stale: Boolean,
)

data class MarketRefreshResult(
    val updated: Int,
    val failed: List<String>,
    val fxUpdated: Boolean,
)

data class MarketStatusSnapshot(
    val fx: Fx,
    val markets: List<MarketStatus>,
    val serverTime: Instant?,
)

data class AppSettings(
    val loaded: Boolean = false,
    val baseUrl: String = "",
    val hasToken: Boolean = false,
    val currency: String = "USD",
    val redUpGreenDown: Boolean = true,
    val selectedPortfolioId: String? = null,
) {
    val configured: Boolean get() = baseUrl.isNotBlank() && hasToken
}

/** 带缓存元信息的结果：fromCache=true 表示网络失败、展示的是本地缓存 */
data class Cached<T>(
    val data: T,
    val fromCache: Boolean,
    val savedAt: Long,
)