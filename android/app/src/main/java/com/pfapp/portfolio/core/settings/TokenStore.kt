package com.pfapp.portfolio.core.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * API Token 的安全存储（EncryptedSharedPreferences）。
 * 对上层只暴露 get/set/clear，方便将来替换实现（例如改用 DataStore 或生物识别加密）。
 */
@Singleton
class TokenStore @Inject constructor(@ApplicationContext private val context: Context) {

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun get(): String? = runCatching { prefs.getString(KEY_TOKEN, null) }.getOrNull()?.ifBlank { null }

    fun set(value: String?) {
        val editor = prefs.edit()
        val trimmed = value?.trim()
        if (trimmed.isNullOrEmpty()) editor.remove(KEY_TOKEN) else editor.putString(KEY_TOKEN, trimmed)
        editor.apply()
    }

    fun clear() = set(null)

    private companion object {
        const val FILE_NAME = "pfapp_secure"
        const val KEY_TOKEN = "api_token"
    }
}