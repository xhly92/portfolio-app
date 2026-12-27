package com.pfapp.portfolio.data.local.portfolio

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 个人业务数据（唯一事实源，迁自后端个人表）。
 *
 * 不变量（与 docs/15 §3.1 一致）：
 * - 所有金额 / 价格 / 股数 / 汇率 / 年化 / 克重一律存 **十进制字符串**（TEXT），读出后用 BigDecimal；
 * - 日期 `YYYY-MM-DD`（北京时间口径），时间戳 ISO8601 UTC 字符串；
 * - 组合删除级联删除其持仓与快照；
 * - 与缓存库 `CacheDatabase`（cached_payload）物理分库，清缓存永远不会碰这些表。
 */
@Entity(tableName = "local_portfolios")
data class LocalPortfolioEntity(
    @PrimaryKey val id: String,
    val name: String,
    val baseCurrency: String = "CNY",
    /** 已实现盈亏（组合基准币种，手工维护） */
    val realizedPnl: String = "0.000000",
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

@Entity(
    tableName = "local_holdings",
    foreignKeys = [
        ForeignKey(
            entity = LocalPortfolioEntity::class,
            parentColumns = ["id"],
            childColumns = ["portfolioId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["portfolioId", "symbolKey"], unique = true)],
)
data class LocalHoldingEntity(
    @PrimaryKey val id: String,
    val portfolioId: String,
    val symbolKey: String,
    val quantity: String = "0.000000",
    val avgCost: String = "0.000000",
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

/** 标的元数据 + 最近一次报价缓存（保证离线也能把持仓显示完整）。 */
@Entity(tableName = "local_assets")
data class LocalAssetEntity(
    @PrimaryKey val symbolKey: String,
    val market: String,
    val assetType: String = "STOCK",
    val name: String = "",
    val nameEn: String? = null,
    val pinyin: String? = null,
    val currency: String = "CNY",
    val sector: String? = null,
    /** auto = 服务端启发式分类；manual = 用户手改，随备份导出/导入 */
    val sectorSource: String = "auto",
    val lastPrice: String? = null,
    val prevClose: String? = null,
    val priceTs: String? = null,
    val priceSource: String? = null,
    val updatedAt: String? = null,
)

/** 组合每日净值快照：同时存 CNY / USD 两套计价，切基准币种无需反算。 */
@Entity(tableName = "local_daily_snapshots", primaryKeys = ["portfolioId", "snapshotDate"])
data class LocalDailySnapshotEntity(
    val portfolioId: String,
    val snapshotDate: String,
    val totalValueCny: String,
    val totalValueUsd: String,
    val totalCostCny: String,
    val totalCostUsd: String,
    val fxRateUsdCny: String,
    val createdAt: String? = null,
)

/** 家庭资产条目（现金 / 固收 / 贵金属 / 负债）；「投资」不落库，实时取组合市值。 */
@Entity(tableName = "local_family_asset_items")
data class LocalFamilyAssetItemEntity(
    @PrimaryKey val id: String,
    val category: String,
    val name: String,
    val amount: String = "0.000000",
    val currency: String = "CNY",
    val note: String? = null,
    val subType: String? = null,
    val annualRate: String? = null,
    val startDate: String? = null,
    val maturityDate: String? = null,
    val metalKind: String? = null,
    val metalForm: String? = null,
    val grams: String? = null,
    val unitPrice: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

/** 家庭净资产月度快照（`YYYY-MM` 唯一）。 */
@Entity(tableName = "local_family_asset_snapshots")
data class LocalFamilyMonthSnapshotEntity(
    @PrimaryKey val month: String,
    val totalAssets: String,
    val totalLiabilities: String,
    val netWorth: String,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

/** 家庭净资产日时间轴（`trade_date` 唯一）；source = actual / manual / estimated。 */
@Entity(tableName = "local_family_net_worth_daily")
data class LocalFamilyNetWorthDailyEntity(
    @PrimaryKey val tradeDate: String,
    val totalAssets: String,
    val totalLiabilities: String,
    val netWorth: String,
    val cashValue: String? = null,
    val fixedValue: String? = null,
    val metalValue: String? = null,
    val investValue: String? = null,
    val source: String = "actual",
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

/** 交易流水（记账权威）：买入 / 卖出 / 分红 / 费用，结算结果物化回持仓与组合已实现盈亏。 */
@Entity(
    tableName = "local_transactions",
    foreignKeys = [
        ForeignKey(
            entity = LocalPortfolioEntity::class,
            parentColumns = ["id"],
            childColumns = ["portfolioId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["portfolioId"])],
)
data class LocalTransactionEntity(
    @PrimaryKey val id: String,
    val portfolioId: String,
    val symbolKey: String,
    /** BUY / SELL / DIVIDEND / FEE（见 [LedgerCalc.SIDES]） */
    val side: String,
    /** 成交日期 `YYYY-MM-DD`（北京时间口径） */
    val tradeDate: String,
    val quantity: String = "0.000000",
    val price: String = "0.000000",
    /** 分红 / 费用类流水用金额；买卖留 0 */
    val amount: String = "0.000000",
    val fee: String = "0.000000",
    val currency: String = "CNY",
    val note: String? = null,
    /** 手改持仓 / 删持仓时被并入期初，保留为历史但不再参与结算 */
    val archived: Int = 0,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

/**
 * 台账期初：启用流水之前已有的持仓（数量 / 成本）与组合已实现盈亏。
 * `symbolKey = "__portfolio__"` 的那一行存组合级期初已实现盈亏。
 */
@Entity(
    tableName = "local_ledger_openings",
    primaryKeys = ["portfolioId", "symbolKey"],
    foreignKeys = [
        ForeignKey(
            entity = LocalPortfolioEntity::class,
            parentColumns = ["id"],
            childColumns = ["portfolioId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["portfolioId"])],
)
data class LocalLedgerOpeningEntity(
    val portfolioId: String,
    val symbolKey: String,
    val openQuantity: String = "0.000000",
    val openAvgCost: String = "0.000000",
    val openRealized: String = "0.000000",
    val updatedAt: String? = null,
)

/** AI 诊断报告：只存脱敏输入（比例结构），金额/股数/成本永不出设备。 */
@Entity(tableName = "local_ai_reports")
data class LocalAiReportEntity(
    @PrimaryKey val id: String,
    val scopeKey: String,
    val portfolioId: String? = null,
    val inputHash: String,
    val inputJson: String,
    val reportJson: String,
    val healthScore: Int? = null,
    val model: String = "",
    val promptVersion: String = "",
    val tokensIn: Int = 0,
    val tokensOut: Int = 0,
    val createdAt: String? = null,
)