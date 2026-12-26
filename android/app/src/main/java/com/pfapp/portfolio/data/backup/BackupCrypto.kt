package com.pfapp.portfolio.data.backup

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 加密备份（`.pfbackup`）：PBKDF2-HMAC-SHA256(120,000 次 + 16B 随机盐) 派生密钥，
 * AES-256-GCM（12B nonce）加密明文备份 JSON，外层再套一层小 JSON 信封。
 *
 * 密码不可找回：没有服务端托管密钥，忘记密码 = 备份作废（UI 必须提示）。
 */
object BackupCrypto {

    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val CIPHER = "AES/GCM/NoPadding"

    private val random = SecureRandom()

    fun encrypt(plain: String, password: CharArray, exportedAt: String): String {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))

        val encoder = Base64.getEncoder()
        val envelope = BackupEnvelope(
            exportedAt = exportedAt,
            kdf = KDF,
            kdfIterations = ITERATIONS,
            cipher = CIPHER,
            saltB64 = encoder.encodeToString(salt),
            nonceB64 = encoder.encodeToString(nonce),
            ciphertextB64 = encoder.encodeToString(ciphertext),
        )
        return BackupSerializer.json.encodeToString(BackupEnvelope.serializer(), envelope)
    }

    fun decrypt(envelopeText: String, password: CharArray): String {
        val envelope = try {
            BackupSerializer.json.decodeFromString(BackupEnvelope.serializer(), envelopeText)
        } catch (e: Exception) {
            throw BackupException("加密备份格式不正确", BackupException.Code.BAD_FORMAT)
        }
        if (envelope.format != BackupSchema.ENCRYPTED_FORMAT) {
            throw BackupException("不是加密备份文件（format=${envelope.format}）", BackupException.Code.BAD_FORMAT)
        }
        if (envelope.schemaVersion !in 1..BackupSchema.SCHEMA_VERSION) {
            throw BackupException(
                "备份版本 v${envelope.schemaVersion} 高于当前 App 支持的 v${BackupSchema.SCHEMA_VERSION}",
                BackupException.Code.UNSUPPORTED_VERSION,
            )
        }
        val decoder = Base64.getDecoder()
        val salt = decode(decoder, envelope.saltB64)
        val nonce = decode(decoder, envelope.nonceB64)
        val ciphertext = decode(decoder, envelope.ciphertextB64)
        return try {
            val key = deriveKey(password, salt, envelope.kdfIterations)
            val cipher = Cipher.getInstance(envelope.cipher.ifBlank { CIPHER })
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            throw BackupException("解密失败：密码不正确，或备份文件已损坏", BackupException.Code.DECRYPT_FAILED)
        }
    }

    /** 只读取信封上的元信息（判断是否需要密码、展示导出时间），不做解密。 */
    fun envelopeInfo(envelopeText: String): EnvelopeInfo? {
        val root = try {
            BackupSerializer.json.parseToJsonElement(envelopeText) as? JsonObject
        } catch (e: Exception) {
            return null
        } ?: return null
        fun str(key: String) = (root[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val kdfIterations = (root["kdf_iterations"] as? JsonPrimitive)?.content?.toIntOrNull() ?: ITERATIONS
        return EnvelopeInfo(
            exportedAt = str("exported_at"),
            kdfIterations = kdfIterations,
        )
    }

    data class EnvelopeInfo(val exportedAt: String?, val kdfIterations: Int)

    private fun decode(decoder: Base64.Decoder, value: String): ByteArray =
        try {
            decoder.decode(value)
        } catch (e: IllegalArgumentException) {
            throw BackupException("加密备份内容损坏（base64 解码失败）", BackupException.Code.BAD_FORMAT)
        }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int = ITERATIONS): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}