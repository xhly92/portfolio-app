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
    val todayChange: BigDecimal? = null,
    val todayPnlDisplay: BigDecimal? = null,
    val todayContributionPct: BigDecimal? = null,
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
    val realizedPnl: BigDecimal = BigDecimal.ZERO,
    val realizedPnlBase: BigDecimal = BigDecimal.ZERO,
)

data class PortfolioInfo(
    val id: String,
    val name: String,
    val baseCurrency: String,
    val createdAt: Instant?,
    val realizedPnl: BigDecimal = BigDecimal.ZERO,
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
    val prevValueDisplay: BigDecimal = BigDecimal.ZERO,
    val realizedPnl: BigDecimal = BigDecimal.ZERO,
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
    val prevValueDisplay: BigDecimal = BigDecimal.ZERO,
    val realizedPnl: BigDecimal = BigDecimal.ZERO,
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
    /** 外观：system 跟随系统 / light 浅色 / dark 深色 */
    val themeMode: String = "system",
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

// ---------- 家庭资产 ----------

/** 5 个固定分类：前 4 个是资产（投资为自动同步），LIABILITY 是负债。顺序即展示顺序。 */
enum class FamilyAssetCategory(val key: String, val label: String, val isLiability: Boolean) {
    CASH("cash", "现金", false),
    INVESTMENT("investment", "投资", false),
    BIG_ASSET("big_asset", "大件资产", false),
    OTHER("other", "其他资产", false),
    LIABILITY("liability", "负债", true);

    companion object {
        fun fromKey(key: String): FamilyAssetCategory = entries.firstOrNull { it.key == key } ?: OTHER

        /** 可手动录入 / 编辑的 4 类（投资只读自动同步，不落库） */
        val manualCategories: List<FamilyAssetCategory> = listOf(CASH, BIG_ASSET, OTHER, LIABILITY)
    }
}

data class FamilyAssetItem(
    val id: String,
    val category: FamilyAssetCategory,
    val name: String,
    val amount: BigDecimal,
    val currency: String,
    val amountCny: BigDecimal,
    val note: String?,
    val updatedAt: Instant?,
)

data class FamilyAssetCategorySummary(
    val key: String,
    val label: String,
    val value: BigDecimal,
    val weight: BigDecimal,
    val count: Int,
    val isAuto: Boolean,
    val isLiability: Boolean,
)

data class FamilyAssetSnapshot(
    val month: String,
    val totalAssets: BigDecimal,
    val totalLiabilities: BigDecimal,
    val netWorth: BigDecimal,
    val delta: BigDecimal?,
    val createdAt: Instant?,
)

data class FamilyAssetSummary(
    val currency: String,
    val totalAssets: BigDecimal,
    val totalLiabilities: BigDecimal,
    val netWorth: BigDecimal,
    val debtRatio: BigDecimal,
    val monthDelta: BigDecimal?,
    val monthDeltaPct: BigDecimal?,
    val monthLabel: String,
    val updatedAt: Instant?,
    val investmentValue: BigDecimal,
    val investmentPortfoliosCount: Int,
    val categories: List<FamilyAssetCategorySummary>,
    val items: List<FamilyAssetItem>,
    val hintBigAssetWithoutLiability: Boolean,
) {
    val isEmpty: Boolean get() = items.isEmpty() && investmentValue.signum() == 0

    fun category(key: String): FamilyAssetCategorySummary? = categories.firstOrNull { it.key == key }

    fun itemsOf(category: FamilyAssetCategory): List<FamilyAssetItem> = items.filter { it.category == category }
}

// ---------- 资讯 / 评级 / 分红 / 动态流 ----------

data class NewsItem(
    val id: String,
    val kind: String,
    val title: String,
    val summary: String?,
    val source: String?,
    val url: String?,
    val publishedAt: Instant?,
    val symbolKey: String?,
)

data class NewsBlock(
    val available: Boolean = false,
    val reason: String? = null,
    val source: String? = null,
    val items: List<NewsItem> = emptyList(),
)

data class RatingPeriod(
    val period: String,
    val strongBuy: Int,
    val buy: Int,
    val hold: Int,
    val sell: Int,
    val strongSell: Int,
) {
    val total: Int get() = strongBuy + buy + hold + sell + strongSell
}

data class RatingAction(
    val date: String?,
    val firm: String?,
    val fromGrade: String?,
    val toGrade: String?,
    val action: String,
    val title: String?,
    val url: String?,
)

data class RatingBlock(
    val available: Boolean = false,
    val reason: String? = null,
    val source: String? = null,
    val periods: List<RatingPeriod> = emptyList(),
    val actions: List<RatingAction> = emptyList(),
)

data class DividendItem(
    /** 除权除息日（ISO 日期字符串 yyyy-MM-dd） */
    val exDate: String?,
    val payDate: String?,
    val amount: BigDecimal,
)

data class DividendBlock(
    val available: Boolean = false,
    val reason: String? = null,
    val source: String? = null,
    val currency: String? = null,
    /** monthly | quarterly | semiannual | annual | irregular */
    val frequency: String? = null,
    val ttmAmount: BigDecimal? = null,
    val yieldPct: BigDecimal? = null,
    val items: List<DividendItem> = emptyList(),
)

data class Alert(
    val code: String,
    val level: String,
    val title: String,
    val message: String,
    val symbols: List<String>,
    val source: String,
)

data class Insights(
    val symbolKey: String,
    val market: String,
    val asOf: Instant?,
    val news: NewsBlock = NewsBlock(),
    val rating: RatingBlock = RatingBlock(),
    val dividends: DividendBlock = DividendBlock(),
    val warnings: List<Alert> = emptyList(),
)

data class FeedItem(
    val id: String,
    val kind: String,
    val title: String,
    val summary: String?,
    val source: String?,
    val url: String?,
    val publishedAt: Instant?,
    val symbolKey: String?,
    val level: String?,
    /** 新闻情绪标签：利多 / 中性 / 利空（后端本地词表自算，社区/分红等为空） */
    val sentiment: String? = null,
)

data class Feed(
    val scope: String,
    val asOf: Instant?,
    val items: List<FeedItem> = emptyList(),
    val hasMore: Boolean = false,
)

// ---------- 收益走势（日 / 周 / 月 / 年） ----------

data class PerformancePoint(
    /** 日线为 YYYY-MM-DD；分时为 HH:mm（北京时间） */
    val label: String,
    /** 展示币种下的组合市值 */
    val value: BigDecimal,
    /** 相对期初的区间收益率 % */
    val returnPct: BigDecimal,
)

data class PerformanceCurve(
    val range: String,
    val currency: String,
    val points: List<PerformancePoint> = emptyList(),
    val baseValue: BigDecimal,
    val rangeReturn: BigDecimal,
    val rangeReturnPct: BigDecimal,
    val startDate: String,
    val endDate: String,
    /** 按当前持仓回溯估算，不反映历史调仓 */
    val estimated: Boolean = true,
)

// ---------- AI 诊断 ----------

data class AiRisk(
    val level: String,
    val title: String,
    val detail: String,
)

data class AiSuggestion(
    val title: String,
    val detail: String,
    val stage: String? = null, // now=立即可做 / step=逐步调整 / later=长期机制
)

data class AiDimension(
    val id: String,
    val name: String,
    val score: Double,
    val weight: Double,
    val weighted: Double,
    val status: String,
    val problems: String,
    val basis: String,
    val infoGap: String,
)

data class AiRiskItem(
    val priority: String, // immediate / month / quarter
    val risk: String,
    val impact: String,
    val trigger: String,
)

data class AiReport(
    val id: String,
    val headline: String,
    val summary: String,
    val risks: List<AiRisk>,
    val suggestions: List<AiSuggestion>,
    val watch: List<String>,
    val disclaimer: String,
    val healthScore: Int?,
    val model: String,
    val createdAt: Instant?,
    val overview: String = "",
    val totalScore: Double? = null,
    val grade: String? = null,
    val dimensions: List<AiDimension> = emptyList(),
    val riskList: List<AiRiskItem> = emptyList(),
    val infoGaps: List<String> = emptyList(),
)

data class AiQuota(
    val limit: Int,
    val used: Int,
    val remaining: Int,
) {
    /** limit<=0 表示服务端未限制次数 */
    val unlimited: Boolean get() = limit <= 0

    val canGenerate: Boolean get() = unlimited || remaining > 0
}

data class AiDiagnosisState(
    val enabled: Boolean,
    val scope: String,
    val portfolioName: String,
    val canGenerate: Boolean,
    val reason: String?,
    val isCached: Boolean,
    val isStale: Boolean,
    val report: AiReport?,
    val quota: AiQuota,
)