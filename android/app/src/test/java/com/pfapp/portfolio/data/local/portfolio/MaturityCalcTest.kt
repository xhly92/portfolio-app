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
}