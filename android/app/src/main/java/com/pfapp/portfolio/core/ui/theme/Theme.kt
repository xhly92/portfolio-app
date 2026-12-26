package com.pfapp.portfolio.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import java.math.BigDecimal

/** 涨跌配色：默认红涨绿跌（与 A 股习惯和设计稿一致），设置页可切换为绿涨红跌；[flat] 为持平颜色 */
data class PnlColors(val up: Color, val down: Color, val flat: Color = LightAppColors.textSecondary) {
    fun colorFor(value: BigDecimal): Color = when {
        value.signum() > 0 -> up
        value.signum() < 0 -> down
        else -> flat
    }
}

val LocalPnlColors = androidx.compose.runtime.staticCompositionLocalOf {
    PnlColors(up = LightAppColors.upRed, down = LightAppColors.downGreen)
}

/** 纯白 + 边缘玻璃浅色 Material 配色 */
private val LightColors = lightColorScheme(
    primary = LightAppColors.brandSky,
    onPrimary = LightAppColors.onChipDark,
    secondary = LightAppColors.textPrimary,
    onSecondary = LightAppColors.onChipDark,
    background = LightAppColors.pageBg,
    onBackground = LightAppColors.textPrimary,
    surface = LightAppColors.surface,
    onSurface = LightAppColors.textPrimary,
    surfaceVariant = LightAppColors.chipLightBg,
    onSurfaceVariant = LightAppColors.textSecondary,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFF7F8FA),
    outline = Color(0xFFD5D9E0),
    outlineVariant = LightAppColors.dividerColor,
    error = LightAppColors.errorRed,
    onError = Color.White,
)

/** 深色 Material 配色（对话框、BottomSheet、输入框、Snackbar 等 Material 组件跟随） */
private val DarkColors = darkColorScheme(
    primary = DarkAppColors.brandSky,
    onPrimary = Color(0xFF111827),   // primary 在深色模式是浅底 #F3F4F6，文字必须深色（不能用 onChipDark，它已改为浅色）
    secondary = DarkAppColors.textPrimary,
    onSecondary = Color(0xFF111827),
    background = DarkAppColors.pageBg,
    onBackground = DarkAppColors.textPrimary,
    surface = DarkAppColors.surface,
    onSurface = DarkAppColors.textPrimary,
    surfaceVariant = DarkAppColors.chipLightBg,
    onSurfaceVariant = DarkAppColors.textSecondary,
    surfaceContainer = DarkAppColors.surface,
    surfaceContainerHigh = Color(0xFF1A202A),
    surfaceContainerHighest = Color(0xFF1F2530),
    outline = Color(0xFF3A4352),
    outlineVariant = DarkAppColors.dividerColor,
    error = DarkAppColors.errorRed,
    onError = Color(0xFF1A0B0B),
)

/**
 * 全局主题：支持浅色 / 深色两套完整色板（v1.20.0）。
 * [darkTheme] 由 MainActivity 根据设置（跟随系统 / 浅色 / 深色）解析后传入。
 */
@Composable
fun PortfolioTheme(
    darkTheme: Boolean = false,
    redUpGreenDown: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkAppColors else LightAppColors
    val pnl = PnlColors(
        up = if (redUpGreenDown) colors.upRed else colors.downGreen,
        down = if (redUpGreenDown) colors.downGreen else colors.upRed,
        flat = colors.textSecondary,
    )
    CompositionLocalProvider(
        LocalAppColors provides colors,
        LocalPnlColors provides pnl,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = PortfolioTypography,
            content = content,
        )
    }
}
