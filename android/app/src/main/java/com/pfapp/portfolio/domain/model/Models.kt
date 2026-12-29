package com.pfapp.portfolio.domain.model

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * 汇率展示模型。[usdCny] 是对外展示的 USD/CNY；[hkdCny] 只给港股折算用（服务端不下发，恒为本机直连值）。
 */
data class Fx(
    val usdCny: BigDecimal,
    val date: String,
    val source: String,
    val hkdCny: BigDecimal = BigDecimal.ZERO,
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
    /** 组合现金（展示币种）：只加进主数字「总资产净值」，不参与任何收益率公式 */
    val cashBalance: BigDecimal = BigDecimal.ZERO,
) {
    val marketOpen: Boolean get() = marketStatus.any { it.isOpen }
    /** 首页主数字：总资产净值 = 持仓市值 + 组合现金 */
    val netAssetValue: BigDecimal get() = totalValue.add(cashBalance)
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
    /** 上次成功导出备份的时间（毫秒）；null = 从未备份 */
    val lastBackupAt: Long? = null,
    /** 最近一次本机个人数据变更的时间（毫秒）；null = 尚未记录 */
    val lastDataModifiedAt: Long? = null,
    /** 是否开启应用锁（指纹 / 面容 / 系统锁屏凭证） */
    val appLockEnabled: Boolean = false,
    /** 退到后台多久后自动上锁（秒）：0=立即，30=30秒，300=5分钟 */
    val appLockGraceSeconds: Int = 30,
    /** 极简记账模式：首页不展示持仓动态 / AI 入口，持仓详情不展示资讯洞察，底栏去掉 AI */
    val minimalMode: Boolean = false,
    /** 收支默认联动家庭现金（面板里仍可单笔临时关掉） */
    val cashbookLinkCash: Boolean = true,
    /** 上次记账用过的现金条目 id：下次打开「记一笔」默认选中它（条目已删则回落到第一条） */
    val cashbookLastCashId: String? = null,
    /** 诊断性能日志采集开关（默认关） */
    val perfLogEnabled: Boolean = false,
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

/** 5 个固定分类：除投资自动同步、负债之外，其余都手动录入。顺序即展示顺序。 */
enum class FamilyAssetCategory(val key: String, val label: String, val isLiability: Boolean) {
    CASH("cash", "现金", false),
    FIXED("fixed", "固收", false),
    METAL("metal", "贵金属", false),
    INVESTMENT("investment", "投资", false),
    LIABILITY("liability", "负债", true);

    companion object {
        fun fromKey(key: String): FamilyAssetCategory = entries.firstOrNull { it.key == key } ?: CASH

        /** 可手动录入 / 编辑的 4 类（投资只读自动同步，不落库） */
        val manualCategories: List<FamilyAssetCategory> =
            listOf(CASH, FIXED, METAL, LIABILITY)
    }
}

/** 固收品种：定存 / 大额存单 / 债券 / 银行理财 */
enum class FixedKind(val key: String, val label: String) {
    DEPOSIT("deposit", "定存"),
    CD("cd", "大额存单"),
    BOND("bond", "债券"),
    WEALTH("wealth", "银行理财");

    companion object {
        fun fromKey(key: String?): FixedKind = entries.firstOrNull { it.key == key } ?: DEPOSIT
    }
}

/** 贵金属品种 */
enum class MetalKind(val key: String, val label: String) {
    GOLD("gold", "黄金"),
    SILVER("silver", "白银");

    companion object {
        fun fromKey(key: String?): MetalKind = entries.firstOrNull { it.key == key } ?: GOLD
    }
}

/** 贵金属持有形态 */
enum class MetalForm(val key: String, val label: String) {
    BAR("bar", "实物金条"),
    ACCUMULATE("accumulate", "积存金"),
    ETF("etf", "黄金ETF"),
    OTHER("other", "其他");

    companion object {
        fun fromKey(key: String?): MetalForm = entries.firstOrNull { it.key == key } ?: BAR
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
    // 固收
    val fixedKind: FixedKind? = null,
    val annualRate: BigDecimal? = null,
    val annualInterest: BigDecimal? = null,
    val startDate: LocalDate? = null,
    val maturityDate: LocalDate? = null,
    val daysToMaturity: Int? = null,
    val termDays: Int? = null,
    /** 到期总收益（人民币口径，用于固收汇总） */
    val matureInterest: BigDecimal? = null,
    /** 到期总收益（**原币种**口径，用于「到期转入现金」把本金与利息直接相加，跨币种不混算） */
    val matureInterestNative: BigDecimal? = null,
    // 贵金属
    val metalKind: MetalKind? = null,
    val metalForm: MetalForm? = null,
    val grams: BigDecimal? = null,
    val unitPrice: BigDecimal? = null,
    // 现金 · 亲情卡
    val isKinship: Boolean = false,
    val cardNo: String? = null,
) {
    /** 固收条目的到期描述：「2027-12-24 · 还剩 1 年」 */
    val maturityLabel: String?
        get() {
            val d = maturityDate ?: return null
            val rest = when {
                daysToMaturity == null -> ""
                daysToMaturity < 0 -> " · 已到期"
                daysToMaturity < 31 -> " · 还剩 $daysToMaturity 天"
                daysToMaturity < 365 -> " · 还剩 ${daysToMaturity / 30} 个月"
                else -> " · 还剩 ${"%.1f".format(daysToMaturity / 365.0)} 年"
            }
            return "${d.year}年${d.monthValue}月${d.dayOfMonth}日$rest"
        }
}

/** 新增 / 编辑条目的提交载荷（固收与贵金属的专属字段都可空） */
data class FamilyAssetDraft(
    val category: FamilyAssetCategory,
    val name: String,
    val amount: BigDecimal,
    val currency: String,
    val note: String?,
    val fixedKind: FixedKind? = null,
    val annualRate: BigDecimal? = null,
    val startDate: LocalDate? = null,
    val maturityDate: LocalDate? = null,
    val metalKind: MetalKind? = null,
    val metalForm: MetalForm? = null,
    val grams: BigDecimal? = null,
    val unitPrice: BigDecimal? = null,
    /** 现金条目：是否亲情卡（父母刷卡，钱从这张卡扣） */
    val isKinship: Boolean = false,
    /** 现金条目：亲情卡绑定卡号（选填） */
    val cardNo: String? = null,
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

/** 净资产时间轴上的一个点（日采样；长区间时是月末点） */
data class NetWorthPoint(
    val date: String,      // YYYY-MM-DD
    val month: String,     // YYYY-MM
    val totalAssets: BigDecimal,
    val totalLiabilities: BigDecimal,
    val netWorth: BigDecimal,
    val delta: BigDecimal?,
    val deltaPct: BigDecimal?,
    val source: String,    // actual / manual / estimated
)

data class NetWorthSummary(
    val firstDate: String?,
    val lastDate: String?,
    val first: BigDecimal?,
    val last: BigDecimal?,
    val change: BigDecimal?,
    val changePct: BigDecimal?,
    val max: BigDecimal?,
    val min: BigDecimal?,
    val maxDrawdown: BigDecimal?,
    val avgMonthlyChange: BigDecimal?,
    val months: Int,
)

data class NetWorthSeries(
    val range: String,
    val granularity: String, // day / month
    val points: List<NetWorthPoint>,
    val summary: NetWorthSummary,
)

/** 每月一行：月末净值 + 较上月变化 + 分类贡献 */
data class MonthlyChange(
    val month: String,
    val date: String,
    val netWorth: BigDecimal,
    val totalAssets: BigDecimal,
    val totalLiabilities: BigDecimal,
    val delta: BigDecimal?,
    val deltaPct: BigDecimal?,
    val changeBy: Map<String, BigDecimal?>?,
    val source: String,
    /** 投入变化（CNY）：非投资资产变化 − 负债变化 + 投资买卖净投入；null = 该期无法拆分（首期/缺分类快照） */
    val inputDelta: BigDecimal? = null,
    /** 市场波动（CNY）：总变化 − 投入变化（≈ 投资行情涨跌 + 汇率）；null = 无法拆分 */
    val marketDelta: BigDecimal? = null,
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
    val hintBigAssetWithoutLiability: Boolean = false,
    /** 固收汇总：加权年化 / 预计年利息 / 90 天内到期金额 / 最近到期日 */
    val fixedWeightedRate: BigDecimal? = null,
    val fixedAnnualInterest: BigDecimal = BigDecimal.ZERO,
    val fixedDueIn90d: BigDecimal = BigDecimal.ZERO,
    val fixedNextMaturity: LocalDate? = null,
    val fixedRatedAmount: BigDecimal = BigDecimal.ZERO,
    /** 已知起息日、能算出到期总收益的条目合计 */
    val fixedTotalInterest: BigDecimal = BigDecimal.ZERO,
    val fixedInterestCount: Int = 0,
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
    /** 相对期初本金的累计收益金额（展示币种）= 市值 − 累计投入本金，与 [returnPct] 同口径（首页曲线气泡用） */
    val profit: BigDecimal = BigDecimal.ZERO,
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
