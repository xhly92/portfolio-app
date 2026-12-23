package com.pfapp.portfolio

import com.pfapp.portfolio.data.api.FeedOutDto
import com.pfapp.portfolio.data.api.InsightsOutDto
import com.pfapp.portfolio.data.api.OverviewOutDto
import com.pfapp.portfolio.data.mapper.toDomain
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** v1.1.0 新增字段与接口（今日贡献 / 评级 / 分红 / 动态流）的解析测试 */
class InsightsMappingTest {

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    private fun assertDec(expected: String, actual: BigDecimal?) {
        assertNotNull(actual)
        assertEquals("BigDecimal 比较失败", 0, BigDecimal(expected).compareTo(actual))
    }

    @Test
    fun insights_mapsAllBlocks() {
        val raw = """
        {
          "symbol_key": "US:NVDA",
          "market": "US",
          "as_of": "2026-12-21T08:00:00Z",
          "news": {
            "available": true, "reason": null, "source": "finnhub",
            "items": [
              {"id": "n1", "kind": "news", "title": "Nvidia ships new chip", "summary": "s",
               "source": "Reuters", "url": "https://example.com/1",
               "published_at": "2026-12-21T06:30:00Z", "symbol_key": "US:NVDA"}
            ]
          },
          "rating": {
            "available": true, "reason": null, "source": "finnhub",
            "periods": [
              {"period": "2026-12-01", "strong_buy": 12, "buy": 40, "hold": 8, "sell": 1, "strong_sell": 0},
              {"period": "2026-11-01", "strong_buy": 10, "buy": 38, "hold": 10, "sell": 2, "strong_sell": 0}
            ],
            "actions": [
              {"date": "2026-12-18", "firm": "Goldman Sachs", "from_grade": "Hold", "to_grade": "Buy",
               "action": "upgrade", "title": null, "url": null}
            ]
          },
          "dividends": {
            "available": true, "reason": null, "source": "yahoo", "currency": "USD",
            "frequency": "quarterly", "ttm_amount": "0.76", "yield_pct": "0.54",
            "items": [
              {"ex_date": "2026-12-10", "pay_date": "2026-12-26", "amount": "0.01"},
              {"ex_date": "2026-09-10", "pay_date": null, "amount": "0.25"}
            ]
          },
          "warnings": [
            {"code": "POSITION_DAY_DROP", "level": "yellow", "title": "单日大跌", "message": "NVDA 今日 -6.20%",
             "symbols": ["US:NVDA"], "source": "alert"}
          ]
        }
        """.trimIndent()
        val ins = json.decodeFromString(InsightsOutDto.serializer(), raw).toDomain()
        assertEquals("US:NVDA", ins.symbolKey)
        assertEquals("US", ins.market)
        assertNotNull(ins.asOf)

        assertTrue(ins.news.available)
        assertEquals(1, ins.news.items.size)
        assertEquals("Nvidia ships new chip", ins.news.items[0].title)
        assertEquals("US:NVDA", ins.news.items[0].symbolKey)
        assertNotNull(ins.news.items[0].publishedAt)

        assertTrue(ins.rating.available)
        assertEquals(2, ins.rating.periods.size)
        assertEquals(12, ins.rating.periods[0].strongBuy)
        assertEquals(61, ins.rating.periods[0].total)
        assertEquals(1, ins.rating.actions.size)
        assertEquals("Hold", ins.rating.actions[0].fromGrade)
        assertEquals("upgrade", ins.rating.actions[0].action)

        assertTrue(ins.dividends.available)
        assertEquals("quarterly", ins.dividends.frequency)
        assertDec("0.76", ins.dividends.ttmAmount)
        assertDec("0.54", ins.dividends.yieldPct)
        assertEquals(2, ins.dividends.items.size)
        assertDec("0.25", ins.dividends.items[1].amount)
        assertNull(ins.dividends.items[1].payDate)

        assertEquals(1, ins.warnings.size)
        assertEquals("yellow", ins.warnings[0].level)
        assertEquals(listOf("US:NVDA"), ins.warnings[0].symbols)
    }

    @Test
    fun insights_unavailableBlocksDegradeGracefully() {
        val raw = """
        {
          "symbol_key": "CN:600519", "market": "CN", "as_of": null,
          "news": {"available": false, "reason": "not_configured", "source": null, "items": []},
          "rating": {"available": false, "reason": "upstream_error", "source": null, "periods": [], "actions": []},
          "dividends": {"available": false, "reason": "not_supported", "source": null, "currency": null,
                        "frequency": null, "ttm_amount": null, "yield_pct": null, "items": []},
          "warnings": []
        }
        """.trimIndent()
        val ins = json.decodeFromString(InsightsOutDto.serializer(), raw).toDomain()
        assertNull(ins.asOf)
        assertFalse(ins.news.available)
        assertEquals("not_configured", ins.news.reason)
        assertFalse(ins.rating.available)
        assertTrue(ins.rating.periods.isEmpty())
        assertFalse(ins.dividends.available)
        assertNull(ins.dividends.yieldPct)
        assertTrue(ins.warnings.isEmpty())
    }

    @Test
    fun feed_mapsItemsAndHasMore() {
        val raw = """
        {
          "scope": "portfolio:p1",
          "as_of": "2026-12-21T08:00:00Z",
          "items": [
            {"id": "w1", "kind": "warning", "title": "单日大跌", "summary": "NVDA 今日 -6.20%",
             "source": null, "url": null, "published_at": null, "symbol_key": "US:NVDA", "level": "yellow"},
            {"id": "r1", "kind": "rating", "title": "Goldman Sachs：Hold → Buy", "summary": null,
             "source": "finnhub", "url": null, "published_at": "2026-12-18T00:00:00Z",
             "symbol_key": "US:NVDA", "level": null},
            {"id": "d1", "kind": "dividend", "title": "NVDA 每股派息 $0.25", "summary": null,
             "source": "yahoo", "url": null, "published_at": "2026-12-10T00:00:00Z",
             "symbol_key": "US:NVDA", "level": null}
          ],
          "has_more": true
        }
        """.trimIndent()
        val feed = json.decodeFromString(FeedOutDto.serializer(), raw).toDomain()
        assertEquals("portfolio:p1", feed.scope)
        assertTrue(feed.hasMore)
        assertEquals(3, feed.items.size)
        assertEquals("warning", feed.items[0].kind)
        assertEquals("yellow", feed.items[0].level)
        assertNull(feed.items[0].publishedAt)
        assertEquals("US:NVDA", feed.items[1].symbolKey)
        assertNotNull(feed.items[1].publishedAt)
    }

    @Test
    fun holding_mapsTodayContributionFields() {
        val raw = """
        {
          "display_currency": "USD",
          "fx": {"usd_cny": "7.10", "date": "2026-12-21", "source": "test"},
          "market_status": [],
          "total_value": "1000.00", "total_cost": "900.00", "total_pnl": "100.00", "total_pnl_pct": "11.11",
          "prev_value_display": "990.00",
          "today_pnl": [],
          "health": {"score": 90, "grade": "A", "grade_label": "优秀", "warnings": []},
          "allocation": {"by_asset_type": [], "by_market": [], "by_currency": [], "by_sector": []},
          "holdings": [
            {"id": "h1", "symbol_key": "US:NVDA", "symbol": "NVDA", "market": "US", "asset_type": "STOCK",
             "name": "NVIDIA Corp", "currency": "USD", "sector": "半导体", "quantity": "10", "avg_cost": "100",
             "last_price": "110", "prev_close": "109", "price_ts": "2026-12-20T21:00:00Z", "price_source": "yahoo",
             "stale": false, "market_value": "1100", "market_value_display": "1100", "weight": "100",
             "pnl": "100", "pnl_display": "100", "pnl_pct": "10",
             "today_pnl": "10", "today_pnl_pct": "0.92",
             "today_change": "1.00", "today_pnl_display": "10.00", "today_contribution_pct": "1.01"}
          ],
          "portfolios": [],
          "generated_at": "2026-12-21T08:00:00Z"
        }
        """.trimIndent()
        val o = json.decodeFromString(OverviewOutDto.serializer(), raw).toDomain()
        assertDec("990.00", o.prevValueDisplay)
        val h = o.holdings[0]
        assertDec("1.00", h.todayChange)
        assertDec("10.00", h.todayPnlDisplay)
        assertDec("1.01", h.todayContributionPct)
    }
}