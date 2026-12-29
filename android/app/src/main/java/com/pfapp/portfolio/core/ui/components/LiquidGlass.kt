package com.pfapp.portfolio.core.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.pfapp.portfolio.core.ui.theme.AppColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * v1.19.0 动态边缘玻璃（纯白 Coolapk 风格）运行时：
 * - 卡片 / Dock 主体都是纯白，玻璃质感只做在**边缘**：内圈细高光 + 冷色折射细线 + 极淡厚度影
 * - 按下时以触点为中心晕开很淡的液滴光斑
 *
 * v1.48.12：滚动速度（GlassScrollTracker / GlassScrollState）与滑动迎光整体移除——全局已无人读取，
 * 滚动期间不再有任何每帧轮询协程；卡片叠层改由 drawWithCache 缓存渐变与几何（见 [buildLiquidGlassPaint]）。
 * 所有逐帧数值都只在绘制阶段（graphicsLayer / drawOnDraw）读取，不触发重组。
 */
@Stable
internal class LiquidTouchState {
    var pressed: Boolean by mutableStateOf(false)
    var position: Offset by mutableStateOf(Offset.Zero)
}

/** 一次液态玻璃卡片的动态驱动（touch + 倾斜 + 按压） */
@Stable
internal class LiquidGlassDynamics(
    val touch: LiquidTouchState,
    val tilt: State<Offset>,
    val press: State<Float>,
)

@Composable
internal fun rememberLiquidGlassDynamics(trackTouch: Boolean): LiquidGlassDynamics {
    val touch = remember { LiquidTouchState() }
    val tilt = rememberDeviceTilt()
    // 按压态只走 derivedStateOf 在绘制阶段读取 pressed：按下立即显示压暗反馈，起滑取消只重绘一次，不重组、不起动画。
    val press: State<Float> = remember(trackTouch, touch) {
        derivedStateOf { if (trackTouch && touch.pressed) 1f else 0f }
    }
    return remember(touch, tilt, press) {
        LiquidGlassDynamics(touch = touch, tilt = tilt, press = press)
    }
}

/** 设备倾斜量：v1.20.0 起不再注册加速度计传感器，恒为 0（去掉每张卡片随传感器事件重绘的开销） */
@Composable
fun rememberDeviceTilt(smooth: Float = 0.16f): State<Offset> {
    return remember { mutableStateOf(Offset.Zero) }
}

/**
 * 触点追踪：不消费任何事件（clickable / 滚动照常工作），只把按下位置与按压状态写进 [LiquidTouchState]。
 *
 * v1.48.12：手指落到卡片上后先等约 80ms（接近系统点击超时），期间仍停在原地且未超过 touchSlop 才进入按压态；
 * 快速起滑（按下即滑）完全不会触发卡片重绘，也不再在 ACTION_MOVE 阶段逐帧写触点位置。
 */
internal fun Modifier.liquidTouch(state: LiquidTouchState): Modifier = this.pointerInput(state) {
    val slop = viewConfiguration.touchSlop
    val pointerScope = this
    coroutineScope {
        val scope = this
        pointerScope.awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var active = false
            var canceled = false
            val pressJob = scope.launch {
                delay(80L)
                if (!canceled) {
                    active = true
                    state.position = down.position
                    state.pressed = true
                }
            }
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    if ((change.position - down.position).getDistance() > slop) break
                    if (active) state.position = change.position
                }
            } finally {
                canceled = true
                pressJob.cancel()
                if (active) state.pressed = false
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 边缘玻璃叠层（可缓存的绘制数据）
// ---------------------------------------------------------------------------

/** 一条圆角描边层（Brush / 位置 / 宽度全部预计算） */
internal class GlassStrokeLayer(
    val brush: Brush,
    val width: Float,
    val topLeft: Offset,
    val size: Size,
    val corner: CornerRadius,
)

/** 预先算好的边缘玻璃绘制数据：尺寸 / 主题色不变时由 drawWithCache 复用，每帧只回放绘制指令 */
internal class LiquidGlassPaint(
    val colors: AppColors,
    val w: Float,
    val h: Float,
    val dark: Boolean,
    val strength: Float,
    val corner: CornerRadius,
    /** 整卡渐变厚度影；浅色普通卡不画（几乎不可见却要整卡填充一遍），为 null 表示跳过 */
    val shadowBrush: Brush?,
    val bloomLayers: List<GlassStrokeLayer>,
    /** 0.6dp 镜面边；卡片外层已有 .border 边线时可关掉，为 null 表示跳过 */
    val edgeLayer: GlassStrokeLayer?,
)

/**
 * 构建 [LiquidGlassPaint]：把渐变方向、5 段色标、圆角与描边几何一次算好。
 * 需在 Density 作用域（DrawScope / CacheDrawScope）里调用。
 */
internal fun Density.buildLiquidGlassPaint(
    colors: AppColors,
    w: Float,
    h: Float,
    cornerRadiusPx: Float,
    strength: Float,
    tilt: Offset = Offset.Zero,
    scrollVelocity: Float = 0f,
    /** 是否绘制 2.2dp / 1.1dp 两层外圈柔光（仅 Hero 卡保留；普通卡片只留 0.6dp 镜面边） */
    includeBloom: Boolean = true,
    /** 是否绘制整卡渐变厚度影（浅色普通卡可关） */
    includeShadow: Boolean = true,
    /** 是否绘制 0.6dp 镜面边（外层已有 .border 时可关） */
    includeEdge: Boolean = true,
): LiquidGlassPaint {
    val corner = CornerRadius(cornerRadiusPx, cornerRadiusPx)
    val center = Offset(w / 2f, h / 2f)
    val scrollNorm = (scrollVelocity / 26f).coerceIn(-1f, 1f)
    val sAbs = abs(scrollNorm)

    // 光线方向：默认左上打光，随设备倾斜与滚动方向漂移
    var lx = -0.42f + tilt.x * 0.9f
    var ly = -0.66f + (tilt.y - scrollNorm * 0.45f) * 0.9f
    val len = sqrt(lx * lx + ly * ly).coerceAtLeast(0.05f)
    lx /= len
    ly /= len
    val reach = sqrt(w * w + h * h) / 2f
    val brightSide = Offset(center.x + lx * reach, center.y + ly * reach)
    val darkSide = Offset(center.x - lx * reach, center.y - ly * reach)

    val dark = colors.isDark

    // 1) 玻璃厚度影：只在背光侧边缘留一丝内阴影（浅色用冷灰，深色用黑色）
    val shadowColor = if (dark) Color.Black else Color(0xFF0F172A)
    val shadowAlpha = (if (dark) 0.34f + 0.10f * sAbs else 0.045f + 0.03f * sAbs) * strength
    val shadowBrush: Brush? = if (includeShadow) {
        Brush.linearGradient(
            0f to Color.Transparent,
            0.70f to Color.Transparent,
            1f to shadowColor.copy(alpha = shadowAlpha.coerceAtMost(0.6f)),
            start = brightSide,
            end = darkSide,
        )
    } else {
        null
    }

    // 2) 边缘折射：亮白高光 → 冷蓝 → 淡紫 → 品牌绿微色散（深色模式高光减弱，避免发灰）
    val rimTopAlpha = if (dark) 0.42f else 1.0f
    fun rimBrush(alphaScale: Float): Brush {
        fun a(base: Float): Float = (base * alphaScale * strength).coerceIn(0f, 1f)
        return Brush.linearGradient(
            0f to Color.White.copy(alpha = a(rimTopAlpha)),
            0.16f to Color.White.copy(alpha = a(0.42f * rimTopAlpha)),
            0.44f to Color.Transparent,
            0.74f to colors.rimCyan.copy(alpha = a(0.45f)),
            0.90f to Color(0xFFC084FC).copy(alpha = a(0.14f)),
            1f to colors.rimCyan.copy(alpha = a(0.22f)),
            start = brightSide,
            end = darkSide,
        )
    }

    val bloom = ArrayList<GlassStrokeLayer>(2)
    if (includeBloom) {
        val bloomWidths = floatArrayOf(2.2.dp.toPx(), 1.1.dp.toPx())
        val bloomAlphas = floatArrayOf(0.22f, 0.42f)
        bloomWidths.forEachIndexed { index, bw ->
            if (w > bw + 1f && h > bw + 1f && cornerRadiusPx > 0f) {
                val inset = bw / 2f
                val inner = (cornerRadiusPx - inset).coerceAtLeast(0f)
                bloom += GlassStrokeLayer(
                    brush = rimBrush(bloomAlphas[index]),
                    width = bw,
                    topLeft = Offset(inset, inset),
                    size = Size(w - bw, h - bw),
                    corner = CornerRadius(inner, inner),
                )
            }
        }
    }

    // 0.6dp 锐利镜面边
    val edge = 0.6.dp.toPx()
    val edgeCorner = (cornerRadiusPx - edge / 2f).coerceAtLeast(0f)
    val edgeLayer: GlassStrokeLayer? = if (includeEdge) {
        GlassStrokeLayer(
            brush = rimBrush(1f),
            width = edge,
            topLeft = Offset(edge / 2f, edge / 2f),
            size = Size(w - edge, h - edge),
            corner = CornerRadius(edgeCorner, edgeCorner),
        )
    } else {
        null
    }

    return LiquidGlassPaint(
        colors = colors,
        w = w,
        h = h,
        dark = dark,
        strength = strength,
        corner = corner,
        shadowBrush = shadowBrush,
        bloomLayers = bloom,
        edgeLayer = edgeLayer,
    )
}

/** 回放 [LiquidGlassPaint] 的静态部分 + 按压反馈（只在绘制阶段调用，press / touch 为实时值） */
internal fun DrawScope.drawLiquidGlassPaint(
    paint: LiquidGlassPaint,
    press: Float,
    touch: Offset?,
) {
    val w = paint.w
    val h = paint.h
    if (w <= 1f || h <= 1f || paint.strength <= 0f) return

    // 1) 厚度影（按需）
    paint.shadowBrush?.let { brush ->
        drawRoundRect(brush = brush, cornerRadius = paint.corner)
    }

    // 2) 外圈柔光 + 0.6dp 锐利镜面边
    paint.bloomLayers.forEach { layer ->
        drawRoundRect(
            brush = layer.brush,
            topLeft = layer.topLeft,
            size = layer.size,
            cornerRadius = layer.corner,
            style = Stroke(width = layer.width),
        )
    }
    val edge = paint.edgeLayer
    if (edge != null) {
        drawRoundRect(
            brush = edge.brush,
            topLeft = edge.topLeft,
            size = edge.size,
            cornerRadius = edge.corner,
            style = Stroke(width = edge.width),
        )
    }

    // 3) 按压反馈：整卡铺满到边缘（由外层 clip(shape) 裁成圆角）——一层极淡的冷灰压暗 + 顶部高光，
    //    再叠加触点向外扩散的液滴光斑（半径覆盖整卡），点击时看到整个卡片都「按下去」
    if (touch != null && press > 0.01f) {
        val colors = paint.colors
        if (paint.dark) {
            drawRect(color = Color.Black.copy(alpha = 0.16f * press))
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.08f * press),
                    0.55f to Color.White.copy(alpha = 0.03f * press),
                    1f to Color.Transparent,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.14f * press),
                    0.55f to colors.rimCyan.copy(alpha = 0.05f * press),
                    1f to colors.rimCyan.copy(alpha = 0.01f * press),
                    center = touch,
                    radius = max(w, h) * 0.95f,
                ),
            )
        } else {
            drawRect(color = Color(0xFF0F172A).copy(alpha = 0.030f * press))
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.34f * press),
                    0.55f to Color.White.copy(alpha = 0.10f * press),
                    1f to Color.Transparent,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.42f * press),
                    0.55f to colors.rimCyan.copy(alpha = 0.08f * press),
                    1f to colors.rimCyan.copy(alpha = 0.02f * press),
                    center = touch,
                    radius = max(w, h) * 0.95f,
                ),
            )
        }
    }
}

/**
 * 纯白风格下的「边缘玻璃」叠层（画在白色卡片底之上、内容之下）：
 * 1) 极淡厚度影：背光侧边缘一丝冷灰内阴影（仅贴边，不压暗卡面）
 * 2) 边缘折射：贴边三层细内反射（2.2 / 1.1dp，亮白 → 冷蓝 → 淡紫 → 品牌绿微色散）+ 0.6dp 锐利镜面边
 * 3) 滑动「迎光」：v1.48.12 起全局传入 0（已无调用方读取滚动速度），保留参数只为兼容少量自绘表面
 * 4) 触点「液滴」：按下时以触点晕开很淡的白色 + 品牌绿光斑
 *
 * 一次性绘制（非缓存）路径：给按钮 / 胶囊 / Dock 等不频繁重绘的表面使用；
 * 列表里的玻璃卡片请用 [buildLiquidGlassPaint] + [drawLiquidGlassPaint] 配合 drawWithCache。
 */
internal fun DrawScope.drawLiquidGlassOverlay(
    colors: AppColors,
    cornerRadiusPx: Float,
    press: Float,
    touch: Offset?,
    tilt: Offset,
    scrollVelocity: Float = 0f,
    strength: Float = 1f,
) {
    val w = size.width
    val h = size.height
    if (w <= 1f || h <= 1f || strength <= 0f) return
    val paint = buildLiquidGlassPaint(
        colors = colors,
        w = w,
        h = h,
        cornerRadiusPx = cornerRadiusPx,
        strength = strength,
        tilt = tilt,
        scrollVelocity = scrollVelocity,
        includeBloom = true,
    )
    drawLiquidGlassPaint(paint = paint, press = press, touch = touch)
}