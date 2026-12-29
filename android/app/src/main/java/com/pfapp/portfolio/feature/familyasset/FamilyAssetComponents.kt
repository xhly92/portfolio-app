package com.pfapp.portfolio.feature.familyasset

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.format.parsePositiveDecimal
import com.pfapp.portfolio.core.format.sanitizeDecimalInput
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.LiquidGlassCard
import com.pfapp.portfolio.core.ui.components.allocationGradient
import com.pfapp.portfolio.core.ui.components.brandGradientBrush
import com.pfapp.portfolio.core.ui.components.glassEdge
import com.pfapp.portfolio.core.ui.theme.BrandDeep
import com.pfapp.portfolio.core.ui.theme.BrandSky
import com.pfapp.portfolio.core.ui.theme.CardBorder
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.ChipSelectedBg
import com.pfapp.portfolio.core.ui.theme.ChipSelectedBorder
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.LocalAppColors
import com.pfapp.portfolio.core.ui.theme.LocalChartColors
import com.pfapp.portfolio.core.ui.theme.LocalPnlColors
import com.pfapp.portfolio.core.ui.theme.ObsidianType
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.RimSubtle
import com.pfapp.portfolio.core.ui.theme.SurfaceWhite
import com.pfapp.portfolio.core.ui.theme.TextDecimal
import com.pfapp.portfolio.core.ui.theme.TextOnDarkMuted
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.core.ui.theme.UpRed
import com.pfapp.portfolio.domain.model.FamilyAssetCategory
import com.pfapp.portfolio.domain.model.FamilyAssetCategorySummary
import com.pfapp.portfolio.domain.model.FamilyAssetDraft
import com.pfapp.portfolio.domain.model.FixedKind
import com.pfapp.portfolio.domain.model.MetalForm
import com.pfapp.portfolio.domain.model.MetalKind
import com.pfapp.portfolio.domain.model.FamilyAssetItem
import com.pfapp.portfolio.domain.model.FamilyAssetSnapshot
import com.pfapp.portfolio.domain.model.Fx
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** 编辑面板的打开目标：item == null 表示新增（presetCategory 为预选分类） */
data class EditTarget(val item: FamilyAssetItem?, val category: FamilyAssetCategory)

/** 分类配色（环形图扇区、图例圆点、分类图标一致）；颜色随深浅主题切换，浅色模式降饱和 */
@Composable
fun categoryColor(key: String): Color {
    val palette = LocalChartColors
    return when (key) {
        "cash" -> if (LocalAppColors.current.isDark) palette[0] else Color(0xFF5B8DEF)
        "fixed" -> Color(0xFF4EA79E)
        "investment" -> if (LocalAppColors.current.isDark) Color(0xFFF59E0B) else Color(0xFFECAE55)
        "metal" -> if (LocalAppColors.current.isDark) Color(0xFFD8B25E) else Color(0xFFB8933C)
        "liability" -> UpRed
        else -> palette[6]
    }
}

/** 条目副标题：固收分两行「品种 · 年化」「起息日 · 到期日」，贵金属「品种 · 形态 · 克重 × 单价」 */
fun itemSubtitle(item: FamilyAssetItem): String? {
    val lines = mutableListOf<String>()
    when (item.category) {
        FamilyAssetCategory.FIXED -> {
            val head = mutableListOf<String>()
            item.fixedKind?.let { head += it.label }
            item.annualRate?.takeIf { it.signum() > 0 }?.let {
                head += "年化 ${it.stripTrailingZeros().toPlainString()}%"
            }
            if (head.isNotEmpty()) lines += head.joinToString(" · ")

            // 年化下面一行：年利息 + 到期收益（都是估算，取整不带小数）
            val money = mutableListOf<String>()
            item.annualInterest?.takeIf { it.signum() > 0 }?.let {
                money += "年利息 ¥${MoneyFormatter.formatAmountInt(it)}"
            }
            item.matureInterest?.takeIf { it.signum() > 0 }?.let {
                money += "到期收益 ¥${MoneyFormatter.formatAmountInt(it)}"
            }
            if (money.isNotEmpty()) lines += money.joinToString(" · ")

            val tail = mutableListOf<String>()
            item.startDate?.let {
                tail += "%d.%02d.%02d 起息".format(it.year, it.monthValue, it.dayOfMonth)
            }
            val d = item.maturityDate
            tail += if (d == null) {
                "无固定到期日"
            } else {
                "%d.%02d.%02d 到期".format(d.year, d.monthValue, d.dayOfMonth)
            }
            // 起息日与到期日同一行
            if (tail.isNotEmpty()) lines += tail.joinToString(" · ")
        }
        FamilyAssetCategory.METAL -> {
            val parts = mutableListOf<String>()
            item.metalKind?.let { parts += it.label }
            item.metalForm?.let { parts += it.label }
            val grams = item.grams
            val price = item.unitPrice
            if (grams != null && price != null) {
                parts += "${grams.stripTrailingZeros().toPlainString()}g × ¥${price.stripTrailingZeros().toPlainString()}/g"
            }
            if (parts.isNotEmpty()) lines += parts.joinToString(" · ")
        }
        FamilyAssetCategory.CASH -> {
            // 亲情卡条目：副标题「亲情卡 · 尾号 8888」（卡号只露尾号，完整卡号只存本机）
            if (item.isKinship) {
                val digits = item.cardNo?.filter { it.isDigit() }.orEmpty()
                val tail = if (digits.length >= 4) digits.takeLast(4) else item.cardNo?.trim().orEmpty()
                lines += if (tail.isNotEmpty()) "亲情卡 · 尾号 $tail" else "亲情卡"
            }
        }
        else -> Unit
    }
    item.note?.takeIf { it.isNotBlank() }?.let { lines += it }
    return lines.takeIf { it.isNotEmpty() }?.joinToString("\n")
}

/** "2026-12" → "2026年12月"；解析失败原样返回 */
fun formatMonthLabel(month: String): String {
    val parts = month.split("-")
    if (parts.size != 2) return month
    val y = parts[0].toIntOrNull() ?: return month
    val m = parts[1].toIntOrNull() ?: return month
    return "${y}年${m}月"
}

/** 隐藏金额时的占位（固定 6 个圆点，不暴露位数） */
const val MASK = "••••••"

fun maskAmountIf(hidden: Boolean, text: String): String = if (hidden) MASK else text

// ---------------------------------------------------------------------------
// 1. 家庭净资产 Hero 卡（LiquidGlassHeroCard）
// ---------------------------------------------------------------------------

/**
 * 家庭净资产 Hero 卡（Obsidian Glass）：
 * 24dp 圆角 / 20dp 内边距 / 渐变玻璃底 + 镜面高光描边；头部「家庭净资产 (CNY)」+ 本月变动玻璃胶囊；
 * 主金额 ¥ 23sp + 整数 36sp Bold + 小数 21sp Medium 弱化；0.5dp 分隔线下三列指标按 1.35 : 0.95 : 0.9 分配宽度，
 * 数值 14.5sp Bold（tnum），第三列「资产负债率」右对齐 —— 左列大数字与中间列不会互相挤压。
 */
@Composable
fun NetWorthHeroCard(
    summary: FamilyAssetSummary?,
    hidden: Boolean,
    fx: Fx? = null,
    modifier: Modifier = Modifier,
) {
    val empty = summary == null || summary.isEmpty
    LiquidGlassCard(
        modifier = modifier.fillMaxWidth(),
        corner = 22.dp,
        hero = true,
        contentPadding = 12.dp,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("家庭净资产 (CNY)", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
            // 本月变动胶囊：只有存在「上期快照」、算出真实变动时才显示（首月没有可比对象，就不占位）
            val monthDelta = summary?.monthDelta
            if (summary != null && !summary.isEmpty && monthDelta != null) {
                val chipText = if (hidden) "本月 $MASK" else "本月 ${MoneyFormatter.formatWithSymbol(monthDelta, "CNY", signed = true)}"
                val pnl = LocalPnlColors.current
                val chipColor = if (hidden) TextSecondary else pnl.colorFor(monthDelta)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(ChipLightBg)
                        .glassEdge(cornerRadius = 999.dp, strength = 0.5f)
                        .border(1.dp, DividerColor, RoundedCornerShape(999.dp))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(chipText, color = chipColor, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        HeroNetWorthBalance(summary = summary, hidden = hidden)
        Spacer(Modifier.height(1.dp))
        // 底部一行：左侧口径/更新时间，右侧汇率（纯文字，无胶囊底色；汇率来自组合页最近一次的缓存）
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val leftText = if (empty) {
                "还没有盘点过"
            } else {
                "投资按实时市值 · 随组合行情同步刷新"
            }
            Text(
                text = leftText,
                color = TextTertiary,
                fontSize = 11.sp,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (fx != null) {
                Text(
                    text = "USD/CNY ${MoneyFormatter.formatFx(fx.usdCny)}",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = DividerColor, thickness = 0.5.dp)
        Row(Modifier.fillMaxWidth()) {
            HeroStat(
                label = "总资产",
                value = if (summary == null || summary.isEmpty) "—" else maskAmountIf(hidden, "¥${MoneyFormatter.formatAmount(summary.totalAssets)}"),
                modifier = Modifier.weight(1.35f),
            )
            HeroStat(
                label = "总负债",
                value = if (summary == null || summary.isEmpty) "—" else maskAmountIf(hidden, "¥${MoneyFormatter.formatAmount(summary.totalLiabilities)}"),
                modifier = Modifier.weight(0.95f),
            )
            HeroStat(
                label = "资产负债率",
                value = if (summary == null || summary.isEmpty) "—" else MoneyFormatter.formatPct(summary.debtRatio),
                modifier = Modifier.weight(0.9f),
                alignEnd = true,
            )
        }
    }
}

@Composable
private fun HeroNetWorthBalance(summary: FamilyAssetSummary?, hidden: Boolean) {
    when {
        summary == null || summary.isEmpty -> Text("—", style = ObsidianType.HeroInteger, color = TextPrimary)
        hidden -> Text(MASK, style = ObsidianType.HeroInteger, color = TextPrimary, maxLines = 1)
        else -> {
            val formatted = MoneyFormatter.formatAmount(summary.netWorth)
            val dotIndex = formatted.indexOf('.')
            val intPart = if (dotIndex >= 0) formatted.substring(0, dotIndex) else formatted
            val decPart = if (dotIndex >= 0) formatted.substring(dotIndex) else ""
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "¥",
                    style = ObsidianType.HeroCurrency.copy(fontSize = 19.sp, lineHeight = 22.sp),
                    color = TextPrimary,
                    modifier = Modifier.padding(bottom = 5.dp),
                    maxLines = 1,
                )
                Spacer(Modifier.width(2.dp))
                Text(intPart, style = ObsidianType.HeroInteger.copy(fontSize = 30.sp, lineHeight = 34.sp), color = TextPrimary, maxLines = 1)
                if (decPart.isNotEmpty()) {
                    Text(
                        text = decPart,
                        style = ObsidianType.HeroDecimal.copy(fontSize = 18.sp, lineHeight = 22.sp),
                        color = TextDecimal,
                        modifier = Modifier.padding(bottom = 3.dp),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier = Modifier, alignEnd: Boolean = false) {
    Column(modifier, horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start) {
        Text(label, color = TextSecondary, fontSize = 11.sp, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            color = TextPrimary,
            style = ObsidianType.MetricValue,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------------------------------------------------------------------------
// 2. 资产构成卡（Obsidian Glass）：发光环形图 + 环心总额 + 结构化图例条
// ---------------------------------------------------------------------------

/** 环形图上的百分比：保留 1 位小数（接口权重是 2 位小数） */
private fun formatSlicePct(weight: BigDecimal): String =
    weight.setScale(1, RoundingMode.HALF_UP).toPlainString() + "%"

/** 环形图图例 / 趋势卡上的金额：≥1 亿显示「¥x.xx亿」，≥1 万显示「¥x.xx万」，否则保留两位小数；仅用于展示 */
private fun formatCompactCny(v: BigDecimal): String {
    fun trim(d: BigDecimal): String = d.stripTrailingZeros().toPlainString()
    val abs = v.abs()
    val wan = BigDecimal("10000")
    val yi = BigDecimal("100000000")
    return when {
        abs >= yi -> "¥" + trim(v.divide(yi).setScale(2, RoundingMode.HALF_UP)) + "亿"
        abs >= wan -> "¥" + trim(v.divide(wan).setScale(2, RoundingMode.HALF_UP)) + "万"
        else -> "¥" + MoneyFormatter.formatAmount(v)
    }
}

private data class PieLabelSpec(
    val index: Int,
    val right: Boolean,
    var y: Float,
    val name: String,
    val amount: String,
)

/**
 * 资产构成卡（实心饼图版）：
 * 实心饼图（蓝=现金 / 橙=投资 等分类色）、扇区内白色粗体百分比、
 * 扇区外细引导线 + 彩色圆点 + 类别名 / 金额（左右两侧布局，自动避让重叠）。
 */
@Composable
fun AssetCompositionCard(summary: FamilyAssetSummary, hidden: Boolean, modifier: Modifier = Modifier) {
    val assets = summary.categories.filter { !it.isLiability && it.value.signum() > 0 }
    LiquidGlassCard(
        modifier = modifier.fillMaxWidth(),
        corner = 22.dp,
        contentPadding = 12.dp,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("资产构成", style = ObsidianType.SectionTitle, color = TextPrimary, modifier = Modifier.weight(1f))
            Text("共 ${assets.size} 大类", style = ObsidianType.SectionMeta, color = TextTertiary, maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        if (assets.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) {
                Text("暂无资产数据", fontSize = 13.sp, color = TextTertiary)
            }
        } else {
            CompositionPie(assets = assets, hidden = hidden)
        }
    }
}

/**
 * 细环图 + 外侧「类别 百分比 / 金额」标签（轻盈玻璃 v2）：
 * 环厚 15dp（旧版是实心饼）、扇区间留 2.2° 呼吸缝、底部先铺 7% 墨色细轨道；
 * 引导线 1dp（灰 45%）+ 4dp 彩色端点，标签与环之间留白，百分比不再压进扇区里。
 */
private data class PieLabelLayout(
    val index: Int,
    val right: Boolean,
    val y: Float,
    val nameLayout: TextLayoutResult,
    val pctLayout: TextLayoutResult,
    val amtLayout: TextLayoutResult,
    val lineW: Float,
    val blockW: Float,
    val blockH: Float,
)

@Composable
private fun CompositionPie(assets: List<FamilyAssetCategorySummary>, hidden: Boolean) {
    val sliceColors = assets.map { categoryColor(it.key) }
    val measurer = rememberTextMeasurer()
    val total = assets.fold(BigDecimal.ZERO) { acc, c -> acc + c.value }
    val nameStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
    val pctStyle = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
    val amtStyle = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Normal, color = TextSecondary)
    val lineColor = TextTertiary
    val trackColor = DividerColor
    val centerTitleColor = TextTertiary
    val centerValueColor = TextPrimary
    // v1.48.6：把文字测量、标签布局与避让计算全部放进 drawWithCache 的缓存构建阶段。
    // 原来全写在 Canvas 的 draw 块里，滚动时（资产页挂了 Haze 内容源后整块会重放绘制）每帧要重新 measure
    // 十几个 TextLayout，单帧可达 30~40ms；现在只有尺寸/数据变化才重算，滚动期间只重放轻量的绘制指令。
    Spacer(
        Modifier
            .fillMaxWidth()
            .height(156.dp)
            .drawWithCache {
                if (total.signum() <= 0) {
                    onDrawBehind { }
                } else {
                    val w = size.width
                    val h = size.height
                    val cx = w / 2f
                    val cy = h / 2f
                    val strokePx = 15.dp.toPx()
                    val sideSpace = 104.dp.toPx()
                    val radius = minOf(w * 0.5f - sideSpace, h * 0.5f - 14.dp.toPx()).coerceAtLeast(46.dp.toPx())
                    val topLeft = Offset(cx - radius, cy - radius)
                    val arcSize = Size(radius * 2f, radius * 2f)
                    val totalD = total.toDouble()
                    val sweeps = assets.map { cat -> ((cat.value.toDouble() / totalD) * 360.0).toFloat().coerceAtLeast(0f) }
                    val gapDeg = if (assets.size > 1) 2.2f else 0f

                    // 圆心：总资产 + 金额
                    val titleLayout = measurer.measure(
                        "总资产",
                        TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Normal, color = centerTitleColor),
                        maxLines = 1,
                        softWrap = false,
                    )
                    val valueLayout = measurer.measure(
                        maskAmountIf(hidden, formatCompactCny(total)),
                        TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = centerValueColor),
                        maxLines = 1,
                        softWrap = false,
                    )
                    val centerBlockH = titleLayout.size.height + 3.dp.toPx() + valueLayout.size.height

                    // 外侧标签：先按与原来一致的规则做两侧避让，再一次性测量每个标签的文字宽度
                    val outerR = radius + strokePx / 2f
                    val labelLayouts: List<PieLabelLayout> = if (assets.size > 1) {
                        val minGap = 42.dp.toPx()
                        val halfBlock = 18.dp.toPx()
                        val specs = mutableListOf<PieLabelSpec>()
                        var a0 = -90f
                        sweeps.forEachIndexed { index, sweep ->
                            val mid = a0 + sweep / 2f
                            a0 += sweep
                            if (sweep < 6f) return@forEachIndexed
                            val rad = Math.toRadians(mid.toDouble())
                            val right = cos(rad) >= 0f
                            val y = (cy + sin(rad).toFloat() * outerR)
                                .coerceIn(halfBlock + 2.dp.toPx(), h - halfBlock - 2.dp.toPx())
                            specs += PieLabelSpec(
                                index = index,
                                right = right,
                                y = y,
                                name = assets[index].label,
                                amount = maskAmountIf(hidden, formatCompactCny(assets[index].value)),
                            )
                        }
                        listOf(true, false).forEach { isRight ->
                            val side = specs.filter { it.right == isRight }.sortedBy { it.y }
                            for (i in 1 until side.size) {
                                if (side[i].y < side[i - 1].y + minGap) side[i].y = side[i - 1].y + minGap
                            }
                            if (side.isNotEmpty() && side.last().y > h - halfBlock - 2.dp.toPx()) {
                                var limit = h - halfBlock - 2.dp.toPx()
                                for (i in side.indices.reversed()) {
                                    if (side[i].y > limit) side[i].y = limit
                                    limit = side[i].y - minGap
                                }
                            }
                        }
                        val maxLabelW = (w * 0.5f - outerR - 8.dp.toPx()).coerceAtLeast(48.dp.toPx())
                        val namePctGap = 4.dp.toPx()
                        val gapPx = 4.dp.toPx()
                        specs.map { spec ->
                            val pctText = formatSlicePct(assets[spec.index].weight)
                            // 先量百分比（预算 50%），再用剩下的宽度量类别名，保证「48.7%」完整显示
                            val pctLayout = measurer.measure(
                                pctText, pctStyle, maxLines = 1, overflow = TextOverflow.Visible, softWrap = false,
                                constraints = androidx.compose.ui.unit.Constraints(
                                    maxWidth = (maxLabelW - 22.dp.toPx()).coerceAtLeast(30.dp.toPx()).toInt(),
                                ),
                            )
                            val nameMaxW = (maxLabelW - pctLayout.size.width - namePctGap).coerceAtLeast(20.dp.toPx())
                            val nameLayout = measurer.measure(
                                spec.name, nameStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false,
                                constraints = androidx.compose.ui.unit.Constraints(maxWidth = nameMaxW.toInt()),
                            )
                            val amtLayout = measurer.measure(
                                spec.amount, amtStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false,
                                constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxLabelW.toInt()),
                            )
                            val lineW = nameLayout.size.width + gapPx + pctLayout.size.width
                            val blockW = maxOf(lineW, amtLayout.size.width.toFloat())
                            val blockH = nameLayout.size.height + 3.dp.toPx() + amtLayout.size.height
                            PieLabelLayout(
                                index = spec.index,
                                right = spec.right,
                                y = spec.y,
                                nameLayout = nameLayout,
                                pctLayout = pctLayout,
                                amtLayout = amtLayout,
                                lineW = lineW,
                                blockW = blockW,
                                blockH = blockH,
                            )
                        }
                    } else {
                        emptyList()
                    }

                    onDrawBehind {
                        // 1) 细轨道 + 扇区弧
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Butt),
                        )
                        var start = -90f
                        sweeps.forEachIndexed { index, sweep ->
                            if (sweep > gapDeg) {
                                drawArc(
                                    color = sliceColors[index],
                                    startAngle = start + gapDeg / 2f,
                                    sweepAngle = sweep - gapDeg,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Butt),
                                )
                            }
                            start += sweep
                        }

                        // 2) 圆心：总资产 + 金额
                        val topY = cy - centerBlockH / 2f
                        drawText(titleLayout, topLeft = Offset(cx - titleLayout.size.width / 2f, topY))
                        drawText(
                            valueLayout,
                            topLeft = Offset(cx - valueLayout.size.width / 2f, topY + titleLayout.size.height + 3.dp.toPx()),
                        )

                        // 3) 外侧标签：引导线 + 彩色端点 + 「类别 百分比 / 金额」
                        labelLayouts.forEach { label ->
                            val dy = label.y - cy
                            if (kotlin.math.abs(dy) >= outerR - 1f) return@forEach
                            val edgeDx = kotlin.math.sqrt(outerR * outerR - dy * dy)
                            val topYLabel = label.y - label.blockH / 2f
                            val color = sliceColors[label.index]
                            val dotR = 4.dp.toPx()
                            if (label.right) {
                                val lineStart = w - label.lineW
                                drawText(label.nameLayout, topLeft = Offset(lineStart, topYLabel))
                                drawText(label.pctLayout, topLeft = Offset(lineStart + label.nameLayout.size.width + 4.dp.toPx(), topYLabel), color = color)
                                drawText(label.amtLayout, topLeft = Offset(w - label.amtLayout.size.width, topYLabel + label.nameLayout.size.height + 3.dp.toPx()))
                                val dotX = w - label.blockW - 10.dp.toPx()
                                drawLine(
                                    color = lineColor,
                                    start = Offset(cx + edgeDx + dotR, label.y),
                                    end = Offset(dotX, label.y),
                                    strokeWidth = 1.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                                drawCircle(color, dotR, Offset(cx + edgeDx, label.y))
                            } else {
                                drawText(label.nameLayout, topLeft = Offset(0f, topYLabel))
                                drawText(label.pctLayout, topLeft = Offset(label.nameLayout.size.width + 4.dp.toPx(), topYLabel), color = color)
                                drawText(label.amtLayout, topLeft = Offset(0f, topYLabel + label.nameLayout.size.height + 3.dp.toPx()))
                                val dotX = label.blockW + 10.dp.toPx()
                                drawLine(
                                    color = lineColor,
                                    start = Offset(dotX, label.y),
                                    end = Offset(cx - edgeDx - dotR, label.y),
                                    strokeWidth = 1.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                                drawCircle(color, dotR, Offset(cx - edgeDx, label.y))
                            }
                        }
                    }
                }
            },
    )
}

// ---------------------------------------------------------------------------
// 3. 分类明细卡（玻璃卡 + 图标胶囊行）
// ---------------------------------------------------------------------------

/**
 * 分类明细卡：每类一行（36dp 分类图标胶囊 + 类别 + 占比 / 右侧金额），行间 0.5dp 分隔线；
 * 下方缩进列出该类的条目（未添加时显示「未添加」）。右上角「查看全部 ›」进入资产明细页。
 */
@Composable
fun CategoryRowsCard(
    summary: FamilyAssetSummary,
    hidden: Boolean,
    onOpenCategory: (FamilyAssetCategory) -> Unit,
    modifier: Modifier = Modifier,
    onOpenAll: (() -> Unit)? = null,
) {
    LiquidGlassCard(
        modifier = modifier.fillMaxWidth(),
        corner = 20.dp,
        contentPadding = 12.dp,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("分类明细", style = ObsidianType.SectionTitle, color = TextPrimary, modifier = Modifier.weight(1f))
            if (onOpenAll != null) {
                Text(
                    text = "查看全部 ›",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = PrimaryBlue,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenAll)
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        // 按金额（即占比）从高到低排；负债不是资产，固定排最后
        val orderedCategories = FamilyAssetCategory.entries
            .filter { !it.isLiability }
            .sortedByDescending { summary.category(it.key)?.value ?: BigDecimal.ZERO } +
            FamilyAssetCategory.entries.filter { it.isLiability }
        orderedCategories.forEachIndexed { index, cat ->
            if (index > 0) HorizontalDivider(color = DividerColor, thickness = 0.5.dp)
            val info = summary.category(cat.key)
            val value = info?.value ?: BigDecimal.ZERO
            val rows = summary.itemsOf(cat)
            val color = categoryColor(cat.key)
            val weightText = if (!cat.isLiability && info != null && summary.totalAssets.signum() > 0) {
                formatSlicePct(info.weight)
            } else if (cat.isLiability) {
                ""
            } else {
                "未计入总资产"
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpenCategory(cat) }
                    .padding(vertical = 5.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(color.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CategoryGlyph(key = cat.key, color = color)
                    }
                    Spacer(Modifier.width(12.dp))
                    // 标题与占比同一行（占比不再单独占一行），右侧金额右对齐
                    Text(
                        text = if (cat.isLiability) "家庭负债" else cat.label,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(6.dp))
                    if (weightText.isNotEmpty()) {
                        Text(
                            text = weightText,
                            fontSize = 11.5.sp,
                            color = TextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = maskAmountIf(hidden, if (cat.isLiability) "-¥${MoneyFormatter.formatAmount(value)}" else "¥${MoneyFormatter.formatAmount(value)}"),
                        style = ObsidianType.MetricValue,
                        color = if (cat.isLiability) UpRed else TextPrimary,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Column(Modifier.padding(start = 42.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (cat == FamilyAssetCategory.INVESTMENT) {
                        CategorySubRow(
                            label = if (summary.investmentPortfoliosCount > 0) "投资组合（${summary.investmentPortfoliosCount} 个 · 自动同步）" else "投资组合（自动同步）",
                            amountText = maskAmountIf(hidden, "¥${MoneyFormatter.formatAmount(value)}"),
                        )
                    } else if (rows.isEmpty()) {
                        CategorySubRow(label = "未添加", amountText = maskAmountIf(hidden, "¥0.00"), muted = true)
                    } else {
                        rows.take(3).forEach { item ->
                            CategorySubRow(
                                label = item.name,
                                amountText = maskAmountIf(hidden, "¥${MoneyFormatter.formatAmount(item.amountCny)}"),
                            )
                        }
                        if (rows.size > 3) {
                            Text("还有 ${rows.size - 3} 项 ›", fontSize = 12.sp, color = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategorySubRow(label: String, amountText: String, muted: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            color = if (muted) TextTertiary else TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(text = amountText, fontSize = 11.5.sp, color = if (muted) TextTertiary else TextSecondary, maxLines = 1)
    }
}

/** 分类线性图标（1.6dp 描边，18dp）：现金钱包 / 固收票据 / 贵金属金锭 / 投资上升线 / 负债减号 */
@Composable
private fun CategoryGlyph(key: String, color: Color) {
    // v1.48.12：Canvas 每次重绘都会 new Stroke / Path；改用 drawWithCache 预建 Path 与 Stroke，重绘零临时对象
    Spacer(
        Modifier
            .size(18.dp)
            .drawWithCache {
                val strokeW = 1.6.dp.toPx()
                val stroke = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val w = size.width
                val h = size.height
                val trendPath = if (key == "investment") {
                    Path().apply {
                        moveTo(w * 0.12f, h * 0.72f)
                        lineTo(w * 0.40f, h * 0.46f)
                        lineTo(w * 0.58f, h * 0.60f)
                        lineTo(w * 0.88f, h * 0.28f)
                    }
                } else null
                val trendHeadPath = if (key == "investment") {
                    Path().apply {
                        moveTo(w * 0.64f, h * 0.28f)
                        lineTo(w * 0.88f, h * 0.28f)
                        lineTo(w * 0.88f, h * 0.52f)
                    }
                } else null
                val ingotPath = if (key == "metal") {
                    Path().apply {
                        moveTo(w * 0.24f, h * 0.28f)
                        lineTo(w * 0.76f, h * 0.28f)
                        lineTo(w * 0.94f, h * 0.78f)
                        lineTo(w * 0.06f, h * 0.78f)
                        close()
                    }
                } else null
                onDrawBehind {
                    when (key) {
                        "cash" -> {
                            drawRoundRect(
                                color = color,
                                topLeft = Offset(w * 0.10f, h * 0.24f),
                                size = Size(w * 0.80f, h * 0.56f),
                                cornerRadius = CornerRadius(w * 0.12f),
                                style = stroke,
                            )
                            drawCircle(color = color, radius = w * 0.06f, center = Offset(w * 0.70f, h * 0.52f))
                        }
                        "investment" -> {
                            drawPath(trendPath!!, color = color, style = stroke)
                            drawPath(trendHeadPath!!, color = color, style = stroke)
                        }
                        "metal" -> {
                            drawPath(ingotPath!!, color = color, style = stroke)
                            drawLine(color, Offset(w * 0.34f, h * 0.50f), Offset(w * 0.66f, h * 0.50f), strokeWidth = strokeW, cap = StrokeCap.Round)
                        }
                        "liability" -> {
                            drawCircle(color = color, radius = w * 0.36f, center = center, style = stroke)
                            drawLine(color, Offset(w * 0.32f, h * 0.50f), Offset(w * 0.68f, h * 0.50f), strokeWidth = strokeW, cap = StrokeCap.Round)
                        }
                        else -> {
                            val s = w * 0.22f
                            listOf(
                                Offset(w * 0.14f, h * 0.14f),
                                Offset(w * 0.62f, h * 0.14f),
                                Offset(w * 0.14f, h * 0.62f),
                                Offset(w * 0.62f, h * 0.62f),
                            ).forEach {
                                drawRoundRect(color = color, topLeft = it, size = Size(s, s), cornerRadius = CornerRadius(s * 0.3f), style = stroke)
                            }
                        }
                    }
                }
            },
    )
}

// ---------------------------------------------------------------------------
// 4. 资产走势预览卡（近 6 个月净资产柱状图）；点击进入趋势页
// ---------------------------------------------------------------------------

@Composable
fun TrendEntryCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    snapshots: List<FamilyAssetSnapshot> = emptyList(),
    hidden: Boolean = false,
) {
    val points = snapshots.takeLast(6)
    val barColors = LocalChartColors
    val gridColor = DividerColor
    val labelColor = TextTertiary
    val measurer = rememberTextMeasurer()
    AppCard(modifier = modifier, contentPadding = 12.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onClick),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("资产走势（近6个月）", style = ObsidianType.SectionTitle, color = TextPrimary, modifier = Modifier.weight(1f))
                if (points.isNotEmpty()) {
                    Text(
                        text = maskAmountIf(hidden, formatCompactCny(points.last().netWorth)),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            if (points.isEmpty()) {
                Text("每月第一次修改时自动记录一条快照，满两个月后这里会显示走势", fontSize = 12.sp, color = TextSecondary)
            } else {
Spacer(
                    Modifier
                        .fillMaxWidth()
                        .height(76.dp)
                        .drawWithCache {
                            val values = points.map { it.netWorth.toFloat() }
                            val maxV = (values.maxOrNull() ?: 1f).coerceAtLeast(1f)
                            val labelH = 18.dp.toPx()
                            val chartH = size.height - labelH - 6.dp.toPx()
                            val n = points.size
                            val slotW = size.width / n
                            val barW = minOf(slotW * 0.42f, 22.dp.toPx())
                            val cornerR = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                            val labelStyle = TextStyle(fontSize = 11.sp, color = labelColor)
                            // v1.48.6：柱体几何、渐变 Brush、月份文字测量一次算好并缓存，滚动重绘时不再重复 measure
                            val monthLayouts = points.map { p ->
                                measurer.measure(p.month.substringAfter("-").trimStart('0') + "月", labelStyle)
                            }
                            val bars = points.mapIndexed { i, p ->
                                val h = (p.netWorth.toFloat() / maxV).coerceIn(0.06f, 1f) * chartH
                                val left = slotW * i + (slotW - barW) / 2f
                                val top = chartH - h
                                Triple(
                                    Offset(left, top),
                                    Size(barW, h),
                                    Brush.verticalGradient(
                                        listOf(barColors[0], barColors[1]),
                                        startY = top,
                                        endY = chartH,
                                    ),
                                )
                            }
                            onDrawBehind {
                                // 两条浅网格线
                                for (i in 0..1) {
                                    val y = chartH * i / 1f
                                    drawLine(gridColor.copy(alpha = 0.6f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                                }
                                bars.forEachIndexed { i, (pos, sz, brush) ->
                                    drawRoundRect(brush = brush, topLeft = pos, size = sz, cornerRadius = cornerR)
                                    val layout = monthLayouts[i]
                                    drawText(layout, topLeft = Offset(slotW * i + (slotW - layout.size.width) / 2f, chartH + 4.dp.toPx()))
                                }
                            }
                        },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 5. 空态引导卡 / 添加按钮
// ---------------------------------------------------------------------------

/** 首次进入的空态引导卡：5 类入口 + 开始盘点 */
@Composable
fun EmptyGuideCard(onStart: () -> Unit, modifier: Modifier = Modifier) {
    AppCard(modifier = modifier) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(56.dp).clip(CircleShape).background(PrimaryBlue.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Text("¥", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = PrimaryBlue)
            }
            Spacer(Modifier.height(12.dp))
            Text("先花 3 分钟，把家里的钱盘一遍", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text("不用记账，只填现在的余额", fontSize = 13.sp, color = TextSecondary)
            Spacer(Modifier.height(12.dp))
            FamilyAssetCategory.entries.forEach { cat ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(categoryColor(cat.key)))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (cat == FamilyAssetCategory.INVESTMENT) "投资（自动同步组合）" else cat.label,
                        fontSize = 14.sp,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Text("›", fontSize = 16.sp, color = TextTertiary)
                }
            }
            Spacer(Modifier.height(12.dp))
            GradientPrimaryButton(text = "开始盘点", onClick = onStart, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun AddItemButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    // 浅色玻璃条：白卡底 + 0.5dp 细边 + 极轻投影，只用一个小「＋」和文案，避免整块深色压过页面
    val shape = RoundedCornerShape(16.dp)
    val dark = LocalAppColors.current.isDark
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .shadow(
                elevation = 2.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x0A17233A),
                spotColor = Color(0x0D17233A),
            )
            .clip(shape)
            .background(SurfaceWhite, shape)
            .border(0.5.dp, if (dark) CardBorder else Color(0x1412151A), shape)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(50))
                .background(ChipLightBg),
            contentAlignment = Alignment.Center,
        ) {
            Text("＋", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextSecondary, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Text("添加条目", fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = TextPrimary, maxLines = 1)
    }
}

/** 品牌渐变主按钮：135° #2A82E4 → #0EA5E9，高 50dp，圆角 999，白字 SemiBold */
@Composable
private fun GradientPrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .height(50.dp)
            .shadow(10.dp, shape, clip = false, ambientColor = Color(0x260F172A), spotColor = Color(0x260F172A))
            .clip(shape)
            .background(brandGradientBrush(), shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = OnChipDark, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------
// 6. 添加 / 编辑条目的底部面板（首页同款：白卡 + 灰底 + 紧凑输入行，不再套二级标题）
// ---------------------------------------------------------------------------

/** 添加 / 编辑条目的底部面板：信息结构照设计稿，版式与首页一致（白卡、12dp 内边距、底部黑色主按钮） */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FamilyAssetEditSheet(
    initial: FamilyAssetItem?,
    presetCategory: FamilyAssetCategory?,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (FamilyAssetDraft) -> Unit,
    onDeleteRequest: (() -> Unit)? = null,
) {
    val editing = initial != null
    var category by remember(initial?.id, presetCategory) {
        mutableStateOf(initial?.category ?: presetCategory ?: FamilyAssetCategory.CASH)
    }
    var name by remember(initial?.id) { mutableStateOf(initial?.name ?: "") }
    var amountText by remember(initial?.id) {
        mutableStateOf(initial?.amount?.stripTrailingZeros()?.toPlainString() ?: "")
    }
    var currency by remember(initial?.id) { mutableStateOf(initial?.currency ?: "CNY") }
    var note by remember(initial?.id) { mutableStateOf(initial?.note ?: "") }
    var fixedKind by remember(initial?.id) { mutableStateOf(initial?.fixedKind ?: FixedKind.DEPOSIT) }
    var rateText by remember(initial?.id) {
        mutableStateOf(initial?.annualRate?.stripTrailingZeros()?.toPlainString() ?: "")
    }
    var hasMaturity by remember(initial?.id) { mutableStateOf(initial?.maturityDate != null) }
    // 起息日：新建默认今天；编辑老条目没填过也先给今天，随时可改
    var startDate by remember(initial?.id) { mutableStateOf(initial?.startDate ?: LocalDate.now()) }
    var maturity by remember(initial?.id) {
        mutableStateOf(initial?.maturityDate ?: LocalDate.now().plusYears(1))
    }
    var metalKind by remember(initial?.id) { mutableStateOf(initial?.metalKind ?: MetalKind.GOLD) }
    var metalForm by remember(initial?.id) {
        mutableStateOf(initial?.metalForm ?: MetalForm.ACCUMULATE)
    }
    var gramsText by remember(initial?.id) {
        mutableStateOf(initial?.grams?.stripTrailingZeros()?.toPlainString() ?: "")
    }
    var priceText by remember(initial?.id) {
        mutableStateOf(initial?.unitPrice?.stripTrailingZeros()?.toPlainString() ?: "")
    }
    // 现金条目 · 亲情卡：父母刷卡、钱从这张卡扣；记账选它时支出算自己的
    var isKinship by remember(initial?.id) { mutableStateOf(initial?.isKinship ?: false) }
    var cardNo by remember(initial?.id) { mutableStateOf(initial?.cardNo ?: "") }
    var showDatePicker by remember { mutableStateOf(false) }
    var showStartPicker by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // 贵金属：克重 / 单价 / 总额 三向联动——以「最后改动的那一栏」为准，其余两栏自动补
    val gramsValue = parsePositiveDecimal(gramsText)
    val priceValue = parsePositiveDecimal(priceText)
    fun syncMetal(changed: String) {
        val g = parsePositiveDecimal(gramsText)
        val p = parsePositiveDecimal(priceText)
        val a = parsePositiveDecimal(amountText)
        when {
            // 改克重或单价：有另一项就优先算总额，没有就按总额反算缺的那项
            changed == "grams" || changed == "price" -> when {
                g != null && p != null -> amountText = g.multiply(p)
                    .setScale(2, RoundingMode.HALF_UP)
                    .stripTrailingZeros()
                    .toPlainString()
                g != null && g.signum() > 0 && a != null && p == null ->
                    priceText = a.divide(g, 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
                p != null && p.signum() > 0 && a != null && g == null ->
                    gramsText = a.divide(p, 4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            }
            // 改总额：有克重就反算单价，有单价就反算克重
            changed == "amount" -> when {
                a != null && g != null && g.signum() > 0 ->
                    priceText = a.divide(g, 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
                a != null && p != null && p.signum() > 0 ->
                    gramsText = a.divide(p, 4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            }
        }
    }

    val amountHint = when (category) {
        FamilyAssetCategory.LIABILITY -> "填剩余本金，不填月供或贷款总额"
        FamilyAssetCategory.FIXED -> "填入当前本金（不含未到期利息）"
        FamilyAssetCategory.METAL -> "克重 × 单价 自动算总额；只填总额时会反算单价"
        else -> "填现在账户里的余额"
    }
    val nameHint = when (category) {
        FamilyAssetCategory.FIXED -> "如：工行3年定期存单 / 24国债01"
        FamilyAssetCategory.METAL -> "如：金条 100g / 积存金"
        FamilyAssetCategory.LIABILITY -> "如：房贷（剩余本金）"
        else -> "如：招行工资卡"
    }

    // 起息日 → 到期日 的到期总收益预览：本金 × 年化 / 100 × 天数 / 365
    val startInterestPreview: BigDecimal? = run {
        val amt = parsePositiveDecimal(amountText)
        val rate = rateText.toBigDecimalOrNull()
        if (amt == null || rate == null || !hasMaturity) return@run null
        val days = ChronoUnit.DAYS.between(startDate, maturity)
        if (days <= 0) return@run null
        amt.multiply(rate)
            .divide(BigDecimal(100))
            .multiply(BigDecimal(days))
            .divide(BigDecimal(365), 2, RoundingMode.HALF_UP)
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = maturity.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let {
                        maturity = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showStartPicker) {
        val startPickerState = rememberDatePickerState(
            initialSelectedDateMillis = startDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showStartPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    startPickerState.selectedDateMillis?.let {
                        startDate = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    showStartPicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showStartPicker = false }) { Text("取消") }
            },
        ) {
            DatePicker(state = startPickerState)
        }
    }

    fun submit() {
        val trimmed = name.trim()
        val amount = parsePositiveDecimal(amountText)
        val rate = if (rateText.isBlank()) null else rateText.toBigDecimalOrNull()
        when {
            trimmed.isEmpty() -> error = "请填写名称"
            trimmed.length > 64 -> error = "名称最多 64 个字"
            amount == null -> error = "请输入大于 0 的金额"
            category == FamilyAssetCategory.FIXED && !rateText.isBlank() && rate == null ->
                error = "年化利率填数字，如 2.75（可不填）"
            category == FamilyAssetCategory.FIXED && rate != null && rate > BigDecimal("100") ->
                error = "年化利率请填百分数，如 2.75 表示 2.75%"
            else -> {
                error = null
                onSave(
                    FamilyAssetDraft(
                        category = category,
                        name = trimmed,
                        amount = amount,
                        currency = currency,
                        note = note.trim().ifEmpty { null },
                        fixedKind = if (category == FamilyAssetCategory.FIXED) fixedKind else null,
                        annualRate = if (category == FamilyAssetCategory.FIXED) rate else null,
                        startDate = if (category == FamilyAssetCategory.FIXED) startDate else null,
                        maturityDate = if (category == FamilyAssetCategory.FIXED && hasMaturity) maturity else null,
                        metalKind = if (category == FamilyAssetCategory.METAL) metalKind else null,
                        metalForm = if (category == FamilyAssetCategory.METAL) metalForm else null,
                        grams = if (category == FamilyAssetCategory.METAL) gramsValue else null,
                        unitPrice = if (category == FamilyAssetCategory.METAL) priceValue else null,
                        isKinship = category == FamilyAssetCategory.CASH && isKinship,
                        cardNo = if (category == FamilyAssetCategory.CASH && isKinship) {
                            cardNo.trim().ifEmpty { null }
                        } else {
                            null
                        },
                    ),
                )
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = PageBg,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = null,
    ) {
        // 用可用高度算一个上限，保证面板不超过九成屏、标题不会被状态栏压住（键盘弹起时上限同步收缩）
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .imePadding(),
        ) {
            val bodyMax = maxHeight * 0.72f
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
            ) {
                Box(
                    Modifier
                        .padding(top = 8.dp)
                        .align(Alignment.CenterHorizontally)
                        .size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(TextTertiary),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (editing) "编辑条目" else "添加条目",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(ChipLightBg)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        CloseGlyph(tint = TextSecondary, modifier = Modifier.size(10.dp))
                    }
                }

                Column(
                    Modifier
                        .heightIn(max = bodyMax)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                ) {
                    // 分类：白卡小方块直接落在灰底上（与首页卡片同一层次）
                    Text("分类", fontSize = 12.5.sp, color = TextSecondary)
                    Spacer(Modifier.height(7.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        maxItemsInEachRow = 3,
                    ) {
                        listOf(
                            FamilyAssetCategory.CASH,
                            FamilyAssetCategory.FIXED,
                            FamilyAssetCategory.METAL,
                            FamilyAssetCategory.LIABILITY,
                        ).forEach { cat ->
                            CategoryTile(
                                category = cat,
                                selected = category == cat,
                                enabled = !editing,
                                onClick = {
                                    category = cat
                                    error = null
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "贵金属含黄金、白银；投资不进手录，按组合持仓自动汇总",
                        fontSize = 11.sp,
                        color = TextTertiary,
                        lineHeight = 15.sp,
                    )
                    Spacer(Modifier.height(12.dp))

                    // 表单：一张实心白卡装完（不透明底 + 0.5dp 亮边，和首页卡片同一观感）
                    SheetCard {
                        Column {
                            if (category == FamilyAssetCategory.FIXED) {
                                FixedKindSegmented(selected = fixedKind, onSelect = { fixedKind = it })
                                Spacer(Modifier.height(10.dp))
                            }
                            if (category == FamilyAssetCategory.METAL) {
                                MetalPickerBlock(
                                    metalKind = metalKind,
                                    metalForm = metalForm,
                                    onKind = { metalKind = it },
                                    onForm = { metalForm = it },
                                )
                                Spacer(Modifier.height(10.dp))
                            }

                            SheetField(
                                value = name,
                                onValueChange = { name = it; error = null },
                                placeholder = nameHint,
                                maxLength = 64,
                            )
                            Spacer(Modifier.height(8.dp))

                            if (category == FamilyAssetCategory.METAL) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SheetField(
                                        value = gramsText,
                                        onValueChange = {
                                            gramsText = sanitizeDecimalInput(it); error = null
                                            syncMetal("grams")
                                        },
                                        placeholder = "克重 (g)",
                                        suffix = "g",
                                        keyboardType = KeyboardType.Decimal,
                                        modifier = Modifier.weight(1f),
                                    )
                                    SheetField(
                                        value = priceText,
                                        onValueChange = {
                                            priceText = sanitizeDecimalInput(it); error = null
                                            syncMetal("price")
                                        },
                                        placeholder = "单价 (/g)",
                                        suffix = "/g",
                                        keyboardType = KeyboardType.Decimal,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                            }

                            SheetField(
                                value = amountText,
                                onValueChange = {
                                    amountText = sanitizeDecimalInput(it); error = null
                                    if (category == FamilyAssetCategory.METAL) syncMetal("amount")
                                },
                                placeholder = if (category == FamilyAssetCategory.METAL) "金额（克重 × 单价）" else "金额",
                                prefix = if (currency == "CNY") "¥" else "$",
                                keyboardType = KeyboardType.Decimal,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(amountHint, fontSize = 11.sp, color = TextTertiary, lineHeight = 15.sp)
                            Spacer(Modifier.height(9.dp))

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SmallPill("CNY 人民币", currency == "CNY") { currency = "CNY" }
                                SmallPill("USD 美元", currency == "USD") { currency = "USD" }
                            }

                            // 现金 · 亲情卡：开关 + 绑定卡号（选填）
                            if (category == FamilyAssetCategory.CASH) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp)
                                        .height(0.6.dp)
                                        .background(DividerColor),
                                )
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("亲情卡", fontSize = 13.sp, color = TextPrimary)
                                        Text(
                                            "父母刷卡、钱从这张卡扣；记账时选它，支出算自己的",
                                            fontSize = 11.sp,
                                            color = TextTertiary,
                                            lineHeight = 15.sp,
                                        )
                                    }
                                    Switch(
                                        checked = isKinship,
                                        onCheckedChange = { isKinship = it },
                                        colors = SwitchDefaults.colors(
                                            checkedTrackColor = if (LocalAppColors.current.isDark) ChipSelectedBg else ChipDark,
                                            checkedThumbColor = OnChipDark,
                                        ),
                                    )
                                }
                                if (isKinship) {
                                    Spacer(Modifier.height(10.dp))
                                    SheetField(
                                        value = cardNo,
                                        onValueChange = { input ->
                                            cardNo = input.filter { it.isDigit() || it == ' ' }.take(32)
                                        },
                                        placeholder = "绑定卡号（选填）",
                                        keyboardType = KeyboardType.Number,
                                        maxLength = 32,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "只存在本机，列表只显示尾号",
                                        fontSize = 11.sp,
                                        color = TextTertiary,
                                    )
                                }
                            }

                            if (category == FamilyAssetCategory.FIXED) {
                                Spacer(Modifier.height(9.dp))
                                SheetField(
                                    value = rateText,
                                    onValueChange = { rateText = sanitizeDecimalInput(it); error = null },
                                    placeholder = "年化利率 / 利息，如 2.75",
                                    suffix = "%",
                                    keyboardType = KeyboardType.Decimal,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text("预期年化利率 / 票面利率", fontSize = 11.sp, color = TextTertiary)
                                Spacer(Modifier.height(9.dp))
                                // 起息日：从这天开始按年化计息，配合到期日算出「到期总收益」
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("起息日", fontSize = 13.sp, color = TextSecondary)
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(ChipLightBg)
                                            .clickable { showStartPicker = true }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "${startDate.year}.${startDate.monthValue}.${startDate.dayOfMonth}",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary,
                                        )
                                    }
                                    Spacer(Modifier.weight(1f))
                                    startInterestPreview?.let {
                                        Text(
                                            text = "到期约 ${if (currency == "CNY") "¥" else "$"}${MoneyFormatter.formatAmountInt(it)}",
                                            fontSize = 11.sp,
                                            color = TextSecondary,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "从起息日算到到期日，用来估这笔的到期总收益",
                                    fontSize = 11.sp,
                                    color = TextTertiary,
                                    lineHeight = 15.sp,
                                )
                                Spacer(Modifier.height(10.dp))
                                MaturityOption(
                                    selected = hasMaturity,
                                    title = "有固定到期日",
                                    onClick = { hasMaturity = true },
                                ) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(ChipLightBg)
                                            .clickable { showDatePicker = true }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "${maturity.year}.${maturity.monthValue}.${maturity.dayOfMonth}",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (hasMaturity) TextPrimary else TextTertiary,
                                        )
                                    }
                                    val days = ChronoUnit.DAYS.between(LocalDate.now(), maturity)
                                    Text(
                                        text = when {
                                            days < 0 -> "已到期"
                                            days < 31 -> "还剩 $days 天"
                                            days < 365 -> "还剩 ${days / 30} 个月"
                                            else -> "还剩 ${"%.1f".format(days / 365.0)} 年"
                                        },
                                        fontSize = 11.sp,
                                        color = TextTertiary,
                                        maxLines = 1,
                                    )
                                }
                                MaturityOption(
                                    selected = !hasMaturity,
                                    title = "无固定到期日 / 活期灵活",
                                    onClick = { hasMaturity = false },
                                ) {}
                            }

                            Spacer(Modifier.height(9.dp))
                            SheetField(
                                value = note,
                                onValueChange = { note = it },
                                placeholder = "备注（选填）",
                                maxLength = 200,
                            )
                        }
                    }

                    if (error != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = error!!,
                            fontSize = 12.sp,
                            color = ErrorRed,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (editing && onDeleteRequest != null) {
                        Box(
                            Modifier
                                .width(84.dp)
                                .height(48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0x14DC2626))
                                .clickable(enabled = !saving, onClick = onDeleteRequest),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("删除", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ErrorRed)
                        }
                    }
                    val saveShape = RoundedCornerShape(999.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .shadow(8.dp, saveShape, clip = false, ambientColor = Color(0x1F0F172A), spotColor = Color(0x1F0F172A))
                            .clip(saveShape)
                            .background(
                                if (saving) Brush.horizontalGradient(listOf(TextTertiary, TextTertiary)) else brandGradientBrush(),
                                saveShape,
                            )
                            .clickable(enabled = !saving) { submit() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (saving) {
                            CircularProgressIndicator(Modifier.size(16.dp), color = OnChipDark, strokeWidth = 2.dp)
                        } else {
                            Text("保存", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = OnChipDark)
                        }
                    }
                }
            }
        }
    }
}

/** 面板里的白卡：实心白底 + 0.5dp 亮边 + 轻投影，观感对齐首页卡片 */
@Composable
private fun SheetCard(
    contentPadding: androidx.compose.ui.unit.Dp = 12.dp,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    val dark = LocalAppColors.current.isDark
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 3.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x0A17233A),
                spotColor = Color(0x0D17233A),
            )
            .clip(shape)
            .background(SurfaceWhite, shape)
            .border(0.5.dp, if (dark) CardBorder else Color(0x1412151A), shape)
            .padding(horizontal = contentPadding, vertical = contentPadding / 2),
        content = content,
    )
}

/** 紧凑输入行：浅灰底、无描边、44dp 高，占位文字代替浮动标签 */
@Composable
private fun SheetField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    prefix: String? = null,
    suffix: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    maxLength: Int = 200,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(shape)
            .background(ChipLightBg, shape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (prefix != null) {
            Text(prefix, fontSize = 14.sp, color = TextSecondary)
            Spacer(Modifier.width(5.dp))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(placeholder, fontSize = 13.5.sp, color = TextTertiary, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = { onValueChange(it.take(maxLength)) },
                singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, color = TextPrimary),
                cursorBrush = SolidColor(ChipDark),
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (suffix != null) {
            Spacer(Modifier.width(4.dp))
            Text(suffix, fontSize = 12.sp, color = TextSecondary)
        }
    }
}

/** 小号胶囊选择（币种、品种、形态） */
@Composable
private fun SmallPill(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) ChipSelectedBg else ChipLightBg, shape)
            .border(
                width = if (selected) 1.dp else 0.dp,
                color = if (selected) ChipSelectedBorder else Color.Transparent,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) TextPrimary else TextSecondary,
            maxLines = 1,
        )
    }
}

/** 分类小方块：白卡落在灰底上，选中转深色 */
@Composable
private fun CategoryTile(
    category: FamilyAssetCategory,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(13.dp)
    val accent = categoryColor(category.key)
    val dark = LocalAppColors.current.isDark
    Box(
        modifier = modifier
            .height(46.dp)
            .shadow(
                elevation = 2.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x0A17233A),
                spotColor = Color(0x0D17233A),
            )
            .clip(shape)
            .background(SurfaceWhite, shape)
            .background(
                // 深色模式底色本身就暗，分类色要再提一档才看得出「选中」
                if (selected) accent.copy(alpha = if (dark) 0.18f else 0.10f) else Color.Transparent,
                shape,
            )
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = when {
                    selected -> accent.copy(alpha = 0.55f)
                    dark -> CardBorder
                    else -> Color(0x0D12151A)
                },
                shape = shape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            CategoryGlyph(
                category = category,
                tint = accent,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = category.label,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
                maxLines = 1,
            )
        }
    }
}

/** 分类小图标（纯 Canvas 画，避免引入额外图标依赖） */
@Composable
private fun CategoryGlyph(category: FamilyAssetCategory, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val sw = w * 0.11f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (category) {
            FamilyAssetCategory.CASH -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(0f, h * 0.2f),
                    size = Size(w, h * 0.58f),
                    cornerRadius = CornerRadius(w * 0.16f),
                    style = stroke,
                )
                drawLine(tint, Offset(0.04f * w, h * 0.42f), Offset(0.96f * w, h * 0.42f), strokeWidth = sw)
            }
            FamilyAssetCategory.FIXED -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.1f, 0f),
                    size = Size(w * 0.8f, h),
                    cornerRadius = CornerRadius(w * 0.12f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.28f, h * 0.3f), Offset(w * 0.72f, h * 0.3f), strokeWidth = sw)
                drawLine(tint, Offset(w * 0.28f, h * 0.52f), Offset(w * 0.6f, h * 0.52f), strokeWidth = sw)
                drawLine(tint, Offset(w * 0.28f, h * 0.74f), Offset(w * 0.48f, h * 0.74f), strokeWidth = sw)
            }
            FamilyAssetCategory.METAL -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.26f, h * 0.26f)
                        lineTo(w * 0.74f, h * 0.26f)
                        lineTo(w, h * 0.76f)
                        lineTo(0f, h * 0.76f)
                        close()
                    },
                    color = tint,
                )
            }
            FamilyAssetCategory.INVESTMENT -> {
                drawPath(
                    Path().apply {
                        moveTo(0f, h * 0.8f)
                        lineTo(w * 0.34f, h * 0.48f)
                        lineTo(w * 0.58f, h * 0.64f)
                        lineTo(w * 0.94f, h * 0.2f)
                    },
                    color = tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.7f, h * 0.2f), Offset(w * 0.94f, h * 0.2f), strokeWidth = sw)
                drawLine(tint, Offset(w * 0.94f, h * 0.2f), Offset(w * 0.94f, h * 0.44f), strokeWidth = sw)
            }
            FamilyAssetCategory.LIABILITY -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(0f, h * 0.2f),
                    size = Size(w, h * 0.58f),
                    cornerRadius = CornerRadius(w * 0.16f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.5f, h * 0.34f), Offset(w * 0.5f, h * 0.64f), strokeWidth = sw)
                drawLine(tint, Offset(w * 0.34f, h * 0.5f), Offset(w * 0.66f, h * 0.5f), strokeWidth = sw)
            }
        }
    }
}

/** 关闭图标（×） */
@Composable
private fun CloseGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val sw = size.width * 0.14f
        drawLine(tint, Offset(0f, 0f), Offset(size.width, size.height), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(tint, Offset(size.width, 0f), Offset(0f, size.height), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

/** 固收品种分段控件：定存 / 大额存单 / 债券 / 银行理财 */
@Composable
private fun FixedKindSegmented(selected: FixedKind, onSelect: (FixedKind) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ChipLightBg)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        FixedKind.entries.forEach { kind ->
            val on = kind == selected
            val shape = RoundedCornerShape(9.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(if (on) ChipSelectedBg else Color.Transparent, shape)
                    .border(
                        width = if (on) 1.dp else 0.dp,
                        color = if (on) ChipSelectedBorder else Color.Transparent,
                        shape = shape,
                    )
                    .clickable { onSelect(kind) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = kind.label,
                    fontSize = 12.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (on) TextPrimary else TextSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 贵金属：品种 + 形态 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetalPickerBlock(
    metalKind: MetalKind,
    metalForm: MetalForm,
    onKind: (MetalKind) -> Unit,
    onForm: (MetalForm) -> Unit,
) {
    Text("品种", fontSize = 11.5.sp, color = TextSecondary)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MetalKind.entries.forEach { kind ->
            SmallPill(kind.label, kind == metalKind) { onKind(kind) }
        }
    }
    Spacer(Modifier.height(9.dp))
    Text("形态", fontSize = 11.5.sp, color = TextSecondary)
    Spacer(Modifier.height(6.dp))
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        maxItemsInEachRow = 4,
    ) {
        MetalForm.entries.forEach { form ->
            SmallPill(form.label, form == metalForm) { onForm(form) }
        }
    }
}

/** 到期日单选行：左侧圆点 + 标题，右侧可选内容 */
@Composable
private fun MaturityOption(
    selected: Boolean,
    title: String,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(15.dp)
                .clip(CircleShape)
                .border(1.5.dp, if (selected) ChipDark else RimSubtle, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(ChipDark),
                )
            }
        }
        Text(
            text = title,
            fontSize = 12.5.sp,
            color = if (selected) TextPrimary else TextSecondary,
            modifier = Modifier.weight(1f, fill = false),
            maxLines = 1,
        )
        trailing()
    }
}

// ---------------------------------------------------------------------------
// 7. 净资产折线（Canvas 自绘；坐标换算允许 toFloat，仅用于画图，不参与金额计算/展示）
// ---------------------------------------------------------------------------

@Composable
fun NetWorthLineChart(points: List<BigDecimal>, modifier: Modifier = Modifier) {
    if (points.size < 2) return
    val gridColor = DividerColor
    val accentColor = PrimaryBlue
    Canvas(modifier = modifier) {
        val values = points.map { it.toFloat() }
        val minV = values.minOrNull() ?: 0f
        val maxV = values.maxOrNull() ?: 1f
        val span = if (maxV - minV == 0f) 1f else maxV - minV
        val padX = 4.dp.toPx()
        val padTop = 10.dp.toPx()
        val padBottom = 6.dp.toPx()
        val w = size.width - padX * 2
        val h = size.height - padTop - padBottom
        for (i in 0..2) {
            val y = padTop + h * i / 2f
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
        }
        fun xAt(i: Int) = padX + w * i / (values.size - 1)
        fun yAt(v: Float) = padTop + h * (1f - (v - minV) / span)
        val linePath = Path()
        values.forEachIndexed { i, v ->
            if (i == 0) linePath.moveTo(xAt(i), yAt(v)) else linePath.lineTo(xAt(i), yAt(v))
        }
        val fillPath = Path().apply {
            addPath(linePath)
            lineTo(xAt(values.lastIndex), size.height)
            lineTo(xAt(0), size.height)
            close()
        }
        drawPath(
            fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(accentColor.copy(alpha = 0.22f), Color.Transparent),
                startY = padTop,
                endY = size.height,
            ),
        )
        drawPath(
            linePath,
            color = accentColor,
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawCircle(accentColor, radius = 3.5.dp.toPx(), center = Offset(xAt(values.lastIndex), yAt(values.last())))
    }
}
// ---------------------------------------------------------------------------
// 7. 净资产历史补录面板（复用「添加条目」同款白卡 + 输入行 + 黑色主按钮）
// ---------------------------------------------------------------------------

/**
 * 补录某个历史月份的月末净资产。
 * [onSubmit] 参数：month(YYYY-MM)、净资产、总资产、总负债（后三个可为空，接口会按已给项推算）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyNetWorthBackfillSheet(
    saving: Boolean,
    errorMessage: String?,
    latestMonth: String?,
    onDismiss: () -> Unit,
    onSubmit: (String, BigDecimal?, BigDecimal?, BigDecimal?) -> Unit,
) {
    val currentMonth = remember { LocalDate.now().toString().take(7) }
    val defaultMonth = remember(latestMonth) {
        runCatching { LocalDate.parse("$currentMonth-01").minusMonths(1).toString().take(7) }.getOrDefault(currentMonth)
    }
    var month by rememberSaveable { mutableStateOf(defaultMonth) }
    var netWorthText by rememberSaveable { mutableStateOf("") }
    var assetsText by rememberSaveable { mutableStateOf("") }
    var liabilitiesText by rememberSaveable { mutableStateOf("") }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }

    fun parse(text: String): BigDecimal? =
        text.trim().replace(",", "").takeIf { it.isNotEmpty() }?.toBigDecimalOrNull()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = PageBg,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Box(
                Modifier
                    .padding(top = 8.dp)
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(TextTertiary),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "补录历史月份",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(ChipLightBg)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    CloseGlyph(tint = TextSecondary, modifier = Modifier.size(10.dp))
                }
            }

            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                SheetCard {
                    Column {
                        SheetField(
                            value = month,
                            onValueChange = { v ->
                                month = v.filter { it.isDigit() || it == '-' }.take(7)
                                localError = null
                            },
                            placeholder = "月份 YYYY-MM",
                            maxLength = 7,
                        )
                        Spacer(Modifier.height(8.dp))
                        SheetField(
                            value = netWorthText,
                            onValueChange = { netWorthText = sanitizeDecimalInput(it); localError = null },
                            placeholder = "当月净资产",
                            prefix = "¥",
                            keyboardType = KeyboardType.Decimal,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SheetField(
                                value = assetsText,
                                onValueChange = { assetsText = sanitizeDecimalInput(it); localError = null },
                                placeholder = "总资产（选填）",
                                prefix = "¥",
                                keyboardType = KeyboardType.Decimal,
                                modifier = Modifier.weight(1f),
                            )
                            SheetField(
                                value = liabilitiesText,
                                onValueChange = { liabilitiesText = sanitizeDecimalInput(it); localError = null },
                                placeholder = "负债（选填）",
                                prefix = "¥",
                                keyboardType = KeyboardType.Decimal,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "填净资产即可；如果知道当月总资产和总负债，一并填写更准。同一个月重复补录会覆盖上一次。",
                    fontSize = 11.sp,
                    color = TextTertiary,
                    lineHeight = 15.sp,
                )
                val err = localError ?: errorMessage
                if (err != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(err, fontSize = 11.5.sp, color = UpRed, lineHeight = 15.sp)
                }
                Spacer(Modifier.height(12.dp))
                if (saving) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .background(ChipLightBg, RoundedCornerShape(999.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                } else {
                    GradientPrimaryButton(
                        text = "保存补录",
                        onClick = {
                            val parsedMonth = month.trim()
                            val parts = parsedMonth.split("-")
                            val okMonth = parts.size == 2 &&
                                parts[0].length == 4 &&
                                (parts[1].toIntOrNull() ?: 0) in 1..12
                            val nw = parse(netWorthText)
                            val assets = parse(assetsText)
                            val liab = parse(liabilitiesText)
                            localError = when {
                                !okMonth -> "月份格式是 YYYY-MM，比如 ${defaultMonth}"
                                parsedMonth >= currentMonth -> "只能补录已经过去的月份"
                                nw == null && assets == null -> "至少填一个金额（净资产或总资产）"
                                nw != null && nw < BigDecimal.ZERO -> "净资产不能是负数"
                                assets != null && liab != null && assets < liab -> "总资产小于负债，请检查一下"
                                else -> null
                            }
                            if (localError == null) onSubmit(parsedMonth, nw, assets, liab)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 7. 固收到期提醒卡（7 天内到期 / 已到期）：列表里直接「转入现金」
// ---------------------------------------------------------------------------

/** [daysToMaturity] 转成人话：负数=已过期 */
internal fun maturityLabel(daysToMaturity: Int?): String = when {
    daysToMaturity == null -> ""
    daysToMaturity < 0 -> "已到期 ${-daysToMaturity} 天"
    daysToMaturity == 0 -> "今天到期"
    else -> "还有 $daysToMaturity 天到期"
}

/**
 * 固收到期提醒卡：只放「7 天内到期 / 已到期未处理」的固收条目，
 * 右侧一个「转入现金」快捷操作（把这条改成现金类目，金额 = 本金 + 到期利息，净资产不变）。
 */
@Composable
fun MaturityDueCard(
    items: List<FamilyAssetItem>,
    hidden: Boolean,
    onRollIntoCash: (FamilyAssetItem) -> Unit,
) {
    if (items.isEmpty()) return
    var pending by remember { mutableStateOf<FamilyAssetItem?>(null) }
    AppCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("固收到期提醒", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                Text("${items.size} 笔", fontSize = 11.5.sp, color = TextTertiary)
            }
            Spacer(Modifier.height(8.dp))
            items.take(3).forEachIndexed { index, item ->
                if (index > 0) Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                append(maturityLabel(item.daysToMaturity))
                                if (!hidden && item.amount.signum() > 0) {
                                    append(" · ")
                                    append(MoneyFormatter.formatWithSymbol(item.amount, item.currency))
                                }
                            },
                            fontSize = 11.sp,
                            color = if ((item.daysToMaturity ?: 1) <= 0) UpRed else TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(ChipLightBg)
                            .clickable { pending = item }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("转入现金", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                    }
                }
            }
            if (items.size > 3) {
                Spacer(Modifier.height(4.dp))
                Text("还有 ${items.size - 3} 笔在明细里", fontSize = 11.sp, color = TextTertiary)
            }
        }
    }

    pending?.let { item ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("转入现金", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary) },
            text = {
                Text(
                    text = "把「${item.name}」改成现金类目，金额 = 本金" +
                        ((item.matureInterestNative ?: BigDecimal.ZERO).takeIf { it.signum() > 0 }?.let {
                            " + 到期利息 ${MoneyFormatter.formatWithSymbol(it, item.currency)}"
                        } ?: "") +
                        "。总资产不变，条目保留，之后还能编辑改回固收。",
                    fontSize = 13.sp,
                    color = TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    onRollIntoCash(item)
                }) { Text("确认转入", fontSize = 13.sp) }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text("取消", fontSize = 13.sp) }
            },
        )
    }
}
