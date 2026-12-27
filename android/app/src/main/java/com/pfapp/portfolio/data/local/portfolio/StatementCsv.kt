package com.pfapp.portfolio.data.local.portfolio

import com.pfapp.portfolio.domain.model.LedgerHolding
import com.pfapp.portfolio.domain.model.TransactionRecord
import com.pfapp.portfolio.domain.model.TransactionsPage
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 导出一份「人能直接看懂、Excel 能直接打开」的 CSV 对账单。
 *
 * 为什么不复用 `.json` / `.pfbackup`：那两个是给重装恢复用的机器格式，
 * 复盘与算税时要的是能在 Excel 里筛选、透视的平表，所以这里做一份纯展示用的表。
 *
 * 一张表四段列，用 [COL_KIND] 区分两类记录：
 * - `流水`：日期 / 代码 / 名称 / 方向 / 数量 / 价格 / 金额 / 费用 / 币种 / 已实现盈亏 / 现金影响 / 备注
 * - `持仓`：代码 / 名称 / 数量 / 成本价 / 现价（其余列留空）
 *
 * 数字列一律输出**不带千分位**的纯数字，方便 Excel 直接当数值算；含逗号、引号、换行的字段按 RFC 4180 加引号转义。
 */
object StatementCsv {

    const val COL_KIND = "记录类型"

    private val HEADER = listOf(
        COL_KIND,
        "日期",
        "代码",
        "名称",
        "方向",
        "数量",
        "价格",
        "金额",
        "费用",
        "币种",
        "已实现盈亏",
        "现金影响",
        "备注",
    )

    /** 生成 CSV 文本（含 UTF-8 BOM，Excel 打开中文不乱码）。 */
    fun build(page: TransactionsPage, today: LocalDate = LocalDate.now()): String {
        val sb = StringBuilder()
        sb.append('\uFEFF')
        // 头两行是说明，Excel 里看着像注释；解析时按「以 # 开头就跳过」处理
        sb.append("# 我的组合 对账单")
            .append(" | 组合：").append(page.portfolioName.ifBlank { page.portfolioId })
            .append(" | 基准币种：").append(page.baseCurrency)
            .append(" | 导出日期：").append(today)
            .append('\n')
        sb.append("# 本表由「我的组合」本机数据生成，仅用于复盘与算税；持仓段为当前持仓，流水段为未归档流水")
            .append('\n')
        line(sb, HEADER)
        page.rows.forEach { tx -> line(sb, txCells(tx)) }
        page.holdings.forEach { h -> line(sb, holdingCells(h)) }
        return sb.toString()
    }

    /** 建议文件名：`对账单-组合名-2026-12-27.csv`（去掉文件系统不友好的字符）。 */
    fun fileName(page: TransactionsPage, today: LocalDate = LocalDate.now()): String {
        val name = page.portfolioName.ifBlank { "组合" }
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "")
            .take(20)
        return "对账单-$name-$today.csv"
    }

    private fun txCells(tx: TransactionRecord): List<String> = listOf(
        "流水",
        tx.tradeDate,
        tx.symbolKey,
        tx.name.ifBlank { tx.symbol },
        sideLabel(tx.side),
        num(tx.quantity),
        num(tx.price),
        num(tx.amount),
        num(tx.fee),
        tx.currency,
        num(tx.realizedDelta),
        num(tx.cashFlow),
        tx.note.orEmpty(),
    )

    private fun holdingCells(h: LedgerHolding): List<String> = listOf(
        "持仓",
        "",
        h.symbolKey,
        h.name.ifBlank { h.symbol },
        if (h.closed) "已清仓" else "持有",
        num(h.quantity),
        num(h.avgCost),
        "", // 金额留空：持仓段没有「成交金额」这个概念
        "",
        h.currency,
        "",
        "",
        h.lastPrice?.let { "现价 ${num(it)}" } ?: "",
    )

    private fun sideLabel(side: String): String = when (side) {
        LedgerCalc.SIDE_BUY -> "买入"
        LedgerCalc.SIDE_SELL -> "卖出"
        LedgerCalc.SIDE_DIVIDEND -> "分红"
        LedgerCalc.SIDE_FEE -> "费用"
        LedgerCalc.SIDE_SPLIT -> "拆股"
        else -> side
    }

    /** 去掉多余的小数尾巴（`100.00` → `100`），零值输出 `0`，避免 Excel 里出现一列 `.000000`。 */
    private fun num(v: BigDecimal?): String {
        if (v == null) return ""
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