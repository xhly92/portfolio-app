package com.pfapp.portfolio

import com.pfapp.portfolio.data.api.AiDiagnosisStateOutDto
import com.pfapp.portfolio.data.api.OverviewOutDto
import com.pfapp.portfolio.data.api.PerformanceCurveOutDto
import com.pfapp.portfolio.data.mapper.toDomain
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class DtoMapperTest {

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    private fun loadOverview() = json.decodeFromString(
        OverviewOutDto.serializer(),
        javaClass.classLoader!!.getResource("sample_overview.json")!!.readText(),
    ).toDomain()

    private fun assertDec(expected: String, actual: BigDecimal) {
        assertEquals("BigDecimal 比较失败", 0, BigDecimal(expected).compareTo(actual))
    }

    @Test
    fun overview_totalsAreMappedFromStrings() {
        val o = loadOverview()
        assertEquals("USD", o.displayCurrency)
        assertDec("7.24", o.fx.usdCny)
        assertDec("74384.20", o.totalValue)
        assertDec("59829.52", o.totalCost)
        assertDec("14554.68", o.totalPnl)
        assertDec("24.33", o.totalPnlPct)
        assertNotNull(o.generatedAt)
        assertTrue(o.marketOpen) // 美股 is_open=true
    }

    @Test
    fun overview_todayPnlStaysSeparatePerMarket() {
        val o = loadOverview()
        assertEquals(2, o.todayPnl.size)
        val cn = o.todayPnl.first { it.market == "CN" }
        assertEquals("CNY", cn.currency)
        assertDec("3004.00", cn.amount)
        assertDec("448.10", cn.amountDisplay)
        assertDec("2.02", cn.pct)
        val us = o.todayPnl.first { it.market == "US" }
        assertEquals("USD", us.currency)
        assertDec("922.28", us.amount)
        assertDec("922.28", us.amountDisplay)
        assertDec("1.81", us.pct)
        // 各市场 pct 独立，且不相加
        assertTrue(cn.pct.compareTo(us.pct) != 0)
    }

    @Test
    fun overview_healthIsMapped() {
        val h = loadOverview().health
        assertEquals(70, h.score)
        assertEquals("B", h.grade)
        assertEquals("良好", h.gradeLabel)
        assertEquals(3, h.warnings.size)
        assertEquals(listOf(12, 10, 8), h.warnings.map { it.deducted })
        assertEquals(listOf("600519"), h.warnings[0].symbols)
    }

    @Test
    fun overview_allocationGroupsAreMapped() {
        val a = loadOverview().allocation
        val etf = a.byAssetType.first { it.key == "ETF" }
        assertDec("41.11", etf.weight)
        assertDec("30580.60", etf.value)
        val stock = a.byAssetType.first { it.key == "STOCK" }
        assertDec("58.89", stock.weight)
        assertDec("43803.60", stock.value)

        val us = a.byMarket.first { it.key == "US" }
        assertDec("69.59", us.weight)
        assertDec("51763.60", us.value)
        val cn = a.byMarket.first { it.key == "CN" }
        assertDec("30.41", cn.weight)
        assertDec("22620.60", cn.value)

        assertEquals(2, a.byCurrency.size)
        assertEquals(4, a.bySector.size)
        val broad = a.bySector.first { it.key == "broad_index" }
        assertEquals("宽基指数", broad.label)
        assertDec("34.63", broad.weight)
    }

    @Test
    fun overview_holdingsAreMapped() {
        val holdings = loadOverview().holdings
        assertEquals(4, holdings.size)
        val qqq = holdings.first { it.symbolKey == "US:QQQ" }
        assertEquals("QQQ", qqq.symbol)
        assertEquals("US", qqq.market)
        assertEquals("ETF", qqq.assetType)
        assertEquals("USD", qqq.currency)
        assertDec("34.63", qqq.weight)
        assertDec("35.58", qqq.pnlPct)
        assertDec("25760.00", qqq.marketValueDisplay)
        assertNotNull(qqq.id)
        assertNotNull(qqq.priceTs)
        assertFalse(qqq.stale)

        val moutai = holdings.first { it.symbolKey == "CN:600519" }
        assertEquals("CNY", moutai.currency)
        assertDec("163773.00", moutai.marketValue)
        assertDec("22620.60", moutai.marketValueDisplay)
        assertDec("30.41", moutai.weight)

        val bond = holdings.first { it.symbolKey == "CN:511010" }
        assertEquals("债券", bond.sector)
    }

    @Test
    fun overview_portfoliosBriefAreMapped() {
        val briefs = loadOverview().portfolios
        assertEquals(1, briefs.size)
        val p = briefs.first()
        assertEquals("p1", p.id)
        assertEquals("全部资产", p.name)
        assertEquals(4, p.holdingsCount)
        assertDec("74384.20", p.totalValue)
        assertEquals(70, p.healthScore)
        assertEquals(2, p.todayPnl.size)
    }

    @Test
    fun performanceCurve_mapsPointsAndRangeReturn() {
        val dto = json.decodeFromString(
            PerformanceCurveOutDto.serializer(),
            """{"portfolio_id":null,"range":"week","currency":"CNY",
               "points":[{"label":"2026-12-15","value":"227234.27","return_pct":"0.00"},
                         {"label":"2026-12-22","value":"236309.90","return_pct":"3.99"}],
               "base_value":"227234.27","range_return":"9075.63","range_return_pct":"3.99",
               "start_date":"2026-12-15","end_date":"2026-12-22","estimated":true}""".trimIndent(),
        ).toDomain()
        assertEquals("week", dto.range)
        assertEquals("CNY", dto.currency)
        assertEquals(2, dto.points.size)
        assertEquals("2026-12-22", dto.points[1].label)
        assertDec("236309.90", dto.points[1].value)
        assertDec("3.99", dto.points[1].returnPct)
        assertDec("227234.27", dto.baseValue)
        assertDec("9075.63", dto.rangeReturn)
        assertDec("3.99", dto.rangeReturnPct)
        assertEquals("2026-12-15", dto.startDate)
        assertEquals("2026-12-22", dto.endDate)
        assertTrue(dto.estimated)
    }

    @Test
    fun aiDiagnosis_mapsReportAndQuota() {
        val dto = json.decodeFromString(
            AiDiagnosisStateOutDto.serializer(),
            """{"enabled":true,"scope":"portfolio","portfolio_id":"p1","portfolio_name":"美股长持",
               "can_generate":true,"reason":null,"input_hash":"abc","is_cached":false,"is_stale":true,
               "report":{"id":"r1","headline":"整体稳健","summary":"组合说明",
                 "risks":[{"level":"red","title":"集中","detail":"英伟达 25.9%"}],
                 "suggestions":[{"title":"降权重","detail":"降到 25% 以下"}],
                 "watch":["科技行业"],"disclaimer":"不构成投资建议","health_score":80,
                 "prompt_version":"ai-diag-v1","model":"glm-4.7-flash","created_at":"2026-12-22T07:30:00Z"},
               "quota":{"limit":3,"used":1,"remaining":2,"resets_at":"2026-12-23T00:00:00+08:00"}}""".trimIndent(),
        ).toDomain()
        assertTrue(dto.enabled)
        assertEquals("美股长持", dto.portfolioName)
        assertTrue(dto.canGenerate)
        assertTrue(dto.isStale)
        assertFalse(dto.isCached)
        val report = dto.report!!
        assertEquals("整体稳健", report.headline)
        assertEquals(80, report.healthScore)
        assertEquals("glm-4.7-flash", report.model)
        assertEquals(1, report.risks.size)
        assertEquals("red", report.risks[0].level)
        assertEquals("降权重", report.suggestions[0].title)
        assertEquals(listOf("科技行业"), report.watch)
        assertNotNull(report.createdAt)
        assertEquals(3, dto.quota.limit)
        assertEquals(1, dto.quota.used)
        assertEquals(2, dto.quota.remaining)
    }
}