package com.pfapp.portfolio.core.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * 全部界面颜色 token（见 docs/07-Android端架构设计.md §9 / §19）。
 *
 * v1.19.0 起为 **纯白浅色 + 边缘玻璃** 风格（参考酷安 App）；
 * v1.20.0 起补齐 **深色模式**：同一套 token 提供 [LightAppColors] / [DarkAppColors]，
 * 设置页可选「跟随系统 / 浅色 / 深色」，Material 配色、WebView 新闻页与系统栏同步切换。
 * 业务代码继续用 `PageBg` / `TextPrimary` 等同名 @Composable getter 取色；
 * 非 @Composable 上下文（如 Canvas 的 DrawScope）里请先在 composable 作用域取好颜色再传进去。
 */
@Immutable
data class AppColors(
    val isDark: Boolean,
    val pageBg: Color,
    val surface: Color,
    val heroStart: Color,
    val heroEnd: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val textOnDarkMuted: Color,
    /** 金额小数位（hero 卡里弱化显示的小数部分） */
    val textDecimal: Color,
    val upRed: Color,
    val downGreen: Color,
    val accentGreen: Color,
    /** 选中胶囊 / 主按钮底色（浅色模式墨黑、深色模式浅白） */
    val chipDark: Color,
    /** 放在 [chipDark] / 品牌渐变按钮上的文字与图标颜色 */
    val onChipDark: Color,
    val chipLightBg: Color,
    val badgeUsBg: Color,
    val badgeUsText: Color,
    val badgeCnBg: Color,
    val badgeCnText: Color,
    val badgeEtfBg: Color,
    val badgeEtfText: Color,
    val warningYellow: Color,
    val bannerCacheBg: Color,
    val bannerCacheText: Color,
    val errorRed: Color,
    /** 错误/高风险浅底标签 */
    val errorBg: Color,
    val dividerColor: Color,
    val primaryBlue: Color,
    /** 分红标签底色 / 文字 */
    val dividendBg: Color,
    val dividendText: Color,
    /** 首页小图标浅底 */
    val iconSoftBg: Color,
    /** 卡片描边 */
    val cardBorder: Color,
    /** 卡片顶部 / 中部渐变描边（顶部更亮） */
    val cardBorderTop: Color,
    val cardBorderMid: Color,
    /** 品牌强调辉光（卡片描边高光、强调色） */
    val glowBlue: Color,
    /** 琥珀色辉光（投资类扇区 / 第二强调色） */
    val glowAmber: Color,
    /** 图表配色（现金蓝 / 投资琥珀 / 大件紫 / 其他绿 …） */
    val chartColors: List<Color>,
    // ---------- 玻璃边缘 token（v1.19.0：只用于边缘与滑动迎光） ----------
    /** 品牌亮色（强调文字 / 激活态图标 / 主按钮渐变） */
    val brandSky: Color,
    /** 品牌深色（渐变终点 / 按钮） */
    val brandDeep: Color,
    /** Hero 卡玻璃渐变（上 / 下） */
    val glassHeroTop: Color,
    val glassHeroBottom: Color,
    /** 普通玻璃卡片底色 */
    val glassCard: Color,
    /** 玻璃上的浅色浮层 */
    val glassElevated: Color,
    /** 底部悬浮玻璃 Dock 底色 */
    val glassDock: Color,
    /** Dock 选中胶囊渐变（上 / 下）与顶部高光 */
    val navPillStart: Color,
    val navPillEnd: Color,
    val navPillHighlight: Color,
    /** 极光背景光晕（v1.19.0 纯白底，全部透明） */
    val auroraBlue: Color,
    val auroraCyan: Color,
    val auroraIndigo: Color,
    /** 玻璃描边：高光 / 冷色折射 / 弱描边 */
    val rimHighlight: Color,
    val rimCyan: Color,
    val rimSubtle: Color,
    /** 风险预警条：底色 / 描边 / 左侧发光竖条 */
    val riskBannerBg: Color,
    val riskBannerBorder: Color,
    val riskAccentBar: Color,
    /** 实时状态圆点（盘中同步中） */
    val liveDot: Color,
    /** 底部 Dock 未选中项颜色 */
    val navInactive: Color,
)

/** 纯白 + 边缘玻璃（Coolapk 风格）浅色配色 */
val LightAppColors = AppColors(
    isDark = false,
    pageBg = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    heroStart = Color(0xFFFFFFFF),
    heroEnd = Color(0xFFFCFDFF),
    textPrimary = Color(0xFF111827),
    textSecondary = Color(0xFF6B7280),
    textTertiary = Color(0xFF9CA3AF),
    textOnDarkMuted = Color(0xFF6B7280),
    textDecimal = Color(0xFF111827),
    upRed = Color(0xFFE21E47),
    downGreen = Color(0xFF0E9F6E),
    accentGreen = Color(0xFF111827),
    chipDark = Color(0xFF111827),
    onChipDark = Color(0xFFFFFFFF),
    chipLightBg = Color(0xFFF3F4F6),
    badgeUsBg = Color(0xFFF3F4F6),
    badgeUsText = Color(0xFF4B5563),
    badgeCnBg = Color(0xFFF3F4F6),
    badgeCnText = Color(0xFF4B5563),
    badgeEtfBg = Color(0xFFF3F4F6),
    badgeEtfText = Color(0xFF4B5563),
    warningYellow = Color(0xFFF59E0B),
    bannerCacheBg = Color(0xFFFFF7E6),
    bannerCacheText = Color(0xFFB45309),
    errorRed = Color(0xFFDC2626),
    errorBg = Color(0xFFFDECEC),
    dividerColor = Color(0xFFF0F2F5),
    primaryBlue = Color(0xFF111827),
    dividendBg = Color(0xFFF3F4F6),
    dividendText = Color(0xFF4B5563),
    iconSoftBg = Color(0xFFF3F4F6),
    cardBorder = Color(0xFFE8EAEE),
    cardBorderTop = Color(0xFFDDE1E7),
    cardBorderMid = Color(0xFFE6E9EE),
    glowBlue = Color(0xFF111827),
    glowAmber = Color(0xFFF59E0B),
    chartColors = listOf(
        Color(0xFF2563EB),
        Color(0xFF60A5FA),
        Color(0xFF93C5FD),
        Color(0xFF94A3B8),
        Color(0xFF64748B),
        Color(0xFF0EA5E9),
        Color(0xFF475569),
        Color(0xFFCBD5E1),
    ),
    brandSky = Color(0xFF111827),
    brandDeep = Color(0xFF374151),
    glassHeroTop = Color(0xFFFFFFFF),
    glassHeroBottom = Color(0xFFFCFDFF),
    glassCard = Color(0xFFFFFFFF),
    glassElevated = Color(0x0A0F172A),
    glassDock = Color(0xFFFFFFFF),
    navPillStart = Color(0xE6E8EAEE),
    navPillEnd = Color(0xE0DBDFE5),
    navPillHighlight = Color(0x99FFFFFF),
    auroraBlue = Color(0x00FFFFFF),
    auroraCyan = Color(0x00FFFFFF),
    auroraIndigo = Color(0x00FFFFFF),
    rimHighlight = Color(0xCCFFFFFF),
    rimCyan = Color(0xFF60A5FA),
    rimSubtle = Color(0x140F172A),
    riskBannerBg = Color(0x14F43F5E),
    riskBannerBorder = Color(0x33F43F5E),
    riskAccentBar = Color(0xFFF43F5E),
    liveDot = Color(0xFF111827),
    navInactive = Color(0xFF4B5563),
)

/** 深色模式：深灰蓝底 + 深色卡片 + 浅色文字，沿用同一套玻璃边缘与墨黑→白的强调语言 */
val DarkAppColors = AppColors(
    isDark = true,
    pageBg = Color(0xFF0B0E13),
    surface = Color(0xFF14181F),
    heroStart = Color(0xFF171C25),
    heroEnd = Color(0xFF10141B),
    textPrimary = Color(0xFFF3F4F6),
    textSecondary = Color(0xFFA1A8B3),
    textTertiary = Color(0xFF6B7280),
    textOnDarkMuted = Color(0xFF9CA3AF),
    textDecimal = Color(0xFFF3F4F6),
    upRed = Color(0xFFFF4D6A),
    downGreen = Color(0xFF22C58B),
    accentGreen = Color(0xFFF3F4F6),
    chipDark = Color(0xFFF3F4F6),
    onChipDark = Color(0xFF111827),
    chipLightBg = Color(0xFF1F2530),
    badgeUsBg = Color(0xFF1F2530),
    badgeUsText = Color(0xFFC3C9D4),
    badgeCnBg = Color(0xFF1F2530),
    badgeCnText = Color(0xFFC3C9D4),
    badgeEtfBg = Color(0xFF1F2530),
    badgeEtfText = Color(0xFFC3C9D4),
    warningYellow = Color(0xFFFBBF24),
    bannerCacheBg = Color(0xFF2A2110),
    bannerCacheText = Color(0xFFFBBF24),
    errorRed = Color(0xFFF87171),
    errorBg = Color(0xFF2A1518),
    dividerColor = Color(0xFF232A35),
    primaryBlue = Color(0xFFF3F4F6),
    dividendBg = Color(0xFF1F2530),
    dividendText = Color(0xFFC3C9D4),
    iconSoftBg = Color(0xFF1F2530),
    cardBorder = Color(0xFF2A313D),
    cardBorderTop = Color(0xFF3A4352),
    cardBorderMid = Color(0xFF303845),
    glowBlue = Color(0xFFF3F4F6),
    glowAmber = Color(0xFFF59E0B),
    chartColors = listOf(
        Color(0xFF60A5FA),
        Color(0xFF3B82F6),
        Color(0xFF93C5FD),
        Color(0xFF94A3B8),
        Color(0xFF64748B),
        Color(0xFF38BDF8),
        Color(0xFF94A3B8),
        Color(0xFFCBD5E1),
    ),
    brandSky = Color(0xFFF3F4F6),
    brandDeep = Color(0xFFCBD5E1),
    glassHeroTop = Color(0xFF171C25),
    glassHeroBottom = Color(0xFF10141B),
    glassCard = Color(0xFF14181F),
    glassElevated = Color(0x14FFFFFF),
    glassDock = Color(0xFF14181F),
    navPillStart = Color(0xFF2A313D),
    navPillEnd = Color(0xFF202631),
    navPillHighlight = Color(0x33FFFFFF),
    auroraBlue = Color(0x00FFFFFF),
    auroraCyan = Color(0x00FFFFFF),
    auroraIndigo = Color(0x00FFFFFF),
    rimHighlight = Color(0x33FFFFFF),
    rimCyan = Color(0xFF60A5FA),
    rimSubtle = Color(0x1FFFFFFF),
    riskBannerBg = Color(0x24F43F5E),
    riskBannerBorder = Color(0x55F43F5E),
    riskAccentBar = Color(0xFFFB7185),
    liveDot = Color(0xFFF3F4F6),
    navInactive = Color(0xFF9CA3AF),
)

val LocalAppColors = staticCompositionLocalOf { LightAppColors }

// ---------- 同名颜色 token（@Composable getter，自动跟随 LocalAppColors） ----------

val PageBg: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.pageBg
val SurfaceWhite: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.surface
val HeroStart: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.heroStart
val HeroEnd: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.heroEnd
val TextPrimary: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.textPrimary
val TextSecondary: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.textSecondary
val TextTertiary: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.textTertiary
val TextOnDarkMuted: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.textOnDarkMuted
val TextDecimal: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.textDecimal
val UpRed: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.upRed
val DownGreen: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.downGreen
val AccentGreen: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.accentGreen
val ChipDark: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.chipDark
val OnChipDark: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.onChipDark
val ChipLightBg: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.chipLightBg
val BadgeUsBg: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.badgeUsBg
val BadgeUsText: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.badgeUsText
val BadgeCnBg: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.badgeCnBg
val BadgeCnText: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.badgeCnText
val BadgeEtfBg: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.badgeEtfBg
val BadgeEtfText: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.badgeEtfText
val WarningYellow: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.warningYellow
val BannerCacheBg: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.bannerCacheBg
val BannerCacheText: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.bannerCacheText
val ErrorRed: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.errorRed
val ErrorBg: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.errorBg
val DividerColor: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.dividerColor
val PrimaryBlue: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.primaryBlue
val DividendBg: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.dividendBg
val DividendText: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.dividendText
val IconSoftBg: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.iconSoftBg
val CardBorder: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.cardBorder
val CardBorderTop: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.cardBorderTop
val CardBorderMid: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.cardBorderMid
val GlowBlue: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.glowBlue
val GlowAmber: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.glowAmber
val BrandSky: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.brandSky
val BrandDeep: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.brandDeep
val GlassHeroTop: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.glassHeroTop
val GlassHeroBottom: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.glassHeroBottom
val GlassCard: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.glassCard
val GlassElevated: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.glassElevated
val GlassDock: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.glassDock
val NavPillStart: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.navPillStart
val NavPillEnd: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.navPillEnd
val NavPillHighlight: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.navPillHighlight
val AuroraBlue: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.auroraBlue
val AuroraCyan: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.auroraCyan
val AuroraIndigo: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.auroraIndigo
val RimHighlight: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.rimHighlight
val RimCyan: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.rimCyan
val RimSubtle: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.rimSubtle
val RiskBannerBg: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.riskBannerBg
val RiskBannerBorder: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.riskBannerBorder
val RiskAccentBar: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.riskAccentBar
val LiveDot: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.liveDot
val NavInactive: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.navInactive

/** 跟随主题的图表配色（饼图 / 资产分类等按分类取色时使用） */
val LocalChartColors: List<Color> @Composable @ReadOnlyComposable get() = LocalAppColors.current.chartColors

// 图表扇区/折线配色（最多 8 色循环，超出归「其他」灰）
val ChartPalette: List<Color> = listOf(
    Color(0xFF2563EB),
    Color(0xFF60A5FA),
    Color(0xFF93C5FD),
    Color(0xFF94A3B8),
    Color(0xFF64748B),
    Color(0xFF0EA5E9),
    Color(0xFF475569),
    Color(0xFFCBD5E1),
)