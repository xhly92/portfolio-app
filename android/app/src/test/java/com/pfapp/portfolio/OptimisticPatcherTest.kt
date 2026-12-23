package com.pfapp.portfolio

import com.pfapp.portfolio.data.repository.HoldingOp
import com.pfapp.portfolio.data.repository.OptimisticPatcher
import com.pfapp.portfolio.domain.model.Allocation
import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.Fx
import com.pfapp.portfolio.domain.model.Health
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.model.MarketStatus
import com.pfapp.portfolio.domain.model.Overview
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.PortfolioInfo
import com.pfapp.portfolio.domain.model.PortfolioSummary
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal

class OptimisticPatcherTest {

    private val fx = Fx(BigDecimal("7.0"), "2026-12-18", "test")
    private val health = Health(score = 90, grade = "A", gradeLabel = "优秀", warnings = emptyList())
    private val allocation = Allocation(emptyList(), emptyList(), emptyList(), emptyList())
    private val nvda = HoldingBasic(
        id = "h1",
        symbolKey = "US:NVDA",
        symbol = "NVDA",
        market = "US",
        assetType = "STOCK",
        name = "英伟达",
        currency = "USD",
        sector = "半导体",
        quantity = BigDecimal("10"),
        avgCost = BigDecimal("100"),
        lastPrice = BigDecimal("141.22"),
        prevClose = BigDecimal("137.77"),
        priceTs = null,
        priceSource = "test",
        stale = false,
        marketValue = BigDecimal("1412.20"),
        marketValueDisplay = BigDecimal("1412.20"),
        weight = BigDecimal("100"),
        pnl = BigDecimal("412.20"),
        pnlDisplay = BigDecimal("412.20"),
        pnlPct = BigDecimal("41.22"),
        todayPnl = BigDecimal("34.50"),
        todayPnlPct = BigDecimal("2.50"),
        todayChange = BigDecimal("3.45"),
        todayPnlDisplay = BigDecimal("34.50"),
        todayContributionPct = BigDecimal("2.50"),
    )
    private val summary = PortfolioSummary(
        portfolio = PortfolioInfo("p1", "美股长持", "USD", null, BigDecimal("123.45")),
        displayCurrency = "USD",
        fx = fx,
        marketStatus = listOf(MarketStatus("US", "美股", true)),
        totalValue = BigDecimal("1412.20"),
        totalCost = BigDecimal("1000.00"),
        totalPnl = BigDecimal("535.65"),
        totalPnlPct = BigDecimal("53.57"),
        todayPnl = emptyList(),
        health = health,
        allocation = allocation,
        holdings = listOf(nvda),
        generatedAt = null,
        prevValueDisplay = BigDecimal("1377.70"),
        realizedPnl = BigDecimal("123.45"),
    )

    private fun asset(key: String, symbol: String, last: String, prev: String) = AssetOption(
        symbolKey = key,
        symbol = symbol,
        market = "US",
        assetType = "ETF",
        name = symbol,
        pinyin = null,
        currency = "USD",
        lastPrice = BigDecimal(last),
        prevClose = BigDecimal(prev),
        pctChg = null,
    )

    @Test
    fun addNewHolding_recomputesTotalsWeightsAndTodayPnl() {
        val qqq = asset("US:QQQ", "QQQ", "677.90", "667.39")
        val op = HoldingOp.Add("p1", qqq, BigDecimal("5"), BigDecimal("600"))
        val out = OptimisticPatcher.patchSummary(summary, listOf(op))

        assertEquals(2, out.holdings.size)
        // 按展示市值降序：QQQ 3389.5 > NVDA 1412.2
        assertEquals("US:QQQ", out.holdings[0].symbolKey)
        assertEquals(0, BigDecimal("3389.50").compareTo(out.holdings[0].marketValue))
        assertEquals("70.59", out.holdings[0].weight.toPlainString())
        assertEquals("29.41", out.holdings[1].weight.toPlainString())
        // 总资产净值只算当前持仓 4801.70；累计总收益 = (4801.70 + 已实现 123.45) - 4000 = 925.15
        assertEquals(0, BigDecimal("4801.70").compareTo(out.totalValue))
        assertEquals(0, BigDecimal("4000.00").compareTo(out.totalCost))
        assertEquals(0, BigDecimal("925.15").compareTo(out.totalPnl))
        assertEquals(0, BigDecimal("23.13").compareTo(out.totalPnlPct))
        // 已实现盈亏不受持仓变动影响，且持仓权重仍按持仓市值合计计算
        assertEquals(0, BigDecimal("123.45").compareTo(out.realizedPnl))
        // 今日盈亏行被重算（QQQ: (677.9-667.39)*5=52.55；NVDA: 34.50；合计 87.05）
        assertEquals(1, out.todayPnl.size)
        assertEquals(0, BigDecimal("87.05").compareTo(out.todayPnl[0].amount))
    }

    @Test
    fun addExistingSymbol_mergesQuantityAndWeightedAverageCost() {
        val op = HoldingOp.Add("p1", asset("US:NVDA", "NVDA", "141.22", "137.77"), BigDecimal("10"), BigDecimal("90"))
        val out = OptimisticPatcher.patchSummary(summary, listOf(op))

        assertEquals(1, out.holdings.size)
        val h = out.holdings[0]
        assertEquals(0, BigDecimal("20").compareTo(h.quantity))
        assertEquals(0, BigDecimal("95").compareTo(h.avgCost))
        assertEquals(0, BigDecimal("924.40").compareTo(h.pnl))
        assertEquals("48.65", h.pnlPct.toPlainString())
        assertEquals(0, BigDecimal("2824.40").compareTo(out.totalValue))
        assertEquals(0, BigDecimal("1900.00").compareTo(out.totalCost))
        assertEquals(0, BigDecimal("1047.85").compareTo(out.totalPnl))
    }

    @Test
    fun updateHolding_recomputesDerivedFields() {
        val op = HoldingOp.Update(
            portfolioId = "p1",
            holdingId = "h1",
            symbolKey = "US:NVDA",
            oldQuantity = BigDecimal("10"),
            oldAvgCost = BigDecimal("100"),
            newQuantity = BigDecimal("5"),
            newAvgCost = BigDecimal("110"),
        )
        val out = OptimisticPatcher.patchSummary(summary, listOf(op))

        val h = out.holdings[0]
        assertEquals(0, BigDecimal("5").compareTo(h.quantity))
        assertEquals(0, BigDecimal("706.10").compareTo(h.marketValue))
        assertEquals(0, BigDecimal("706.10").compareTo(h.marketValueDisplay))
        assertEquals(0, BigDecimal("706.10").compareTo(out.totalValue))
        assertEquals(0, BigDecimal("550.00").compareTo(out.totalCost))
        assertEquals(0, BigDecimal("279.55").compareTo(out.totalPnl))
        assertEquals(0, BigDecimal("50.83").compareTo(out.totalPnlPct))
        assertEquals(0, BigDecimal("28.38").compareTo(h.pnlPct))
    }

    @Test
    fun overviewUpdate_adjustsMergedQuantityAcrossPortfolios() {
        // 全部资产视图里 NVDA 是两个组合合并后的 15 股 @100（组合 A 10 股 + 组合 B 5 股）
        val merged = nvda.copy(
            id = null,
            quantity = BigDecimal("15"),
            marketValue = BigDecimal("2118.30"),
            marketValueDisplay = BigDecimal("2118.30"),
            pnl = BigDecimal("618.30"),
            pnlDisplay = BigDecimal("618.30"),
            pnlPct = BigDecimal("41.22"),
            todayPnl = BigDecimal("51.75"),
            todayPnlDisplay = BigDecimal("51.75"),
        )
        val overview = Overview(
            displayCurrency = "USD",
            fx = fx,
            marketStatus = listOf(MarketStatus("US", "美股", true)),
            totalValue = BigDecimal("2118.30"),
            totalCost = BigDecimal("1500.00"),
            totalPnl = BigDecimal("618.30"),
            totalPnlPct = BigDecimal("41.22"),
            todayPnl = emptyList(),
            health = health,
            allocation = allocation,
            holdings = listOf(merged),
            portfolios = listOf(
                PortfolioBrief("p1", "美股长持", "USD", 1, BigDecimal("1412.20"), BigDecimal("1000"), BigDecimal("412.20"), BigDecimal("41.22"), emptyList(), 90, "A"),
                PortfolioBrief("p2", "另一个", "USD", 1, BigDecimal("706.10"), BigDecimal("500"), BigDecimal("206.10"), BigDecimal("41.22"), emptyList(), 90, "A"),
            ),
            generatedAt = null,
            prevValueDisplay = BigDecimal("2066.55"),
        )
        val op = HoldingOp.Update(
            portfolioId = "p1",
            holdingId = "h1",
            symbolKey = "US:NVDA",
            oldQuantity = BigDecimal("10"),
            oldAvgCost = BigDecimal("100"),
            newQuantity = BigDecimal("20"),
            newAvgCost = BigDecimal("106"),
        )
        val out = OptimisticPatcher.patchOverview(overview, listOf(op))

        val h = out.holdings[0]
        // 合并数量 15 - 10 + 20 = 25；合并成本 1500 - 1000 + 2120 = 2620 → 均价 104.8
        assertEquals(0, BigDecimal("25").compareTo(h.quantity))
        assertEquals("104.8000", h.avgCost.toPlainString())
        assertEquals(0, BigDecimal("3530.50").compareTo(out.totalValue))
        assertEquals(0, BigDecimal("2620.00").compareTo(out.totalCost))
    }
}