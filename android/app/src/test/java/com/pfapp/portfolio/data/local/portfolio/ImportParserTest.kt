package com.pfapp.portfolio.data.local.portfolio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

/** 券商持仓 / 流水文本解析口径。 */
class ImportParserTest {

    private val today = LocalDate.of(2026, 12, 27)

    private fun d(v: String) = BigDecimal(v)

    @Test
    fun `持仓：逗号分隔 + 表头跳过`() {
        val text = """
            代码,证券名称,持仓数量,成本价,市值
            600519,贵州茅台,100,1500.00,160000
            000001,平安银行,2000,11.5,23500
        """.trimIndent()
        val r = ImportParser.parse(text, today)
        assertEquals(ImportParser.Mode.HOLDINGS, r.mode)
        assertEquals(2, r.total)
        assertEquals("CN:600519", r.holdings[0].symbolKey)
        assertEquals("贵州茅台", r.holdings[0].name)
        assertEquals(0, r.holdings[0].quantity.compareTo(d("100")))
        assertEquals(0, r.holdings[0].avgCost.compareTo(d("1500")))
        assertEquals("CNY", r.holdings[0].currency)
        assertTrue(r.errors.isEmpty())
    }

    @Test
    fun `持仓：制表符与空格都认 美股走 USD`() {
        val byTab = ImportParser.parse("NVDA\t英伟达\t10\t120.5", today)
        assertEquals("US:NVDA", byTab.holdings.single().symbolKey)
        assertEquals("USD", byTab.holdings.single().currency)

        val bySpace = ImportParser.parse("BRK.B 伯克希尔 3 450000", today)
        assertEquals("US:BRK.B", bySpace.holdings.single().symbolKey)
    }

    @Test
    fun `持仓：同一标的出现两次按加权合并`() {
        val r = ImportParser.parse(
            """
            600519,贵州茅台,100,10
            600519,贵州茅台,100,20
            """.trimIndent(),
            today,
        )
        assertEquals(1, r.holdings.size)
        assertEquals(0, r.holdings[0].quantity.compareTo(d("200")))
        assertEquals(0, r.holdings[0].avgCost.compareTo(d("15")))
        assertEquals(2, r.holdings[0].mergedFrom)
    }

    @Test
    fun `持仓：坏行进 errors 不猜`() {
        val r = ImportParser.parse(
            """
            600519,贵州茅台,0,1500
            中文乱码行
            """.trimIndent(),
            today,
        )
        assertEquals(0, r.holdings.size)
        assertEquals(2, r.errors.size)
        assertTrue(r.errors[0].reason.contains("数量"))
    }

    @Test
    fun `流水：日期 类型 代码 数量 价格 费用`() {
        val text = """
            日期,类型,代码,数量,价格,费用
            2026-12-01,买入,600519,100,1500,5
            2026/12/05,卖出,600519,40,1600,4
            20261210,分红,600519,120
        """.trimIndent()
        val r = ImportParser.parse(text, today)
        assertEquals(ImportParser.Mode.TRANSACTIONS, r.mode)
        assertEquals(3, r.txs.size)
        val buy = r.txs[0]
        assertEquals(LedgerCalc.SIDE_BUY, buy.side)
        assertEquals("2026-12-01", buy.tradeDate)
        assertEquals(0, buy.quantity.compareTo(d("100")))
        assertEquals(0, buy.price.compareTo(d("1500")))
        assertEquals(0, buy.fee.compareTo(d("5")))
        assertEquals(LedgerCalc.SIDE_SELL, r.txs[1].side)
        assertEquals("2026-12-05", r.txs[1].tradeDate)
        assertEquals(LedgerCalc.SIDE_DIVIDEND, r.txs[2].side)
        assertEquals(0, r.txs[2].amount.compareTo(d("120")))
        assertEquals("2026-12-10", r.txs[2].tradeDate)
    }

    @Test
    fun `流水：拆股比例非法直接报错`() {
        val r = ImportParser.parse("2026-12-01,拆股,600519,1", today)
        assertEquals(0, r.txs.size)
        assertEquals(1, r.errors.size)
    }

    @Test
    fun `代码归一化`() {
        assertEquals("CN:600519", ImportParser.normalizeSymbol("600519"))
        assertEquals("CN:600519", ImportParser.normalizeSymbol("sh600519"))
        assertEquals("CN:000001", ImportParser.normalizeSymbol("SZ.000001"))
        assertEquals("US:NVDA", ImportParser.normalizeSymbol("nvda"))
        assertEquals("US:BRK.B", ImportParser.normalizeSymbol("BRK.B"))
        assertNull(ImportParser.normalizeSymbol("贵州茅台"))
    }

    @Test
    fun `代码归一化：港股与前缀写法`() {
        // 常见券商导出写法
        assertEquals("HK:00700", ImportParser.normalizeSymbol("HK:00700"))
        assertEquals("HK:00700", ImportParser.normalizeSymbol("hk00700"))
        assertEquals("HK:00700", ImportParser.normalizeSymbol("HK.700"))
        assertEquals("HK:00700", ImportParser.normalizeSymbol("00700"))
        assertEquals("HK:00700", ImportParser.normalizeSymbol("0700.HK"))
        assertEquals("HK:09988", ImportParser.normalizeSymbol("9988"))
        // 自带市场前缀的写法（CN / US / SH / SZ）
        assertEquals("CN:600519", ImportParser.normalizeSymbol("CN:600519"))
        assertEquals("CN:600519", ImportParser.normalizeSymbol("SH:600519"))
        assertEquals("US:NVDA", ImportParser.normalizeSymbol("US:NVDA"))
        // 裸的短数字默认不当代码（避免把「数量」列认成港股）
        assertNull(ImportParser.normalizeSymbol("100", ImportParser.SymbolMode.STRICT))
        assertNull(ImportParser.normalizeSymbol("100", ImportParser.SymbolMode.HK_MIN4))
        assertEquals("HK:00100", ImportParser.normalizeSymbol("100", ImportParser.SymbolMode.LENIENT))
    }

    @Test
    fun `流水：带 HK 前缀的港股代码能认出来`() {
        val r = ImportParser.parse("2026-12-01,买入,HK:00700,100,380,5", today)
        assertEquals(1, r.txs.size)
        assertEquals("HK:00700", r.txs.single().symbolKey)
        assertEquals("2026-12-01", r.txs.single().tradeDate)
        assertEquals("HKD", r.txs.single().currency)
    }

    @Test
    fun `流水：数量列不会被误认成港股代码`() {
        // 数量 100 在前、真正的（裸 5 位）港股代码 00700 在后：应取后者，而不是把 100 当成 HK:00100
        val r = ImportParser.parse("2026-12-01,买入,100,00700,380", today)
        assertEquals(1, r.txs.size)
        assertEquals("HK:00700", r.txs.single().symbolKey)
        assertEquals(0, r.txs.single().quantity.compareTo(d("100")))
    }

    @Test
    fun `流水：晚于今天的成交日进 errors`() {
        val r = ImportParser.parse(
            """
            2026-12-28,买入,600519,100,1500
            2026-12-27,买入,600519,100,1500
            """.trimIndent(),
            today,
        )
        // 今天当天可以记，明天不行
        assertEquals(1, r.txs.size)
        assertEquals("2026-12-27", r.txs.single().tradeDate)
        assertEquals(1, r.errors.size)
        assertTrue(r.errors.single().reason.contains("晚于今天"))
    }

    @Test
    fun `去重指纹：数值口径统一，整数与六位小数视为相同`() {
        val a = ImportParser.txFingerprint("CN:600519", "BUY", "2026-12-01", d("100"), d("1500"), d("0"), d("5"))
        val b = ImportParser.txFingerprint("cn:600519", "BUY", "2026-12-01", d("100.000000"), d("1500.00"), d("0.00"), d("5.000"))
        assertEquals(a, b)
        // 日期 / 方向 / 数量任一不同就不是同一条
        val c = ImportParser.txFingerprint("CN:600519", "BUY", "2026-12-02", d("100"), d("1500"), d("0"), d("5"))
        val e = ImportParser.txFingerprint("CN:600519", "SELL", "2026-12-01", d("100"), d("1500"), d("0"), d("5"))
        val f = ImportParser.txFingerprint("CN:600519", "BUY", "2026-12-01", d("101"), d("1500"), d("0"), d("5"))
        assertTrue(a != c && a != e && a != f)
        // 持仓指纹同理
        assertEquals(
            ImportParser.holdingFingerprint("US:NVDA", d("10"), d("120.5")),
            ImportParser.holdingFingerprint("us:nvda", d("10.000000"), d("120.50")),
        )
        assertTrue(
            ImportParser.holdingFingerprint("US:NVDA", d("10"), d("120.5")) !=
                ImportParser.holdingFingerprint("US:NVDA", d("20"), d("120.5")),
        )
    }
}