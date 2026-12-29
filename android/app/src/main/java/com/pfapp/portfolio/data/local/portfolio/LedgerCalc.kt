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

    /**
     * 公司行动：拆股 / 送转 / 合股。**这一行的 `quantity` 存的是「比例」而不是股数**
     * （1 拆 2 填 2、2 合 1 填 0.5）：数量 ×比例、均价 ÷比例，已实现盈亏与现金流都不变。
     * 之所以复用 `quantity` 列，是为了不改 Room 表结构与备份 Schema。
     */
    const val SIDE_SPLIT = "SPLIT"

    val SIDES = listOf(SIDE_BUY, SIDE_SELL, SIDE_DIVIDEND, SIDE_FEE, SIDE_SPLIT)

    fun sideLabel(side: String): String = when (side) {
        SIDE_BUY -> "买入"
        SIDE_SELL -> "卖出"
        SIDE_DIVIDEND -> "分红"
        SIDE_FEE -> "费用"
        SIDE_SPLIT -> "拆股"
        else -> side
    }

    private val MC = MathContext(34, RoundingMode.HALF_UP)

    private fun q6(v: BigDecimal): BigDecimal = v.setScale(6, RoundingMode.HALF_UP)

    /** 一条流水（已从库里解析成数值）。[date] 只用于疑似重复判断，重放本身不读它。 */
    data class Tx(
        val side: String,
        val quantity: BigDecimal = BigDecimal.ZERO,
        val price: BigDecimal = BigDecimal.ZERO,
        val amount: BigDecimal = BigDecimal.ZERO,
        val fee: BigDecimal = BigDecimal.ZERO,
        val date: String = "",
    )

    /**
     * 疑似重复：同一天、同方向、同数量同价（分红 / 费用比金额，拆股比比例；买卖忽略费用——
     * 费用差几块钱也值得提醒）。返回命中的下标，没有命中返回 -1。
     * [excludeIndex] 用于「编辑这一笔」时把它自己排除掉。
     */
    fun duplicateIndex(
        txs: List<Tx>,
        date: String,
        draft: Tx,
        excludeIndex: Int = -1,
    ): Int {
        txs.forEachIndexed { i, t ->
            if (i == excludeIndex) return@forEachIndexed
            if (t.date != date || t.side != draft.side) return@forEachIndexed
            val same = when (draft.side) {
                SIDE_BUY, SIDE_SELL ->
                    t.quantity.compareTo(draft.quantity) == 0 && t.price.compareTo(draft.price) == 0
                SIDE_DIVIDEND, SIDE_FEE -> t.amount.compareTo(draft.amount) == 0
                SIDE_SPLIT -> t.quantity.compareTo(draft.quantity) == 0
                else -> false
            }
            if (same) return i
        }
        return -1
    }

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
        // 拆股只是按比例改数量与均价，不产生现金
        SIDE_SPLIT -> BigDecimal.ZERO
        else -> BigDecimal.ZERO
    }

    /** 拆股比例是否可用（>0 且不是 1:1 的空操作） */
    fun isValidSplitRatio(ratio: BigDecimal): Boolean =
        ratio.signum() > 0 && ratio.compareTo(BigDecimal.ONE) != 0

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
                SIDE_SPLIT -> {
                    // 数量 ×比例、均价 ÷比例：市值与成本总额不变，已实现不动
                    val ratio = tx.quantity
                    if (isValidSplitRatio(ratio) && q.signum() > 0) {
                        q = q.multiply(ratio, MC)
                        c = c.divide(ratio, MC)
                    }
                }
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
                SIDE_SPLIT -> {
                    val ratio = tx.quantity
                    if (isValidSplitRatio(ratio) && q.signum() > 0) {
                        q = q.multiply(ratio, MC)
                        c = c.divide(ratio, MC)
                    }
                }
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
     * 插入式预览（改历史流水的**日期**时用）：[draft] 不替换任何一笔，而是插到 [txs] 的第 [insertIndex] 位。
     *
     * 为什么需要它：把一笔流水改成更早/更晚的日期后，它在台账里的位置变了，
     * 若仍按原下标「替换」会挤掉另一笔，预览与本机落库后的重算结果就对不上。
     */
    fun previewInsert(
        openQuantity: BigDecimal,
        openAvgCost: BigDecimal,
        openRealized: BigDecimal,
        txs: List<Tx>,
        insertIndex: Int,
        draft: Tx,
    ): Step {
        val merged = txs.toMutableList()
        val at = insertIndex.coerceIn(0, merged.size)
        merged.add(at, draft)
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

    // ---------------- 剔除资金进出的收益曲线 ----------------

    /**
     * 一个采样点：`value` 是该日快照里的组合市值（展示币种），
     * `cumFlow` 是**同一时刻**按台账算出的「累计净现金流」（买入为负、卖出/分红为正、费用为负，
     * 已折到展示币种；已归档流水并入期初也算，期初哨兵行与拆股不算）。
     */
    data class CurveSnapshot(val date: String, val value: BigDecimal, val cumFlow: BigDecimal)

    /** 曲线上一个点：累计收益额 / 累计投入本金 / 收益率（%）。 */
    data class CurvePoint(
        val profit: BigDecimal,
        val capital: BigDecimal,
        val returnPct: BigDecimal,
    )

    /**
     * 剔除加减仓失真的累计收益曲线（券商口径：**累计收益 ÷ 累计投入本金**）。
     *
     * 每个快照点自带采样时刻的累计净现金流 [CurveSnapshot.cumFlow]，与市值同一时刻由同一份台账算出：
     * - 当日累计投入本金 = 起点市值 − (当日累计净现金流 − 起点累计净现金流)；
     *   （起点之前 / 当天已发生的资金进出本来就体现在起点市值里，用累计差相减自然抵消，不重复计入）
     * - 累计收益 = 当日市值 − 累计投入本金；收益率 = 累计收益 ÷ 累计投入本金。
     *
     * 这样「中途加仓」不会把市值抬高当成赚了，「途中取钱」也不会被当成亏了；
     * 补记 / 修改一笔历史流水只改变「今天」及以后的点（历史点是当时采样的 as-known 原样），
     * 不再按流水的 `tradeDate` 去切历史点；本金被取到 ≤0 时收益率记 0（不再伪造比例），收益额照实给。
     */
    fun adjustedCurve(rows: List<CurveSnapshot>): List<CurvePoint> {
        if (rows.isEmpty()) return emptyList()
        val baseValue = rows.first().value
        val baseFlow = rows.first().cumFlow
        return rows.map { row ->
            val capital = baseValue.subtract(row.cumFlow.subtract(baseFlow, MC), MC)
            val profit = row.value.subtract(capital, MC)
            val pct = if (capital.signum() <= 0) BigDecimal.ZERO
            else profit.multiply(BigDecimal(100)).divide(capital, 2, RoundingMode.HALF_UP)
            CurvePoint(profit = q6(profit), capital = q6(capital), returnPct = pct)
        }
    }

    // ---------------- 流水区间统计（本月 / 今年 / 全部） ----------------

    /** 区间统计的一行：金额都已被调用方折到组合基准币种，这里只做加总（纯函数，好测）。 */
    data class StatRow(
        val tradeDate: String,
        val side: String,
        val realizedDelta: BigDecimal,
        val amount: BigDecimal,
        val fee: BigDecimal,
        val cashFlow: BigDecimal,
    )

    /**
     * 一个区间的合计：[from] 是含首日的 ISO 日期前缀（`2026-12` / `2026` / 空串=全部），
     * 直接按字符串比较即可（`yyyy-MM-dd` 字典序与时序一致）。
     */
    data class PeriodStat(
        val label: String,
        val realized: BigDecimal,
        val dividend: BigDecimal,
        val fee: BigDecimal,
        val netCashFlow: BigDecimal,
        val count: Int,
    )

    fun periodStat(label: String, rows: List<StatRow>, from: String): PeriodStat {
        val hit = if (from.isEmpty()) rows else rows.filter { it.tradeDate >= from }
        var realized = BigDecimal.ZERO
        var dividend = BigDecimal.ZERO
        var fee = BigDecimal.ZERO
        var cash = BigDecimal.ZERO
        hit.forEach { r ->
            realized = realized.add(r.realizedDelta, MC)
            cash = cash.add(r.cashFlow, MC)
            // 独立「费用」流水记在 amount 上，买卖/分红的费用记在 fee 上，两者都算手续费支出
            fee = fee.add(r.fee, MC).add(if (r.side == SIDE_FEE) r.amount else BigDecimal.ZERO, MC)
            if (r.side == SIDE_DIVIDEND) dividend = dividend.add(r.amount, MC)
        }
        return PeriodStat(
            label = label,
            realized = q6(realized),
            dividend = q6(dividend),
            fee = q6(fee),
            netCashFlow = q6(cash),
            count = hit.size,
        )
    }
}