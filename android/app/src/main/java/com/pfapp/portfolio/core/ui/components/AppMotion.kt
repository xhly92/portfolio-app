package com.pfapp.portfolio.core.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 应用内自绘动画（v1.36.11）。
 *
 * 为什么不用 tween / spring：Compose 的 AnimationSpec 会乘上系统的「动画程序时长缩放」
 * （`ANIMATOR_DURATION_SCALE`）。很多国产 ROM 默认把它按 0 处理（无障碍里的「移除动画」、
 * 省电模式，开发者选项里手动关掉也一样），此时所有 tween / spring 会在 0 毫秒内走完 ——
 * 用户看到的结果就是「点了直接硬切，什么动效都没有」，即使代码里明明写了动画。
 *
 * 这里的实现直接按帧推进（[withFrameNanos]），只读帧时间、不读系统时长缩放，
 * 因此无论系统怎么设置都会真实播放，时长由我们自己控制（100~220ms 一档）。
 */

/** 减速曲线：起手快、收尾慢，用于"内容落位"这类动作 */
fun easeOutCubic(t: Float): Float {
    val k = 1f - t
    return 1f - k * k * k
}

/** 带一点过冲的减速曲线（≈10%）：到位时轻轻弹一下，用于"这块浮起来"这类动作 */
fun easeOutBack(t: Float): Float {
    val c = 1.70158f
    val p = t - 1f
    return 1f + (c + 1f) * p * p * p + c * p * p
}

/**
 * 按帧推进的数值动画：`target` 变化时从当前值平滑过渡到 `target`。
 *
 * 返回的是 [State]，**请只在 `graphicsLayer {}` / `drawBehind {}` 等绘制阶段读取**，
 * 这样动画期间只重绘、不重组，也不会触发文本重新测量。
 */
@Composable
fun rememberFrameAnim(
    target: Float,
    durationMillis: Int,
    easing: (Float) -> Float = ::easeOutCubic,
): State<Float> {
    val state = remember { mutableFloatStateOf(target) }
    LaunchedEffect(target, durationMillis) {
        val from = state.floatValue
        if (from == target) return@LaunchedEffect
        if (durationMillis <= 0) {
            state.floatValue = target
            return@LaunchedEffect
        }
        var elapsedMs = 0f
        var lastFrame = 0L
        while (true) {
            val now = withFrameNanos { it }
            if (lastFrame == 0L) {
                lastFrame = now
                elapsedMs += 16f
            } else {
                // withFrameNanos 给的是纳秒时间戳，限制单步最大 32ms 避免掉帧时瞬间跳完
                elapsedMs += ((now - lastFrame) / 1_000_000f).coerceIn(1f, 32f)
                lastFrame = now
            }
            val k = (elapsedMs / durationMillis).coerceIn(0f, 1f)
            state.floatValue = from + (target - from) * easing(k)
            if (k >= 1f) break
        }
    }
    return state
}

/** 时长常量集中在这里，方便统一调节奏 */
object AppMotion {
    /** 页面进入：淡入 + 滑动/上浮落位 */
    const val PAGE_ENTER_MS = 220
    /** 底部 Tab 底座浮出 / 收回 */
    const val TAB_SELECT_MS = 220
    const val TAB_DESELECT_MS = 150
    /** 底部 Tab 按压反馈 */
    const val TAB_PRESS_MS = 85
    const val TAB_RELEASE_MS = 160
    /** 底部滑动胶囊弹簧参数（轻盈跟手 + 柔和落位回弹） */
    const val NAV_PILL_STIFFNESS = 420f
    const val NAV_PILL_DAMPING = 0.80f
    /** 底部 Tab 横向滑动切页时长 */
    const val TAB_SLIDE_MS = 220
}

/**
 * 按帧积分的二阶弹簧状态（同样通过 [withFrameNanos] 驱动，完全不受系统动画时长缩放影响）。
 * 同时暴露位置 [value] 与瞬时速度 [velocity]，供绘制阶段做滑动胶囊的液态拉伸与弹性落位。
 */
@Stable
class FrameSpringState(initialValue: Float) {
    var value: Float by mutableFloatStateOf(initialValue)
        internal set
    var velocity: Float by mutableFloatStateOf(0f)
        internal set

    fun snapTo(newValue: Float) {
        value = newValue
        velocity = 0f
    }
}

/**
 * 按帧推进的弹簧动画：当 [active] 为 true 且 [target] 变化时，以物理弹簧平滑追赶 [target]。
 * 外部拖拽时可传 `active = false` 并直接调用 [FrameSpringState.snapTo] 跟手定位，松手后恢复 `active = true` 自动弹性吸附。
 */
@Composable
fun rememberFrameSpring(
    target: Float,
    stiffness: Float = AppMotion.NAV_PILL_STIFFNESS,
    dampingRatio: Float = AppMotion.NAV_PILL_DAMPING,
    active: Boolean = true,
): FrameSpringState {
    val state = remember { FrameSpringState(target) }
    LaunchedEffect(target, active, stiffness, dampingRatio) {
        if (!active) return@LaunchedEffect
        val damping = 2f * dampingRatio * sqrt(stiffness)
        var lastFrame = 0L
        while (true) {
            val now = withFrameNanos { it }
            val dt = if (lastFrame == 0L) {
                lastFrame = now
                1f / 60f
            } else {
                val step = ((now - lastFrame) / 1_000_000_000f).coerceIn(0.001f, 0.032f)
                lastFrame = now
                step
            }
            val displacement = state.value - target
            val accel = -stiffness * displacement - damping * state.velocity
            val nextVel = state.velocity + accel * dt
            val nextVal = state.value + nextVel * dt
            if (abs(nextVal - target) < 0.0008f && abs(nextVel) < 0.008f) {
                state.value = target
                state.velocity = 0f
                break
            }
            state.value = nextVal
            state.velocity = nextVel
        }
    }
    return state
}

/**
 * 每次 [key] 变化就重新播一遍 0 → 1 的进入动画（按帧推进，不受系统动画时长缩放影响）。
 * 用于页面切换：`alpha = 0.55 + 0.45 * p`、`translationY = (1 - p) * 10dp`。
 * 同样只在绘制阶段读取。
 */
@Composable
fun rememberEnterProgress(key: Any?, durationMillis: Int): State<Float> {
    val state = remember { mutableFloatStateOf(1f) }
    LaunchedEffect(key) {
        state.floatValue = 0f
        if (durationMillis <= 0) {
            state.floatValue = 1f
            return@LaunchedEffect
        }
        var elapsedMs = 0f
        var lastFrame = 0L
        while (true) {
            val now = withFrameNanos { it }
            if (lastFrame == 0L) {
                lastFrame = now
                elapsedMs += 16f
            } else {
                elapsedMs += ((now - lastFrame) / 1_000_000f).coerceIn(1f, 32f)
                lastFrame = now
            }
            val k = (elapsedMs / durationMillis).coerceIn(0f, 1f)
            state.floatValue = easeOutCubic(k)
            if (k >= 1f) break
        }
    }
    return state
}