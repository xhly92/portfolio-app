package com.pfapp.portfolio.data.local.portfolio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 日快照「按行情所属交易日归属」与缺价判断的单测（纯函数，不碰 Room）。 */
class LocalSnapshotsDateTest {

    private fun holding(symbolKey: String) = LocalHoldingEntity(
        id = "h-$symbolKey",
        portfolioId = "p1",
        symbolKey = symbolKey,
    )

    private fun asset(symbolKey: String, market: String, priceTs: String?, lastPrice: String? = "100") =
        LocalAssetEntity(
            symbolKey = symbolKey,
            market = market,
            lastPrice = lastPrice,
            priceTs = priceTs,
        )

    @Test
    fun `美股收盘价归属纽约当天 北京次日早上打开仍写纽约那一天`() {
        // 腾讯美股时间戳 2026-12-28 16:00:01（纽约）→ UTC 2026-12-28T21:00:01Z；北京此时是 12-29 05:00
        val assets = mapOf("US:VOO" to asset("US:VOO", "US", "2026-12-28T21:00:01Z"))
        val day = sessionDateOf(listOf(holding("US:VOO")), assets, today = "2026-12-29")
        assertEquals("2026-12-28", day)
    }

    @Test
    fun `美股盘中样本与收盘样本落在同一个交易日 收盘自然覆盖盘中`() {
        // 纽约 12-28 11:30 盘中 → UTC 16:30Z（北京时间 12-29 00:30）；纽约 12-28 16:00 收盘 → UTC 21:00Z
        val intraday = mapOf("US:VOO" to asset("US:VOO", "US", "2026-12-28T16:30:00Z"))
        val close = mapOf("US:VOO" to asset("US:VOO", "US", "2026-12-28T21:00:01Z"))
        val holdings = listOf(holding("US:VOO"))
        assertEquals(
            sessionDateOf(holdings, intraday, "2026-12-29"),
            sessionDateOf(holdings, close, "2026-12-29"),
        )
        assertEquals("2026-12-28", sessionDateOf(holdings, intraday, "2026-12-29"))
    }

    @Test
    fun `多市场持仓取交易日最大值`() {
        // 美股收盘归 12-28；A 股 12-29 15:00（上海）→ UTC 07:00Z → 12-29
        val assets = mapOf(
            "US:VOO" to asset("US:VOO", "US", "2026-12-28T21:00:01Z"),
            "CN:600519" to asset("CN:600519", "CN", "2026-12-29T07:00:00Z"),
        )
        val day = sessionDateOf(listOf(holding("US:VOO"), holding("CN:600519")), assets, today = "2026-12-29")
        assertEquals("2026-12-29", day)
    }

    @Test
    fun `港股时间戳按香港时区换算`() {
        // 香港 2026-12-29 16:00 → UTC 08:00Z
        val assets = mapOf("HK:00700" to asset("HK:00700", "HK", "2026-12-29T08:00:00Z"))
        assertEquals("2026-12-29", sessionDateOf(listOf(holding("HK:00700")), assets, today = "2026-12-30"))
    }

    @Test
    fun `没有任何行情时间戳时退回北京时间今天`() {
        val assets = mapOf("US:VOO" to asset("US:VOO", "US", null))
        assertEquals("2026-12-29", sessionDateOf(listOf(holding("US:VOO")), assets, today = "2026-12-29"))
        assertEquals("2026-12-29", sessionDateOf(emptyList(), assets, today = "2026-12-29"))
    }

    @Test
    fun `行情时间戳晚于北京时间今天时封顶今天`() {
        val assets = mapOf("US:VOO" to asset("US:VOO", "US", "2026-12-30T21:00:00Z"))
        assertEquals("2026-12-30", sessionDateOf(listOf(holding("US:VOO")), assets, today = "2026-12-30"))
        val future = mapOf("US:VOO" to asset("US:VOO", "US", "2026-12-31T21:00:00Z"))
        assertEquals("2026-12-30", sessionDateOf(listOf(holding("US:VOO")), future, today = "2026-12-30"))
    }

    @Test
    fun `缺价判断只看 lastPrice 是否大于 0`() {
        assertFalse(hasQuote(null))
        assertFalse(hasQuote(asset("US:VOO", "US", null, lastPrice = null)))
        assertFalse(hasQuote(asset("US:VOO", "US", null, lastPrice = "")))
        assertFalse(hasQuote(asset("US:VOO", "US", null, lastPrice = "0")))
        assertTrue(hasQuote(asset("US:VOO", "US", null, lastPrice = "679.22")))
    }
}