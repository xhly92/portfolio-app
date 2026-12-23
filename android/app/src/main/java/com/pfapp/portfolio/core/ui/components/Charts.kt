package com.pfapp.portfolio.core.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.theme.ChartPalette
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.domain.model.AllocationSlice
import kotlin.math.max

/**
 * 自绘环形图：按 value 归一（权重合计可能 99.99~100.01，不能用 weight 画弧）。
 * Double 仅用于计算画弧角度，不参与任何金额展示。
 */
@Composable
fun DonutChart(
    slices: List<AllocationSlice>,
    centerTitle: String,
    centerValue: String,
    modifier: Modifier = Modifier,
    diameter: Dp = 190.dp,
    ringWidth: Dp = 24.dp,
) {
    val total = slices.sumOf { it.value.toDouble() }
    val emptyRingColor = DividerColor
    val singleSliceColor = ChartPalette[0]
    Box(modifier = modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(diameter)) {
            val ring = ringWidth.toPx()
            val inset = ring / 2f
            val arcSize = Size(size.width - ring, size.height - ring)
            val topLeft = Offset(inset, inset)
            if (total <= 0.0) {
                drawArc(
                    color = emptyRingColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = ring),
                )
            } else if (slices.size == 1) {
                drawArc(
                    color = singleSliceColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = ring),
                )
            } else {
                var start = -90f
                slices.forEachIndexed { index, slice ->
                    val sweep = (slice.value.toDouble() / total * 360.0).toFloat()
                    if (sweep > 0f) {
                        val gap = 1.5f
                        drawArc(
                            color = ChartPalette[index % ChartPalette.size],
                            startAngle = start + gap / 2,
                            sweepAngle = max(0f, sweep - gap),
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = ring, cap = StrokeCap.Butt),
                        )
                    }
                    start += sweep
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(centerTitle, fontSize = 12.sp, color = TextSecondary)
            Spacer(Modifier.size(2.dp))
            Text(
                text = centerValue,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
            )
        }
    }
}

/** 环形图下方的图例列表：色点 + 名称 + 占比 + 市值 */
@Composable
fun AllocationLegend(slices: List<AllocationSlice>, currency: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        slices.forEachIndexed { index, slice ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(RoundedCornerShape(50))
                        .background(ChartPalette[index % ChartPalette.size]),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = slice.label,
                    fontSize = 14.sp,
                    color = TextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = MoneyFormatter.formatPct(slice.weight),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = MoneyFormatter.formatWithSymbol(slice.value, currency),
                    fontSize = 13.sp,
                    color = TextSecondary,
                )
            }
        }
    }
}