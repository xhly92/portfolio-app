package com.pfapp.portfolio.data.local.portfolio

import com.pfapp.portfolio.core.market.FxRates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** 交易流水台账的结算口径（摊薄成本法）。 */
class LedgerCalcTest {

    private fun d(v: String) = BigDecimal(v)

    private fun LedgerCalc.Tx.buy(q: String, p: String, fee: String = "0") =
        copy(side = LedgerCalc.SIDE_BUY, quantity = d(q), price = d(p), fee = d(fee))

    private fun LedgerCalc.Tx.sell(q: String, p: String, fee: String = "0") =
        copy(side = LedgerCalc.SIDE_SELL, quantity = d(q), price = d(p), fee = d(fee))

    private fun LedgerCalc.Tx.dividend(amount: String, fee: String = "0") =
        copy(side = LedgerCalc.SIDE_DIVIDEND, amount = d(amount), fee = d(fee))

    private fun LedgerCalc.Tx.fee(amount: String) = copy(side = LedgerCalc.SIDE_FEE, amount = d(amount))

    private val empty = LedgerCalc.Tx(side = "")

    @Test
    fun `买入手续费摊进成本`() {
        val s = LedgerCalc.replay(d("0"), d("0"), d("0"), listOf(empty.buy("100", "10", fee = "5")))
        assertEquals(0, s.quantity.compareTo(d("100")))
        // (100×10 + 5) / 100 = 10.05
        assertEquals(0, s.avgCost.compareTo(d("10.05")))
        assertEquals(0, s.realized.signum())
        assertEquals(0, s.cashFlow.compareTo(d("-1005")))
    }

    @Test
    fun `两次买入按数量加权`() {
        val s = LedgerCalc.replay(
            d("0"), d("0"), d("0"),
            listOf(empty.buy("100", "10"), empty.buy("100", "20")),
        )
        assertEquals(0, s.quantity.compareTo(d("200")))
        assertEquals(0, s.avgCost.compareTo(d("15")))
    }

    @Test
    fun `部分卖出不改成本价 只累加已实现`() {
        val s = LedgerCalc.replay(
            d("0"), d("0"), d("0"),
            listOf(empty.buy("100", "10"), empty.sell("40", "15", fee = "2")),
        )
        assertEquals(0, s.quantity.compareTo(d("60")))
        assertEquals(0, s.avgCost.compareTo(d("10")))
        // (15 − 10) × 40 − 2 = 198
        assertEquals(0, s.realized.compareTo(d("198")))
    }

    @Test
    fun `清仓后成本归零 再买入重新起算`() {
        val s = LedgerCalc.replay(
            d("0"), d("0"), d("0"),
            listOf(
                empty.buy("100", "10"),
                empty.sell("100", "12"),
                empty.buy("50", "30"),
            ),
        )
        assertEquals(0, s.quantity.compareTo(d("50")))
        assertEquals(0, s.avgCost.compareTo(d("30")))
        assertEquals(0, s.realized.compareTo(d("200")))
    }

    @Test
    fun `期初持仓参与结算`() {
        val s = LedgerCalc.replay(
            d("200"), d("8"), d("50"),
            listOf(empty.sell("100", "12")),
        )
        assertEquals(0, s.quantity.compareTo(d("100")))
        assertEquals(0, s.avgCost.compareTo(d("8")))
        // 50 + (12 − 8) × 100 = 450
        assertEquals(0, s.realized.compareTo(d("450")))
    }

    @Test
    fun `分红计入已实现并扣费用`() {
        val s = LedgerCalc.replay(
            d("0"), d("0"), d("0"),
            listOf(empty.buy("100", "10"), empty.dividend("120", fee = "20")),
        )
        assertEquals(0, s.realized.compareTo(d("100")))
        assertEquals(0, s.cashFlow.compareTo(d("-1000").add(d("100"))))
    }

    @Test
    fun `费用减少已实现`() {
        val s = LedgerCalc.replay(
            d("0"), d("0"), d("30"),
            listOf(empty.fee("10")),
        )
        assertEquals(0, s.realized.compareTo(d("20")))
        assertEquals(0, s.cashFlow.compareTo(d("-10")))
    }

    @Test
    fun `超卖被夹到持仓数量并标记`() {
        val (_, steps) = LedgerCalc.replaySteps(
            d("0"), d("0"), d("0"),
            listOf(empty.buy("100", "10"), empty.sell("150", "12")),
        )
        assertTrue(steps.last().clamped)
        assertEquals(0, steps.last().quantityAfter.signum())
    }

    @Test
    fun `预览把未保存的一笔接在已有流水后面`() {
        val step = LedgerCalc.preview(
            d("0"), d("0"), d("0"),
            existing = listOf(empty.buy("100", "10")),
            draft = empty.sell("50", "14"),
        )
        assertEquals(0, step.realizedDelta.compareTo(d("200")))
        assertEquals(0, step.quantityAfter.compareTo(d("50")))
        assertFalse(step.clamped)
    }

    @Test
    fun `汇率支持 USD、HKD 经 CNY 中转，缺汇率时原样返回`() {
        val fx = FxRates(usdCny = d("7.2"), hkdCny = d("0.9"))
        assertEquals(0, LedgerCalc.convert(d("10"), "USD", "CNY", fx).compareTo(d("72")))
        assertEquals(0, LedgerCalc.convert(d("72"), "CNY", "USD", fx).compareTo(d("10")))
        // USD → HKD 走 CNY 中转：72 / 0.9 = 80
        assertEquals(0, LedgerCalc.convert(d("10"), "USD", "HKD", fx).compareTo(d("80")))
        assertEquals(0, LedgerCalc.convert(d("900"), "HKD", "CNY", fx).compareTo(d("810")))
        // 缺 HKD/CNY：不猜，原样返回
        assertEquals(
            0,
            LedgerCalc.convert(d("10"), "USD", "HKD", FxRates(usdCny = d("7.2"))).compareTo(d("10")),
        )
    }

    @Test
    fun `编辑历史卖出时可用数量按这笔之前的流水算`() {
        // 期初 0：买 100 → 卖 100（清仓）→ 再买 20
        val txs = listOf(
            empty.buy("100", "10"),
            empty.sell("100", "12"),
            empty.buy("20", "30"),
        )
        // 当前持仓只有 20，但那笔历史卖出的「这笔之前可卖」是 100
        assertEquals(0, LedgerCalc.availableQuantity(d("0"), d("0"), txs, beforeIndex = 1).compareTo(d("100")))
        // 最后一笔新记录（beforeIndex = size）：可用数量 = 当前持仓 20
        assertEquals(0, LedgerCalc.availableQuantity(d("0"), d("0"), txs, beforeIndex = 3).compareTo(d("20")))
        // 期初持仓也算进可用数量
        assertEquals(0, LedgerCalc.availableQuantity(d("50"), d("8"), txs, beforeIndex = 1).compareTo(d("150")))
    }

    @Test
    fun `改账预览把这一笔放回原来的位置整体重放`() {
        val txs = listOf(
            empty.buy("100", "10"),
            empty.sell("100", "12"),
            empty.buy("20", "30"),
        )
        // 把第 2 笔（下标 1）的卖出从 100 改成 40：那一刻剩 60 股，成本仍是 10
        val step = LedgerCalc.previewAt(d("0"), d("0"), d("0"), txs, index = 1, draft = empty.sell("40", "12"))
        assertEquals(0, step.quantityAfter.compareTo(d("60")))
        assertEquals(0, step.avgCostAfter.compareTo(d("10")))
        assertEquals(0, step.realizedDelta.compareTo(d("80")))
        assertFalse(step.clamped)
    }

    // ---------------- 拆股 / 送转（SPLIT） ----------------

    private fun LedgerCalc.Tx.split(ratio: String) =
        copy(side = LedgerCalc.SIDE_SPLIT, quantity = d(ratio))

    @Test
    fun `1 拆 2 股数翻倍成本减半 已实现与现金流不变`() {
        val txs = listOf(empty.buy("100", "10"), empty.split("2"))
        val s = LedgerCalc.replay(d("0"), d("0"), d("0"), txs)
        assertEquals(0, s.quantity.compareTo(d("200")))
        assertEquals(0, s.avgCost.compareTo(d("5")))
        assertEquals(0, s.realized.signum())
        // 只有买入那笔有现金流出
        assertEquals(0, s.cashFlow.compareTo(d("-1000")))
        // 市值口径不变：200 × 5 = 1000
        assertEquals(0, s.quantity.multiply(s.avgCost).compareTo(d("1000")))
    }

    @Test
    fun `2 合 1 股数减半成本翻倍 且拆股后卖出盈亏按新成本算`() {
        val txs = listOf(empty.buy("100", "10"), empty.split("0.5"), empty.sell("50", "30"))
        val s = LedgerCalc.replay(d("0"), d("0"), d("0"), txs)
        assertEquals(0, s.quantity.signum())
        // 卖 50 股，成本 20 → (30 − 20) × 50 = 500
        assertEquals(0, s.realized.compareTo(d("500")))
    }

    @Test
    fun `拆股比例非法或没有持股时是空操作`() {
        val noHolding = LedgerCalc.replay(d("0"), d("0"), d("0"), listOf(empty.split("2")))
        assertEquals(0, noHolding.quantity.signum())
        assertEquals(0, noHolding.avgCost.signum())

        val oneToOne = LedgerCalc.replay(d("10"), d("10"), d("0"), listOf(empty.split("1")))
        assertEquals(0, oneToOne.quantity.compareTo(d("10")))
        assertEquals(0, oneToOne.avgCost.compareTo(d("10")))

        assertFalse(LedgerCalc.isValidSplitRatio(d("0")))
        assertFalse(LedgerCalc.isValidSplitRatio(d("1")))
        assertTrue(LedgerCalc.isValidSplitRatio(d("1.5")))
    }

    @Test
    fun `拆股这一步不给已实现增量 也不产生现金`() {
        val (_, steps) = LedgerCalc.replaySteps(
            d("0"), d("0"), d("0"),
            listOf(empty.buy("10", "100"), empty.split("3")),
        )
        assertEquals(0, steps[1].realizedDelta.signum())
        assertEquals(0, steps[1].cashFlow.signum())
        assertEquals(0, steps[1].quantityAfter.compareTo(d("30")))
        assertEquals(0, steps[1].avgCostAfter.compareTo(d("33.333333")))
    }

    // ---------------- 区间统计（本月 / 今年 / 全部） ----------------

    private fun statRow(date: String, side: String, realized: String, amount: String, fee: String, cash: String) =
        LedgerCalc.StatRow(
            tradeDate = date,
            side = side,
            realizedDelta = d(realized),
            amount = d(amount),
            fee = d(fee),
            cashFlow = d(cash),
        )

    // ---------------- 剔除加减仓失真的收益曲线 ----------------

    private fun snap(date: String, value: String, cumFlow: String) =
        LedgerCalc.CurveSnapshot(date, d(value), d(cumFlow))

    @Test
    fun `中途加仓不会被算成赚了`() {
        // 起点 1000（累计净现金流 -1000）；第二天又买入 1000，市值变 2100
        val rows = listOf(
            snap("2026-12-01", "1000", "-1000"),
            snap("2026-12-02", "2100", "-2000"),
        )
        val pts = LedgerCalc.adjustedCurve(rows)
        assertEquals(0, pts[0].capital.compareTo(d("1000")))
        assertEquals(0, pts[0].returnPct.compareTo(BigDecimal.ZERO))
        // 本金 2000，收益 100 → 5%，而不是 (2100-1000)/1000 = 110%
        assertEquals(0, pts[1].capital.compareTo(d("2000")))
        assertEquals(0, pts[1].profit.compareTo(d("100")))
        assertEquals(0, pts[1].returnPct.compareTo(d("5")))
    }

    @Test
    fun `途中取钱不会被算成亏损`() {
        // 起点 1000；卖掉 300（现金流入 300）：本金 1000-300=700，市值 900 → 赚 200
        val rows = listOf(
            snap("2026-12-01", "1000", "-1000"),
            snap("2026-12-05", "900", "-700"),
        )
        val pts = LedgerCalc.adjustedCurve(rows)
        assertEquals(0, pts[1].capital.compareTo(d("700")))
        assertEquals(0, pts[1].profit.compareTo(d("200")))
        assertEquals(0, pts[1].returnPct.compareTo(d("28.57")))
    }

    @Test
    fun `起点当天的流水已经在起点市值里 不重复计入本金`() {
        val rows = listOf(
            snap("2026-12-01", "1000", "-1000"),
            snap("2026-12-02", "1000", "-1000"),
        )
        val pts = LedgerCalc.adjustedCurve(rows)
        assertEquals(0, pts[1].capital.compareTo(d("1000")))
        assertEquals(0, pts[1].returnPct.compareTo(BigDecimal.ZERO))
    }

    @Test
    fun `本金被取空时收益率记 0 且不造出无穷大`() {
        val rows = listOf(
            snap("2026-12-01", "1000", "-1000"),
            snap("2026-12-03", "0", "0"),
        )
        val pts = LedgerCalc.adjustedCurve(rows)
        assertEquals(0, pts[1].capital.signum())
        assertEquals(0, pts[1].returnPct.compareTo(BigDecimal.ZERO))
    }

    @Test
    fun `空仓起点之后才买入 不算收益 之后涨的才算`() {
        val rows = listOf(
            snap("2026-12-01", "0", "0"),
            snap("2026-12-02", "1000", "-1000"),
            snap("2026-12-03", "1100", "-1000"),
        )
        val pts = LedgerCalc.adjustedCurve(rows)
        assertEquals(0, pts[1].capital.compareTo(d("1000")))
        assertEquals(0, pts[1].profit.compareTo(BigDecimal.ZERO))
        assertEquals(0, pts[1].returnPct.compareTo(BigDecimal.ZERO))
        assertEquals(0, pts[2].capital.compareTo(d("1000")))
        assertEquals(0, pts[2].profit.compareTo(d("100")))
        assertEquals(0, pts[2].returnPct.compareTo(d("10")))
    }

    @Test
    fun `补记历史流水只影响当天及以后的点 不改写历史点`() {
        // 12-02 当时只买过 1000（as-known）；12-03 补记了一笔属于 12-01 的买入 500，今天市值 1600
        val rows = listOf(
            snap("2026-12-01", "1000", "-1000"),
            snap("2026-12-02", "1050", "-1000"),
            snap("2026-12-03", "1600", "-1500"),
        )
        val pts = LedgerCalc.adjustedCurve(rows)
        // 历史点保持当时口径：本金 1000、收益 50、5%
        assertEquals(0, pts[1].capital.compareTo(d("1000")))
        assertEquals(0, pts[1].profit.compareTo(d("50")))
        assertEquals(0, pts[1].returnPct.compareTo(d("5")))
        // 今天：本金 1000 + 500 = 1500，收益 100 → 6.67%
        assertEquals(0, pts[2].capital.compareTo(d("1500")))
        assertEquals(0, pts[2].profit.compareTo(d("100")))
        assertEquals(0, pts[2].returnPct.compareTo(d("6.67")))
    }

    @Test
    fun `已归档流水的净现金流照样计入本金`() {
        // 手改/删持仓时流水被归档并入期初（archived=1），累计净现金流仍然包含它 → 不会被当成白赚
        val rows = listOf(
            snap("2026-12-01", "1000", "-1000"),
            snap("2026-12-02", "2100", "-2000"),
        )
        val pts = LedgerCalc.adjustedCurve(rows)
        assertEquals(0, pts[1].capital.compareTo(d("2000")))
        assertEquals(0, pts[1].returnPct.compareTo(d("5")))
    }
    @Test
    fun `区间统计按日期前缀切分 分红与费用分别累加`() {
        val rows = listOf(
            statRow("2025-11-03", LedgerCalc.SIDE_SELL, "100", "0", "2", "598"),
            statRow("2026-01-15", LedgerCalc.SIDE_DIVIDEND, "48", "50", "2", "48"),
            statRow("2026-12-02", LedgerCalc.SIDE_BUY, "0", "0", "5", "-2005"),
            statRow("2026-12-20", LedgerCalc.SIDE_FEE, "-30", "30", "0", "-30"),
        )
        val all = LedgerCalc.periodStat("全部", rows, "")
        assertEquals(4, all.count)
        assertEquals(0, all.realized.compareTo(d("118")))
        assertEquals(0, all.dividend.compareTo(d("50")))
        // 2 + 2 + 5 + 30 = 39
        assertEquals(0, all.fee.compareTo(d("39")))
        assertEquals(0, all.netCashFlow.compareTo(d("-1389")))

        val year = LedgerCalc.periodStat("今年", rows, "2026-01-01")
        assertEquals(3, year.count)
        assertEquals(0, year.realized.compareTo(d("18")))

        val month = LedgerCalc.periodStat("本月", rows, "2026-12-01")
        assertEquals(2, month.count)
        assertEquals(0, month.realized.compareTo(d("-30")))
        assertEquals(0, month.netCashFlow.compareTo(d("-2035")))
    }

    @Test
    fun `改日期后按插入位置预览 与整段重放一致`() {
        // 台账：先买 100，再卖 40；把卖出改成「买入之前」的日期后，它应该排到最前面
        val txs = listOf(empty.buy("100", "10"), empty.sell("40", "12"))
        val movedEarlier = empty.sell("10", "12")
        val step = LedgerCalc.previewInsert(d("0"), d("0"), d("0"), txs, insertIndex = 0, draft = movedEarlier)
        // 插到最前面时前面没有买入：没有可卖数量，已实现与持仓都不会凭空变出来（夹到 0）
        assertEquals(0, step.realizedDelta.signum())
        assertEquals(0, step.quantityAfter.signum())
        assertTrue(step.clamped)

        // 插到中间（第 1 位，即买入之后）时才是正常的一笔卖出
        val inMiddle = LedgerCalc.previewInsert(d("0"), d("0"), d("0"), txs, insertIndex = 1, draft = movedEarlier)
        assertEquals(0, inMiddle.realizedDelta.compareTo(d("20")))
        assertEquals(0, inMiddle.quantityAfter.compareTo(d("90")))
    }

    @Test
    fun `改日期后可用数量按新位置重算 不按旧下标`() {
        val txs = listOf(empty.buy("100", "10"))
        // 卖出排在买入之后：可卖 100
        assertEquals(0, LedgerCalc.availableQuantity(d("0"), d("0"), txs, beforeIndex = 1).compareTo(d("100")))
        // 卖出改到买入之前（下标 0）：可卖 0
        assertEquals(0, LedgerCalc.availableQuantity(d("0"), d("0"), txs, beforeIndex = 0).signum())
    }

    @Test
    fun `疑似重复：同日同向同量同价命中 数值口径不同也算`() {
        val txs = listOf(
            empty.buy("100", "10").copy(date = "2026-12-20"),
            empty.sell("40", "12").copy(date = "2026-12-21"),
        )
        // 2.0 与 2.00 这种小数位差异不影响判断
        val draft = empty.buy("100.000000", "10.00").copy(date = "2026-12-20")
        assertEquals(0, LedgerCalc.duplicateIndex(txs, "2026-12-20", draft))
        // 日期不同 / 方向不同 / 数量不同都不算重复
        assertEquals(-1, LedgerCalc.duplicateIndex(txs, "2026-12-21", draft))
        assertEquals(-1, LedgerCalc.duplicateIndex(txs, "2026-12-20", draft.copy(side = LedgerCalc.SIDE_SELL)))
        assertEquals(-1, LedgerCalc.duplicateIndex(txs, "2026-12-20", draft.copy(quantity = d("101"))))
        // 买卖忽略费用差异：费用差几块钱也值得提醒
        assertEquals(0, LedgerCalc.duplicateIndex(txs, "2026-12-20", draft.copy(fee = d("5"))))
    }

    @Test
    fun `疑似重复：编辑时排除自己 分红费用比金额 拆股比比例`() {
        val txs = listOf(
            empty.buy("100", "10").copy(date = "2026-12-20"),
            empty.dividend("120").copy(date = "2026-12-21"),
            LedgerCalc.Tx(side = LedgerCalc.SIDE_SPLIT, quantity = d("2"), date = "2026-12-22"),
        )
        // 编辑第 0 笔（内容没改）：排除自己后不算重复
        assertEquals(-1, LedgerCalc.duplicateIndex(txs, "2026-12-20", txs[0], excludeIndex = 0))
        // 新记一笔和它一样：命中
        assertEquals(0, LedgerCalc.duplicateIndex(txs, "2026-12-20", txs[0]))
        // 分红比金额（数量价格都是 0 也不误判）
        assertEquals(1, LedgerCalc.duplicateIndex(txs, "2026-12-21", empty.dividend("120.00")))
        assertEquals(-1, LedgerCalc.duplicateIndex(txs, "2026-12-21", empty.dividend("121")))
        // 拆股比比例
        assertEquals(
            2,
            LedgerCalc.duplicateIndex(txs, "2026-12-22", LedgerCalc.Tx(side = LedgerCalc.SIDE_SPLIT, quantity = d("2.0"))),
        )
        assertEquals(
            -1,
            LedgerCalc.duplicateIndex(txs, "2026-12-22", LedgerCalc.Tx(side = LedgerCalc.SIDE_SPLIT, quantity = d("0.5"))),
        )
    }
}