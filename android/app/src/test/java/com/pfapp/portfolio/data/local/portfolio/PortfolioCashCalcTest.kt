package com.pfapp.portfolio.data.local.portfolio

import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.domain.model.FamilyAssetCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

/** 组合现金口径测试：余额汇总、存取校验、分红双去向与主数字/家庭资产联动。 */
class PortfolioCashCalcTest {

    private val fx = FxRates(usdCny = BigDecimal("7.0"))

    private fun tx(kind: String, amount: String, id: String = "x") =
        PortfolioCashCalc.CashTx(id = id, kind = kind, amount = BigDecimal(amount), tradeDate = "2026-12-29")

    @Test
    fun `现金余额等于分红到账加存入减取出`() {
        val txs = listOf(
            tx(PortfolioCashCalc.KIND_DIVIDEND, "431.00", "a"),
            tx(PortfolioCashCalc.KIND_DEPOSIT, "100.00", "b"),
            tx(PortfolioCashCalc.KIND_WITHDRAW, "31.00", "c"),
        )
        assertEquals(0, PortfolioCashCalc.balance(txs).compareTo(BigDecimal("500.000000")))
        val s = PortfolioCashCalc.summarize(txs)
        assertEquals(0, s.dividendIn.compareTo(BigDecimal("431")))
        assertEquals(0, s.deposited.compareTo(BigDecimal("100")))
        assertEquals(0, s.withdrawn.compareTo(BigDecimal("31")))
        assertEquals(3, s.count)
    }

    @Test
    fun `分红净额扣掉费用，再投资股数按净额除以成交价`() {
        assertEquals(0, PortfolioCashCalc.dividendNet(BigDecimal("100"), BigDecimal("2")).compareTo(BigDecimal("98")))
        assertEquals(0, PortfolioCashCalc.dividendNet(BigDecimal("1"), BigDecimal("5")).compareTo(BigDecimal.ZERO))
        // 98 / 128.93 ≈ 0.760102
        val qty = PortfolioCashCalc.reinvestQuantity(BigDecimal("98"), BigDecimal("128.93"))
        assertEquals(0, qty.compareTo(BigDecimal("0.760102")))
        // 价格无效 → 不能买
        assertEquals(0, PortfolioCashCalc.reinvestQuantity(BigDecimal("98"), BigDecimal.ZERO).compareTo(BigDecimal.ZERO))
    }

    @Test
    fun `取出不能超过当前余额`() {
        val txs = listOf(tx(PortfolioCashCalc.KIND_DIVIDEND, "431"))
        assertTrue(PortfolioCashCalc.canWithdraw(txs, BigDecimal("431")))
        assertFalse(PortfolioCashCalc.canWithdraw(txs, BigDecimal("431.01")))
        assertFalse(PortfolioCashCalc.canWithdraw(txs, BigDecimal.ZERO))
        assertFalse(PortfolioCashCalc.canWithdraw(txs, BigDecimal("-1")))
    }

    @Test
    fun `主数字含现金但累计总收益仍按持仓口径不变`() {
        val input = LocalCalcInput(
            portfolios = listOf(
                CalcPortfolio(
                    id = "p-1",
                    name = "ETF",
                    baseCurrency = "USD",
                    realizedPnl = BigDecimal("431"),
                    createdAt = "2026-01-01T00:00:00Z",
                ),
            ),
            holdings = listOf(CalcHolding("p-1", "US:SPMO", BigDecimal("192"), BigDecimal("100"))),
            assets = listOf(
                CalcAsset(
                    symbolKey = "US:SPMO",
                    market = "US",
                    assetType = "etf",
                    name = "标普500动量ETF",
                    currency = "USD",
                    sector = null,
                    lastPrice = BigDecimal("120"),
                    prevClose = BigDecimal("120"),
                    priceTs = "2026-12-24T20:00:00Z",
                ),
            ),
            displayCurrency = "USD",
            fx = fx,
            today = LocalDate.of(2026, 12, 29),
            portfolioCash = mapOf("p-1" to BigDecimal("431")),
        )
        val s = LocalCalc.summary(input, "p-1")!!
        // 持仓市值 192×120=23040；成本 192×100=19200
        assertEquals(0, s.totalValue.compareTo(BigDecimal("23040.00")))
        assertEquals(0, s.cashBalance.compareTo(BigDecimal("431.00")))
        assertEquals(0, s.netAssetValue.compareTo(BigDecimal("23471.00")))
        // 累计总收益 = (23040 + 431) − 19200 = 4271（与原来完全一致，现金不参与）
        assertEquals(0, s.totalPnl.compareTo(BigDecimal("4271.00")))

        val all = LocalCalc.summaryAll(input)!!
        assertEquals(0, all.cashBalance.compareTo(BigDecimal("431.00")))
        assertEquals(0, all.netAssetValue.compareTo(BigDecimal("23471.00")))
    }

    @Test
    fun `家庭资产把组合现金并入投资分类且不另立现金条目`() {
        val input = LocalCalcInput(
            portfolios = listOf(
                CalcPortfolio(id = "p-1", name = "ETF", baseCurrency = "USD", realizedPnl = BigDecimal("431"), createdAt = null),
            ),
            holdings = listOf(CalcHolding("p-1", "US:SPMO", BigDecimal("10"), BigDecimal("100"))),
            assets = listOf(
                CalcAsset("US:SPMO", "US", "etf", "标普500动量ETF", "USD", null, BigDecimal("120"), BigDecimal("120"), "2026-12-24T20:00:00Z"),
            ),
            displayCurrency = "USD",
            fx = fx,
            today = LocalDate.of(2026, 12, 29),
            portfolioCash = mapOf("p-1" to BigDecimal("431")),
        )
        val fam = LocalCalc.familySummary(input)
        // 现金不另立条目：家庭资产明细里没有来自组合的现金行
        assertTrue(fam.items.isEmpty())
        // 投资分类 = 持仓市值 10×120×7 = 8400 + 现金 431×7 = 3017 → 11417 CNY
        assertEquals(0, fam.investmentValue.compareTo(BigDecimal("11417.00")))
        // 现金分类为 0（不重复计一次）
        assertEquals(0, fam.category(FamilyAssetCategory.CASH.key)!!.value.compareTo(BigDecimal("0")))
        // 总资产 = 投资 11417
        assertEquals(0, fam.totalAssets.compareTo(BigDecimal("11417.00")))
        assertEquals(0, fam.netWorth.compareTo(BigDecimal("11417.00")))
    }

    @Test
    fun `现金为零时家庭资产投资分类只含持仓市值`() {
        val input = LocalCalcInput(
            portfolios = listOf(CalcPortfolio(id = "p-1", name = "ETF", baseCurrency = "USD", realizedPnl = BigDecimal.ZERO, createdAt = null)),
            holdings = emptyList(),
            assets = emptyList(),
            displayCurrency = "USD",
            fx = fx,
            today = LocalDate.of(2026, 12, 29),
            portfolioCash = mapOf("p-1" to BigDecimal.ZERO),
        )
        val fam = LocalCalc.familySummary(input)
        assertTrue(fam.items.isEmpty())
        assertEquals(0, fam.investmentValue.compareTo(BigDecimal("0")))
    }
}