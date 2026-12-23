package com.pfapp.portfolio.data.repository

import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.model.Overview
import com.pfapp.portfolio.domain.model.PortfolioSummary
import com.pfapp.portfolio.domain.model.TodayPnl
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * 乐观更新（本地立即生效）：
 * 添加/修改持仓时不等后端返回，先用客户端缓存的数据 + 后端相同的计算口径重算一遍，
 * 让 UI 立刻刷新；后端同步完成后由仓库触发静默重拉，用服务端数据覆盖校正。
 */
sealed interface HoldingOp {
    val portfolioId: String

    data class Add(
        override val portfolioId: String,
        val asset: AssetOption,
        val quantity: BigDecimal,
        val avgCost: BigDecimal,
    ) : HoldingOp

    data class Update(
        override val portfolioId: String,
        val holdingId: String,
        val symbolKey: String,
        val oldQuantity: BigDecimal,
        val oldAvgCost: BigDecimal,
        val newQuantity: BigDecimal,
        val newAvgCost: BigDecimal,
    ) : HoldingOp
}

data class OptimisticTotals(
    val totalValue: BigDecimal,
    val totalCost: BigDecimal,
    val totalPnl: BigDecimal,
    val totalPnlPct: BigDecimal,
    val prevValueDisplay: BigDecimal,
)

object OptimisticPatcher {
    private val ZERO = BigDecimal.ZERO
    private val HUNDRED = BigDecimal("100")

    private fun BigDecimal.q2(): BigDecimal = setScale(2, RoundingMode.HALF_UP)
    private fun BigDecimal.q4(): BigDecimal = setScale(4, RoundingMode.HALF_UP)

    /** 显式指定精度做除法：Kotlin 的 BigDecimal `/` 会按被除数 scale 截断，这里对齐后端 Decimal 的高精度 */
    private fun div(a: BigDecimal, b: BigDecimal): BigDecimal =
        if (b.signum() == 0) ZERO else a.divide(b, MathContext(34, RoundingMode.HALF_UP))

    private fun convert(amount: BigDecimal, from: String, to: String, fxUsdCny: BigDecimal): BigDecimal {
        if (from == to) return amount
        if (from == "USD" && to == "CNY") return amount * fxUsdCny
        if (from == "CNY" && to == "USD") return div(amount, fxUsdCny)
        return amount
    }

    /** 按最新数量/成本重算单只持仓的展示字段（与后端 compute_summary 口径一致） */
    fun patchHolding(
        h: HoldingBasic,
        quantity: BigDecimal,
        avgCost: BigDecimal,
        displayCurrency: String,
        fxUsdCny: BigDecimal,
    ): HoldingBasic {
        val last = h.lastPrice
        val prev = h.prevClose ?: ZERO
        val mv = quantity * last
        val cost = quantity * avgCost
        val pnl = mv - cost
        val pnlPct = if (cost.signum() > 0) div(pnl * HUNDRED, cost) else ZERO
        val mvDisplay = convert(mv, h.currency, displayCurrency, fxUsdCny)
        val pnlDisplay = convert(pnl, h.currency, displayCurrency, fxUsdCny)
        val todayChange = if (prev.signum() > 0) last - prev else ZERO
        val todayPnl = if (prev.signum() > 0) quantity * todayChange else ZERO
        val todayPnlPct = if (prev.signum() > 0) div(todayChange * HUNDRED, prev) else ZERO
        val todayDisplay = convert(todayPnl, h.currency, displayCurrency, fxUsdCny)
        return h.copy(
            quantity = quantity.q4(),
            avgCost = avgCost.q4(),
            marketValue = mv.q2(),
            marketValueDisplay = mvDisplay.q2(),
            pnl = pnl.q2(),
            pnlDisplay = pnlDisplay.q2(),
            pnlPct = pnlPct.q2(),
            todayChange = todayChange.q4(),
            todayPnl = todayPnl.q2(),
            todayPnlPct = todayPnlPct.q2(),
            todayPnlDisplay = todayDisplay.q2(),
        )
    }

    private fun newHolding(asset: AssetOption, quantity: BigDecimal, avgCost: BigDecimal): HoldingBasic {
        val last = asset.lastPrice ?: ZERO
        return HoldingBasic(
            id = null,
            symbolKey = asset.symbolKey,
            symbol = asset.symbol,
            market = asset.market,
            assetType = asset.assetType,
            name = asset.name,
            currency = asset.currency,
            sector = null,
            quantity = quantity,
            avgCost = avgCost,
            lastPrice = last,
            prevClose = asset.prevClose,
            priceTs = null,
            priceSource = null,
            stale = last.signum() <= 0,
            marketValue = ZERO,
            marketValueDisplay = ZERO,
            weight = ZERO,
            pnl = ZERO,
            pnlDisplay = ZERO,
            pnlPct = ZERO,
            todayPnl = null,
            todayPnlPct = null,
        )
    }

    /** 依次应用 ops（添加 / 修改），返回新的持仓列表 */
    private fun applyOps(
        base: List<HoldingBasic>,
        ops: List<HoldingOp>,
        displayCurrency: String,
        fxUsdCny: BigDecimal,
    ): List<HoldingBasic> {
        var list = base
        for (op in ops) {
            when (op) {
                is HoldingOp.Add -> {
                    val idx = list.indexOfFirst { it.symbolKey == op.asset.symbolKey }
                    list = if (idx >= 0) {
                        val old = list[idx]
                        val newQty = old.quantity + op.quantity
                        val newCost = if (newQty.signum() > 0) {
                            div(old.quantity * old.avgCost + op.quantity * op.avgCost, newQty)
                        } else op.avgCost
                        val patched = patchHolding(old, newQty, newCost, displayCurrency, fxUsdCny)
                        list.toMutableList().also { it[idx] = patched }
                    } else {
                        val created = patchHolding(
                            newHolding(op.asset, op.quantity, op.avgCost),
                            op.quantity,
                            op.avgCost,
                            displayCurrency,
                            fxUsdCny,
                        )
                        list + created
                    }
                }

                is HoldingOp.Update -> {
                    val idx = list.indexOfFirst {
                        (op.holdingId.isNotEmpty() && it.id == op.holdingId) || it.symbolKey == op.symbolKey
                    }
                    if (idx >= 0) {
                        val old = list[idx]
                        val patched = patchHolding(old, op.newQuantity, op.newAvgCost, displayCurrency, fxUsdCny)
                        list = list.toMutableList().also { it[idx] = patched }
                    }
                }
            }
        }
        return list
    }

    private fun recompute(
        holdings: List<HoldingBasic>,
        displayCurrency: String,
        fxUsdCny: BigDecimal,
        existingToday: List<TodayPnl>,
        realizedPnl: BigDecimal,
    ): Pair<List<HoldingBasic>, Pair<OptimisticTotals, List<TodayPnl>>> {
        var holdingsValue = ZERO
        var totalCost = ZERO
        var prevValueDisplay = ZERO
        val marketAmount = LinkedHashMap<String, BigDecimal>()
        val marketPrev = LinkedHashMap<String, BigDecimal>()
        val marketCcy = LinkedHashMap<String, String>()

        for (h in holdings) {
            val mvDisplay = convert(h.marketValue, h.currency, displayCurrency, fxUsdCny)
            holdingsValue += mvDisplay
            totalCost += convert(h.quantity * h.avgCost, h.currency, displayCurrency, fxUsdCny)
            val prev = h.prevClose ?: ZERO
            prevValueDisplay += convert(h.quantity * prev, h.currency, displayCurrency, fxUsdCny)
            marketAmount[h.market] = (marketAmount[h.market] ?: ZERO) + (h.todayPnl ?: ZERO)
            marketPrev[h.market] = (marketPrev[h.market] ?: ZERO) + h.quantity * prev
            marketCcy[h.market] = h.currency
        }

        val withWeights = holdings.map { h ->
            val mvDisplay = convert(h.marketValue, h.currency, displayCurrency, fxUsdCny)
            // 持仓权重仍按持仓市值合计计算，不受已实现盈亏影响
            val weight = if (holdingsValue.signum() > 0) div(mvDisplay * HUNDRED, holdingsValue) else ZERO
            val todayDisplay = convert(h.todayPnl ?: ZERO, h.currency, displayCurrency, fxUsdCny)
            val contribution = if (prevValueDisplay.signum() > 0) div(todayDisplay * HUNDRED, prevValueDisplay) else ZERO
            h.copy(weight = weight.q2(), todayContributionPct = contribution.q2())
        }.sortedByDescending { it.marketValueDisplay }

        // 与后端一致：总资产净值只算当前持仓市值；累计总收益 = (总资产净值 + 已实现盈亏) - 当前持仓总成本
        val totalValue = holdingsValue
        val totalPnl = (holdingsValue + realizedPnl) - totalCost
        val totalPnlPct = if (totalCost.signum() > 0) div(totalPnl * HUNDRED, totalCost) else ZERO
        val totals = OptimisticTotals(
            totalValue = totalValue.q2(),
            totalCost = totalCost.q2(),
            totalPnl = totalPnl.q2(),
            totalPnlPct = totalPnlPct.q2(),
            prevValueDisplay = prevValueDisplay.q2(),
        )

        val todayRows = mutableListOf<TodayPnl>()
        for (market in listOf("CN", "US")) {
            val amount = marketAmount[market] ?: continue
            val prev = marketPrev[market] ?: ZERO
            val ccy = marketCcy[market] ?: continue
            val label = existingToday.firstOrNull { it.market == market }?.label
                ?: if (market == "CN") "A股" else "美股"
            val pct = if (prev.signum() > 0) div(amount * HUNDRED, prev) else ZERO
            todayRows += TodayPnl(
                market = market,
                label = label,
                currency = ccy,
                amount = amount.q2(),
                amountDisplay = convert(amount, ccy, displayCurrency, fxUsdCny).q2(),
                pct = pct.q2(),
            )
        }
        return withWeights to (totals to todayRows)
    }

    /** 单组合视图的乐观更新 */
    fun patchSummary(summary: PortfolioSummary, ops: List<HoldingOp>): PortfolioSummary {
        val relevant = ops.filter { it.portfolioId == summary.portfolio.id }
        if (relevant.isEmpty()) return summary
        val display = summary.displayCurrency
        val fx = summary.fx.usdCny
        val patched = applyOps(summary.holdings, relevant, display, fx)
        val (holdings, rest) = recompute(patched, display, fx, summary.todayPnl, summary.realizedPnl)
        val (totals, today) = rest
        return summary.copy(
            holdings = holdings,
            totalValue = totals.totalValue,
            totalCost = totals.totalCost,
            totalPnl = totals.totalPnl,
            totalPnlPct = totals.totalPnlPct,
            prevValueDisplay = totals.prevValueDisplay,
            todayPnl = today,
        )
    }

    /** 「全部资产」聚合视图的乐观更新（按 symbol 合并，和 merge_views_by_symbol 口径一致） */
    fun patchOverview(overview: Overview, ops: List<HoldingOp>): Overview {
        if (ops.isEmpty()) return overview
        val display = overview.displayCurrency
        val fx = overview.fx.usdCny
        var list = overview.holdings
        for (op in ops) {
            when (op) {
                is HoldingOp.Add -> {
                    val idx = list.indexOfFirst { it.symbolKey == op.asset.symbolKey }
                    list = if (idx >= 0) {
                        val old = list[idx]
                        val newQty = old.quantity + op.quantity
                        val newCost = if (newQty.signum() > 0) {
                            div(old.quantity * old.avgCost + op.quantity * op.avgCost, newQty)
                        } else op.avgCost
                        list.toMutableList().also { it[idx] = patchHolding(old, newQty, newCost, display, fx) }
                    } else {
                        val created = patchHolding(
                            newHolding(op.asset, op.quantity, op.avgCost),
                            op.quantity,
                            op.avgCost,
                            display,
                            fx,
                        )
                        list + created
                    }
                }

                is HoldingOp.Update -> {
                    val idx = list.indexOfFirst { it.symbolKey == op.symbolKey }
                    if (idx >= 0) {
                        val old = list[idx]
                        val newQty = (old.quantity - op.oldQuantity + op.newQuantity).max(ZERO)
                        val newCostTotal = old.quantity * old.avgCost - op.oldQuantity * op.oldAvgCost + op.newQuantity * op.newAvgCost
                        val newAvg = if (newQty.signum() > 0) div(newCostTotal, newQty) else ZERO
                        list = list.toMutableList().also { it[idx] = patchHolding(old, newQty, newAvg, display, fx) }
                    }
                }
            }
        }
        val (holdings, rest) = recompute(list, display, fx, overview.todayPnl, overview.realizedPnl)
        val (totals, today) = rest
        return overview.copy(
            holdings = holdings,
            totalValue = totals.totalValue,
            totalCost = totals.totalCost,
            totalPnl = totals.totalPnl,
            totalPnlPct = totals.totalPnlPct,
            prevValueDisplay = totals.prevValueDisplay,
            todayPnl = today,
        )
    }
}