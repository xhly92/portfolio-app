package com.pfapp.portfolio.core.market

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SmartBox 联想解析 + 手填兜底：搜索不再走服务端，这两段是「能不能搜到、能不能记账」的底线。
 */
class SmartBoxClientTest {

    private val client = SmartBoxClient(OkHttpClient())

    @Test
    fun `解析 A 股、美股、港股，过滤指数与债券`() {
        val raw = """
            v_hint="sh~600519~贵州茅台~gzmt~GP-A^sz~000001~平安银行~payh~GP-A^sh~000300~沪深300~hs300~ZS^us~AAPL~苹果~pg~GP^us~SPY~标普500ETF~bpc~GP^hk~00700~腾讯控股~txkg~GP^sh~019999~某某债~mmz~ZQ"
        """.trimIndent()
        val hits = client.parse(raw)

        assertEquals(listOf("CN:600519", "CN:000001", "US:AAPL", "US:SPY", "HK:00700"), hits.map { it.symbolKey })
        assertEquals("贵州茅台", hits.first().name)
        assertEquals("gzmt", hits.first().pinyin)
        assertEquals("CNY", hits.first().currency)
        assertEquals("STOCK", hits.first().assetType)
        assertEquals("USD", hits.first { it.symbolKey == "US:AAPL" }.currency)
        // 名称里带 ETF 的（含「基金」）判成 ETF
        assertEquals("ETF", hits.first { it.symbolKey == "US:SPY" }.assetType)
        assertEquals("HKD", hits.first { it.symbolKey == "HK:00700" }.currency)
    }

    @Test
    fun `没结果与空响应都返回空列表`() {
        assertTrue(client.parse("""v_hint="N"""").isEmpty())
        assertTrue(client.parse("").isEmpty())
        assertTrue(client.parse("""v_hint=""...""").isEmpty())
    }

    @Test
    fun `名称被转义成 unicode 时还原成中文`() {
        val raw = """v_hint="us~NVDA~\u82f1\u4f1f\u8fbe~ywdf~GP""""
        val hits = client.parse(raw)
        assertEquals("英伟达", hits.single().name)
    }

    @Test
    fun `美股带交易所后缀时取主干代码`() {
        val raw = """v_hint="us~BRK.B~伯克希尔~bkx~GP""""
        assertEquals("US:BRK.B", client.parse(raw).single().symbolKey)
        val suffix = """v_hint="us~NVDA.OQ~英伟达~ywdf~GP""""
        assertEquals("US:NVDA", client.parse(suffix).single().symbolKey)
    }

    @Test
    fun `手填兜底认代码：6 位 A 股、4 到 5 位港股、字母美股、显式前缀`() {
        assertEquals("CN:600519", client.manualCandidate("600519")?.symbolKey)
        assertEquals("HK:00700", client.manualCandidate("700")?.symbolKey)
        assertEquals("HK:00700", client.manualCandidate("00700")?.symbolKey)
        assertEquals("US:AAPL", client.manualCandidate("aapl")?.symbolKey)
        assertEquals("CN:600519", client.manualCandidate("CN:600519")?.symbolKey)
        assertEquals("US:BRK.B", client.manualCandidate("US:brk.b")?.symbolKey)
        // 不像代码的（中文名）不做手填，避免造出莫名其妙的 symbolKey
        assertNull(client.manualCandidate("茅台"))
        assertNull(client.manualCandidate(""))
        assertNull(client.manualCandidate("US:苹果"))
    }

    @Test
    fun `手填结果的展示名带「手填」前缀，方便和正式标的分开`() {
        val manual = client.manualCandidate("600519")!!
        assertEquals("手填 600519", client.manualName(manual))
    }
}