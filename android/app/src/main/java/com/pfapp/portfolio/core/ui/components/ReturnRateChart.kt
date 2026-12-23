package com.pfapp.portfolio.core.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.LocalPnlColors
import com.pfapp.portfolio.core.ui.theme.SurfaceWhite
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.domain.model.PerformancePoint
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 收益率折线图（纵轴 = 相对持仓成本价的累计收益率 %，0% = 持平成本）。
 * 点按折线上的位置显示该点日期/时间、收益率与组合市值；再点一次取消选中。
 */
@Composable
fun ReturnRateChart(
    points: List<PerformancePoint>,
    currency: String,
    modifier: Modifier = Modifier,
) {
    if (points.isEmpty()) return
    var selectedIndex by remember(points) { mutableStateOf<Int?>(null) }
    val values = remember(points) { points.map { it.returnPct.toDouble() } }
    val lastRet = points.last().returnPct
    val lineColor = LocalPnlColors.current.colorFor(lastRet)
    val gridColor = DividerColor
    val zeroLineColor = TextTertiary
    val pointRingColor = SurfaceWhite

    Column(modifier = modifier.fillMaxWidth()) {
        val idx = selectedIndex
        val infoText = if (idx != null && idx in points.indices) {
            val p = points[idx]
            "${p.label}   ${MoneyFormatter.formatPct(p.returnPct, signed = true)}   ${MoneyFormatter.formatWithSymbol(p.value, currency)}"
        } else {
            "最新 ${MoneyFormatter.formatPct(lastRet, signed = true)}   市值 ${MoneyFormatter.formatWithSymbol(points.last().value, currency)}"
        }
        Text(
            text = infoText,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Box(modifier = Modifier.fillMaxWidth().height(140.dp)) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(points) {
                        detectTapGestures { offset ->
                            val n = points.size
                            if (n == 0) return@detectTapGestures
                            val hit = if (n == 1) 0 else ((offset.x / size.width.toFloat()) * (n - 1)).roundToInt().coerceIn(0, n - 1)
                            selectedIndex = if (selectedIndex == hit) null else hit
                        }
                    },
            ) {
                val n = points.size
                val w = size.width
                val h = size.height
                val top = 12.dp.toPx()
                val bottom = 12.dp.toPx()
                val maxV = max(values.maxOrNull() ?: 0.0, 0.0)
                val minV = min(values.minOrNull() ?: 0.0, 0.0)
                val span = (maxV - minV).takeIf { it > 0.0 } ?: 1.0

                fun xAt(i: Int): Float = if (n == 1) w / 2f else i * w / (n - 1)
                fun yAt(v: Double): Float = (top + (1.0 - (v - minV) / span) * (h - top - bottom)).toFloat()

                for (k in 0..2) {
                    val gy = top + (h - top - bottom) * k / 2f
                    drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1.dp.toPx())
                }
                // 0% 基准线（成本线：持平持仓成本）
                drawLine(
                    color = zeroLineColor,
                    start = Offset(0f, yAt(0.0)),
                    end = Offset(w, yAt(0.0)),
                    strokeWidth = 1.dp.toPx(),
                )

                if (n == 1) {
                    drawCircle(lineColor, radius = 5.dp.toPx(), center = Offset(xAt(0), yAt(values[0])))
                } else {
                    val linePath = Path()
                    values.forEachIndexed { i, v ->
                        if (i == 0) linePath.moveTo(xAt(i), yAt(v)) else linePath.lineTo(xAt(i), yAt(v))
                    }
                    val fillPath = Path().apply {
                        addPath(linePath)
                        lineTo(xAt(n - 1), h)
                        lineTo(xAt(0), h)
                        close()
                    }
                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(lineColor.copy(alpha = 0.20f), Color.Transparent),
                            startY = top,
                            endY = h,
                        ),
                    )
                    drawPath(
                        path = linePath,
                        color = lineColor,
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    val sel = selectedIndex
                    if (sel != null && sel in values.indices) {
                        val c = Offset(xAt(sel), yAt(values[sel]))
                        drawCircle(pointRingColor, radius = 5.5.dp.toPx(), center = c)
                        drawCircle(lineColor, radius = 4.dp.toPx(), center = c)
                    }
                }
            }
            Text(
                text = "最高 ${MoneyFormatter.formatPct(points.maxOf { it.returnPct }, signed = true)}",
                fontSize = 10.sp,
                color = TextTertiary,
                modifier = Modifier.align(Alignment.TopStart),
            )
            Text(
                text = "最低 ${MoneyFormatter.formatPct(points.minOf { it.returnPct }, signed = true)}",
                fontSize = 10.sp,
                color = TextTertiary,
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(points.first().label, fontSize = 11.sp, color = TextTertiary)
            if (points.size > 1) Text(points.last().label, fontSize = 11.sp, color = TextTertiary)
        }
    }
}