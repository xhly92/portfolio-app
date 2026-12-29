package com.pfapp.portfolio.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 备份 JSON 的契约测试：校验值与**后端 Python 同款算法**逐字节对齐，
 * 否则「后端导出 → 手机导入」会因 checksum 不一致被拒。
 */
class BackupSerializerTest {

    private fun fixture() = BackupData(
        portfolios = listOf(
            BackupPortfolio(
                id = "p-1",
                name = "美股长持",
                baseCurrency = "USD",
                realizedPnl = "0.000000",
                createdAt = "2026-01-01T00:00:00Z",
                updatedAt = "2026-12-25T00:00:00Z",
            ),
        ),
        holdings = listOf(
            BackupHolding(
                id = "h-1",
                portfolioId = "p-1",
                symbolKey = "US:NVDA",
                quantity = "100.000000",
                avgCost = "120.500000",
            ),
        ),
    )

    @Test
    fun `checksum 与后端 python 算法一致`() {
        // 期望值由 backend 的 json.dumps(sort_keys=True, separators=(",",":"), ensure_ascii=False) + sha256 生成
        // v1.42.0 起 BackupData 多了 cashbook_tx（默认空数组）；v1.44.5 起多了 portfolio_cash_tx（默认空数组），
        // canonical JSON 随之变化，校验值同步更新
        assertEquals(
            "sha256:d8bde1432df050c8907e64cda81d325f3593ad884f9e4cb42376345d402354a8",
            BackupSerializer.sha256Of(fixture()),
        )
    }

    @Test
    fun `canonical json 排序键且无空白`() {
        val text = BackupSerializer.canonical(
            BackupSerializer.json.encodeToJsonElement(BackupData.serializer(), fixture()),
        )
        assertFalse(text.contains(" "))
        assertFalse(text.contains("\n"))
        assertTrue(text.startsWith("{\"ai_reports\":[]"))
        // 中文保持原样（ensure_ascii=False），不转 \uXXXX
        assertTrue(text.contains("美股长持"))
    }

    @Test
    fun `导出再导入数据一致`() {
        val file = BackupFile(
            exportedAt = "2026-12-25T09:30:00Z",
            appVersion = "1.31.17",
            data = fixture(),
        )
        val text = BackupSerializer.encode(file)
        assertTrue(text.contains("\"checksum\": \"sha256:"))
        assertEquals(true, BackupSerializer.verifyChecksum(text))

        val parsed = BackupSerializer.parse(text)
        assertEquals("pfapp-backup", parsed.format)
        assertEquals(2, parsed.schemaVersion)
        assertEquals(fixture(), parsed.data)
    }

    @Test
    fun `改动任一金额都会被校验拦住`() {
        val text = BackupSerializer.encode(
            BackupFile(exportedAt = "2026-12-25T09:30:00Z", data = fixture()),
        )
        val tampered = text.replace("120.500000", "120.500001")
        assertEquals(false, BackupSerializer.verifyChecksum(tampered))
    }

    @Test
    fun `没有 checksum 时返回 null 由调用方决定`() {
        val text = BackupSerializer.encodeCompact(
            BackupFile(exportedAt = "2026-12-25T09:30:00Z", data = fixture()),
        )
        assertNull(BackupSerializer.verifyChecksum(text))
    }

    @Test
    fun `未来版本的备份被明确拒绝`() {
        val text = BackupSerializer.encodeCompact(
            BackupFile(
                schemaVersion = 99,
                exportedAt = "2026-12-25T09:30:00Z",
                data = fixture(),
            ),
        )
        val error = runCatching { BackupSerializer.parse(text) }.exceptionOrNull()
        assertTrue(error is BackupException)
        assertEquals(BackupException.Code.UNSUPPORTED_VERSION, (error as BackupException).code)
    }

    @Test
    fun `不是本 App 的 JSON 会被拒绝`() {
        val error = runCatching { BackupSerializer.parse("{\"hello\":1}") }.exceptionOrNull()
        assertNotNull(error)
        assertEquals(BackupException.Code.BAD_FORMAT, (error as BackupException).code)
    }
}