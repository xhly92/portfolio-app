package com.pfapp.portfolio.core.lock

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 全局应用锁状态管理（进程级单例，避免旋转屏幕等 Activity 重建时误锁）。
 *
 * 鉴权统一走 Android 系统 `BiometricPrompt`（指纹 / 面容 / 系统锁屏 PIN·图案·密码），
 * 不自建容易遗忘的独立密码，避免用户忘密码导致本地财务数据锁死。
 */
@Singleton
class AppLockManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /**
     * 进程内是否已解锁。
     * - 冷启动默认 false（一旦检测到 `appLockEnabled == true` 且尚未解锁，立即遮挡内容）；
     * - 在设置页首次开启前会先验证一次身份，验证通过后设为 true，避免刚打开就弹回锁屏。
     */
    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    @Volatile
    private var backgroundedAtMs: Long? = null

    /** 当前设备是否支持生物识别或系统锁屏密码（决定能否开启应用锁）。 */
    fun canAuthenticate(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val manager = BiometricManager.from(context)
            return manager.canAuthenticate(BIOMETRIC_STRONG or BIOMETRIC_WEAK or DEVICE_CREDENTIAL) ==
                BiometricManager.BIOMETRIC_SUCCESS
        }
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        if (km?.isDeviceSecure == true) return true
        val manager = BiometricManager.from(context)
        return manager.canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
    }

    /** 记录切入后台的时间（Activity.onStop 且非配置变更时调用）。 */
    fun onBackgrounded(nowMs: Long = System.currentTimeMillis()) {
        backgroundedAtMs = nowMs
    }

    /** 回到前台时检查是否需要重新上锁（Activity.onStart 调用）。 */
    fun onForegrounded(enabled: Boolean, graceSeconds: Int, nowMs: Long = System.currentTimeMillis()) {
        if (!enabled) {
            backgroundedAtMs = null
            _unlocked.value = true
            return
        }
        val shouldLock = AppLockPolicy.shouldLockOnResume(
            enabled = true,
            currentlyLocked = !_unlocked.value,
            backgroundedAtMs = backgroundedAtMs,
            graceSeconds = graceSeconds,
            nowMs = nowMs,
        )
        backgroundedAtMs = null
        if (shouldLock) {
            _unlocked.value = false
        }
    }

    fun markUnlocked() {
        backgroundedAtMs = null
        _unlocked.value = true
    }

    fun lockNow() {
        backgroundedAtMs = null
        _unlocked.value = false
    }

    /** 兼容 API 26–29 与 API 30+ 的 BiometricPrompt 鉴权组合。 */
    private fun allowedAuthenticators(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BIOMETRIC_STRONG or BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        } else {
            // Android 10 及以下不支持 BIOMETRIC_STRONG | DEVICE_CREDENTIAL 组合
            BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        }

    /**
     * 拉起系统指纹 / 面容 / 锁屏密码验证。
     * 注意：必须在主线程、且 `activity` 为 `FragmentActivity` 时调用。
     */
    fun prompt(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        if (!canAuthenticate()) {
            onError("请先在系统设置中开启锁屏密码、指纹或面容")
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                val msg = when (errorCode) {
                    BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                    BiometricPrompt.ERROR_CANCELED -> "已取消验证，点击按钮重试"
                    BiometricPrompt.ERROR_LOCKOUT,
                    BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> "失败次数过多，请稍后再试或使用系统锁屏密码"
                    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
                    BiometricPrompt.ERROR_NO_BIOMETRICS -> "请先在系统设置中开启锁屏密码、指纹或面容"
                    else -> errString.toString().ifBlank { "验证失败，请重试" }
                }
                onError(msg)
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                // 单次识别未匹配，系统弹框会自动允许重试，这里不打断流程
            }
        }

        val info = try {
            val builder = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setAllowedAuthenticators(allowedAuthenticators())
            } else {
                @Suppress("DEPRECATION")
                builder.setDeviceCredentialAllowed(true)
            }
            builder.build()
        } catch (e: Exception) {
            onError("当前设备不支持系统验证：${e.message ?: "未知错误"}")
            return
        }

        runCatching {
            BiometricPrompt(activity, executor, callback).authenticate(info)
        }.onFailure { e ->
            onError("无法调起系统验证：${e.message ?: "未知错误"}")
        }
    }
}
