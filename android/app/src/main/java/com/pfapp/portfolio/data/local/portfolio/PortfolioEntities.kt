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

/**
 * 组合每日净值快照（Room v7）：同时存 CNY / USD 两套计价，切基准币种无需反算。
 *
 * - `snapshotDate` 按**行情所属交易日**（持仓行情时间戳换算到该市场时区后的日期，取组合内最大值、封顶北京时间今天）归属，
 *   于是美股盘中采样与次日早收盘采样落到同一行，收盘自然覆盖盘中；
 * - `netFlowCny / netFlowUsd`：采样同一时刻按台账算出的「累计净现金流」（含已归档流水，除期初哨兵行），
 *   收益曲线用它做累计差额；v6 及更早的老快照没有这两列（迁移时清空）。
 */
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
    val netFlowCny: String? = null,
    val netFlowUsd: String? = null,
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
    /** 是否「亲情卡」条目（仅现金有意义）：父母刷卡、钱从这张卡扣；记账选它时支出算自己的 */
    val isKinship: Boolean = false,
    /** 亲情卡绑定的卡号（选填，只存本机；列表只展示尾号） */
    val cardNo: String? = null,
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
    /** 分红去向（仅 side=DIVIDEND）：CASH=现金到账 / REINVEST=再投资；老数据迁移时按 CASH 回填 */
    val dividendMode: String? = null,
    /** 再投资配对：分红与其自动生成的买入共用同一个 linkId（同一笔分红的凭证） */
    val linkId: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

/**
 * 组合现金流水（v1.43.x / Room v6）：每个投资组合自带一笔现金，余额按本表实时汇总。
 *
 * - `kind` = DIVIDEND（分红到账，`txId` 指回 `local_transactions.id`）/ DEPOSIT / WITHDRAW；
 * - 金额恒为正数、**已折成该组合基准币种**；分红行在写入时按当时汇率折到基准币种；
 * - 外键随组合级联删除：删组合 → 现金流水一并消失（家庭资产镜像条目也随之隐藏）。
 */
@Entity(
    tableName = "local_portfolio_cash_tx",
    foreignKeys = [
        ForeignKey(
            entity = LocalPortfolioEntity::class,
            parentColumns = ["id"],
            childColumns = ["portfolioId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["portfolioId"]), Index(value = ["txId"])],
)
data class LocalPortfolioCashTxEntity(
    @PrimaryKey val id: String,
    val portfolioId: String,
    /** DIVIDEND / DEPOSIT / WITHDRAW（见 [PortfolioCashCalc]） */
    val kind: String,
    val amount: String = "0.000000",
    /** 组合基准币种（冗余存一份，便于核对） */
    val currency: String = "USD",
    /** 发生日期 `YYYY-MM-DD` */
    val tradeDate: String,
    val note: String? = null,
    /** 分红到账对应的交易流水 id；手动存入 / 取出为 null */
    val txId: String? = null,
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

/**
 * 日常收支流水（现金流水，与投资台帐 `local_transactions` 物理分开、互不进对方的统计）。
 *
 * - 只记「收入 / 支出 + 金额 + 分类 + 日期 + 备注」，不做账户体系、预算与周期记账；
 * - [cashItemId] 非空表示这笔联动了一条家庭现金条目（记收入加、记支出减）；
 *   为 null 表示只记账不动资产（面板里把「计入家庭现金」关掉就是这种）。
 */
@Entity(tableName = "local_cash_tx", indices = [Index(value = ["txDate"])])
data class LocalCashTxEntity(
    @PrimaryKey val id: String,
    /** EXPENSE / INCOME（见 [CashbookCalc.DIRECTION_EXPENSE] / [CashbookCalc.DIRECTION_INCOME]） */
    val direction: String,
    val amount: String = "0.000000",
    val category: String,
    /** 发生日期 `YYYY-MM-DD`（北京时间口径） */
    val txDate: String,
    val note: String? = null,
    val cashItemId: String? = null,
    /** 支出归属：SELF / FAMILY（见 [CashbookCalc.TAG_SELF] / [CashbookCalc.TAG_FAMILY]）；收入恒为 SELF */
    val tag: String = CashbookCalc.TAG_SELF,
    val createdAt: String? = null,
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