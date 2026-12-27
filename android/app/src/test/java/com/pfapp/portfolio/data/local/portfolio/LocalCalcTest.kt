package com.pfapp.portfolio.data.local.portfolio

import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.domain.model.FamilyAssetCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 本地只读计算的口径测试：断网时界面上这些数字就是用它们算出来的，必须和后端一致。
 */
class LocalCalcTest {

    private val fx = FxRates(usdCny = BigDecimal("7.0"))
    private val today = LocalDate.of(2026, 12, 25)

    private fun pf(id: String = "p-1", base: String = "USD", realized: String = "0") = CalcPortfolio(
        id = id,
        name = "美股长持",
        baseCurrency = base,
        realizedPnl = BigDecimal(realized),
        createdAt = "2026-01-01T00:00:00Z",
    )

    private fun nvda() = CalcAsset(
        symbolKey = "US:NVDA",
        market = "US",
        assetType = "stock",
        name = "英伟达",
        currency = "USD",
        sector = "半导体",
        lastPrice = BigDecimal("120"),
        prevClose = BigDecimal("118"),
        priceTs = "2026-12-24T20:00:00Z",
    )

    private fun input(
        assets: List<CalcAsset> = listOf(nvda()),
        familyItems: List<CalcFamilyItem> = emptyList(),
        display: String = "USD",
    ) = LocalCalcInput(
        portfolios = listOf(pf()),
        holdings = listOf(CalcHolding("p-1", "US:NVDA", BigDecimal("10"), BigDecimal("100"))),
        assets = assets,
        familyItems = familyItems,
        displayCurrency = display,
        fx = fx,
        today = today,
    )

    @Test
    fun `汇率换算只走 USD 与 CNY，且没汇率时不做猜测`() {
        assertEquals(0, LocalCalc.convert(BigDecimal("100"), "USD", "CNY", fx).compareTo(BigDecimal("700")))
        assertEquals(0, LocalCalc.convert(BigDecimal("700"), "CNY", "USD", fx).compareTo(BigDecimal("100")))
        assertEquals(0, LocalCalc.convert(BigDecimal("100"), "USD", "CNY", FxRates.NONE).compareTo(BigDecimal("100")))
        assertEquals(0, LocalCalc.convert(BigDecimal("100"), "USD", "USD", fx).compareTo(BigDecimal("100")))
    }

    @Test
    fun `组合概览用最后已知价算出市值与成本`() {
        val brief = LocalCalc.briefs(input()).single()
        assertEquals(1, brief.holdingsCount)
        assertEquals(0, brief.totalValue.compareTo(BigDecimal("1200.00")))
        assertEquals(0, brief.totalCost.compareTo(BigDecimal("1000.00")))
        assertEquals(0, brief.totalPnl.compareTo(BigDecimal("200.00")))
        assertEquals(0, brief.totalPnlPct.compareTo(BigDecimal("20.00")))
        assertNull(brief.healthScore)
    }

    @Test
    fun `展示层持仓 id 能拆回标的与组合，非法 id 返回 null`() {
        assertEquals("US:VOO" to "p-1", LocalCalc.splitHoldingDisplayId("US:VOO@p-1"))
        assertEquals("SH:600519@pf" to "x", LocalCalc.splitHoldingDisplayId("SH:600519@pf@x"))
        assertNull(LocalCalc.splitHoldingDisplayId("no-at-sign"))
        assertNull(LocalCalc.splitHoldingDisplayId("@p-1"))
        assertNull(LocalCalc.splitHoldingDisplayId("US:VOO@"))
    }

    @Test
    fun `加仓按加权平均成本合并，合计为 0 时取新成本`() {
        // 100 股 @10 + 100 股 @20 → 200 股 @15
        assertEquals(
            0,
            LocalCalc.mergeAvgCost(BigDecimal("100"), BigDecimal("10"), BigDecimal("100"), BigDecimal("20"))
                .compareTo(BigDecimal("15")),
        )
        // 111.0621 股 @699.84 再加 1 股 @700 → 仍然贴近原成本
        val merged = LocalCalc.mergeAvgCost(
            BigDecimal("111.0621"), BigDecimal("699.84"), BigDecimal("1"), BigDecimal("700"),
        )
        assertTrue(merged > BigDecimal("699.84") && merged < BigDecimal("700"))
        // 清仓后再买：合计为 0，直接采用新成本
        assertEquals(
            0,
            LocalCalc.mergeAvgCost(BigDecimal("-10"), BigDecimal("10"), BigDecimal("10"), BigDecimal("30"))
                .compareTo(BigDecimal("30")),
        )
    }

    @Test
    fun `累计总收益含已实现盈亏，分母仍是持仓成本`() {
        val realizedInput = input().copy(portfolios = listOf(pf(realized = "300")))
        // 10 股 × 成本 100 = 1000 成本；现价 120 → 市值 1200；已实现 300
        // 口径与后端一致：(1200 + 300) - 1000 = 500，百分比 500/1000 = 50%
        val summary = LocalCalc.summary(realizedInput, "p-1")!!
        assertEquals(0, summary.realizedPnl.compareTo(BigDecimal("300.00")))
        assertEquals(0, summary.totalPnl.compareTo(BigDecimal("500.00")))
        assertEquals(0, summary.totalPnlPct.compareTo(BigDecimal("50.00")))
        val brief = LocalCalc.briefs(realizedInput).single()
        assertEquals(0, brief.totalPnl.compareTo(BigDecimal("500.00")))
        assertEquals(0, brief.totalPnlPct.compareTo(BigDecimal("50.00")))
    }

    @Test
    fun `没有同步过价格时用成本价兜底并标记 stale`() {
        val noPrice = nvda().copy(lastPrice = null, prevClose = null)
        val summary = LocalCalc.summary(input(assets = listOf(noPrice)), "p-1")!!
        val holding = summary.holdings.single()
        assertTrue(holding.stale)
        assertEquals(0, holding.lastPrice.compareTo(BigDecimal("100")))
        assertEquals(0, summary.totalPnl.compareTo(BigDecimal.ZERO))
        assertEquals(0, summary.totalValue.compareTo(BigDecimal("1000.00")))
    }

    @Test
    fun `单组合汇总按展示币种换算，并给出今日盈亏与占比`() {
        val summary = LocalCalc.summary(input(display = "CNY"), "p-1")!!
        assertEquals(0, summary.totalValue.compareTo(BigDecimal("8400.00")))
        assertEquals(0, summary.totalCost.compareTo(BigDecimal("7000.00")))
        assertEquals(0, summary.totalPnl.compareTo(BigDecimal("1400.00")))
        assertEquals(0, summary.totalPnlPct.compareTo(BigDecimal("20.00")))
        // 今日：(120-118)*10 = 20 USD → 140 CNY
        val todayPnl = summary.todayPnl.single()
        assertEquals("美股", todayPnl.label)
        assertEquals(0, todayPnl.amountDisplay.compareTo(BigDecimal("140.00")))
        // 占比 100%（只有一个持仓）
        assertEquals(0, summary.holdings.single().weight.compareTo(BigDecimal("100.00")))
        assertEquals("半导体", summary.allocation.bySector.single().label)
    }

    @Test
    fun `家庭资产把条目折算成人民币，投资分类用组合市值`() {
        val items = listOf(
            CalcFamilyItem("f-1", "cash", "活期", BigDecimal("10000"), "CNY"),
            CalcFamilyItem(
                "f-2", "fixed", "三年定存", BigDecimal("20000"), "CNY",
                subType = "deposit", annualRate = BigDecimal("3"),
                startDate = "2026-01-01", maturityDate = "2027-01-24",
            ),
            CalcFamilyItem("f-3", "metal", "金条", BigDecimal("1000"), "USD", grams = BigDecimal("10")),
            CalcFamilyItem("f-4", "liability", "房贷", BigDecimal("4000"), "CNY"),
        )
        val summary = LocalCalc.familySummary(input(familyItems = items, display = "CNY"))

        assertEquals(0, summary.totalAssets.compareTo(BigDecimal("45400.00")))   // 10000+20000+7000+8400
        assertEquals(0, summary.totalLiabilities.compareTo(BigDecimal("4000.00")))
        assertEquals(0, summary.netWorth.compareTo(BigDecimal("41400.00")))
        assertEquals(0, summary.debtRatio.compareTo(BigDecimal("8.81")))
        assertEquals(4, summary.items.size)
        // 投资分类 = 组合市值（1200 USD × 7）
        assertEquals(0, summary.investmentValue.compareTo(BigDecimal("8400.00")))
        assertEquals(
            0,
            summary.category(FamilyAssetCategory.INVESTMENT.key)!!.value.compareTo(BigDecimal("8400.00")),
        )
        // 固收统计
        assertEquals(0, summary.fixedWeightedRate!!.compareTo(BigDecimal("3.00")))
        assertEquals(0, summary.fixedAnnualInterest.compareTo(BigDecimal("600.00")))
        assertEquals(0, summary.fixedDueIn90d.compareTo(BigDecimal("20000.00")))
        assertEquals(LocalDate.of(2027, 1, 24), summary.fixedNextMaturity)
        assertEquals(0, summary.fixedTotalInterest.compareTo(BigDecimal("637.81")))
        // 贵金属条目按汇率折算
        assertEquals(
            0,
            summary.items.first { it.id == "f-3" }.amountCny.compareTo(BigDecimal("7000.00")),
        )
    }

    @Test
    fun `没有任何本地数据时返回空，不会伪造组合`() {
        val empty = LocalCalcInput(emptyList(), emptyList(), emptyList(), emptyList(), "USD", fx, today, null)
        assertTrue(LocalCalc.briefs(empty).isEmpty())
        assertNull(LocalCalc.summary(empty, "p-1"))
    }

    @Test
    fun `今日盈亏涨跌幅的分母是昨收市值，不是持仓成本`() {
        // 10 股成本 100、昨收 118、现价 120：翻倍盈利后当日仍只涨 1.69%
        val summary = LocalCalc.summary(input(display = "USD"), "p-1")!!
        val today = summary.todayPnl.single()
        // 昨收市值 = 10 × 118 = 1180；(120-118)*10 = 20 → 20/1180 = 1.69%
        assertEquals(0, today.pct.compareTo(BigDecimal("1.69")))
        // 组合昨收总市值也按昨收算，不再是「当前市值 − 今日盈亏」倒推
        assertEquals(0, summary.prevValueDisplay.compareTo(BigDecimal("1180.00")))
        // 单只贡献率（百分点）：20 / 1180 × 100 = 1.69
        assertEquals(0, summary.holdings.single().todayContributionPct!!.compareTo(BigDecimal("1.69")))
        // 若按成本 1000 当分母会得到 2.00%，这里必须不是它
        assertTrue(today.pct < BigDecimal("2"))
    }

    @Test
    fun `没有昨收时不给今日盈亏与贡献率，也不污染分母`() {
        val noPrev = nvda().copy(prevClose = null)
        val summary = LocalCalc.summary(input(assets = listOf(noPrev)), "p-1")!!
        assertTrue(summary.todayPnl.isEmpty())
        assertNull(summary.holdings.single().todayContributionPct)
        assertEquals(0, summary.prevValueDisplay.compareTo(BigDecimal.ZERO))
        // 市值 / 累计收益不受影响
        assertEquals(0, summary.totalValue.compareTo(BigDecimal("1200.00")))
    }

    @Test
    fun `家庭资产给出较上月的金额与环比`() {
        val items = listOf(CalcFamilyItem("f-1", "cash", "活期", BigDecimal("10000"), "CNY"))
        val summary = LocalCalc.familySummary(
            input(familyItems = items, display = "CNY").copy(prevMonthNetWorthCny = BigDecimal("10800")),
        )
        // 净资产 = 现金 10000 + 投资 8400 = 18400；上月 10800 → +7600
        assertEquals(0, summary.netWorth.compareTo(BigDecimal("18400.00")))
        assertEquals(0, summary.monthDelta!!.compareTo(BigDecimal("7600.00")))
        assertEquals(0, summary.monthDeltaPct!!.compareTo(BigDecimal("70.37")))
        assertEquals("2026-12", summary.monthLabel)
    }

    @Test
    fun `没有上月快照时不显示环比，不会拿 0 当基数`() {
        val items = listOf(CalcFamilyItem("f-1", "cash", "活期", BigDecimal("100"), "CNY"))
        val summary = LocalCalc.familySummary(input(familyItems = items, display = "CNY"))
        assertNull(summary.monthDelta)
        assertNull(summary.monthDeltaPct)
        assertEquals("2026-12", summary.monthLabel)
    }

    @Test
    fun `港股按 HKD 汇率折算，缺这条汇率时不做换算`() {
        val hkFx = FxRates(usdCny = BigDecimal("7.0"), hkdCny = BigDecimal("0.9"))
        val hkAsset = CalcAsset(
            symbolKey = "HK:00700",
            market = "HK",
            assetType = "stock",
            name = "腾讯控股",
            currency = "HKD",
            sector = "互联网",
            lastPrice = BigDecimal("400"),
            prevClose = BigDecimal("396"),
            priceTs = "2026-12-24T08:00:00Z",
        )
        val hkInput = LocalCalcInput(
            portfolios = listOf(pf(base = "CNY")),
            holdings = listOf(CalcHolding("p-1", "HK:00700", BigDecimal("100"), BigDecimal("300"))),
            assets = listOf(hkAsset),
            displayCurrency = "CNY",
            fx = hkFx,
            today = today,
        )
        val summary = LocalCalc.summary(hkInput, "p-1")!!
        // 100 × 400 HKD × 0.9 = 36000 CNY
        assertEquals(0, summary.totalValue.compareTo(BigDecimal("36000.00")))
        assertEquals("HKD", summary.holdings.single().currency)
        // 今日：(400-396) × 100 × 0.9 = 360 CNY
        assertEquals(0, summary.todayPnl.single().amountDisplay.compareTo(BigDecimal("360.00")))

        // 没有 HKD/CNY 时原值返回（36000 HKD 不再假装等于 36000 CNY 的换算结果，而是不换算）
        val noHkd = LocalCalc.summary(hkInput.copy(fx = FxRates(usdCny = BigDecimal("7.0"))), "p-1")!!
        assertEquals(0, noHkd.totalValue.compareTo(BigDecimal("40000.00")))
    }

    // ---------------- 「全部组合」聚合视角（docs/17 第 2 步） ----------------

    private fun twoPortfolios() = LocalCalcInput(
        portfolios = listOf(
            pf(id = "p-1", base = "USD", realized = "100"),
            pf(id = "p-2", base = "CNY", realized = "500"),
        ),
        holdings = listOf(
            // 同一个标的在两个组合里都持有：合并成一行，数量相加、成本加权
            CalcHolding("p-1", "US:NVDA", BigDecimal("10"), BigDecimal("100")),
            CalcHolding("p-2", "US:NVDA", BigDecimal("10"), BigDecimal("140")),
            CalcHolding("p-2", "SH:600519", BigDecimal("5"), BigDecimal("1000")),
        ),
        assets = listOf(
            nvda(),
            CalcAsset(
                symbolKey = "SH:600519",
                market = "CN",
                assetType = "stock",
                name = "贵州茅台",
                currency = "CNY",
                sector = "白酒",
                lastPrice = BigDecimal("2000"),
                prevClose = BigDecimal("1900"),
                priceTs = "2026-12-24T07:00:00Z",
            ),
        ),
        displayCurrency = "USD",
        fx = fx,
        today = today,
    )

    @Test
    fun `全部组合把重复持仓合并成一行，成本按数量加权`() {
        val all = LocalCalc.summary(twoPortfolios(), LocalCalc.ALL_PORTFOLIO_ID)!!
        assertEquals(LocalCalc.ALL_PORTFOLIO_ID, all.portfolio.id)
        assertEquals("全部组合", all.portfolio.name)
        assertEquals(2, all.holdings.size)

        val nvdaRow = all.holdings.first { it.symbolKey == "US:NVDA" }
        assertEquals(0, nvdaRow.quantity.compareTo(BigDecimal("20")))
        // (10×100 + 10×140) / 20 = 120
        assertEquals(0, nvdaRow.avgCost.compareTo(BigDecimal("120")))
        assertEquals(0, nvdaRow.marketValueDisplay.compareTo(BigDecimal("2400.00")))
        // 聚合行不属于任何单个组合：点进去只能看标的详情，不能改持仓
        assertNull(nvdaRow.id)
    }

    @Test
    fun `全部组合的合计等于各组合合计之和，已实现按汇率折算后相加`() {
        val input = twoPortfolios()
        val all = LocalCalc.summary(input, LocalCalc.ALL_PORTFOLIO_ID)!!
        val sumOfParts = input.portfolios.map { LocalCalc.summary(input, it.id)!! }
        val expectedValue = sumOfParts.fold(BigDecimal.ZERO) { acc, s -> acc.add(s.totalValue) }
        val expectedCost = sumOfParts.fold(BigDecimal.ZERO) { acc, s -> acc.add(s.totalCost) }
        assertEquals(0, all.totalValue.compareTo(expectedValue))
        assertEquals(0, all.totalCost.compareTo(expectedCost))
        // 100 USD + 500 CNY / 7 = 171.43 USD
        assertEquals(0, all.realizedPnl.compareTo(BigDecimal("171.43")))
        // 权重是一份，加起来 100%
        val weightSum = all.holdings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.weight) }
        assertTrue(weightSum.subtract(BigDecimal("100")).abs() < BigDecimal("0.05"))
    }

    @Test
    fun `一个组合都没有时全部组合返回 null`() {
        assertNull(LocalCalc.summary(twoPortfolios().copy(portfolios = emptyList()), LocalCalc.ALL_PORTFOLIO_ID))
        assertNull(LocalCalc.summaryAll(twoPortfolios().copy(portfolios = emptyList())))
    }
}