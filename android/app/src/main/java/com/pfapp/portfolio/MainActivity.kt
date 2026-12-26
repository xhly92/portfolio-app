package com.pfapp.portfolio

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.app.AppVisibility
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.core.ui.theme.PortfolioTheme
import com.pfapp.portfolio.navigation.PortfolioAppRoot
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var appVisibility: AppVisibility

    /** Android 13+ 通知权限：AI 诊断的前台服务要显示进度通知，只在首次启动问一次 */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionOnce()
        // 先按系统深浅建立 edge-to-edge（首帧不闪），Compose 内再按用户「外观」设置覆盖
        enableEdgeToEdge()
        setContent {
            // 设置加载完成前先用默认值（跟随系统、红涨绿跌），加载后自动跟随用户设置
            val settings by settingsRepository.settings.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (settings.themeMode) {
                "dark" -> true
                "light" -> false
                else -> systemDark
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
                PortfolioAppRoot()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appVisibility.foreground = true
    }

    override fun onStop() {
        appVisibility.foreground = false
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