package com.pfapp.portfolio.core.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** 金融数字统一使用等宽数字（OpenType `tnum`），避免刷新时数字列左右跳动 */
const val TNUM_FEATURE = "tnum"

/** 给任意 TextStyle 打开等宽数字 */
fun TextStyle.tnum(): TextStyle = copy(fontFeatureSettings = TNUM_FEATURE)

/** Material 默认字号体系：全部开启 tnum，保证任何 Text 继承到的默认样式数字等宽 */
val PortfolioTypography: Typography = Typography().let { base ->
    fun TextStyle.mono() = copy(fontFeatureSettings = TNUM_FEATURE)
    base.copy(
        displayLarge = base.displayLarge.mono(),
        displayMedium = base.displayMedium.mono(),
        displaySmall = base.displaySmall.mono(),
        headlineLarge = base.headlineLarge.mono(),
        headlineMedium = base.headlineMedium.mono(),
        headlineSmall = base.headlineSmall.mono(),
        titleLarge = base.titleLarge.mono(),
        titleMedium = base.titleMedium.mono(),
        titleSmall = base.titleSmall.mono(),
        bodyLarge = base.bodyLarge.mono(),
        bodyMedium = base.bodyMedium.mono(),
        bodySmall = base.bodySmall.mono(),
        labelLarge = base.labelLarge.mono(),
        labelMedium = base.labelMedium.mono(),
        labelSmall = base.labelSmall.mono(),
    )
}

/**
 * Obsidian Glass 视觉稿字号规范（docs/design/04_design_tokens.json > typography）。
 * 所有金额 / 百分比都带 `fontFeatureSettings = "tnum"`。
 */
object ObsidianType {
    private val Sans = FontFamily.SansSerif

    /** 页面主标题：26sp Bold / 34sp / -0.4sp（我的组合、家庭资产） */
    val PageTitle = TextStyle(
        fontFamily = Sans, fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold,
        letterSpacing = (-0.4).sp, fontFeatureSettings = TNUM_FEATURE,
    )

    /** Hero 主金额整数部分：32sp Medium / 38sp / -1.0sp（大而细，不压视觉中心） */
    val HeroInteger = TextStyle(
        fontFamily = Sans, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Medium,
        letterSpacing = (-1.0).sp, fontFeatureSettings = TNUM_FEATURE,
    )

    /** Hero 主金额小数部分：17sp Medium */
    val HeroDecimal = TextStyle(
        fontFamily = Sans, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium,
        fontFeatureSettings = TNUM_FEATURE,
    )

    /** Hero 主金额币种符号：18sp Medium */
    val HeroCurrency = TextStyle(
        fontFamily = Sans, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium,
        fontFeatureSettings = TNUM_FEATURE,
    )

    /** 分区标题：15sp SemiBold（持仓标的、持仓动态、资产构成） */
    val SectionTitle = TextStyle(
        fontFamily = Sans, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp,
    )

    /** 卡片标题：14.5sp SemiBold */
    val CardTitle = TextStyle(
        fontFamily = Sans, fontSize = 14.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
    )

    /** 分区右上的辅助说明：12sp */
    val SectionMeta = TextStyle(
        fontFamily = Sans, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal,
    )

    /** 正文：13.5sp */
    val Body = TextStyle(
        fontFamily = Sans, fontSize = 13.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal,
    )

    /** 说明文字：12sp */
    val Caption = TextStyle(
        fontFamily = Sans, fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal,
    )

    /** 最小号标签：11sp */
    val Micro = TextStyle(
        fontFamily = Sans, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium,
        fontFeatureSettings = TNUM_FEATURE,
    )

    /** 三列指标 / 列表金额：14sp Medium + tnum */
    val MetricValue = TextStyle(
        fontFamily = Sans, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
        fontFeatureSettings = TNUM_FEATURE,
    )

    /** 对称盈亏栏金额：18sp Medium + tnum */
    val PnlAmount = TextStyle(
        fontFamily = Sans, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium,
        letterSpacing = (-0.3).sp, fontFeatureSettings = TNUM_FEATURE,
    )

    /** 涨跌幅胶囊：11.5sp SemiBold + tnum */
    val PctPill = TextStyle(
        fontFamily = Sans, fontSize = 11.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = TNUM_FEATURE,
    )

    /** 列表主数字（持仓市值等）：15.5sp Medium + tnum */
    val RowValue = TextStyle(
        fontFamily = Sans, fontSize = 15.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
        fontFeatureSettings = TNUM_FEATURE,
    )
}