package com.pfapp.portfolio.data.local.portfolio

import com.pfapp.portfolio.domain.model.LedgerHolding
import com.pfapp.portfolio.domain.model.TransactionRecord
import com.pfapp.portfolio.domain.model.TransactionsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

/** 导出的 CSV 对账单：列序、数字格式、转义、文件名。 */
class StatementCsvTest {

    private val today = LocalDate.of(2026, 12, 27)

    private fun tx(
        id: String,
        side: String,
        date: String = "2026-12-01",
        qty: String = "0",
        price: String = "0",
        amount: String = "0",
        fee: String = "0",
        realized: String = "0",
        cash: String = "0",
        note: String? = null,
    ) = TransactionRecord(
        id = id,
        symbolKey = "CN:600519",
        symbol = "600519",
        name = "贵州茅台",
        side = side,
        tradeDate = date,
        quantity = BigDecimal(qty),
        price = BigDecimal(price),
        amount = BigDecimal(amount),
        fee = BigDecimal(fee),
        currency = "CNY",
        note = note,
        realizedDelta = BigDecimal(realized),
        cashFlow = BigDecimal(cash),
    )

    private val page = TransactionsPage(
        portfolioId = "p1",
        portfolioName = "我的组合",
        baseCurrency = "CNY",
        rows = listOf(
            tx("t1", LedgerCalc.SIDE_BUY, qty = "100", price = "1500.00", fee = "5", cash = "-150005"),
            tx("t2", LedgerCalc.SIDE_SELL, date = "2026-12-05", qty = "40", price = "1600", realized = "3980", cash = "64000", note = "分红再投, 含税"),
        ),
        holdings = listOf(
            LedgerHolding(
                symbolKey = "CN:600519",
                symbol = "600519",
                name = "贵州茅台",
                quantity = BigDecimal("60"),
                avgCost = BigDecimal("1500"),
                currency = "CNY",
                lastPrice = BigDecimal("1620"),
            ),
        ),
    )

    @Test
    fun `含 BOM 与表头 流水行按列序输出`() {
        val csv = StatementCsv.build(page, today)
        assertTrue(csv.startsWith("\uFEFF"))
        val lines = csv.removePrefix("\uFEFF").trimEnd('\n').split('\n')
        // 两行说明 + 表头 + 2 笔流水 + 1 条持仓
        assertEquals(6, lines.size)
        assertTrue(lines[0].startsWith("# 我的组合 对账单"))
        assertTrue(lines[1].startsWith("#"))
        assertEquals(
            "记录类型,日期,代码,名称,方向,数量,价格,金额,费用,币种,已实现盈亏,现金影响,备注",
            lines[2],
        )
        val buy = lines[3].split(',')
        assertEquals("流水", buy[0])
        assertEquals("2026-12-01", buy[1])
        assertEquals("CN:600519", buy[2])
        assertEquals("买入", buy[4])
        assertEquals("100", buy[5])
        // 1500.00 的多余小数尾巴被去掉，Excel 里就是纯数字
        assertEquals("1500", buy[6])
        assertEquals("5", buy[8])
        assertEquals("-150005", buy[11])
    }

    @Test
    fun `含逗号的备注按 RFC4180 加引号`() {
        val csv = StatementCsv.build(page, today)
        assertTrue(csv.contains("\"分红再投, 含税\""))
    }

    @Test
    fun `持仓段带现价 已清仓标注`() {
        val csv = StatementCsv.build(page, today)
        val holdingLine = csv.trimEnd('\n').split('\n').last()
        assertTrue(holdingLine.startsWith("持仓,"))
        assertTrue(holdingLine.contains("持有"))
        assertTrue(holdingLine.contains("现价 1620"))
    }

    @Test
    fun `文件名去掉空格与非法字符`() {
        val name = StatementCsv.fileName(page, today)
        assertEquals("对账单-我的组合-2026-12-27.csv", name)
        val messy = page.copy(portfolioName = "我的 组合/A股")
        assertEquals("对账单-我的组合A股-2026-12-27.csv", StatementCsv.fileName(messy, today))
    }
}