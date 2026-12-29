package com.pfapp.portfolio.data.local.portfolio

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * 日常收支（现金流水）的**纯函数**计算核心：月度汇总 / 分类排行 / 环比 / 按日分组 / 疑似重复。
 *
 * 口径（与投资台账严格分开）：
 * - 只统计收入与支出，**不含**买入卖出、分红、手续费（那些走 `LedgerCalc` 与「流水」页）；
 * - 收入使现金余额增加，支出使现金余额减少（[Tx.cashDelta]）；
 * - 月份与日期都是北京时间口径的 `YYYY-MM-DD` / 年月，跨月不重叠、不重复。
 */
object CashbookCalc {

    const val DIRECTION_EXPENSE = "EXPENSE"
    const val DIRECTION_INCOME = "INCOME"

    /** 支出归属：自己（默认）/ 家庭（公共开销）。亲情卡支出算「自己」，不算归属 */
    const val TAG_SELF = "SELF"
    const val TAG_FAMILY = "FAMILY"

    /** 备注长度上限（与面板输入限制一致） */
    const val NOTE_MAX = 50

    /**
     * 预设分类（不支持自定义）：顺序即面板里 4 列图标网格的展示顺序。
     *
     * v1.43.0 起按 UX 稿扩成「支出 15 类（5×3 正好一屏）+ 收入 8 类（5×2）」。
     * v1.44.0 起支出加「买菜」共 16 类（4×4 正好一屏），收入仍 8 类（4×2）。
     * 旧的 8 类支出（餐饮/交通/购物/居住/医疗/教育/娱乐/其他）都还在新集合里，老数据原样可读；
     * 旧的收入「其他」改名「其他收入」，由 [canonicalCategory] 在读取时兼容，不改库。
     */
    val EXPENSE_CATEGORIES = listOf(
        "餐饮", "买菜", "交通", "购物",
        "日用", "居住", "服饰", "数码",
        "医疗", "教育", "娱乐", "旅行",
        "人情", "育儿", "宠物", "其他",
    )
    val INCOME_CATEGORIES = listOf(
        "工资", "奖金", "投资收益", "红包", "报销",
        "退款", "兼职", "其他收入",
    )

    val DIRECTIONS = listOf(DIRECTION_EXPENSE, DIRECTION_INCOME)
    val TAGS = listOf(TAG_SELF, TAG_FAMILY)

    /** 归属展示名：SELF → 自己，FAMILY → 家庭 */
    fun tagLabel(tag: String?): String = if (canonicalTag(tag) == TAG_FAMILY) "家庭" else "自己"

    /** 老数据 / 未知值兜底：只有明确 FAMILY 才算家庭，其余一律按「自己」 */
    fun canonicalTag(tag: String?): String = if (tag == TAG_FAMILY) TAG_FAMILY else TAG_SELF

    fun categories(direction: String): List<String> =
        if (direction == DIRECTION_INCOME) INCOME_CATEGORIES else EXPENSE_CATEGORIES

    fun defaultCategory(direction: String): String = categories(direction).first()

    /**
     * 老数据兼容：v1.42.1 及以前收入方向只有「其他」，v1.43.0 起改叫「其他收入」。
     * 库里 / 备份里存的还是旧字符串，读出来展示、统计、编辑时统一折算成新名字。
     */
    fun canonicalCategory(direction: String, category: String): String =
        if (direction == DIRECTION_INCOME && category == "其他") "其他收入" else category

    /** 分类是否在预设里（备份导入 / 老数据兜底时用它判断要不要折成「其他」；旧收入「其他」按「其他收入」算已知）。 */
    fun isKnownCategory(direction: String, category: String): Boolean =
        categories(direction).contains(canonicalCategory(direction, category))

    fun directionLabel(direction: String): String =
        if (direction == DIRECTION_INCOME) "收入" else "支出"

    /** 一笔收支（UI / 计算都用这份结构，不直接依赖 Room 实体）。 */
    data class Tx(
        val id: String,
        val direction: String,
        val amount: BigDecimal,
        val category: String,
        val date: LocalDate,
        val note: String? = null,
        /** 联动扣减的家庭现金条目 id；null = 这笔没有动资产 */
        val cashItemId: String? = null,
        /** 支出归属：SELF（自己）/ FAMILY（家庭）；收入恒为 SELF */
        val tag: String = TAG_SELF,
        val createdAt: String? = null,
    ) {
        val isIncome: Boolean get() = direction == DIRECTION_INCOME

        /** 对现金余额的影响：收入为正、支出为负。 */
        val cashDelta: BigDecimal get() = if (isIncome) amount else amount.negate()
    }

    /** 一个月的收支汇总。 */
    data class MonthSummary(
        val year: Int,
        val month: Int,
        val income: BigDecimal = BigDecimal.ZERO,
        val expense: BigDecimal = BigDecimal.ZERO,
    ) {
        val balance: BigDecimal get() = income.subtract(expense)

        val isEmpty: Boolean get() = income.signum() == 0 && expense.signum() == 0

        val label: String get() = "${year}年${month}月"
    }

    /** 分类排行项：[ratio] 是占同方向总额的百分比（0~100，整数）。 */
    data class CategoryStat(
        val category: String,
        val amount: BigDecimal,
        val ratio: Int,
        val count: Int,
    )

    /** 月报：本月 + 上月（算环比）+ 两个方向的分类排行。 */
    data class MonthReport(
        val summary: MonthSummary,
        val previous: MonthSummary,
        val expenseRank: List<CategoryStat> = emptyList(),
        val incomeRank: List<CategoryStat> = emptyList(),
    ) {
        /** 支出环比百分比（保留 1 位小数）；上月支出为 0 时无意义，返回 null。 */
        val expenseMom: BigDecimal? get() = mom(previous.expense, summary.expense)

        /** 收入环比百分比；上月收入为 0 时返回 null。 */
        val incomeMom: BigDecimal? get() = mom(previous.income, summary.income)
    }

    /**
     * 支出归属汇总（月报「支出归属」卡 + 收支页「支出构成」脚注共用）。
     *
     * 口径：
     * - 只统计当月支出；收入不参与归属；
     * - [self] / [family] 按 [Tx.tag] 分桶（未知值按自己算）；
     * - [kinship] / [kinshipCount] = 归「自己」的支出里，联动了亲情卡现金条目（id 在 [ownership] 的
     *   `kinshipCashIds` 里）的合计与笔数；未联动任何现金的支出不计入。
     */
    data class OwnershipSummary(
        val self: BigDecimal = BigDecimal.ZERO,
        val selfCount: Int = 0,
        val family: BigDecimal = BigDecimal.ZERO,
        val familyCount: Int = 0,
        val kinship: BigDecimal = BigDecimal.ZERO,
        val kinshipCount: Int = 0,
    ) {
        val total: BigDecimal get() = self.add(family)

        fun ratioOf(amount: BigDecimal): Int {
            if (total.signum() == 0) return 0
            return amount.multiply(BigDecimal(100)).divide(total, 0, RoundingMode.HALF_UP).toInt()
        }

        val isEmpty: Boolean get() = selfCount == 0 && familyCount == 0
    }

    /** 按归属统计某个月支出；[kinshipCashIds] 是资产页「亲情卡」现金条目的 id 集合。 */
    fun ownership(
        txs: List<Tx>,
        year: Int,
        month: Int,
        kinshipCashIds: Set<String> = emptySet(),
    ): OwnershipSummary {
        var self = BigDecimal.ZERO
        var selfCount = 0
        var family = BigDecimal.ZERO
        var familyCount = 0
        var kinship = BigDecimal.ZERO
        var kinshipCount = 0
        txs.forEach { tx ->
            if (tx.isIncome || !inMonth(tx.date, year, month)) return@forEach
            if (canonicalTag(tx.tag) == TAG_FAMILY) {
                family = family.add(tx.amount)
                familyCount += 1
            } else {
                self = self.add(tx.amount)
                selfCount += 1
                val cashId = tx.cashItemId
                if (!cashId.isNullOrBlank() && cashId in kinshipCashIds) {
                    kinship = kinship.add(tx.amount)
                    kinshipCount += 1
                }
            }
        }
        return OwnershipSummary(
            self = self,
            selfCount = selfCount,
            family = family,
            familyCount = familyCount,
            kinship = kinship,
            kinshipCount = kinshipCount,
        )
    }

    /** 按日期分好的一组明细（同一日期内最新的在前）。 */
    data class DateGroup(
        val date: LocalDate,
        val items: List<Tx>,
        val income: BigDecimal,
        val expense: BigDecimal,
    ) {
        val balance: BigDecimal get() = income.subtract(expense)
    }

    private fun mom(prev: BigDecimal, cur: BigDecimal): BigDecimal? {
        if (prev.signum() == 0) return null
        return cur.subtract(prev)
            .multiply(BigDecimal(100))
            .divide(prev, 1, RoundingMode.HALF_UP)
    }

    fun inMonth(date: LocalDate, year: Int, month: Int): Boolean =
        date.year == year && date.monthValue == month

    /** 上一个月（1 月的上月是去年 12 月）。 */
    fun previousMonth(year: Int, month: Int): Pair<Int, Int> =
        if (month <= 1) year - 1 to 12 else year to month - 1

    fun summary(txs: List<Tx>, year: Int, month: Int): MonthSummary {
        var income = BigDecimal.ZERO
        var expense = BigDecimal.ZERO
        txs.forEach { tx ->
            if (!inMonth(tx.date, year, month)) return@forEach
            if (tx.isIncome) income = income.add(tx.amount) else expense = expense.add(tx.amount)
        }
        return MonthSummary(year = year, month = month, income = income, expense = expense)
    }

    /** 某方向的分类排行（金额降序；金额为 0 的分类不出现）。 */
    fun rank(txs: List<Tx>, direction: String, year: Int, month: Int): List<CategoryStat> {
        val sums = LinkedHashMap<String, BigDecimal>()
        val counts = LinkedHashMap<String, Int>()
        txs.forEach { tx ->
            if (tx.direction != direction || !inMonth(tx.date, year, month)) return@forEach
            // 老的收入「其他」与「其他收入」并成一类，免得排行里同义分类拆成两行
            val cat = canonicalCategory(tx.direction, tx.category)
            sums[cat] = (sums[cat] ?: BigDecimal.ZERO).add(tx.amount)
            counts[cat] = (counts[cat] ?: 0) + 1
        }
        val total = sums.values.fold(BigDecimal.ZERO) { acc, v -> acc.add(v) }
        if (total.signum() == 0) return emptyList()
        return sums.entries
            .sortedWith(compareByDescending<Map.Entry<String, BigDecimal>> { it.value }.thenBy { it.key })
            .map { (category, amount) ->
                CategoryStat(
                    category = category,
                    amount = amount,
                    ratio = amount.multiply(BigDecimal(100)).divide(total, 0, RoundingMode.HALF_UP).toInt(),
                    count = counts[category] ?: 0,
                )
            }
    }

    fun report(txs: List<Tx>, year: Int, month: Int): MonthReport {
        val (py, pm) = previousMonth(year, month)
        return MonthReport(
            summary = summary(txs, year, month),
            previous = summary(txs, py, pm),
            expenseRank = rank(txs, DIRECTION_EXPENSE, year, month),
            incomeRank = rank(txs, DIRECTION_INCOME, year, month),
        )
    }

    /** 某个月的全部明细，按日期倒序、同日按创建时间倒序。 */
    fun monthRows(txs: List<Tx>, year: Int, month: Int): List<Tx> =
        txs.filter { inMonth(it.date, year, month) }
            .sortedWith(compareByDescending<Tx> { it.date }.thenByDescending { it.createdAt ?: "" }.thenByDescending { it.id })

    /** 把明细按日期分组（日期倒序），每组带当天收入 / 支出小计。 */
    fun groupByDate(rows: List<Tx>): List<DateGroup> {
        val byDate = LinkedHashMap<LocalDate, MutableList<Tx>>()
        rows.forEach { byDate.getOrPut(it.date) { mutableListOf() }.add(it) }
        return byDate.entries
            .sortedByDescending { it.key }
            .map { (date, items) ->
                var income = BigDecimal.ZERO
                var expense = BigDecimal.ZERO
                items.forEach { if (it.isIncome) income = income.add(it.amount) else expense = expense.add(it.amount) }
                DateGroup(date = date, items = items, income = income, expense = expense)
            }
    }

    /** 最近 N 个月的「收入-支出」结余，用于资产页卡片上的小趋势（旧→新）。 */
    fun recentBalances(txs: List<Tx>, endYear: Int, endMonth: Int, months: Int = 6): List<BigDecimal> {
        if (months <= 0) return emptyList()
        val monthsList = ArrayList<Pair<Int, Int>>(months)
        var y = endYear
        var m = endMonth
        repeat(months) {
            monthsList.add(0, y to m)
            val (py, pm) = previousMonth(y, m)
            y = py
            m = pm
        }
        return monthsList.map { (yy, mm) -> summary(txs, yy, mm).balance }
    }

    /**
     * 疑似重复：同一天、同方向、同分类、同金额（编辑时排除自己）。
     * 返回命中的第一笔；没有命中返回 null。用来在「记一笔」提交前拦一道手滑。
     */
    fun duplicateOf(
        txs: List<Tx>,
        date: LocalDate,
        direction: String,
        category: String,
        amount: BigDecimal,
        excludeId: String? = null,
    ): Tx? = txs.firstOrNull {
        it.id != excludeId &&
            it.date == date &&
            it.direction == direction &&
            it.category == category &&
            it.amount.compareTo(amount) == 0
    }

    /** 某个分类在本月的合计（面板里显示「本月餐饮已记 xxx」这类提示时用）。 */
    fun categoryTotal(txs: List<Tx>, direction: String, category: String, year: Int, month: Int): BigDecimal {
        val target = canonicalCategory(direction, category)
        return txs.filter {
            it.direction == direction && canonicalCategory(it.direction, it.category) == target && inMonth(it.date, year, month)
        }.fold(BigDecimal.ZERO) { acc, tx -> acc.add(tx.amount) }
    }

    /**
     * 打开「记一笔」时该默认选中哪张现金（优先级：编辑原记录 > 上次用过的 > 第一条）。
     * 只在**当前实际存在的**现金条目里挑，所以条目被删掉后不会选中一个空 id。
     */
    fun pickCashItemId(availableIds: List<String>, rememberedId: String?, editingId: String?): String? {
        val pool = availableIds.filter { it.isNotBlank() }
        if (pool.isEmpty()) return null
        if (!editingId.isNullOrBlank() && pool.contains(editingId)) return editingId
        if (!rememberedId.isNullOrBlank() && pool.contains(rememberedId)) return rememberedId
        return pool.first()
    }
}