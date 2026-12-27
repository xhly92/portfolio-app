package com.pfapp.portfolio.data.local.portfolio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 固收到期提醒口径：只认 fixed + 有到期日，7 天内或已过期才提醒。 */
class MaturityCalcTest {

    private val today = LocalDate.of(2026, 12, 27)

    private fun item(
        id: String,
        name: String = id,
        category: String = "fixed",
        maturity: String? = null,
        amount: String = "100000",
    ) = LocalFamilyAssetItemEntity(
        id = id,
        category = category,
        name = name,
        amount = amount,
        currency = "CNY",
        maturityDate = maturity,
    )

    @Test
    fun `7 天内与已过期的固收命中 其余不命中`() {
        val due = MaturityCalc.dueSoon(
            listOf(
                item("a", maturity = "2026-12-27"), // 今天到期
                item("b", maturity = "2026-12-30"), // 3 天后
                item("c", maturity = "2027-01-03"), // 正好 7 天
                item("d", maturity = "2027-01-04"), // 8 天后 → 不提醒
                item("e", maturity = null), // 活期
                item("f", category = "cash", maturity = "2026-12-28"), // 非固收
            ),
            today,
        )
        assertEquals(listOf("b", "c", "a").sorted(), due.map { it.id }.sorted())
        assertEquals(3, due.size)
    }

    @Test
    fun `已过期排在前面 并标出过期天数`() {
        val due = MaturityCalc.dueSoon(
            listOf(
                item("late", maturity = "2026-12-25"),
                item("today", maturity = "2026-12-27"),
                item("soon", maturity = "2027-01-01"),
            ),
            today,
        )
        assertEquals(listOf("late", "today", "soon"), due.map { it.id })
        assertEquals("已到期 2 天", due[0].label)
        assertTrue(due[0].overdue)
        assertEquals("今天到期", due[1].label)
        assertEquals("还有 5 天到期", due[2].label)
    }

    @Test
    fun `通知只在 7 3 1 天 当天与过期第 1 天推 不每天重复`() {
        val due = MaturityCalc.dueSoon(
            listOf(
                item("d7", maturity = "2027-01-03"), // 7 天后 → 推
                item("d5", maturity = "2027-01-01"), // 5 天后 → 不推
                item("d3", maturity = "2026-12-30"), // 3 天后 → 推
                item("d2", maturity = "2026-12-29"), // 2 天后 → 不推
                item("d1", maturity = "2026-12-28"), // 1 天后 → 推
                item("d0", maturity = "2026-12-27"), // 当天 → 推
                item("m1", maturity = "2026-12-26"), // 过期 1 天 → 推
                item("m3", maturity = "2026-12-24"), // 过期 3 天 → 不推（App 内提醒卡还在）
            ),
            today,
        )
        assertEquals(
            listOf("d0", "d1", "d3", "d7", "m1").sorted(),
            MaturityCalc.notifyDue(due).map { it.id }.sorted(),
        )
    }
}