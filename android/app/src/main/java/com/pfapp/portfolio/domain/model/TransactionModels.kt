package com.pfapp.portfolio.domain.model

import java.math.BigDecimal

/** 记一笔的面板里可选的标的（来自当前组合的持仓；已清仓的老标的也能从流水里点开）。 */
data class LedgerHolding(
    val symbolKey: String,
    val symbol: String,
    val name: String,
    val quantity: BigDecimal,
    val avgCost: BigDecimal,
    val currency: String,
    val lastPrice: BigDecimal?,
    /** 该标的本机已无持仓（清仓后仍保留流水），面板里标出来，数量只能卖到 0 */
    val closed: Boolean = false,
)

/** 流水区间统计（本月 / 今年 / 全部）：金额已折到组合基准币种。 */
data class TxPeriodStat(
    val label: String,
    val realized: BigDecimal,
    val dividend: BigDecimal,
    val fee: BigDecimal,
    val netCashFlow: BigDecimal,
    val count: Int,
)

/** 已清仓标的的累计盈亏（流水页「已清仓」折叠区）。 */
data class ClosedPosition(
    val symbolKey: String,
    val symbol: String,
    val name: String,
    val currency: String,
    /** 该标的流水累计已实现（已折算到组合基准币种） */
    val realizedBase: BigDecimal,
    /** 该标的流水累计已实现（标的自身币种） */
    val realizedNative: BigDecimal,
    val tradeCount: Int,
    val firstDate: String? = null,
    val lastDate: String? = null,
)

/** 一条交易流水（展示用，金额口径为标的币种）。 */
data class TransactionRecord(
    val id: String,
    val symbolKey: String,
    val symbol: String,
    val name: String,
    val side: String,
    val tradeDate: String,
    val quantity: BigDecimal,
    val price: BigDecimal,
    val amount: BigDecimal,
    val fee: BigDecimal,
    val currency: String,
    val note: String? = null,
    val archived: Boolean = false,
    /** 这笔流水带来的已实现盈亏增量（卖出 / 分红 / 费用有值，买入为 0） */
    val realizedDelta: BigDecimal = BigDecimal.ZERO,
    /** 现金影响：买入为负、卖出 / 分红为正、费用为负 */
    val cashFlow: BigDecimal = BigDecimal.ZERO,
)

/** 记一笔 / 改一笔的输入。 */
data class TransactionDraft(
    val side: String,
    val tradeDate: String,
    val quantity: BigDecimal = BigDecimal.ZERO,
    val price: BigDecimal = BigDecimal.ZERO,
    val amount: BigDecimal = BigDecimal.ZERO,
    val fee: BigDecimal = BigDecimal.ZERO,
    val note: String? = null,
)

/**
 * 某个标的的台账上下文（期初 + 未归档流水，按 tradeDate / createdAt 升序，与结算顺序一致）。
 *
 * 「记一笔」面板靠它判断「这一笔卖出超不超仓」：编辑历史卖出时，可用数量是
 * 「期初 + 这笔之前的流水」重放出来的数量，而不是已经被这笔扣减过的当前持仓。
 */
data class LedgerBook(
    val symbolKey: String,
    val openQuantity: BigDecimal = BigDecimal.ZERO,
    val openAvgCost: BigDecimal = BigDecimal.ZERO,
    val txs: List<TransactionRecord> = emptyList(),
)

/** 流水页一次性需要的全部数据（汇总 + 明细 + 可记标的）。 */
data class TransactionsPage(
    val portfolioId: String,
    val portfolioName: String,
    val baseCurrency: String,
    /** 期初已实现盈亏（启用流水之前手填的那个数） */
    val opening: BigDecimal = BigDecimal.ZERO,
    /** 流水累计已实现（已折算到组合基准币种） */
    val ledgerSum: BigDecimal = BigDecimal.ZERO,
    /** 合计 = 期初 + 流水，与首页「已实现盈亏」同一个数 */
    val total: BigDecimal = BigDecimal.ZERO,
    val rows: List<TransactionRecord> = emptyList(),
    val holdings: List<LedgerHolding> = emptyList(),
    /** 各标的的台账上下文（键为 symbolKey），供「记一笔」面板做超仓校验与精确预览 */
    val books: Map<String, LedgerBook> = emptyMap(),
    /** 「记一笔」可选的标的：当前持仓 + 已清仓（补记历史流水用） */
    val candidates: List<LedgerHolding> = emptyList(),
    /** 已清仓标的的累计盈亏（按标的汇总，界面折叠展示） */
    val closed: List<ClosedPosition> = emptyList(),
    /** 本月 / 今年 / 全部三个区间的合计（未归档流水） */
    val stats: List<TxPeriodStat> = emptyList(),
    /** 已并入期初的流水笔数（它们不在 [stats] 里，界面要提示一句） */
    val archivedCount: Int = 0,
)