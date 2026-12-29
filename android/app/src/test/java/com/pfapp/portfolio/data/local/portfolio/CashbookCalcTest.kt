package com.pfapp.portfolio.data.local.portfolio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

/** 日常收支的纯函数：月度汇总 / 分类排行 / 环比 / 按日分组 / 疑似重复 / CSV。 */
class CashbookCalcTest {

    private fun tx(
        id: String,
        direction: String = CashbookCalc.DIRECTION_EXPENSE,
        amount: String,
        category: String = "其他",
        date: String = "2026-12-01",
        note: String? = null,
        cashItemId: String? = null,
        tag: String = CashbookCalc.TAG_SELF,
        createdAt: String = "2026-12-01 08:00:00",
    ) = CashbookCalc.Tx(
        id = id,
        direction = direction,
        amount = BigDecimal(amount),
        category = category,
        date = LocalDate.parse(date),
        note = note,
        cashItemId = cashItemId,
        tag = tag,
        createdAt = createdAt,
    )

    private val sample = listOf(
        tx("a", amount = "30", category = "餐饮", date = "2026-12-01"),
        tx("b", amount = "70", category = "餐饮", date = "2026-12-05"),
        tx("c", amount = "100", category = "交通", date = "2026-12-05"),
        tx("d", direction = CashbookCalc.DIRECTION_INCOME, amount = "10000", category = "工资", date = "2026-12-10"),
        tx("e", direction = CashbookCalc.DIRECTION_INCOME, amount = "500", category = "奖金", date = "2026-12-20"),
        // 上个月：只用来算环比
        tx("f", amount = "100", category = "餐饮", date = "2026-11-20"),
        tx("g", direction = CashbookCalc.DIRECTION_INCOME, amount = "10000", category = "工资", date = "2026-11-10"),
    )

    @Test
    fun `summary counts only given month and keeps directions apart`() {
        val s = CashbookCalc.summary(sample, 2026, 12)
        assertEquals(BigDecimal("10500"), s.income)
        assertEquals(BigDecimal("200"), s.expense)
        assertEquals(BigDecimal("10300"), s.balance)
        assertFalse(s.isEmpty)
        assertEquals("2026年12月", s.label)
        assertTrue(CashbookCalc.summary(sample, 2025, 1).isEmpty)
    }

    @Test
    fun `rank sorts by amount desc and computes integer ratio`() {
        val rank = CashbookCalc.rank(sample, CashbookCalc.DIRECTION_EXPENSE, 2026, 12)
        // 金额相同时按分类名排序（交通 < 餐饮）
        assertEquals(listOf("交通", "餐饮"), rank.map { it.category })
        assertEquals(BigDecimal("100"), rank[0].amount)
        assertEquals(1, rank[0].count)
        assertEquals(50, rank[0].ratio)
        assertEquals(2, rank[1].count)
        assertEquals(50, rank[1].ratio)
        // 空月份没有任何分类
        assertTrue(CashbookCalc.rank(sample, CashbookCalc.DIRECTION_EXPENSE, 2025, 1).isEmpty())
    }

    @Test
    fun `report carries previous month and month-over-month percentages`() {
        val report = CashbookCalc.report(sample, 2026, 12)
        assertEquals(BigDecimal("100"), report.previous.expense)
        assertEquals(BigDecimal("10000"), report.previous.income)
        // 支出 100 → 200，+100.0%
        assertEquals(BigDecimal("100.0"), report.expenseMom)
        // 收入 10000 → 10500，+5.0%
        assertEquals(BigDecimal("5.0"), report.incomeMom)
        assertEquals(2, report.expenseRank.size)
        assertEquals(2, report.incomeRank.size)
        // 上月为 0 时环比无意义
        val empty = CashbookCalc.report(sample, 2025, 5)
        assertNull(empty.expenseMom)
        assertNull(empty.incomeMom)
    }

    @Test
    fun `previousMonth wraps year`() {
        assertEquals(2025 to 12, CashbookCalc.previousMonth(2026, 1))
        assertEquals(2026 to 11, CashbookCalc.previousMonth(2026, 12))
    }

    @Test
    fun `monthRows sorts by date desc then createdAt desc`() {
        val extra = tx("h", amount = "9", category = "娱乐", date = "2026-12-20", createdAt = "2026-12-20 22:00:00")
        val rows = CashbookCalc.monthRows(sample + extra, 2026, 12)
        assertEquals(listOf("2026-12-20", "2026-12-20", "2026-12-10", "2026-12-05", "2026-12-05", "2026-12-01"),
            rows.map { it.date.toString() })
        // 同一天里创建时间更晚的在前
        assertEquals("h", rows[0].id)
        assertEquals("e", rows[1].id)
    }

    @Test
    fun `groupByDate keeps day subtotals`() {
        val groups = CashbookCalc.groupByDate(CashbookCalc.monthRows(sample, 2026, 12))
        assertEquals(4, groups.size)
        val dec5 = groups.first { it.date == LocalDate.parse("2026-12-05") }
        assertEquals(2, dec5.items.size)
        assertEquals(BigDecimal("170"), dec5.expense)
        assertEquals(BigDecimal.ZERO, dec5.income)
        val dec10 = groups.first { it.date == LocalDate.parse("2026-12-10") }
        assertEquals(BigDecimal("10000"), dec10.income)
        assertEquals(BigDecimal("10000"), dec10.balance)
    }

    @Test
    fun `recentBalances returns oldest to newest`() {
        val balances = CashbookCalc.recentBalances(sample, 2026, 12, months = 2)
        assertEquals(listOf(BigDecimal("9900"), BigDecimal("10300")), balances)
    }

    @Test
    fun `duplicateOf matches same day direction category amount`() {
        val hit = CashbookCalc.duplicateOf(
            sample,
            date = LocalDate.parse("2026-12-05"),
            direction = CashbookCalc.DIRECTION_EXPENSE,
            category = "餐饮",
            amount = BigDecimal("70"),
        )
        assertEquals("b", hit?.id)
        // 编辑自己时不算重复
        assertNull(
            CashbookCalc.duplicateOf(
                sample,
                date = LocalDate.parse("2026-12-05"),
                direction = CashbookCalc.DIRECTION_EXPENSE,
                category = "餐饮",
                amount = BigDecimal("70"),
                excludeId = "b",
            ),
        )
        // 金额不同不算重复
        assertNull(
            CashbookCalc.duplicateOf(
                sample,
                date = LocalDate.parse("2026-12-05"),
                direction = CashbookCalc.DIRECTION_EXPENSE,
                category = "餐饮",
                amount = BigDecimal("71"),
            ),
        )
    }

    @Test
    fun `cash delta signs follow direction`() {
        assertEquals(BigDecimal("500"), tx("x", CashbookCalc.DIRECTION_INCOME, amount = "500").cashDelta)
        assertEquals(BigDecimal("-500"), tx("y", amount = "500").cashDelta)
        assertTrue(tx("z", CashbookCalc.DIRECTION_INCOME, amount = "1").isIncome)
    }

    @Test
    fun `category helpers follow direction`() {
        assertEquals("餐饮", CashbookCalc.defaultCategory(CashbookCalc.DIRECTION_EXPENSE))
        assertEquals("工资", CashbookCalc.defaultCategory(CashbookCalc.DIRECTION_INCOME))
        assertTrue(CashbookCalc.isKnownCategory(CashbookCalc.DIRECTION_EXPENSE, "交通"))
        assertFalse(CashbookCalc.isKnownCategory(CashbookCalc.DIRECTION_INCOME, "餐饮"))
        assertEquals("收入", CashbookCalc.directionLabel(CashbookCalc.DIRECTION_INCOME))
        assertEquals("支出", CashbookCalc.directionLabel(CashbookCalc.DIRECTION_EXPENSE))
        assertEquals(16, CashbookCalc.EXPENSE_CATEGORIES.size)
        assertEquals(8, CashbookCalc.INCOME_CATEGORIES.size)
        assertTrue(CashbookCalc.isKnownCategory(CashbookCalc.DIRECTION_EXPENSE, "买菜"))
    }

    @Test
    fun `category preset follows grid order and keeps legacy data valid`() {
        // 顺序即面板 4 列网格顺序：支出 4×4 一屏、收入 4×2
        assertEquals(listOf("餐饮", "买菜", "交通", "购物"), CashbookCalc.EXPENSE_CATEGORIES.take(4))
        assertEquals(listOf("日用", "居住", "服饰", "数码"), CashbookCalc.EXPENSE_CATEGORIES.drop(4).take(4))
        assertEquals("其他", CashbookCalc.EXPENSE_CATEGORIES.last())
        assertEquals(listOf("工资", "奖金", "投资收益", "红包"), CashbookCalc.INCOME_CATEGORIES.take(4))
        assertEquals(listOf("退款", "兼职", "其他收入"), CashbookCalc.INCOME_CATEGORIES.takeLast(3))
        // 旧 8 类支出都还在新集合里（老记录不用迁移）
        listOf("餐饮", "交通", "购物", "居住", "医疗", "教育", "娱乐", "其他").forEach {
            assertTrue(CashbookCalc.isKnownCategory(CashbookCalc.DIRECTION_EXPENSE, it))
        }
        // 旧收入「其他」折算成「其他收入」，不丢记录也不算未知分类
        assertEquals("其他收入", CashbookCalc.canonicalCategory(CashbookCalc.DIRECTION_INCOME, "其他"))
        assertEquals("其他", CashbookCalc.canonicalCategory(CashbookCalc.DIRECTION_EXPENSE, "其他"))
        assertEquals("交通", CashbookCalc.canonicalCategory(CashbookCalc.DIRECTION_EXPENSE, "交通"))
        assertTrue(CashbookCalc.isKnownCategory(CashbookCalc.DIRECTION_INCOME, "其他"))
        assertTrue(CashbookCalc.isKnownCategory(CashbookCalc.DIRECTION_INCOME, "其他收入"))
        assertFalse(CashbookCalc.isKnownCategory(CashbookCalc.DIRECTION_INCOME, "日用"))
    }

    @Test
    fun `rank merges legacy income other into other income`() {
        val rows = listOf(
            tx("old", direction = CashbookCalc.DIRECTION_INCOME, amount = "100", category = "其他", date = "2026-12-03"),
            tx("new", direction = CashbookCalc.DIRECTION_INCOME, amount = "300", category = "其他收入", date = "2026-12-04"),
        )
        val rank = CashbookCalc.rank(rows, CashbookCalc.DIRECTION_INCOME, 2026, 12)
        assertEquals(1, rank.size)
        assertEquals("其他收入", rank[0].category)
        assertEquals(BigDecimal("400"), rank[0].amount)
        assertEquals(2, rank[0].count)
        assertEquals(100, rank[0].ratio)
        // categoryTotal 两个名字也能合并
        assertEquals(BigDecimal("400"), CashbookCalc.categoryTotal(rows, CashbookCalc.DIRECTION_INCOME, "其他收入", 2026, 12))
        assertEquals(BigDecimal("400"), CashbookCalc.categoryTotal(rows, CashbookCalc.DIRECTION_INCOME, "其他", 2026, 12))
    }

    @Test
    fun `categoryTotal sums only that category in month`() {
        assertEquals(
            BigDecimal("100"),
            CashbookCalc.categoryTotal(sample, CashbookCalc.DIRECTION_EXPENSE, "餐饮", 2026, 12),
        )
        assertEquals(
            BigDecimal.ZERO,
            CashbookCalc.categoryTotal(sample, CashbookCalc.DIRECTION_EXPENSE, "餐饮", 2026, 10),
        )
    }

    @Test
    fun `pickCashItemId prefers editing then remembered then first`() {
        val pool = listOf("cash-a", "cash-b", "cash-c")
        // 编辑态用原记录那张（优先于记忆）
        assertEquals("cash-b", CashbookCalc.pickCashItemId(pool, rememberedId = "cash-c", editingId = "cash-b"))
        // 新记一笔用上次用过的
        assertEquals("cash-c", CashbookCalc.pickCashItemId(pool, rememberedId = "cash-c", editingId = null))
        // 没记忆过就用第一条
        assertEquals("cash-a", CashbookCalc.pickCashItemId(pool, rememberedId = null, editingId = null))
        // 记忆的条目已被删：回落到第一条，不返回空 id
        assertEquals("cash-a", CashbookCalc.pickCashItemId(pool, rememberedId = "deleted", editingId = null))
        // 编辑的记录所关联的条目已被删：同样回落
        assertEquals("cash-a", CashbookCalc.pickCashItemId(pool, rememberedId = null, editingId = "deleted"))
        // 一条现金都没有：null（开关会被禁用）
        assertNull(CashbookCalc.pickCashItemId(emptyList(), rememberedId = "cash-a", editingId = null))
    }

    @Test
    fun `ownership splits expense by tag and kinship only counts self expense linked to kinship cash`() {
        val rows = listOf(
            tx("s1", amount = "100", category = "餐饮", date = "2026-12-01", cashItemId = "kinship"),
            tx("s2", amount = "50", category = "医疗", date = "2026-12-02", cashItemId = "kinship"),
            tx("s3", amount = "20", category = "餐饮", date = "2026-12-03", cashItemId = "bank"),
            tx("s4", amount = "30", category = "餐饮", date = "2026-12-04"),
            // 归家庭、哪怕联动亲情卡也不算「其中亲情卡」
            tx("f1", amount = "200", category = "买菜", date = "2026-12-05", cashItemId = "kinship", tag = CashbookCalc.TAG_FAMILY),
            // 收入不参与归属
            tx("i1", direction = CashbookCalc.DIRECTION_INCOME, amount = "8000", category = "工资", date = "2026-12-10"),
            // 上个月的不算
            tx("old", amount = "999", category = "餐饮", date = "2026-11-30", tag = CashbookCalc.TAG_FAMILY),
            // 未知 tag 按「自己」
            tx("u1", amount = "10", category = "其他", date = "2026-12-06", tag = "WHATEVER"),
        )
        val o = CashbookCalc.ownership(rows, 2026, 12, setOf("kinship"))
        assertEquals(BigDecimal("210"), o.self)
        assertEquals(5, o.selfCount)
        assertEquals(BigDecimal("200"), o.family)
        assertEquals(1, o.familyCount)
        assertEquals(BigDecimal("150"), o.kinship)
        assertEquals(2, o.kinshipCount)
        assertEquals(BigDecimal("410"), o.total)
        assertEquals(51, o.ratioOf(o.self))
        assertEquals(49, o.ratioOf(o.family))
        // 没传亲情卡 id 集合：小计恒为 0；空月份 ratio 为 0
        assertEquals(BigDecimal.ZERO, CashbookCalc.ownership(rows, 2026, 12).kinship)
        assertEquals(0, CashbookCalc.ownership(emptyList(), 2026, 12, setOf("kinship")).ratioOf(o.self))
        assertEquals("自己", CashbookCalc.tagLabel(CashbookCalc.TAG_SELF))
        assertEquals("家庭", CashbookCalc.tagLabel(CashbookCalc.TAG_FAMILY))
        assertEquals(CashbookCalc.TAG_SELF, CashbookCalc.canonicalTag(null))
        assertEquals(CashbookCalc.TAG_FAMILY, CashbookCalc.canonicalTag("FAMILY"))
    }

    @Test
    fun `csv writes header, escaped note and file name`() {
        val rows = listOf(
            tx("1", amount = "30", category = "餐饮", date = "2026-12-01", note = "午饭,加一杯\"咖啡\""),
            tx("2", CashbookCalc.DIRECTION_INCOME, amount = "8000", category = "工资", date = "2026-12-10"),
            tx("3", amount = "86.5", category = "买菜", date = "2026-12-11", tag = CashbookCalc.TAG_FAMILY),
        )
        val csv = CashbookCsv.build(rows, CashbookCalc.summary(rows, 2026, 12), today = LocalDate.parse("2026-12-27"))
        assertTrue(csv.startsWith("\uFEFF"))
        assertTrue(csv.contains("日期,方向,分类,金额,归属,备注,联动现金"))
        // 含逗号和引号的备注整体加引号，内部引号翻倍
        assertTrue(csv.contains("\"午饭,加一杯\"\"咖啡\"\"\""))
        // 收入行方向写中文，归属留空
        assertTrue(csv.contains("2026-12-10,收入,工资,8000,,,"))
        // 支出行归属写中文
        assertTrue(csv.contains("2026-12-11,支出,买菜,86.5,家庭,,"))
        // 数字不带千分位、不带小数尾巴
        assertTrue(csv.contains("2026-12-01,支出,餐饮,30,自己,\""))
        assertEquals("收支-2026-12.csv", CashbookCsv.fileName(2026, 12))
        assertEquals("收支-2026-01.csv", CashbookCsv.fileName(2026, 1))
    }
}