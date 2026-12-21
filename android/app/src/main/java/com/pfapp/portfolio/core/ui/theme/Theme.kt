package com.pfapp.portfolio.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import java.math.BigDecimal

/** 涨跌配色：默认红涨绿跌（与 A 股习惯和设计稿一致），设置页可切换为绿涨红跌 */
data class PnlColors(val up: Color, val down: Color) {
    fun colorFor(value: BigDecimal): Color = when {
        value.signum() > 0 -> up
        value.signum() < 0 -> down
        else -> TextSecondary
    }
}

val LocalPnlColors = staticCompositionLocalOf { PnlColors(up = UpRed, down = DownGreen) }

private val LightColors = lightColorScheme(
    primary = Color(0xFF2A66DD),
    onPrimary = Color.White,
    secondary = Color(0xFF0C1321),
    onSecondary = Color.White,
    background = PageBg,
    onBackground = TextPrimary,
    surface = SurfaceWhite,
    onSurface = TextPrimary,
    surfaceVariant = ChipLightBg,
    onSurfaceVariant = TextSecondary,
    outline = Color(0xFFC5CAD4),
    outlineVariant = DividerColor,
    error = ErrorRed,
    onError = Color.White,
)

@Composable
fun PortfolioTheme(redUpGreenDown: Boolean = true, content: @Composable () -> Unit) {
    val pnl = if (redUpGreenDown) {
        PnlColors(up = UpRed, down = DownGreen)
    } else {
        PnlColors(up = DownGreen, down = UpRed)
    }
    CompositionLocalProvider(LocalPnlColors provides pnl) {
        MaterialTheme(
            colorScheme = LightColors,
            typography = PortfolioTypography,
            content = content,
        )
    }
}