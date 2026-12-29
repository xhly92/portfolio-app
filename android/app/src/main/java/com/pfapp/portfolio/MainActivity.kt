package com.pfapp.portfolio

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.app.AppVisibility
import com.pfapp.portfolio.core.app.AppWarmup
import com.pfapp.portfolio.core.lock.AppLockManager
import com.pfapp.portfolio.core.lock.AppLockOverlay
import com.pfapp.portfolio.core.perf.PerfLogger
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.PortfolioTheme
import com.pfapp.portfolio.navigation.PortfolioAppRoot
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var appVisibility: AppVisibility

    @Inject
    lateinit var appLockManager: AppLockManager

    @Inject
    lateinit var appWarmup: AppWarmup

    @Inject
    lateinit var perfLogger: PerfLogger

    /** Android 13+ 通知权限：到期提醒等通知需要，只在首次启动问一次 */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        perfLogger.attachWindow(window)
        perfLogger.log("ACT onCreate")
        // 趁锁屏（应用锁遮挡）这几十毫秒，在后台线程提前初始化本地数据，解锁后切 Tab 不再现读现算
        appWarmup.start()
        requestNotificationPermissionOnce()
        // 先按系统深浅建立 edge-to-edge（首帧不闪），Compose 内再按用户「外观」设置覆盖
        enableEdgeToEdge()
        setContent {
            // 设置加载完成前先用默认值（跟随系统、红涨绿跌），加载后自动跟随用户设置
            val settings by settingsRepository.settings.collectAsStateWithLifecycle()
            val unlocked by appLockManager.unlocked.collectAsStateWithLifecycle()
            var lockError by remember { mutableStateOf<String?>(null) }

            LaunchedEffect(settings.loaded, settings.appLockEnabled, unlocked) {
                perfLogger.log("UI loaded=${settings.loaded} appLock=${settings.appLockEnabled} unlocked=$unlocked")
            }

            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (settings.themeMode) {
                "dark" -> true
                "light" -> false
                else -> systemDark
            }

            // 按用户要求放开截屏：不再加 FLAG_SECURE，应用锁只负责遮挡内容，不禁止截图/录屏
            DisposableEffect(Unit) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                onDispose {}
            }

            // 状态栏 / 导航栏图标颜色跟随深浅模式：浅色模式深色图标，深色模式浅色图标
            DisposableEffect(darkTheme) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(transparent)
                    } else {
                        SystemBarStyle.light(transparent, transparent)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(transparent)
                    } else {
                        SystemBarStyle.light(transparent, transparent)
                    },
                )
                onDispose {}
            }
            PortfolioTheme(darkTheme = darkTheme, redUpGreenDown = settings.redUpGreenDown) {
                val loaded = settings.loaded
                val locked = loaded && settings.appLockEnabled && !unlocked
                // 锁定期间把主界面延后到锁屏首帧之后再组合到遮罩下方：
                // 先保证锁屏立刻出来、不在首帧和 4 个 Tab 抢主线程；之后趁系统验证弹窗在前面时
                // 在后台把主界面和其余 Tab 的组合 / 测量 / 首帧绘制都做完，解锁后切 Tab 不再卡首帧。
                var prewarmRoot by remember { mutableStateOf(false) }
                LaunchedEffect(loaded, locked) {
                    if (!loaded) return@LaunchedEffect
                    if (locked) {
                        withFrameNanos { }
                        delay(80)
                        prewarmRoot = true
                    } else {
                        prewarmRoot = true
                    }
                }
                if (!loaded) {
                    // 设置加载前不露出资产内容，避免冷启动闪现金额后再盖上锁屏
                    Box(Modifier.fillMaxSize().background(PageBg))
                } else {
                    Box(Modifier.fillMaxSize()) {
                        // 固定占位一层，避免主界面从无到有时把锁屏遮罩的组合状态顶掉、重复弹验证
                        Box(Modifier.fillMaxSize()) {
                            if (prewarmRoot) PortfolioAppRoot(prewarmTabs = locked)
                        }
                        if (locked) {
                            AppLockOverlay(
                                errorMessage = lockError,
                                onUnlockClick = {
                                    lockError = null
                                    perfLogger.log("UNLOCK prompt")
                                    appLockManager.prompt(
                                        activity = this@MainActivity,
                                        title = "解锁我的组合",
                                        subtitle = "验证指纹、面容或系统锁屏密码",
                                        onSuccess = {
                                            lockError = null
                                            perfLogger.log("UNLOCK success")
                                            appLockManager.markUnlocked()
                                        },
                                        onError = { msg -> lockError = msg },
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appVisibility.foreground = true
        val cur = settingsRepository.settings.value
        if (cur.loaded) {
            appLockManager.onForegrounded(cur.appLockEnabled, cur.appLockGraceSeconds)
        }
    }

    override fun onStop() {
        appVisibility.foreground = false
        if (!isChangingConfigurations) {
            appLockManager.onBackgrounded()
        }
        super.onStop()
    }

    private fun requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) return
        val prefs = getSharedPreferences("app_permissions", MODE_PRIVATE)
        if (prefs.getBoolean("notifications_asked", false)) return
        prefs.edit().putBoolean("notifications_asked", true).apply()
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}