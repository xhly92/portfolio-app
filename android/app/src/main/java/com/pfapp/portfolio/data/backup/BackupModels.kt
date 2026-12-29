package com.pfapp.portfolio.data.backup

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 备份文件数据模型（`schema_version = 1`）。
 *
 * 字段名与后端 `services/backup_service.py` 严格一致，因此：
 * - 手机导出的备份可以直接被后端/未来版本解析；
 * - 后端 `GET /api/v1/backup/export` 导出的迁移文件可以被 App 直接导入。
 *
 * 约定：金额/股数/汇率/克重全部是十进制字符串（6 位小数），日期 `YYYY-MM-DD`，
 * 时间戳 ISO8601 UTC（`...Z`）。数值永远不要用 Double 承载。
 */
object BackupSchema {
    const val FORMAT = "pfapp-backup"
    const val ENCRYPTED_FORMAT = "pfapp-backup-encrypted"
    const val SCHEMA_VERSION = 2
    const val SETTINGS_KEY_DISPLAY_CURRENCY = "display_currency"
    const val SETTINGS_KEY_THEME_MODE = "theme_mode"
}

@Serializable
data class BackupFile(
    val format: String = BackupSchema.FORMAT,
    @SerialName("schema_version") val schemaVersion: Int = BackupSchema.SCHEMA_VERSION,
    @SerialName("exported_at") val exportedAt: String,
    @SerialName("app_version") val appVersion: String? = null,
    val source: String = "android",
    val checksum: String? = null,
    val data: BackupData = BackupData(),
)

@Serializable
data class BackupData(
    val portfolios: List<BackupPortfolio> = emptyList(),
    val holdings: List<BackupHolding> = emptyList(),
    val assets: List<BackupAsset> = emptyList(),
    @SerialName("daily_snapshots") val dailySnapshots: List<BackupDailySnapshot> = emptyList(),
    @SerialName("family_asset_items") val familyAssetItems: List<BackupFamilyItem> = emptyList(),
    @SerialName("family_asset_snapshots") val familyAssetSnapshots: List<BackupFamilyMonth> = emptyList(),
    @SerialName("family_net_worth_daily") val familyNetWorthDaily: List<BackupFamilyDay> = emptyList(),
    @SerialName("ai_reports") val aiReports: List<BackupAiReport> = emptyList(),
    // schema v2：交易流水台账 + 期初（v1 备份里没有这两个字段，反序列化按空列表兼容）
    val transactions: List<BackupTransaction> = emptyList(),
    @SerialName("ledger_openings") val ledgerOpenings: List<BackupLedgerOpening> = emptyList(),
    /** 日常收支流水（现金记账一期；老备份里没有这个字段，按空列表兼容，schema_version 不用再升） */
    @SerialName("cashbook_tx") val cashbookTx: List<BackupCashTx> = emptyList(),
    /** 组合现金流水（v1.44.3 组合现金；老备份没有按空列表兼容） */
    @SerialName("portfolio_cash_tx") val portfolioCashTx: List<BackupPortfolioCashTx> = emptyList(),
    val settings: BackupSettings = BackupSettings(),
) {
    fun isEmpty(): Boolean = portfolios.isEmpty() &&
        holdings.isEmpty() &&
        familyAssetItems.isEmpty() &&
        dailySnapshots.isEmpty() &&
        aiReports.isEmpty() &&
        transactions.isEmpty() &&
        cashbookTx.isEmpty() &&
        portfolioCashTx.isEmpty()
}

@Serializable
data class BackupPortfolio(
    val id: String,
    val name: String,
    @SerialName("base_currency") val baseCurrency: String = "CNY",
    @SerialName("realized_pnl") val realizedPnl: String = "0.000000",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class BackupHolding(
    val id: String,
    @SerialName("portfolio_id") val portfolioId: String,
    @SerialName("symbol_key") val symbolKey: String,
    val quantity: String = "0.000000",
    @SerialName("avg_cost") val avgCost: String = "0.000000",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class BackupAsset(
    @SerialName("symbol_key") val symbolKey: String,
    val market: String,
    @SerialName("asset_type") val assetType: String = "STOCK",
    val name: String = "",
    @SerialName("name_en") val nameEn: String? = null,
    val pinyin: String? = null,
    val currency: String = "CNY",
    val sector: String? = null,
    @SerialName("sector_source") val sectorSource: String = "auto",
)

@Serializable
data class BackupDailySnapshot(
    @SerialName("portfolio_id") val portfolioId: String,
    @SerialName("snapshot_date") val snapshotDate: String,
    @SerialName("total_value_cny") val totalValueCny: String = "0.000000",
    @SerialName("total_value_usd") val totalValueUsd: String = "0.000000",
    @SerialName("total_cost_cny") val totalCostCny: String = "0.000000",
    @SerialName("total_cost_usd") val totalCostUsd: String = "0.000000",
    @SerialName("fx_rate_usdcny") val fxRateUsdCny: String = "0.000000",
    @SerialName("created_at") val createdAt: String? = null,
    // v1.47.2（Room v7）：采样同一时刻的台账累计净现金流（CNY / USD）；老备份缺这两列 → 这些旧口径快照不导入、不进曲线
    @SerialName("net_flow_cny") val netFlowCny: String? = null,
    @SerialName("net_flow_usd") val netFlowUsd: String? = null,
)

@Serializable
data class BackupFamilyItem(
    val id: String,
    val category: String,
    val name: String,
    val amount: String = "0.000000",
    val currency: String = "CNY",
    val note: String? = null,
    @SerialName("sub_type") val subType: String? = null,
    @SerialName("annual_rate") val annualRate: String? = null,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("maturity_date") val maturityDate: String? = null,
    @SerialName("metal_kind") val metalKind: String? = null,
    @SerialName("metal_form") val metalForm: String? = null,
    val grams: String? = null,
    @SerialName("unit_price") val unitPrice: String? = null,
    /** 亲情卡标记（v1.44.0 新增；老备份没有按 false） */
    @SerialName("is_kinship") val isKinship: Boolean = false,
    /** 亲情卡绑定卡号（选填；老备份没有按 null） */
    @SerialName("card_no") val cardNo: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class BackupFamilyMonth(
    val month: String,
    @SerialName("total_assets") val totalAssets: String = "0.000000",
    @SerialName("total_liabilities") val totalLiabilities: String = "0.000000",
    @SerialName("net_worth") val netWorth: String = "0.000000",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class BackupFamilyDay(
    @SerialName("trade_date") val tradeDate: String,
    @SerialName("total_assets") val totalAssets: String = "0.000000",
    @SerialName("total_liabilities") val totalLiabilities: String = "0.000000",
    @SerialName("net_worth") val netWorth: String = "0.000000",
    @SerialName("cash_value") val cashValue: String? = null,
    @SerialName("fixed_value") val fixedValue: String? = null,
    @SerialName("metal_value") val metalValue: String? = null,
    @SerialName("invest_value") val investValue: String? = null,
    val source: String = "actual",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class BackupAiReport(
    val id: String,
    @SerialName("scope_key") val scopeKey: String,
    @SerialName("portfolio_id") val portfolioId: String? = null,
    @SerialName("input_hash") val inputHash: String = "",
    @SerialName("input_json") val inputJsonRaw: String = "{}",
    @SerialName("report_json") val reportJsonRaw: String = "{}",
    @SerialName("health_score") val healthScore: Int? = null,
    val model: String = "",
    @SerialName("prompt_version") val promptVersion: String = "",
    @SerialName("tokens_in") val tokensIn: Int = 0,
    @SerialName("tokens_out") val tokensOut: Int = 0,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
data class BackupTransaction(
    val id: String,
    @SerialName("portfolio_id") val portfolioId: String,
    @SerialName("symbol_key") val symbolKey: String,
    val side: String,
    @SerialName("trade_date") val tradeDate: String,
    val quantity: String = "0.000000",
    val price: String = "0.000000",
    val amount: String = "0.000000",
    val fee: String = "0.000000",
    val currency: String = "CNY",
    val note: String? = null,
    val archived: Int = 0,
    /** 分红去向 CASH / REINVEST（老备份没有按 null） */
    @SerialName("dividend_mode") val dividendMode: String? = null,
    /** 再投资配对（分红 ↔ 自动生成的买入共用） */
    @SerialName("link_id") val linkId: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

/** 一笔组合现金流水（金额为原币种、恒正；kind = DIVIDEND / DEPOSIT / WITHDRAW）。 */
@Serializable
data class BackupPortfolioCashTx(
    val id: String,
    @SerialName("portfolio_id") val portfolioId: String,
    val kind: String,
    val amount: String = "0.000000",
    val currency: String = "USD",
    @SerialName("trade_date") val tradeDate: String,
    val note: String? = null,
    @SerialName("tx_id") val txId: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class BackupLedgerOpening(
    @SerialName("portfolio_id") val portfolioId: String,
    @SerialName("symbol_key") val symbolKey: String,
    @SerialName("open_quantity") val openQuantity: String = "0.000000",
    @SerialName("open_avg_cost") val openAvgCost: String = "0.000000",
    @SerialName("open_realized") val openRealized: String = "0.000000",
    @SerialName("updated_at") val updatedAt: String? = null,
)

/** 一笔日常收支（`cash_item_id` 非空表示这笔联动过一条家庭现金条目）。 */
@Serializable
data class BackupCashTx(
    val id: String,
    val direction: String,
    val amount: String = "0.000000",
    val category: String,
    @SerialName("tx_date") val txDate: String,
    val note: String? = null,
    @SerialName("cash_item_id") val cashItemId: String? = null,
    /** 支出归属 SELF / FAMILY（v1.44.0 新增；老备份没有按 SELF） */
    val tag: String = "SELF",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class BackupSettings(
    @SerialName("display_currency") val displayCurrency: String = "CNY",
    @SerialName("theme_mode") val themeMode: String = "SYSTEM",
)

/** 加密备份的外层信封（明文 JSON，内层是 AES-256-GCM 密文）。 */
@Serializable
data class BackupEnvelope(
    val format: String = BackupSchema.ENCRYPTED_FORMAT,
    @SerialName("schema_version") val schemaVersion: Int = BackupSchema.SCHEMA_VERSION,
    @SerialName("exported_at") val exportedAt: String,
    val kdf: String = "PBKDF2WithHmacSHA256",
    @SerialName("kdf_iterations") val kdfIterations: Int = 120_000,
    val cipher: String = "AES/GCM/NoPadding",
    @SerialName("salt_b64") val saltB64: String,
    @SerialName("nonce_b64") val nonceB64: String,
    @SerialName("ciphertext_b64") val ciphertextB64: String,
)