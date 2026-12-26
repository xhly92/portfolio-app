package com.pfapp.portfolio.core.market

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * 直连行情解析的口径测试：样本是腾讯接口的真实返回（2026-12-25 抓的），
 * 保证手机端解析与后端 `providers/tencent.py` 一致（名称/现价/昨收/币种/时间）。
 */
class DirectQuoteClientTest {

    private val client = DirectQuoteClient(OkHttpClient())

    private val sample = """
        v_usNVDA="200~英伟达~NVDA.OQ~141.83~140.81~140.02~116821516~0~0~140.87~1300~0~0~0~0~0~0~0~0~140.88~500~0~0~0~0~0~0~0~0~~2026-12-24 13:00:01~1.02~0.72~143.57~139.88~USD~116821516~16622915740~0.49~15.23~~28.94~~2.62~32681.45117~34039.20000~Nvidia Corporation~9.31~242.98~118.25~800~12.80~0.54~34039.20000~-23.65~2.95~GP~117.36~84.85~12.95~-4.85~-37.80~24000000000~23042692783~0.60~14.09~0.76~142.29~~~~~";
        v_sh600519="1~贵州茅台~600519~1530.00~1526.75~1518.75~7949~4805~3144~1530.10~1~1530.01~1~1529.60~1~1529.58~1~1529.54~1~1530.74~4~1530.83~1~1530.84~1~1531.05~2~1531.73~2~~20261225104247~3.25~0.21~1535.00~1518.00~1530.00/7949/1214495090~7949~121450~0.06~23.28~~1535.00~1518.00~1.11~19126.25~19126.25~8.00~1679.43~1374.08~0.87~-5~1527.79~22.25~23.23~~~-0.11~121449.5090~0.0000~0~   A~GP-A";
        v_hk00700="100~腾讯控股~00700~359.000~360.600~356.800~10113183.0~0~0~359.000~0~0~0~0~0~0~0~0~359.000~0~0~0~0~0~0~0~0~0~10113183.0~2026/12/24 11:59:59~-1.600~-0.44~361.600~355.800~359.000";
    """.trimIndent()

    private val codeToSymbol = mapOf(
        "usnvda" to "US:NVDA",
        "sh600519" to "CN:600519",
        "hk00700" to "HK:00700",
    )

    @Test
    fun `美股按现价与昨收解析，币种取接口字段`() {
        val q = client.parseQuotes(sample, codeToSymbol)["US:NVDA"]!!
        assertEquals("英伟达", q.name)
        assertEquals(0, q.price.compareTo(BigDecimal("141.83")))
        assertEquals(0, q.prevClose!!.compareTo(BigDecimal("140.81")))
        assertEquals("USD", q.currency)
        // 13:00:01 纽约时间 = 18:00:01 UTC（冬令时）
        assertEquals(java.time.Instant.parse("2026-12-24T18:00:01Z"), q.ts)
    }

    @Test
    fun `A股币种固定人民币，名称去掉除权前缀`() {
        val q = client.parseQuotes(sample.replace("贵州茅台", "XD贵州茅台"), codeToSymbol)["CN:600519"]!!
        assertEquals("贵州茅台", q.name)
        assertEquals("CNY", q.currency)
        assertEquals(0, q.price.compareTo(BigDecimal("1530.00")))
    }

    @Test
    fun `港股按 hk 前缀解析`() {
        val q = client.parseQuotes(sample, codeToSymbol)["HK:00700"]!!
        assertEquals("腾讯控股", q.name)
        assertEquals("HKD", q.currency)
        assertEquals(0, q.price.compareTo(BigDecimal("359.000")))
    }

    @Test
    fun `取不到价的代码不会产出条目`() {
        val empty = """v_usXXXX="200~英伟达~XXXX.OQ~0.00~0.00~0~~0~0~~2026-12-24 13:00:01";"""
        assertTrue(client.parseQuotes(empty, mapOf("usxxxx" to "US:XXXX")).isEmpty())
        assertTrue(client.parseQuotes("""v_pv_none_match="1";""", codeToSymbol).isEmpty())
    }

    @Test
    fun `汇率解析取最新价`() {
        val fx = client.parseFx(
            """v_whUSDCNY="310~美元人民币~USDCNY~7.1234~0~20261225104232~7.1200~7.1100~7.1300~7.1000~7.1234~7.1235~0.0032~0.05~-0.32~0.00~0.41~";"""
        )
        assertEquals(0, fx!!.compareTo(BigDecimal("7.1234")))
        assertNull(client.parseFx("""v_pv_none_match="1";"""))
    }

    @Test
    fun `代码映射覆盖美A港并拒绝北交所`() {
        assertEquals("usNVDA", client.toTencentCode("US:NVDA"))
        assertEquals("usBRK.B", client.toTencentCode("US:BRK.B"))
        assertEquals("sh600519", client.toTencentCode("CN:600519"))
        assertEquals("sz000001", client.toTencentCode("CN:000001"))
        assertEquals("sz300750", client.toTencentCode("CN:300750"))
        assertEquals("hk00700", client.toTencentCode("HK:0700"))
        assertNull(client.toTencentCode("CN:430047"))
        assertNull(client.toTencentCode("JP:7203"))
    }
}