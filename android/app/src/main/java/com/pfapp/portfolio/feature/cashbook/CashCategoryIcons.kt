package com.pfapp.portfolio.feature.cashbook

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import com.pfapp.portfolio.core.ui.theme.LocalAppColors

/**
 * 收支分类图标（v1.43.0 起「记一笔」面板图标网格与明细行共用；v1.44.0 加「买菜」）。
 *
 * 与 UX 稿同源：24×24 视框、1.75 线宽、圆头圆角，和 [com.pfapp.portfolio.core.ui.components.GlassIcons] 同一套线性语言。
 * 路径以 SVG path 字符串存放（设计稿里的 rect/circle/ellipse 已展开成 path）；颜色不写死在这里，由调用方 `Icon(tint = ...)` 着色。
 */
object CashCategoryIcons {

    private fun icon(name: String, d: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = addPathNodes(d),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()

    private val icons: Map<String, ImageVector> by lazy {
        mapOf(
        "餐饮" to icon("CashFood", "M3.6 11.2h16.8 M5.1 11.2a6.9 6.9 0 0 0 13.8 0 M9.2 7.8c0-1.2.9-1.7.9-2.8 M13.1 7.8c0-1.2.9-1.7.9-2.8"),
        "买菜" to icon("CashGroceries", "M3.8 10.2h16.4l-1.4 8.2a1.9 1.9 0 0 1-1.9 1.6H7.1a1.9 1.9 0 0 1-1.9-1.6z M8.2 10.2a3.8 3.8 0 0 1 7.6 0 M9.4 13.6v3.2 M12 13.6v3.2 M14.6 13.6v3.2"),
        "交通" to icon("CashTraffic", "M6.6 5.4 H17.4 A3 3 0 0 1 20.4 8.4 V14 A3 3 0 0 1 17.4 17 H6.6 A3 3 0 0 1 3.6 14 V8.4 A3 3 0 0 1 6.6 5.4 Z M3.6 12.6h16.8 M6.4 18 A1.4 1.4 0 1 0 9.2 18 A1.4 1.4 0 1 0 6.4 18 Z M14.8 18 A1.4 1.4 0 1 0 17.6 18 A1.4 1.4 0 1 0 14.8 18 Z"),
        "购物" to icon("CashShopping", "M5.6 8h12.8l-1.2 11.1a1.7 1.7 0 0 1-1.7 1.5H8.5a1.7 1.7 0 0 1-1.7-1.5z M9.1 8V6.7a2.9 2.9 0 0 1 5.8 0V8"),
        "日用" to icon("CashDaily", "M10.8 3.6 H13.2 A2.6 2.6 0 0 1 15.8 6.2 V17.8 A2.6 2.6 0 0 1 13.2 20.4 H10.8 A2.6 2.6 0 0 1 8.2 17.8 V6.2 A2.6 2.6 0 0 1 10.8 3.6 Z M8.2 8.6h7.6 M11 18.4h2"),
        "居住" to icon("CashHousing", "M4 10.6 12 4l8 6.6 M6 9.8V19a1 1 0 0 0 1 1h10a1 1 0 0 0 1-1V9.8 M10.4 20v-4.8h3.2V20"),
        "服饰" to icon("CashClothing", "M9 4.6 12 6l3-1.4 3.4 2.5-1.7 2.6L15 9.6v10H9v-10l-1.7.1-1.7-2.6z"),
        "数码" to icon("CashDigital", "M9.6 3.6 H14.4 A2.6 2.6 0 0 1 17 6.2 V17.8 A2.6 2.6 0 0 1 14.4 20.4 H9.6 A2.6 2.6 0 0 1 7 17.8 V6.2 A2.6 2.6 0 0 1 9.6 3.6 Z M11 18.2h2"),
        "医疗" to icon("CashMedical", "M8.8 3.8 H15.2 A5 5 0 0 1 20.2 8.8 V15.2 A5 5 0 0 1 15.2 20.2 H8.8 A5 5 0 0 1 3.8 15.2 V8.8 A5 5 0 0 1 8.8 3.8 Z M12 8.4v7.2 M8.4 12h7.2"),
        "教育" to icon("CashEducation", "M12 6.6C10 5.2 7.7 4.8 4.6 5v13c3.1-.2 5.4.2 7.4 1.6 2-1.4 4.3-1.8 7.4-1.6V5c-3.1-.2-5.4.2-7.4 1.6z M12 6.6v13"),
        "娱乐" to icon("CashEntertainment", "M6.9 7 H17.1 A4 4 0 0 1 21.1 11 V13 A4 4 0 0 1 17.1 17 H6.9 A4 4 0 0 1 2.9 13 V11 A4 4 0 0 1 6.9 7 Z M7 10.2v3.6 M5.2 12h3.6 M14.9 11 A1 1 0 1 0 16.9 11 A1 1 0 1 0 14.9 11 Z M16.9 13.2 A1 1 0 1 0 18.9 13.2 A1 1 0 1 0 16.9 13.2 Z"),
        "旅行" to icon("CashTravel", "M21 4 3.4 11l5.8 2.3 1.8 4.9 2.9-4.4 6.6 2.4z M9.2 13.3 21 4"),
        "人情" to icon("CashGift", "M5.4 9.6 H18.6 A1.8 1.8 0 0 1 20.4 11.4 V18.2 A1.8 1.8 0 0 1 18.6 20 H5.4 A1.8 1.8 0 0 1 3.6 18.2 V11.4 A1.8 1.8 0 0 1 5.4 9.6 Z M3.6 13.4h16.8 M12 9.6v10.4 M12 9.6C10.6 6.2 8.7 5.6 7.7 6.5c-1 1 .2 3 4.3 3.1 4.1-.1 5.3-2.1 4.3-3.1-1-.9-2.9-.3-4.3 3.1z"),
        "育儿" to icon("CashParenting", "M10.4 8 H13.6 A2 2 0 0 1 15.6 10 V18.4 A2 2 0 0 1 13.6 20.4 H10.4 A2 2 0 0 1 8.4 18.4 V10 A2 2 0 0 1 10.4 8 Z M10.2 8V6.2h3.6V8 M11 4h2 M8.4 12h7.2"),
        "宠物" to icon("CashPet", "M5.2 10 A1.7 2.2 0 1 0 8.6 10 A1.7 2.2 0 1 0 5.2 10 Z M10.3 8.3 A1.7 2.2 0 1 0 13.7 8.3 A1.7 2.2 0 1 0 10.3 8.3 Z M15.4 10 A1.7 2.2 0 1 0 18.8 10 A1.7 2.2 0 1 0 15.4 10 Z M12 12.4c3 0 5.1 2 5.1 4 0 1.7-1.5 3-3.3 3-1 0-1.3-.4-1.8-.4s-.8.4-1.8.4c-1.8 0-3.3-1.3-3.3-3 0-2 2.1-4 5.1-4z"),
        "其他" to icon("CashOther", "M3.6 12 A8.4 8.4 0 1 0 20.4 12 A8.4 8.4 0 1 0 3.6 12 Z M7.6 12 A1 1 0 1 0 9.6 12 A1 1 0 1 0 7.6 12 Z M11 12 A1 1 0 1 0 13 12 A1 1 0 1 0 11 12 Z M14.4 12 A1 1 0 1 0 16.4 12 A1 1 0 1 0 14.4 12 Z"),
        "工资" to icon("CashSalary", "M5.3 6.6 H18.7 A2.4 2.4 0 0 1 21.1 9 V15 A2.4 2.4 0 0 1 18.7 17.4 H5.3 A2.4 2.4 0 0 1 2.9 15 V9 A2.4 2.4 0 0 1 5.3 6.6 Z M9.4 12 A2.6 2.6 0 1 0 14.6 12 A2.6 2.6 0 1 0 9.4 12 Z M6.2 9.6v4.8 M17.8 9.6v4.8"),
        "奖金" to icon("CashBonus", "M8 4.6h8v3.9a4 4 0 0 1-8 0z M8 6.2H5.6a2.4 2.4 0 0 0 2.4 2.4 M16 6.2h2.4A2.4 2.4 0 0 1 16 8.6 M12 12.5v3.4 M8.6 19.4h6.8 M10.4 15.9h3.2l.6 3.5h-4.4z"),
        "投资收益" to icon("CashInvestment", "M3.4 20h17.2 M6.6 20v-5.8 M11 20V9.6 M15.4 20v-8.6 M19.8 20V6.2"),
        "红包" to icon("CashRedPacket", "M6 5.4 H18 A2.4 2.4 0 0 1 20.4 7.8 V16.2 A2.4 2.4 0 0 1 18 18.6 H6 A2.4 2.4 0 0 1 3.6 16.2 V7.8 A2.4 2.4 0 0 1 6 5.4 Z M3.6 6.4 12 13l8.4-6.6 M9.6 5.4c0 2.6 1 4 2.4 4s2.4-1.4 2.4-4"),
        "报销" to icon("CashReimburse", "M6 3.6h12v16.8l-3-1.7-3 1.7-3-1.7-3 1.7z M9 8h6 M9 12h6"),
        "退款" to icon("CashRefund", "M4.6 11.4A7.8 7.8 0 1 1 7 17.6 M4.6 5.4v6h6"),
        "兼职" to icon("CashPartTime", "M5.3 7.4 H18.7 A2.4 2.4 0 0 1 21.1 9.8 V16.8 A2.4 2.4 0 0 1 18.7 19.2 H5.3 A2.4 2.4 0 0 1 2.9 16.8 V9.8 A2.4 2.4 0 0 1 5.3 7.4 Z M9 7.4V6.2a1.8 1.8 0 0 1 1.8-1.8h2.4A1.8 1.8 0 0 1 15 6.2v1.2 M2.9 12.4h18.2"),
        "其他收入" to icon("CashOtherIncome", "M3.6 12 A8.4 8.4 0 1 0 20.4 12 A8.4 8.4 0 1 0 3.6 12 Z M7.6 12 A1 1 0 1 0 9.6 12 A1 1 0 1 0 7.6 12 Z M11 12 A1 1 0 1 0 13 12 A1 1 0 1 0 11 12 Z M14.4 12 A1 1 0 1 0 16.4 12 A1 1 0 1 0 14.4 12 Z"),
        )
    }

    /**
     * 按分类名取图标。v1.42.1 及以前的收入「其他」按新体系的「其他收入」显示；未知分类回落到「其他」。
     */
    fun of(category: String): ImageVector {
        val key = if (category == "其他收入") "其他" else category
        return icons[key] ?: icons.getValue("其他")
    }

    /**
     * 分类强调色（深色模式基准色）：支出/收入列表的图标、支出构成的进度条与百分比共用同一色，
     * 同一分类在首页和月报里颜色一致。色相按语义分配（餐饮橙、买菜绿、购物粉、交通蓝…），
     * 相邻常见分类尽量拉开色相；未知分类回落到蓝灰。
     */
    private val categoryColors: Map<String, Color> = mapOf(
        "餐饮" to Color(0xFFFF9F43),
        "买菜" to Color(0xFF34D399),
        "交通" to Color(0xFF4C9AFF),
        "购物" to Color(0xFFFF6B9D),
        "日用" to Color(0xFF2DD4BF),
        "居住" to Color(0xFF8B8CF9),
        "服饰" to Color(0xFFC084FC),
        "数码" to Color(0xFF38BDF8),
        "医疗" to Color(0xFFFF6B6B),
        "教育" to Color(0xFFF5B544),
        "娱乐" to Color(0xFFA78BFA),
        "旅行" to Color(0xFFFF7A59),
        "人情" to Color(0xFFFF7EB6),
        "育儿" to Color(0xFFFFA07A),
        "宠物" to Color(0xFF9BD65C),
        "其他" to Color(0xFF94A3B8),
        "工资" to Color(0xFF22C58B),
        "奖金" to Color(0xFFF5B544),
        "投资收益" to Color(0xFF22C58B),
        "红包" to Color(0xFFFF5A5F),
        "报销" to Color(0xFF4C9AFF),
        "退款" to Color(0xFFF59E0B),
        "兼职" to Color(0xFFA78BFA),
    )

    /** 分类强调色：深色模式直接用基准色；浅色模式往墨色压暗一档，保证白底小字/细线可读。 */
    @Composable
    fun color(category: String): Color {
        val key = if (category == "其他收入") "其他" else category
        val base = categoryColors[key] ?: categoryColors.getValue("其他")
        return if (LocalAppColors.current.isDark) base else lerp(base, Color(0xFF12151A), 0.26f)
    }

    /** 分类图标的圆形软底：分类色低透明度铺底（深色略高一点，避免沉进卡片底色）。 */
    @Composable
    fun softBg(accent: Color): Color =
        accent.copy(alpha = if (LocalAppColors.current.isDark) 0.18f else 0.13f)
}
