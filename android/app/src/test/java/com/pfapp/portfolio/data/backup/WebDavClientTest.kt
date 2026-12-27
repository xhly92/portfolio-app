package com.pfapp.portfolio.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebDavClientTest {

    @Test
    fun `规范化 WebDAV 地址与目录`() {
        assertEquals("https://dav.jianguoyun.com/dav/", WebDavClient.normalizeBaseUrl("https://dav.jianguoyun.com/dav"))
        assertEquals("http://nas.local:5005/", WebDavClient.normalizeBaseUrl("  http://nas.local:5005/  "))
        assertNull(WebDavClient.normalizeBaseUrl("ftp://invalid.com/dav"))
        assertNull(WebDavClient.normalizeBaseUrl("not-a-url"))
        assertEquals("PortfolioBackups", WebDavClient.normalizeRemoteDir(" /PortfolioBackups/ "))
        assertEquals("a/b/c", WebDavClient.normalizeRemoteDir("///a//b///c/"))
    }

    @Test
    fun `解析 PROPFIND XML 列表并过滤非备份文件`() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/dav/PortfolioBackups/</D:href>
                <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/PortfolioBackups/notes.txt</D:href>
                <D:propstat><D:prop><D:getcontentlength>12</D:getcontentlength></D:prop></D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/PortfolioBackups/portfolio-auto-20261224-0900.pfbackup</D:href>
                <D:propstat><D:prop><D:getcontentlength>4096</D:getcontentlength><D:getlastmodified>Thu, 24 Dec 2026 01:00:00 GMT</D:getlastmodified></D:prop></D:propstat>
              </D:response>
              <d:response>
                <d:href>/dav/PortfolioBackups/portfolio-backup-20261226-0800.json</d:href>
                <d:propstat><d:prop><d:getcontentlength>8192</d:getcontentlength></d:prop></d:propstat>
              </d:response>
            </D:multistatus>
        """.trimIndent()

        val files = WebDavClient.parsePropfindBackupList(xml)
        assertEquals(2, files.size)
        assertEquals("portfolio-backup-20261226-0800.json", files[0].name)
        assertEquals(8192L, files[0].sizeBytes)
        assertEquals("portfolio-auto-20261224-0900.pfbackup", files[1].name)
        assertEquals(4096L, files[1].sizeBytes)
        assertEquals("Thu, 24 Dec 2026 01:00:00 GMT", files[1].lastModified)
    }

    @Test
    fun `滚动清理只删超额的自动备份_绝不删手动备份`() {
        val names = listOf(
            "portfolio-backup-20260101-0000.json",
            "portfolio-auto-20261220-0000.pfbackup",
            "portfolio-auto-20261221-0000.pfbackup",
            "portfolio-auto-20261222-0000.pfbackup",
            "portfolio-auto-20261223-0000.pfbackup",
        )
        val pruned = WebDavClient.selectAutoBackupsToPrune(names, keepLatest = 2)
        assertEquals(
            listOf(
                "portfolio-auto-20261221-0000.pfbackup",
                "portfolio-auto-20261220-0000.pfbackup",
            ),
            pruned,
        )
    }
}
