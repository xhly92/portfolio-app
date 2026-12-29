package com.pfapp.portfolio.core.ui.components

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pfapp.portfolio.core.ui.theme.AppColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.flow.collectLatest

/**
 * v1.19.0 动态边缘玻璃（纯白 Coolapk 风格）运行时：
 * - 卡片 / Dock 主体都是纯白，玻璃质感只做在**边缘**：内圈细高光 + 冷色折射细线 + 极淡厚度影
 * - 镜面反光方向跟随设备重力感应（[rememberDeviceTilt]）实时漂移
 * - 列表滑动时边缘「迎光」：受光侧偏移，迎向滚动方向的那条边泛起冷色高光带（[GlassScrollState] + [GlassScrollTracker]）
 * - 按下时以触点为中心晕开很淡的液滴光斑，卡片带轻微果冻回弹
 *
 * 所有逐帧数值都只在绘制阶段（graphicsLayer / drawBehind）读取，不触发重组。
 */
@Stable
internal class LiquidTouchState {
    var pressed: Boolean by mutableStateOf(false)
    var position: Offset by mutableStateOf(Offset.Zero)
}

/**
 * 全局滚动速度（px/frame，正 = 内容向上滚 / 手指上滑）。
 * 由当前可见的 [GlassScrollTracker] 写入；所有玻璃卡片与底部 Dock 在绘制阶段读取。
 */
@Stable
class GlassScrollState {
    var velocity: Float by mutableFloatStateOf(0f)
        private set

    /** 列表是否正在惯性/手指滚动中：用于滚动期间暂停实时背景模糊，停止后恢复 */
    var isScrolling: Boolean by mutableStateOf(false)
        private set

    fun updateScrolling(active: Boolean) {
        if (isScrolling != active) isScrolling = active
    }

    fun onFrame(deltaPx: Float) {
        val d = deltaPx.coerceIn(-180f, 180f)
        val cur = velocity
        val next = when {
            d != 0f -> cur + (d - cur) * 0.45f
            cur != 0f -> cur * 0.78f
            else -> 0f
        }
        // 量化到 1px/帧：低速滚动时速度变化不足 1px 就不写 State，避免全屏所有玻璃高频重绘
        val quantized = if (abs(next) < 0.5f) 0f else kotlin.math.round(next)
        if (quantized != cur) velocity = quantized
    }

    fun reset() {
        velocity = 0f
        updateScrolling(false)
    }
}

val LocalGlassScrollState = staticCompositionLocalOf { GlassScrollState() }

/**
 * 把 LazyColumn 的滚动状态同步给 [LocalGlassScrollState]。
 * v1.48.6：采样频率从 ~20Hz 降到 ~10Hz（每 96ms 汇总一次位移并写入），滚动迎光仍然可见，
 * 但所有玻璃卡片与底部 Dock 因速度变化触发的重绘次数再减半；滚动停止立即复位。
 */
@Composable
fun GlassScrollTracker(
    listState: LazyListState,
    scrollState: GlassScrollState = LocalGlassScrollState.current,
) {
    LaunchedEffect(listState, scrollState) {
        snapshotFlow { listState.isScrollInProgress }.collectLatest { scrolling ->
            if (!scrolling) {
                scrollState.reset()
                return@collectLatest
            }
            scrollState.updateScrolling(true)
            var lastIndex = listState.firstVisibleItemIndex
            var lastOffset = listState.firstVisibleItemScrollOffset
            var acc = 0f
            var frames = 0
            var lastEmit = 0L
            while (true) {
                withFrameNanos { now ->
                    val idx = listState.firstVisibleItemIndex
                    val off = listState.firstVisibleItemScrollOffset
                    if (idx == lastIndex) {
                        // 手指上滑 → offset 增大 → 内容向上滚，取正
                        acc += (lastOffset - off).toFloat()
                        frames++
                        lastOffset = off
                    } else {
                        // 首个可见 item 切换时 offset 会重置，丢弃这一小段位移避免尖峰
                        lastIndex = idx
                        lastOffset = off
                    }
                    if (frames > 0 && (lastEmit == 0L || now - lastEmit >= 96_000_000L)) {
                        scrollState.onFrame(acc / frames)
                        acc = 0f
                        frames = 0
                        lastEmit = now
                    }
                }
            }
        }
    }
    DisposableEffect(scrollState) {
        onDispose { scrollState.reset() }
    }
}

/** 普通可滚动 Column（verticalScroll）的滚动状态跟踪：只同步是否滚动与滚动速度，供 Haze 降级与 Dock 迎光使用 */
@Composable
fun GlassScrollTracker(
    scrollState: ScrollState,
    glassScrollState: GlassScrollState = LocalGlassScrollState.current,
) {
    LaunchedEffect(scrollState, glassScrollState) {
        snapshotFlow { scrollState.isScrollInProgress }.collectLatest { scrolling ->
            if (!scrolling) {
                glassScrollState.reset()
                return@collectLatest
            }
            glassScrollState.updateScrolling(true)
            var lastVal = scrollState.value
            var acc = 0f
            var frames = 0
            var lastEmit = 0L
            while (true) {
                withFrameNanos { now ->
                    val v = scrollState.value
                    acc += (lastVal - v).toFloat()
                    lastVal = v
                    frames++
                    if (lastEmit == 0L || now - lastEmit >= 96_000_000L) {
                        glassScrollState.onFrame(acc / frames)
                        acc = 0f
                        frames = 0
                        lastEmit = now
                    }
                }
            }
        }
    }
    DisposableEffect(glassScrollState) {
        onDispose { glassScrollState.reset() }
    }
}

/** 一次液态玻璃卡片的动态驱动（touch + 倾斜 + 按压弹簧） */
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
    // v1.48.10：按压态不再用 animateFloatAsState（弹簧动画）——手指刚按下、还没判定是点击还是滑动时
// 就会触发整张卡片重组并启动弹簧动画，慢帧日志里每次起滑都有 anim=6~10ms 的尖峰。
// 改为 derivedStateOf 只在绘制阶段读取 pressed：按下立即显示压暗反馈，起滑取消只重绘一次，不重组、不起动画。
    val press: State<Float> = remember(trackTouch, touch) {
        derivedStateOf { if (trackTouch && touch.pressed) 1f else 0f }
    }
    return remember(touch, tilt, press) {
        LiquidGlassDynamics(touch = touch, tilt = tilt, press = press)
    }
}

/**
 * 全局共享的设备倾斜传感器：全 App 只注册一个加速度计监听（以前每张玻璃卡各注册一个，
 * 滚动和切页时反复注册/注销 + 每个传感器事件触发所有卡片重绘，造成明显卡顿）。
 * 25Hz 采样 + 0.008 死区：静止时几乎不触发重绘，倾斜时才驱动镜面反光漂移。
 */
private object SharedDeviceTilt {
    val state: MutableState<Offset> = mutableStateOf(Offset.Zero)
    private var refCount = 0
    private var manager: SensorManager? = null
    private var listener: SensorEventListener? = null
    private var sx = 0f
    private var sy = 0f
    private var lastEmit = 0L

    fun acquire(context: Context) {
        refCount++
        if (refCount > 1 || listener != null) return
        val mgr = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val sensor = mgr.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val l = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.size < 3) return
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastEmit < 40L) return
                lastEmit = now
                // 竖屏握持：ax≈0，ay≈+9.3（重力反作用力）；左右 / 前后倾斜映射到 [-1,1]
                val tx = (-event.values[0] / 9.81f).coerceIn(-1f, 1f)
                val ty = ((event.values[1] - 9.0f) / 9.81f).coerceIn(-1f, 1f)
                sx += (tx - sx) * 0.16f
                sy += (ty - sy) * 0.16f
                val cur = state.value
                if (abs(sx - cur.x) > 0.008f || abs(sy - cur.y) > 0.008f) {
                    state.value = Offset(sx, sy)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (runCatching { mgr.registerListener(l, sensor, SensorManager.SENSOR_DELAY_UI) }.getOrDefault(false)) {
            manager = mgr
            listener = l
        }
    }

    fun release() {
        refCount--
        if (refCount <= 0) {
            refCount = 0
            listener?.let { manager?.unregisterListener(it) }
            listener = null
            manager = null
        }
    }
}

/** 设备倾斜量：v1.20.0 起不再注册加速度计传感器，恒为 0（去掉每张卡片随传感器事件重绘的开销） */
@Composable
fun rememberDeviceTilt(smooth: Float = 0.16f): State<Offset> {
    return remember { mutableStateOf(Offset.Zero) }
}

/** 触点追踪：不消费任何事件（clickable / 滚动照常工作），只把按下位置与按压状态写进 [LiquidTouchState] */
internal fun Modifier.liquidTouch(state: LiquidTouchState): Modifier = this.pointerInput(state) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        state.pressed = true
        state.position = down.position
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            // 手指移动超过触摸阈值说明是列表滚动而不是点击：立刻取消按压态，
            // 不再逐帧写触点位置，避免滚动过程中触发卡片按压弹簧动画与重绘
            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                break
            }
            state.position = change.position
        }
        state.pressed = false
    }
}

/**
 * 纯白风格下的「边缘玻璃」叠层（画在白色卡片底之上、内容之下）：
 * 1) 极淡厚度影：背光侧边缘一丝冷灰内阴影（仅贴边，不压暗卡面；滚动时略加深）
 * 2) 边缘折射：贴边三层细内反射（2.2 / 1.1dp，亮白 → 冷蓝 → 淡紫 → 品牌绿微色散）+ 0.6dp 锐利镜面边
 * 3) 滑动「迎光」：内容滑过时，迎向滚动方向的边泛起一条窄冷色高光带（速度驱动，停下即消失）
 * 4) 触点「液滴」：按下时以触点晕开很淡的白色 + 品牌绿光斑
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

    val corner = CornerRadius(cornerRadiusPx, cornerRadiusPx)
    val center = Offset(w / 2f, h / 2f)
    // 滚动归一化速度：[-1,1]，正 = 内容向上滑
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
    drawRoundRect(
        brush = Brush.linearGradient(
            0f to Color.Transparent,
            0.70f to Color.Transparent,
            1f to shadowColor.copy(alpha = shadowAlpha.coerceAtMost(0.6f)),
            start = brightSide,
            end = darkSide,
        ),
        cornerRadius = corner,
    )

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
    // 由外向内衰减的细反射层
    val bloomWidths = floatArrayOf(2.2.dp.toPx(), 1.1.dp.toPx())
    val bloomAlphas = floatArrayOf(0.22f, 0.42f)
    bloomWidths.forEachIndexed { index, bw ->
        if (w > bw + 1f && h > bw + 1f && cornerRadiusPx > 0f) {
            val inset = bw / 2f
            val innerCorner = CornerRadius(
                (cornerRadiusPx - inset).coerceAtLeast(0f),
                (cornerRadiusPx - inset).coerceAtLeast(0f),
            )
            drawRoundRect(
                brush = rimBrush(bloomAlphas[index]),
                topLeft = Offset(inset, inset),
                size = Size(w - bw, h - bw),
                cornerRadius = innerCorner,
                style = Stroke(width = bw),
            )
        }
    }
    // 0.6dp 锐利镜面边
    val edge = 0.6.dp.toPx()
    drawRoundRect(
        brush = rimBrush(1f),
        topLeft = Offset(edge / 2f, edge / 2f),
        size = Size(w - edge, h - edge),
        cornerRadius = CornerRadius((cornerRadiusPx - edge / 2f).coerceAtLeast(0f), (cornerRadiusPx - edge / 2f).coerceAtLeast(0f)),
        style = Stroke(width = edge),
    )

    // 3) 滑动「迎光」：滑过时迎向滚动方向的边泛起冷色/淡绿高光带（白底上清晰可见，停下即消失）
    if (sAbs > 0.02f) {
        val bandColor = colors.rimCyan
        val bandAlpha = (0.26f * sAbs * strength).coerceAtMost(0.55f)
        val bandH = (h * 0.38f).coerceAtMost(28.dp.toPx()).coerceAtLeast(1f)
        if (scrollNorm > 0f) {
            // 内容向上滑 → 上边缘（迎风面）迎光
            drawRect(
                brush = Brush.verticalGradient(
                    0f to bandColor.copy(alpha = bandAlpha),
                    0.35f to bandColor.copy(alpha = bandAlpha * 0.30f),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = bandH,
                ),
                topLeft = Offset(0f, 0f),
                size = Size(w, bandH),
            )
        } else {
            // 内容向下滑 → 下边缘迎光
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.65f to bandColor.copy(alpha = bandAlpha * 0.30f),
                    1f to bandColor.copy(alpha = bandAlpha),
                    startY = h - bandH,
                    endY = h,
                ),
                topLeft = Offset(0f, h - bandH),
                size = Size(w, bandH),
            )
        }
    }

    // 4) 按压反馈：整卡铺满到边缘（由外层 clip(shape) 裁成圆角）——一层极淡的冷灰压暗 + 顶部高光，
    //    再叠加触点向外扩散的液滴光斑（半径覆盖整卡），点击时看到整个卡片都「按下去」
    if (touch != null && press > 0.01f) {
        if (dark) {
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