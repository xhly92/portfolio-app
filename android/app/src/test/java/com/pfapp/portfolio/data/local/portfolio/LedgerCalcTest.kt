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
}