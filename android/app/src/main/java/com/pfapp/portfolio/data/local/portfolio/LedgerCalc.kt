package com.pfapp.portfolio.data.local.portfolio

import com.pfapp.portfolio.core.market.FxRates
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * 交易流水台账的纯结算函数（不依赖 Room / Android，方便 JVM 单测锁口径）。
 *
 * 口径（与 docs/03 记账与收益一节一致）：
 * - **摊薄成本法**：卖出不改成本价，清仓后成本归 0；
 * - **买入费用摊进成本**：`成本 = (旧数量×旧成本 + 数量×价格 + 费用) / (旧数量 + 数量)`；
 * - **卖出费用冲减已实现**：`已实现 += (价格 − 成本) × 数量 − 费用`；
 * - **分红 / 费用**：`已实现 += 金额 − 费用` / `已实现 −= 金额`；
 * - 一笔流水只属于一个币种（标的币种），跨币种换算由调用方在物化时做。
 *
 * 重放顺序由调用方保证：先按 `tradeDate`，再按 `createdAt`（同一天按录入顺序）。
 */
object LedgerCalc {

    /** 组合级期初已实现盈亏用这一行（symbolKey 固定哨兵值），其余行是各标的的期初持仓。 */
    const val PORTFOLIO_OPENING = "__portfolio__"

    const val SIDE_BUY = "BUY"
    const val SIDE_SELL = "SELL"
    const val SIDE_DIVIDEND = "DIVIDEND"
    const val SIDE_FEE = "FEE"

    val SIDES = listOf(SIDE_BUY, SIDE_SELL, SIDE_DIVIDEND, SIDE_FEE)

    fun sideLabel(side: String): String = when (side) {
        SIDE_BUY -> "买入"
        SIDE_SELL -> "卖出"
        SIDE_DIVIDEND -> "分红"
        SIDE_FEE -> "费用"
        else -> side
    }

    private val MC = MathContext(34, RoundingMode.HALF_UP)

    private fun q6(v: BigDecimal): BigDecimal = v.setScale(6, RoundingMode.HALF_UP)

    /** 一条流水（已从库里解析成数值）。 */
    data class Tx(
        val side: String,
        val quantity: BigDecimal = BigDecimal.ZERO,
        val price: BigDecimal = BigDecimal.ZERO,
        val amount: BigDecimal = BigDecimal.ZERO,
        val fee: BigDecimal = BigDecimal.ZERO,
    )

    /** 重放后的状态；`realized` 只含流水累计（不含期初），`cashFlow` 为现金影响（买入为负）。 */
    data class State(
        val quantity: BigDecimal,
        val avgCost: BigDecimal,
        val realized: BigDecimal,
        val cashFlow: BigDecimal,
    )

    /** 单笔流水结算后的增量，供流水列表展示「这笔做了什么」。 */
    data class Step(
        val realizedDelta: BigDecimal,
        val cashFlow: BigDecimal,
        val quantityAfter: BigDecimal,
        val avgCostAfter: BigDecimal,
        /** 卖出数量超过持股时被夹到 0，界面需要提示 */
        val clamped: Boolean = false,
    )

    /** 一笔流水对现金的影响：买入 −(数量×价格+费用)、卖出 +(数量×价格−费用)、分红 +(金额−费用)、费用 −金额。 */
    fun cashFlowOf(tx: Tx): BigDecimal = when (tx.side) {
        SIDE_BUY -> tx.quantity.multiply(tx.price, MC).add(tx.fee, MC).negate()
        SIDE_SELL -> tx.quantity.multiply(tx.price, MC).subtract(tx.fee, MC)
        SIDE_DIVIDEND -> tx.amount.subtract(tx.fee, MC)
        SIDE_FEE -> tx.amount.negate()
        else -> BigDecimal.ZERO
    }

    /** 重放一整串流水（`txs` 需已按 tradeDate / createdAt 升序）。 */
    fun replay(
        openQuantity: BigDecimal,
        openAvgCost: BigDecimal,
        openRealized: BigDecimal,
        txs: List<Tx>,
    ): State {
        var q = openQuantity
        var c = openAvgCost
        var realized = openRealized
        var cash = BigDecimal.ZERO
        txs.forEach { tx ->
            when (tx.side) {
                SIDE_BUY -> {
                    val addCost = tx.quantity.multiply(tx.price, MC).add(tx.fee, MC)
                    val newQ = q.add(tx.quantity)
                    c = if (newQ.signum() <= 0) q6(tx.price) else q6(q.multiply(c, MC).add(addCost, MC).divide(newQ, MC))
                    q = newQ
                }
                SIDE_SELL -> {
                    val sold = if (tx.quantity > q) q else tx.quantity
                    realized = realized.add(tx.price.subtract(c, MC).multiply(sold, MC).subtract(tx.fee, MC), MC)
                    q = q.subtract(sold)
                    if (q.signum() <= 0) {
                        q = BigDecimal.ZERO
                        c = BigDecimal.ZERO
                    }
                }
                SIDE_DIVIDEND -> realized = realized.add(tx.amount.subtract(tx.fee, MC), MC)
                SIDE_FEE -> realized = realized.subtract(tx.amount, MC)
            }
            cash = cash.add(cashFlowOf(tx), MC)
        }
        return State(quantity = q6(q), avgCost = q6(c), realized = q6(realized), cashFlow = q6(cash))
    }

    /** 逐步重放，返回每笔流水的增量（列表展示用）。 */
    fun replaySteps(
        openQuantity: BigDecimal,
        openAvgCost: BigDecimal,
        openRealized: BigDecimal,
        txs: List<Tx>,
    ): Pair<State, List<Step>> {
        var q = openQuantity
        var c = openAvgCost
        var realized = openRealized
        var cash = BigDecimal.ZERO
        val steps = ArrayList<Step>(txs.size)
        txs.forEach { tx ->
            val before = realized
            var clamped = false
            when (tx.side) {
                SIDE_BUY -> {
                    val addCost = tx.quantity.multiply(tx.price, MC).add(tx.fee, MC)
                    val newQ = q.add(tx.quantity)
                    c = if (newQ.signum() <= 0) q6(tx.price) else q6(q.multiply(c, MC).add(addCost, MC).divide(newQ, MC))
                    q = newQ
                }
                SIDE_SELL -> {
                    clamped = tx.quantity > q
                    val sold = if (clamped) q else tx.quantity
                    realized = realized.add(tx.price.subtract(c, MC).multiply(sold, MC).subtract(tx.fee, MC), MC)
                    q = q.subtract(sold)
                    if (q.signum() <= 0) {
                        q = BigDecimal.ZERO
                        c = BigDecimal.ZERO
                    }
                }
                SIDE_DIVIDEND -> realized = realized.add(tx.amount.subtract(tx.fee, MC), MC)
                SIDE_FEE -> realized = realized.subtract(tx.amount, MC)
            }
            val flow = cashFlowOf(tx)
            cash = cash.add(flow, MC)
            steps += Step(
                realizedDelta = q6(realized).subtract(q6(before), MC),
                cashFlow = q6(flow),
                quantityAfter = q6(q),
                avgCostAfter = q6(c),
                clamped = clamped,
            )
        }
        return State(q6(q), q6(c), q6(realized), q6(cash)) to steps
    }

    /** 预览：把「尚未保存的一笔」接在现有流水后面，面板底部「结算后」用。 */
    fun preview(
        openQuantity: BigDecimal,
        openAvgCost: BigDecimal,
        openRealized: BigDecimal,
        existing: List<Tx>,
        draft: Tx,
    ): Step {
        val (_, steps) = replaySteps(openQuantity, openAvgCost, openRealized, existing + draft)
        return steps.last()
    }

    /**
     * 精确预览（改账场景）：把 [draft] 放到 [txs] 的第 [index] 位（index 越界视为追加）后整体重放，
     * 返回这一笔自己那一步。后面还有流水时也能算对，不会像「从当前持仓起算」那样跑偏。
     */
    fun previewAt(
        openQuantity: BigDecimal,
        openAvgCost: BigDecimal,
        openRealized: BigDecimal,
        txs: List<Tx>,
        index: Int,
        draft: Tx,
    ): Step {
        val merged = txs.toMutableList()
        val at = if (index in txs.indices) index else merged.size
        if (at == merged.size) merged.add(draft) else merged[at] = draft
        val (_, steps) = replaySteps(openQuantity, openAvgCost, openRealized, merged)
        return steps.getOrNull(at) ?: Step(BigDecimal.ZERO, BigDecimal.ZERO, openQuantity, openAvgCost)
    }

    /**
     * 某一笔流水「可以卖多少」：只重放它之前的流水（[beforeIndex] 不含自己）。
     *
     * 编辑一笔历史卖出时，可用数量不是当前持仓（那已经被这笔以及之后的流水扣过），
     * 而是「期初 + 这笔之前的所有流水」重放出来的数量。
     */
    fun availableQuantity(
        openQuantity: BigDecimal,
        openAvgCost: BigDecimal,
        txs: List<Tx>,
        beforeIndex: Int,
    ): BigDecimal {
        val head = txs.take(beforeIndex.coerceIn(0, txs.size))
        return replay(openQuantity, openAvgCost, BigDecimal.ZERO, head).quantity
    }

    /** 币种换算（委托 [FxRates]）：CNY 恒为 1，USD / HKD 经 CNY 中转；缺汇率时原样返回。 */
    fun convert(amount: BigDecimal, from: String, to: String, fx: FxRates): BigDecimal =
        fx.convert(amount, from, to)
}