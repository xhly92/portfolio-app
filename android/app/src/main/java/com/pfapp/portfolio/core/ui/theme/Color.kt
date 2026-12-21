package com.pfapp.portfolio.core.ui.theme

import androidx.compose.ui.graphics.Color

// 取自首页设计稿的颜色 token（见 docs/07-Android端架构设计.md §9）
val PageBg = Color(0xFFF5F7FB)
val SurfaceWhite = Color(0xFFFFFFFF)
val HeroStart = Color(0xFF12182D)
val HeroEnd = Color(0xFF1B2639)
val TextPrimary = Color(0xFF0C1323)
val TextSecondary = Color(0xFF6B7280)
val TextTertiary = Color(0xFF9CA3AF)
val TextOnDarkMuted = Color(0xFF9AA5BC)
val UpRed = Color(0xFFE21E47)
val DownGreen = Color(0xFF189669)
val AccentGreen = Color(0xFF6DE7B5)
val ChipDark = Color(0xFF0C1321)
val ChipLightBg = Color(0xFFEEF1F6)
val BadgeUsBg = Color(0xFFECF6FF)
val BadgeUsText = Color(0xFF2A66DD)
val BadgeCnBg = Color(0xFFFFFBEA)
val BadgeCnText = Color(0xFFD87912)
val BadgeEtfBg = Color(0xFFF4EBFF)
val BadgeEtfText = Color(0xFF9239E0)
val WarningYellow = Color(0xFFF5A524)
val BannerCacheBg = Color(0xFFFFF7E6)
val BannerCacheText = Color(0xFFB45309)
val ErrorRed = Color(0xFFD92D20)
val DividerColor = Color(0xFFE5E8EF)
val PrimaryBlue = Color(0xFF2A66DD)

// 图表扇区/折线配色（最多 8 色循环，超出归「其他」灰）
val ChartPalette: List<Color> = listOf(
    Color(0xFF2A66DD),
    Color(0xFFF59E0B),
    Color(0xFF9239E0),
    Color(0xFF189669),
    Color(0xFF0891B2),
    Color(0xFFEC4899),
    Color(0xFF64748B),
    Color(0xFF9CA3AF),
)