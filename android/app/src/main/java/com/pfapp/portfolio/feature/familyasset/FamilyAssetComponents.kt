package com.pfapp.portfolio.feature.familyasset

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.LocalChartColors
import com.pfapp.portfolio.core.ui.theme.LocalPnlColors
import com.pfapp.portfolio.core.ui.theme.ObsidianType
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
import com.pfapp.portfolio.domain.model.FamilyAssetItem
import com.pfapp.portfolio.domain.model.FamilyAssetSnapshot
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** 编辑面板的打开目标：item == null 表示新增（presetCategory 为预选分类） */
data class EditTarget(val item: FamilyAssetItem?, val category: FamilyAssetCategory)

/** 分类配色（环形图扇区、图例圆点、分类图标一致）；颜色随深浅主题切换 */
@Composable
fun categoryColor(key: String): Color {
    val palette = LocalChartColors
    return when (key) {
        "cash" -> palette[0]
        "investment" -> Color(0xFFF59E0B)
        "big_asset" -> palette[1]
        "other" -> palette[3]
        "liability" -> UpRed
        else -> palette[6]
    }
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
fun NetWorthHeroCard(summary: FamilyAssetSummary?, hidden: Boolean, modifier: Modifier = Modifier) {
    val empty = summary == null || summary.isEmpty
    LiquidGlassCard(
        modifier = modifier.fillMaxWidth(),
        corner = 24.dp,
        hero = true,
        contentPadding = 12.dp,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("家庭净资产 (CNY)", color = TextOnDarkMuted, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
            if (summary != null && !summary.isEmpty) {
                val delta = summary.monthDelta
                val chipText = when {
                    hidden -> "本月 $MASK"
                    delta == null -> "本月首期"
                    else -> "本月 ${MoneyFormatter.formatWithSymbol(delta, "CNY", signed = true)}"
                }
                val pnl = LocalPnlColors.current
                val chipColor = when {
                    hidden || delta == null -> TextSecondary
                    else -> pnl.colorFor(delta)
                }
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
        Text(
            text = if (empty) "还没有盘点过" else "更新于 ${formatMonthLabel(summary!!.monthLabel)}",
            color = TextTertiary,
            fontSize = 12.sp,
        )
        HorizontalDivider(Modifier.padding(vertical = 7.dp), color = DividerColor, thickness = 0.5.dp)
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
        Text(label, color = TextOnDarkMuted, fontSize = 11.5.sp, maxLines = 1)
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

/** 实心饼图 + 扇区内百分比 + 外侧引导线标签 */
@Composable
private fun CompositionPie(assets: List<FamilyAssetCategorySummary>, hidden: Boolean) {
    val sliceColors = assets.map { categoryColor(it.key) }
    val measurer = rememberTextMeasurer()
    val total = assets.fold(BigDecimal.ZERO) { acc, c -> acc + c.value }
    val pctStyle = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
    val nameStyle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
    val amtStyle = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Normal, color = TextSecondary)
    val lineColor = TextTertiary
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(145.dp),
    ) {
        if (total.signum() <= 0) return@Canvas
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        val sideSpace = 86.dp.toPx()
        val radius = minOf(w * 0.5f - sideSpace, h * 0.5f - 12.dp.toPx()).coerceAtLeast(44.dp.toPx())
        val topLeft = Offset(cx - radius, cy - radius)
        val arcSize = Size(radius * 2f, radius * 2f)
        val totalD = total.toDouble()
        val sweeps = assets.map { cat -> ((cat.value.toDouble() / totalD) * 360.0).toFloat().coerceAtLeast(0f) }

        // 1) 实心扇区
        var start = -90f
        sweeps.forEachIndexed { index, sweep ->
            if (sweep > 0f) {
                drawArc(
                    color = sliceColors[index],
                    startAngle = start,
                    sweepAngle = sweep,
                    useCenter = true,
                    topLeft = topLeft,
                    size = arcSize,
                )
            }
            start += sweep
        }
        // 扇区间白色细分隔线
        if (assets.size > 1) {
            var s = -90f
            sweeps.forEach { sweep ->
                val a = Math.toRadians(s.toDouble())
                drawLine(
                    color = Color.White,
                    start = Offset(cx, cy),
                    end = Offset(cx + cos(a).toFloat() * radius, cy + sin(a).toFloat() * radius),
                    strokeWidth = 1.5.dp.toPx(),
                )
                s += sweep
            }
        }

        // 2) 扇区内白色粗体百分比（沿中线半径 56% 处居中）
        var angle = -90f
        sweeps.forEachIndexed { index, sweep ->
            val mid = angle + sweep / 2f
            if (sweep >= 20f) {
                val a = Math.toRadians(mid.toDouble())
                val px = cx + cos(a).toFloat() * radius * 0.56f
                val py = cy + sin(a).toFloat() * radius * 0.56f
                val layout = measurer.measure(formatSlicePct(assets[index].weight), pctStyle, maxLines = 1)
                drawText(layout, topLeft = Offset(px - layout.size.width / 2f, py - layout.size.height / 2f))
            }
            angle += sweep
        }

        // 3) 外部标签：引导线 + 彩色圆点 + 类别名 / 金额（左右两侧各按 y 排开，避免重叠）
        if (assets.size > 1) {
            val minGap = 40.dp.toPx()
            val halfBlock = 17.dp.toPx()
            val specs = mutableListOf<PieLabelSpec>()
            var a0 = -90f
            sweeps.forEachIndexed { index, sweep ->
                val mid = a0 + sweep / 2f
                a0 += sweep
                if (sweep < 8f) return@forEachIndexed
                val rad = Math.toRadians(mid.toDouble())
                val right = cos(rad) >= 0f
                val y = (cy + sin(rad).toFloat() * radius * 0.55f)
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
            val maxLabelW = (w * 0.5f - radius - 16.dp.toPx()).coerceAtLeast(36.dp.toPx())
            specs.forEach { spec ->
                val nameLayout = measurer.measure(
                    spec.name, nameStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false,
                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxLabelW.toInt()),
                )
                val amtLayout = measurer.measure(
                    spec.amount, amtStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false,
                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxLabelW.toInt()),
                )
                val blockW = maxOf(nameLayout.size.width, amtLayout.size.width).toFloat()
                val blockH = nameLayout.size.height + 2.dp.toPx() + amtLayout.size.height
                val topY = spec.y - blockH / 2f
                val color = sliceColors[spec.index]
                val dotR = 3.5.dp.toPx()
                val dy = spec.y - cy
                if (kotlin.math.abs(dy) >= radius - 1f) return@forEach
                val edgeDx = kotlin.math.sqrt(radius * radius - dy * dy)
                if (spec.right) {
                    val textX = w - blockW
                    drawText(nameLayout, topLeft = Offset(textX + (blockW - nameLayout.size.width), topY))
                    drawText(
                        amtLayout,
                        topLeft = Offset(textX + (blockW - amtLayout.size.width), topY + nameLayout.size.height + 2.dp.toPx()),
                    )
                    val dotX = textX - 6.dp.toPx()
                    drawLine(lineColor, Offset(cx + edgeDx, spec.y), Offset(dotX, spec.y), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                    drawCircle(color, dotR, Offset(dotX, spec.y))
                } else {
                    drawText(nameLayout, topLeft = Offset(0f, topY))
                    drawText(amtLayout, topLeft = Offset(0f, topY + nameLayout.size.height + 2.dp.toPx()))
                    val dotX = blockW + 6.dp.toPx()
                    drawLine(lineColor, Offset(dotX, spec.y), Offset(cx - edgeDx, spec.y), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                    drawCircle(color, dotX.let { r -> dotR }, Offset(dotX, spec.y))
                }
            }
        }
    }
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
        FamilyAssetCategory.entries.forEachIndexed { index, cat ->
            if (index > 0) HorizontalDivider(color = DividerColor, thickness = 0.5.dp)
            val info = summary.category(cat.key)
            val value = info?.value ?: BigDecimal.ZERO
            val rows = summary.itemsOf(cat)
            val color = categoryColor(cat.key)
            val weightText = if (!cat.isLiability && info != null && summary.totalAssets.signum() > 0) {
                "占比 ${formatSlicePct(info.weight)}"
            } else {
                if (cat.isLiability) "家庭负债合计" else "未计入总资产占比"
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpenCategory(cat) }
                    .padding(vertical = 6.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(color.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CategoryGlyph(key = cat.key, color = color)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (cat.isLiability) "家庭负债" else cat.label,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = weightText,
                            fontSize = 12.sp,
                            color = TextSecondary,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = maskAmountIf(hidden, if (cat.isLiability) "-¥${MoneyFormatter.formatAmount(value)}" else "¥${MoneyFormatter.formatAmount(value)}"),
                        style = ObsidianType.MetricValue,
                        color = if (cat.isLiability) UpRed else TextPrimary,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Column(Modifier.padding(start = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
            fontSize = 12.sp,
            color = if (muted) TextTertiary else TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(text = amountText, fontSize = 12.sp, color = if (muted) TextTertiary else TextSecondary, maxLines = 1)
    }
}

/** 分类线性图标（1.6dp 描边，18dp）：现金钱包 / 投资上升线 / 大件房子 / 其他方格 / 负债减号 */
@Composable
private fun CategoryGlyph(key: String, color: Color) {
    Canvas(Modifier.size(18.dp)) {
        val strokeW = 1.6.dp.toPx()
        val stroke = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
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
                drawPath(
                    Path().apply {
                        moveTo(w * 0.12f, h * 0.72f)
                        lineTo(w * 0.40f, h * 0.46f)
                        lineTo(w * 0.58f, h * 0.60f)
                        lineTo(w * 0.88f, h * 0.28f)
                    },
                    color = color,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.64f, h * 0.28f)
                        lineTo(w * 0.88f, h * 0.28f)
                        lineTo(w * 0.88f, h * 0.52f)
                    },
                    color = color,
                    style = stroke,
                )
            }
            "big_asset" -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.10f, h * 0.48f)
                        lineTo(w * 0.50f, h * 0.14f)
                        lineTo(w * 0.90f, h * 0.48f)
                    },
                    color = color,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.22f, h * 0.44f)
                        lineTo(w * 0.22f, h * 0.84f)
                        lineTo(w * 0.78f, h * 0.84f)
                        lineTo(w * 0.78f, h * 0.44f)
                    },
                    color = color,
                    style = stroke,
                )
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
}

// ---------------------------------------------------------------------------
// 4. 资产走势预览卡（近 6 个月净资产柱状图）；点击进入趋势页
// ---------------------------------------------------------------------------

@Composable
fun TrendEntryCard(onClick: () -> Unit, modifier: Modifier = Modifier, snapshots: List<FamilyAssetSnapshot> = emptyList()) {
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
                        text = formatCompactCny(points.last().netWorth),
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
                Canvas(Modifier.fillMaxWidth().height(76.dp)) {
                    val values = points.map { it.netWorth.toFloat() }
                    val maxV = (values.maxOrNull() ?: 1f).coerceAtLeast(1f)
                    val labelH = 18.dp.toPx()
                    val chartH = size.height - labelH - 6.dp.toPx()
                    // 两条浅网格线
                    for (i in 0..1) {
                        val y = chartH * i / 1f
                        drawLine(gridColor.copy(alpha = 0.6f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                    }
                    val n = points.size
                    val slotW = size.width / n
                    val barW = minOf(slotW * 0.42f, 22.dp.toPx())
                    points.forEachIndexed { i, p ->
                        val h = (p.netWorth.toFloat() / maxV).coerceIn(0.06f, 1f) * chartH
                        val left = slotW * i + (slotW - barW) / 2f
                        val top = chartH - h
                        val brush = Brush.verticalGradient(
                            listOf(barColors[0], barColors[1]),
                            startY = top,
                            endY = chartH,
                        )
                        drawRoundRect(
                            brush = brush,
                            topLeft = Offset(left, top),
                            size = Size(barW, h),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                        )
                        val month = p.month.substringAfter("-").trimStart('0') + "月"
                        val layout = measurer.measure(month, TextStyle(fontSize = 11.sp, color = labelColor))
                        drawText(layout, topLeft = Offset(slotW * i + (slotW - layout.size.width) / 2f, chartH + 4.dp.toPx()))
                    }
                }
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
    GradientPrimaryButton(text = "＋ 添加条目", onClick = onClick, modifier = modifier.fillMaxWidth())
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
// 6. 添加 / 编辑条目的底部面板
// ---------------------------------------------------------------------------

/** 添加 / 编辑条目的底部面板 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyAssetEditSheet(
    initial: FamilyAssetItem?,
    presetCategory: FamilyAssetCategory?,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (category: FamilyAssetCategory, name: String, amount: BigDecimal, currency: String, note: String?) -> Unit,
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
    var error by remember { mutableStateOf<String?>(null) }

    val amountHint = when (category) {
        FamilyAssetCategory.LIABILITY -> "填剩余本金，不填月供或贷款总额"
        FamilyAssetCategory.BIG_ASSET -> "填当前市值，可按同小区近期成交价估算"
        FamilyAssetCategory.OTHER -> "公积金、定期、借出款、保险现金价值等，填现在能拿回的金额"
        else -> "填现在账户里的余额"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SurfaceWhite,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(top = 8.dp, bottom = 16.dp),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(TextTertiary),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = if (editing) "编辑条目" else "添加条目",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
            )
            Spacer(Modifier.height(12.dp))

            Text("分类", fontSize = 12.sp, color = TextSecondary)
            Spacer(Modifier.height(6.dp))
            if (editing) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ChipLightBg)
                        .glassEdge(cornerRadius = 12.dp, strength = 0.5f)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(category.label, fontSize = 14.sp, color = TextPrimary)
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FamilyAssetCategory.manualCategories.forEach { cat ->
                        SelectPill(
                            text = cat.label,
                            selected = category == cat,
                            onClick = { category = cat; error = null },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 64) { name = it; error = null } },
                label = { Text("名称") },
                placeholder = { Text("例如：招行工资卡") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = sanitizeDecimalInput(it); error = null },
                label = { Text("金额") },
                suffix = { Text(currency, fontSize = 13.sp, color = TextSecondary) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            Spacer(Modifier.height(4.dp))
            Text(amountHint, fontSize = 11.sp, color = TextTertiary)
            Spacer(Modifier.height(10.dp))

            Text("币种", fontSize = 12.sp, color = TextSecondary)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectPill(text = "CNY 人民币", selected = currency == "CNY", onClick = { currency = "CNY" }, modifier = Modifier.width(132.dp))
                SelectPill(text = "USD 美元", selected = currency == "USD", onClick = { currency = "USD" }, modifier = Modifier.width(132.dp))
            }
            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = note,
                onValueChange = { if (it.length <= 200) note = it },
                label = { Text("备注（选填）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            if (error != null) {
                Spacer(Modifier.height(6.dp))
                Text(error!!, fontSize = 12.sp, color = ErrorRed)
            }
            Spacer(Modifier.height(14.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (editing && onDeleteRequest != null) {
                    Button(
                        onClick = onDeleteRequest,
                        enabled = !saving,
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0x14DC2626), contentColor = ErrorRed),
                    ) {
                        Text("删除", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                val saveShape = RoundedCornerShape(50)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(saveShape)
                        .background(
                            if (saving) Brush.horizontalGradient(listOf(TextTertiary, TextTertiary)) else brandGradientBrush(),
                            saveShape,
                        )
                        .clickable(enabled = !saving) {
                            val trimmed = name.trim()
                            val amount = parsePositiveDecimal(amountText)
                            when {
                                trimmed.isEmpty() -> error = "请填写名称"
                                trimmed.length > 64 -> error = "名称最多 64 个字"
                                amount == null -> error = "请输入大于 0 的金额"
                                else -> {
                                    error = null
                                    onSave(category, trimmed, amount, currency, note.trim().ifEmpty { null })
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (saving) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = OnChipDark, strokeWidth = 2.dp)
                    } else {
                        Text("保存", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = OnChipDark)
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectPill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) androidx.compose.ui.graphics.SolidColor(ChipDark) else androidx.compose.ui.graphics.SolidColor(ChipLightBg), shape)
            .border(1.dp, if (selected) Color.Transparent else RimSubtle, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) OnChipDark else TextPrimary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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