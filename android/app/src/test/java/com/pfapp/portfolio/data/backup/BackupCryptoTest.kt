package com.pfapp.portfolio.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 加密备份：AES-256-GCM + PBKDF2(120k)；密码错误必须明确失败（无服务端可找回）。 */
class BackupCryptoTest {

    private val plain = """{"format":"pfapp-backup","schema_version":1,"data":{"portfolios":[]}}"""

    @Test
    fun `加密后可以原样解回`() {
        val envelope = BackupCrypto.encrypt(plain, "s3cret".toCharArray(), "2026-12-25T09:30:00Z")
        assertTrue(envelope.contains("pfapp-backup-encrypted"))
        assertTrue(envelope.contains("PBKDF2WithHmacSHA256"))
        // 明文绝不能出现在信封里
        assertTrue(!envelope.contains("portfolios"))

        val decrypted = BackupCrypto.decrypt(envelope, "s3cret".toCharArray())
        assertEquals(plain, decrypted)
    }

    @Test
    fun `密码错误时明确报错`() {
        val envelope = BackupCrypto.encrypt(plain, "right".toCharArray(), "2026-12-25T09:30:00Z")
        val error = runCatching { BackupCrypto.decrypt(envelope, "wrong".toCharArray()) }.exceptionOrNull()
        assertTrue(error is BackupException)
        assertEquals(BackupException.Code.DECRYPT_FAILED, (error as BackupException).code)
    }

    @Test
    fun `每次加密的盐与 nonce 都不同`() {
        val a = BackupCrypto.encrypt(plain, "pw".toCharArray(), "2026-12-25T09:30:00Z")
        val b = BackupCrypto.encrypt(plain, "pw".toCharArray(), "2026-12-25T09:30:00Z")
        assertNotEquals(a, b)
    }

    @Test
    fun `信封元信息可读`() {
        val envelope = BackupCrypto.encrypt(plain, "pw".toCharArray(), "2026-12-25T09:30:00Z")
        val info = BackupCrypto.envelopeInfo(envelope)
        assertNotNull(info)
        assertEquals("2026-12-25T09:30:00Z", info!!.exportedAt)
        assertEquals(120_000, info.kdfIterations)
    }

    @Test
    fun `损坏的密文不会静默通过`() {
        val envelope = BackupCrypto.encrypt(plain, "pw".toCharArray(), "2026-12-25T09:30:00Z")
        val broken = envelope.replace("\"ciphertext_b64\": \"", "\"ciphertext_b64\": \"AAAA")
        val error = runCatching { BackupCrypto.decrypt(broken, "pw".toCharArray()) }.exceptionOrNull()
        assertTrue(error is BackupException)
    }
}