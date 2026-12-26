package com.pfapp.portfolio.feature.familyasset

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.ui.components.ErrorFull
import com.pfapp.portfolio.core.ui.components.LiquidGlassCard
import com.pfapp.portfolio.core.ui.theme.CardBorder
import com.pfapp.portfolio.core.ui.theme.ChipSelectedBg
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.GlassCard
import com.pfapp.portfolio.core.ui.theme.LiveDot
import com.pfapp.portfolio.core.ui.theme.LocalAppColors
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.core.ui.theme.UpRed
import com.pfapp.portfolio.core.ui.theme.WarningYellow
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import java.math.BigDecimal

/**
 * 家庭资产页里的「配置方案对标」入口卡：一行标题 + 当前基准胶囊 + 一句结论。
 * 点进去是 [FamilyAssetAllocationScreen] 的完整对标页。
 */
@Composable
fun AllocationPlanCard(
    summary: FamilyAssetSummary,
    hidden: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val preset = AllocationPlans.byId(AllocationPreference.presetId(context))
    val result = remember(summary, preset) { AllocationCalculator.compute(summary, preset) }
    LiquidGlassCard(
        modifier = modifier.fillMaxWidth(),
        corner = 18.dp,
        contentPadding = 12.dp,
        onClick = onClick,
        onClickLabel = "查看资产配置方案",
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("配置方案对标", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(TextSecondary.copy(alpha = 0.08f))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "${preset.ageRange} · ${preset.style}",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextSecondary,
                    maxLines = 1,
                )
                Spacer(Modifier.width(3.dp))
                Text("›", fontSize = 12.sp, color = TextTertiary)
            }
        }
        Spacer(Modifier.height(7.dp))
        if (result.isEmpty) {
            Text(result.headline, fontSize = 11.5.sp, color = TextTertiary)
        } else {
            result.rows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(row.bucket.short, fontSize = 11.5.sp, color = TextTertiary, modifier = Modifier.width(28.dp))
                    Box(Modifier.weight(1f).padding(horizontal = 2.dp)) {
                        AllocationBar(
                            currentPct = row.currentPct.toFloat(),
                            targetPct = row.targetPct.toFloat(),
                            accent = categoryColor(row.bucket.categoryKey),
                        )
                    }
                    Text(
                        text = miniDeltaText(row, hidden),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = miniDeltaColor(row),
                        modifier = Modifier.width(88.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (hidden || result.isEmpty) "查看完整方案 ›" else "${result.headline} · 查看完整方案 ›",
            fontSize = 11.sp,
            color = TextTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun miniDeltaText(row: AllocRow, hidden: Boolean): String = when (row.state) {
    GapState.OVER -> maskAmountIf(hidden, "偏高 +${formatWan(row.gapCny.abs())}")
    GapState.UNDER -> maskAmountIf(hidden, "缺口 -${formatWan(row.gapCny.abs())}")
    GapState.ON_TARGET -> "达标"
}

@Composable
private fun miniDeltaColor(row: AllocRow): Color = when (row.state) {
    GapState.OVER -> WarningYellow
    GapState.UNDER -> UpRed
    GapState.ON_TARGET -> LiveDot
}

/**
 * 资产配置方案页：模板选择 + 目标 vs 实际的对标诊断 + 调整方向。
 * 全部基于已有 summary 在本地推算，不新增接口、不改数据模型。
 */
@Composable
fun FamilyAssetAllocationScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    vm: FamilyAssetViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.onScreenShown() }

    val context = LocalContext.current
    var showInfo by remember { mutableStateOf(false) }
    val preset = AllocationPlans.byId(AllocationPreference.presetId(context))
    val summary = state.summary
    val result = remember(summary, preset) { summary?.let { AllocationCalculator.compute(it, preset) } }

    androidx.compose.material3.Scaffold(
        containerColor = Color.Transparent,
        modifier = modifier,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 6.dp)
                    .height(44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = TextPrimary)
                }
                Text("资产配置方案", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = TextPrimary, maxLines = 1)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { showInfo = true }) {
                    Text("方案说明", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = TextSecondary)
                }
            }
            val error = state.errorMessage
            when {
                error != null && summary == null -> ErrorFull(error, onRetry = { vm.reload() })
                summary == null || result == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "base") { BaseCompareBar(preset = preset, base = result.base) }
                    item(key = "preset_title") { SectionLabel("方案选择") }
                    item(key = "presets") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(AllocationPlans.presets, key = { it.id }) { p ->
                                PresetCard(preset = p, selected = p.id == preset.id, onClick = { AllocationPreference.set(context, p.id) })
                            }
                        }
                    }
                    item(key = "compare_title") { SectionLabel("配置对标") }
                    item(key = "compare_note") {
                        Text(
                            text = if (result.isEmpty) {
                                "还没有可对标的资产"
                            } else {
                                "基于可配置资产 ${formatWan(result.base)}；已排除贵金属与负债"
                            },
                            fontSize = 11.sp,
                            color = TextTertiary,
                            modifier = Modifier.padding(horizontal = 2.dp, vertical = 0.dp),
                        )
                    }
                    items(result.rows, key = { it.bucket.name }) { row ->
                        AllocCompareCard(row = row, preset = preset)
                    }
                    if (result.advice.isNotEmpty()) {
                        item(key = "advice") { AdviceCard(advice = result.advice) }
                    }
                    item(key = "footnote") {
                        Text(
                            text = "模板只是参照系：不与具体产品挂钩，不预测收益，也不评价风险偏好对错。",
                            fontSize = 11.sp,
                            color = TextTertiary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            confirmButton = { TextButton(onClick = { showInfo = false }) { Text("知道了") } },
            title = { Text("方案说明", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "对标口径：把现有资产映射成三档——「现金」取现金类，「权益投资」取投资组合自动同步金额，「稳健固收」取固收类（定存 / 大额存单 / 债券 / 稳健理财）。",
                        fontSize = 12.5.sp,
                        color = TextSecondary,
                    )
                    Text(
                        "贵金属（黄金/白银，价格波动且不产生现金流）与负债不参与对标，先看能生息/能配置的那部分资产。",
                        fontSize = 12.5.sp,
                        color = TextSecondary,
                    )
                    Text(
                        "偏离容忍度 ±5 个百分点：在这个范围内视为达标。模板来自公开的经典配置框架，仅作参照，不构成投资建议。",
                        fontSize = 12.5.sp,
                        color = TextSecondary,
                    )
                }
            },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = TextPrimary,
        modifier = Modifier.padding(start = 2.dp, top = 6.dp),
    )
}

/** 顶部对照条：可配置资产 + 当前基准 */
@Composable
private fun BaseCompareBar(preset: AllocPreset, base: BigDecimal) {
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), corner = 16.dp, contentPadding = 12.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("可配置资产", fontSize = 10.5.sp, color = TextTertiary)
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (base.signum() > 0) formatWan(base) else "—",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                )
            }
            Box(Modifier.width(1.dp).height(26.dp).background(DividerColor))
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text("当前基准", fontSize = 10.5.sp, color = TextTertiary)
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "${preset.ageRange} · ${preset.style}",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 一个配置模板的卡片 */
@Composable
private fun PresetCard(preset: AllocPreset, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val dark = LocalAppColors.current.isDark
    Column(
        modifier = Modifier
            .width(150.dp)
            .clip(shape)
            // 深色模式：选中片用比卡片亮一档的深蓝灰，未选中用普通卡片底，别再用纯白
            .background(if (selected) ChipSelectedBg else GlassCard)
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = when {
                    selected -> PrimaryBlue.copy(alpha = if (dark) 0.35f else 0.5f)
                    else -> CardBorder
                },
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Text(
            text = preset.title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) TextPrimary else TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = preset.badge ?: preset.style,
            fontSize = 9.5.sp,
            color = if (selected) PrimaryBlue else TextTertiary,
            maxLines = 1,
        )
        Spacer(Modifier.height(7.dp))
        AllocBucket.entries.forEach { bucket ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(categoryColor(bucket.categoryKey)))
                Spacer(Modifier.width(5.dp))
                Text(bucket.short, fontSize = 10.5.sp, color = TextTertiary)
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${preset.target(bucket)}%",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) TextPrimary else TextSecondary,
                )
            }
        }
    }
}

/** 单档对标卡：当前 vs 目标 + 偏差条 + 一句说明 */
@Composable
private fun AllocCompareCard(row: AllocRow, preset: AllocPreset) {
    val accent = categoryColor(row.bucket.categoryKey)
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), corner = 18.dp, contentPadding = 12.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.width(7.dp))
            Text(row.bucket.label, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            GapChip(row)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "当前 ${row.currentPct.toPctText()}（${formatWan(row.currentCny)}） vs 目标 ${row.targetPct.toPctText()}（${formatWan(row.targetCny)}）",
            fontSize = 11.5.sp,
            color = TextSecondary,
            maxLines = 2,
        )
        Spacer(Modifier.height(7.dp))
        AllocationBar(currentPct = row.currentPct.toFloat(), targetPct = row.targetPct.toFloat(), accent = accent)
        Spacer(Modifier.height(7.dp))
        Text(
            text = rowHint(row, preset),
            fontSize = 11.sp,
            color = TextTertiary,
            maxLines = 2,
        )
    }
}

@Composable
private fun GapChip(row: AllocRow) {
    val (text, color) = when (row.state) {
        GapState.OVER -> "偏高 +${formatWan(row.gapCny.abs())}" to WarningYellow
        GapState.UNDER -> "缺口 -${formatWan(row.gapCny.abs())}" to UpRed
        GapState.ON_TARGET -> "基本达标" to LiveDot
    }
    val shape = RoundedCornerShape(50)
    Text(
        text = text,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Medium,
        color = color,
        maxLines = 1,
        modifier = Modifier
            .clip(shape)
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** 轨道 + 当前占比填充 + 目标刻度 */
@Composable
private fun AllocationBar(currentPct: Float, targetPct: Float, accent: Color) {
    val trackColor = TextSecondary.copy(alpha = 0.10f)
    val tickColor = TextPrimary.copy(alpha = 0.45f)
    androidx.compose.foundation.Canvas(
        Modifier
            .fillMaxWidth()
            .height(10.dp),
    ) {
        val barH = 3.dp.toPx()
        val cy = size.height / 2f
        val radius = CornerRadius(barH / 2f, barH / 2f)
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, cy - barH / 2f),
            size = Size(size.width, barH),
            cornerRadius = radius,
        )
        val fillW = size.width * (currentPct.coerceIn(0f, 100f) / 100f)
        if (fillW > 0.5f) {
            drawRoundRect(
                color = accent,
                topLeft = Offset(0f, cy - barH / 2f),
                size = Size(fillW, barH),
                cornerRadius = radius,
            )
        }
        // 目标刻度：一小段竖向墨线，超出/不足一眼可见
        val tx = (size.width * (targetPct.coerceIn(0f, 100f) / 100f)).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
        drawRoundRect(
            color = tickColor,
            topLeft = Offset(tx - 1.dp.toPx(), cy - 5.dp.toPx()),
            size = Size(2.dp.toPx(), 10.dp.toPx()),
            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
        )
    }
}

/** 调整方向卡 */
@Composable
private fun AdviceCard(advice: List<String>) {
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), corner = 18.dp, contentPadding = 12.dp) {
        Text("调整方向", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        Spacer(Modifier.height(8.dp))
        advice.forEachIndexed { index, line ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Box(
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(PrimaryBlue.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${index + 1}",
                        fontSize = 10.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PrimaryBlue,
                        textAlign = TextAlign.Center,
                        style = androidx.compose.ui.text.TextStyle(
                            platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                        ),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(line, fontSize = 12.sp, color = TextSecondary)
            }
        }
    }
}

private fun rowHint(row: AllocRow, preset: AllocPreset): String = when (row.state) {
    GapState.OVER -> when (row.bucket) {
        AllocBucket.CASH -> "活期储备过剩：留 3-6 个月支出即可，其余闲钱可分批分流到固收"
        AllocBucket.FIXED -> "固收仓位超过模板：久期或信用上偏保守，收益空间被压住"
        AllocBucket.EQUITY -> "权益仓位高于模板：波动会放大，留意这笔钱多久要用"
    }
    GapState.UNDER -> when (row.bucket) {
        AllocBucket.CASH -> "现金偏低：先补足 3-6 个月的应急金，再谈配置比例"
        AllocBucket.FIXED -> "缺少定存 / 大额存单 / 稳健理财这类防守仓位"
        AllocBucket.EQUITY -> "权益偏低：长期资金的比例可以再往上一点"
    }
    GapState.ON_TARGET -> "与「${preset.style}」的目标接近，保持现状即可"
}