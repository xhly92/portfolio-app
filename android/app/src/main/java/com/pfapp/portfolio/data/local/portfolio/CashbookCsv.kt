package com.pfapp.portfolio.data.local.portfolio

import java.math.BigDecimal
import java.time.LocalDate

/**
 * 收支月度明细导出 CSV（纯函数，便于单测）。
 *
 * 与投资「对账单」分开：这里只有日期 / 方向 / 分类 / 金额 / 归属 / 备注 / 联动现金，
 * 数字不带千分位方便 Excel 求和；含逗号引号换行的字段按 RFC 4180 转义。
 */
object CashbookCsv {

    private val HEADER = listOf("日期", "方向", "分类", "金额", "归属", "备注", "联动现金")

    fun build(
        rows: List<CashbookCalc.Tx>,
        summary: CashbookCalc.MonthSummary,
        today: LocalDate = LocalDate.now(),
    ): String {
        val sb = StringBuilder()
        sb.append('\uFEFF')
        sb.append("# 我的组合 收支明细").append(" | ").append(summary.label)
            .append(" | 收入 ").append(num(summary.income))
            .append(" | 支出 ").append(num(summary.expense))
            .append(" | 结余 ").append(num(summary.balance))
            .append(" | 导出日期 ").append(today)
            .append('\n')
        sb.append("# 只统计日常收支；投资买卖、分红、手续费不在这里").append('\n')
        line(sb, HEADER)
        rows.sortedWith(compareByDescending<CashbookCalc.Tx> { it.date }.thenByDescending { it.createdAt ?: "" })
            .forEach { tx ->
                line(
                    sb,
                    listOf(
                        tx.date.toString(),
                        CashbookCalc.directionLabel(tx.direction),
                        CashbookCalc.canonicalCategory(tx.direction, tx.category),
                        num(tx.amount),
                        // 归属只对支出有意义，收入留空
                        if (tx.isIncome) "" else CashbookCalc.tagLabel(tx.tag),
                        tx.note.orEmpty(),
                        if (tx.cashItemId.isNullOrBlank()) "" else "已联动",
                    ),
                )
            }
        return sb.toString()
    }

    fun fileName(year: Int, month: Int): String =
        "收支-$year-${month.toString().padStart(2, '0')}.csv"

    private fun num(v: BigDecimal): String {
        val stripped = v.stripTrailingZeros()
        return if (stripped.scale() < 0) stripped.setScale(0).toPlainString() else stripped.toPlainString()
    }

    private fun line(sb: StringBuilder, cells: List<String>) {
        cells.forEachIndexed { i, cell ->
            if (i > 0) sb.append(',')
            sb.append(escape(cell))
        }
        sb.append('\n')
    }

    private fun escape(raw: String): String {
        val needQuote = raw.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needQuote) return raw
        return "\"" + raw.replace("\"", "\"\"") + "\""
    }
}