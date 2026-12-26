package com.pfapp.portfolio.core.market

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 汇率「每天只刷一次」策略的边界：跨自然日才重刷，同日多次进页面不重复请求。 */
class FxRefreshPolicyTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun millis(date: String, hour: Int, minute: Int): Long =
        LocalDateTime.of(LocalDate.parse(date), java.time.LocalTime.of(hour, minute))
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    @Test
    fun neverFetched_shouldRefresh() {
        assertTrue(FxRefreshPolicy.shouldRefresh(0L, millis("2026-12-25", 8, 40), zone))
    }

    @Test
    fun sameDay_shouldNotRefresh() {
        val last = millis("2026-12-25", 8, 40)
        assertFalse(FxRefreshPolicy.shouldRefresh(last, millis("2026-12-25", 9, 0), zone))
        assertFalse(FxRefreshPolicy.shouldRefresh(last, millis("2026-12-25", 23, 59), zone))
    }

    @Test
    fun nextDay_shouldRefresh_atMidnightBoundary() {
        val last = millis("2026-12-25", 23, 59)
        assertTrue(FxRefreshPolicy.shouldRefresh(last, millis("2026-12-26", 0, 1), zone))
    }

    @Test
    fun twoDaysLater_shouldRefresh() {
        val last = millis("2026-12-20", 12, 0)
        assertTrue(FxRefreshPolicy.shouldRefresh(last, millis("2026-12-25", 7, 30), zone))
    }
}