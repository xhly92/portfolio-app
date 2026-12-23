package com.pfapp.portfolio.core.ui.components

import android.os.Build
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pfapp.portfolio.core.ui.theme.BrandDeep
import com.pfapp.portfolio.core.ui.theme.BrandSky
import com.pfapp.portfolio.core.ui.theme.GlassCard
import com.pfapp.portfolio.core.ui.theme.GlassDock
import com.pfapp.portfolio.core.ui.theme.GlassHeroBottom
import com.pfapp.portfolio.core.ui.theme.GlassHeroTop
import com.pfapp.portfolio.core.ui.theme.LocalAppColors
import com.pfapp.portfolio.core.ui.theme.LocalChartColors
import com.pfapp.portfolio.core.ui.theme.NavInactive
import com.pfapp.portfolio.core.ui.theme.RimCyan
import com.pfapp.portfolio.core.ui.theme.RimHighlight
import com.pfapp.portfolio.core.ui.theme.RimSubtle
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import kotlin.math.abs

/**
 * v1.18.0 / v1.18.1 Obsidian Glass 共享视觉组件（docs/design/README_AI_HANDOFF.md）：
 * - [AmbientAuroraBackground]：根级深黑曜石底 + 缓慢漂移的极光光晕（同时是 Haze 的 blur source）
 * - [LiquidGlassCard]：动态液态玻璃卡片（Hero / 普通两套）：Haze 实时背景模糊 + 镜面反光随重力感应漂移 +
 *   流动扫光高光 + 按压果冻回弹 / 触点液滴光晕（iOS 26 Liquid Glass 质感），低版本自动降级为半透明渐变
 * - [FloatingGlassBottomNav]：悬浮胶囊玻璃 Dock，激活胶囊带弹簧滑动
 *
 * 根布局（AppNavHost）用 `Modifier.haze(hazeState)` 标记背景，并通过 [LocalHazeState] 下发同一个
 * HazeState；所有玻璃组件都从这里取，保证 Haze 的 source / child 不互为祖先（Haze 的硬性约束）。
 */
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }

/** 当前设备是否支持实时背景模糊（Android 12 / API 31+ 才有 RenderEffect，低版本降级为渐变底色） */
fun canUseBackdropBlur(): Boolean =
    LocalHazeStateValueSupport.sdkInt >= Build.VERSION_CODES.S

private object LocalHazeStateValueSupport {
    val sdkInt: Int get() = Build.VERSION.SDK_INT
}

@Composable
fun rememberBackdropBlurEnabled(): Boolean = LocalHazeState.current != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

// ---------------------------------------------------------------------------
// 1. 极光背景（缓慢漂移，让玻璃后的模糊内容一直在动）
// ---------------------------------------------------------------------------

/** 根级纯白背景（v1.19.0 Coolapk 风格：去掉极光与深色底，只保留 #FFFFFF） */
@Composable
fun AmbientAuroraBackground(modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    Canvas(modifier = modifier) {
        drawRect(colors.pageBg)
    }
}

/** 页面内容层 Haze 源：悬浮 Dock / 吸顶玻璃标题栏模糊「从下面滚过去的内容」 */
val LocalContentHazeState = staticCompositionLocalOf<HazeState?> { null }
/**
 * 把当前节点（列表本体）标记为「页面内容层」Haze 源：只挂在滚动列表上，吸顶标题栏与悬浮 Dock 是它的兄弟分支
 * （Haze 硬约束：haze 源与 hazeChild 节点不能互为祖先 / 后代）。仅 API 31+ 且存在 contentHaze 时生效。
 */
@Composable
fun Modifier.glassContentHazeSource(): Modifier {
    val contentHaze = LocalContentHazeState.current
    return if (contentHaze != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        this.haze(contentHaze)
    } else {
        this
    }
}

/**
 * 给任意自绘的圆角 / 胶囊表面（筛选胶囊、分段控件底、风险条、提示条等）补上与卡片一致的玻璃边缘 + 滑动迎光 / 按压反馈；
 * 滚动速度由 20Hz 节流后的 [GlassScrollState] 驱动（0.5px 量化），不再由每张卡片各自轮询或读取传感器。
 * 绘制范围由外层 `clip(shape)` 裁成圆角。
 */
@Composable
fun Modifier.glassEdge(
    cornerRadius: Dp = 16.dp,
    strength: Float = 0.75f,
    press: Float = 0f,
    touch: Offset? = null,
    tilt: Offset = Offset.Zero,
): Modifier {
    val colors = LocalAppColors.current
    val scrollState = LocalGlassScrollState.current
    return this.drawBehind {
        drawLiquidGlassOverlay(
            colors = colors,
            cornerRadiusPx = cornerRadius.toPx(),
            press = press,
            touch = touch,
            tilt = Offset.Zero,
            scrollVelocity = scrollState.velocity,
            strength = strength,
        )
    }
}

/**
 * 吸顶玻璃标题栏 + 页面内容的一体化布局（v1.20.1）：
 * 用 SubcomposeLayout **同一帧**先测量标题栏高度，再把精确的 topInset 交给内容，
 * 解决以前 `onSizeChanged` 首帧 headerHeight=0 导致内容顶到状态栏/标题栏处、下一帧再跳回来的闪烁。
 */
@Composable
fun GlassHeaderScaffold(
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit,
    content: @Composable (topInset: Dp) -> Unit,
) {
    androidx.compose.ui.layout.SubcomposeLayout(modifier.fillMaxSize()) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val headerConstraints = androidx.compose.ui.unit.Constraints(
            minWidth = width,
            maxWidth = width,
            minHeight = 0,
            maxHeight = androidx.compose.ui.unit.Constraints.Infinity,
        )
        val headerPlaceables = subcompose("glass_header", header).map { it.measure(headerConstraints) }
        val headerHeightPx = headerPlaceables.maxOfOrNull { it.height } ?: 0
        val topInset = headerHeightPx.toDp()
        val contentPlaceables = subcompose("glass_content") { content(topInset) }.map { it.measure(constraints) }
        layout(width, height) {
            contentPlaceables.forEach { it.placeRelative(0, 0) }
            headerPlaceables.forEach { it.placeRelative(0, 0) }
        }
    }
}

/**
 * 吸顶玻璃标题栏（iOS 26 滚动边缘玻璃效果）：
 * 页面内容在 [LocalContentHazeState] 源里，滚动时卡片 / 文字从标题栏下方穿过，被实时模糊成流动的光影；
 * 列表在顶部（[scrolled] = false）时完全透明、与极光背景无缝衔接，一开始滚动才淡入磨砂底与底边高光。
 */
@Composable
fun GlassScrollHeader(
    scrolled: Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = androidx.compose.ui.graphics.RectangleShape,
    blurRadius: Dp = 10.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalAppColors.current
    val contentHaze = LocalContentHazeState.current
    val progress = animateFloatAsState(
        targetValue = if (scrolled) 1f else 0f,
        animationSpec = tween(durationMillis = 240),
        label = "scrollHeaderGlass",
    )
    // 保留玻璃效果（v1.20.1）：标题栏重新接入 Haze 实时模糊，但只在真正滚起来时才挂 hazeChild，
    // 列表在顶部时既没有内容从下方穿过，也省掉一整块 RenderEffect 的绘制成本。
    val blurModifier = if (
        contentHaze != null &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        scrolled
    ) {
        Modifier.hazeChild(
            state = contentHaze,
            style = HazeStyle(
                blurRadius = blurRadius,
                backgroundColor = colors.pageBg,
                tints = emptyList(),
                noiseFactor = 0f,
            ),
        )
    } else {
        Modifier
    }
    Column(
        modifier = modifier
            .then(blurModifier)
            .clip(shape)
            .drawBehind {
                val p = progress.value
                if (p > 0.001f) {
                    // 磨砂底：滚动后淡入；底部一条极细分隔线
                    drawRect(colors.pageBg.copy(alpha = 0.88f * p))
                    val lineH = 0.8.dp.toPx()
                    drawRect(
                        color = colors.cardBorder.copy(alpha = p),
                        topLeft = Offset(0f, size.height - lineH),
                        size = Size(size.width, lineH),
                    )
                }
            },
    ) {
        // 标题栏内容自己避开状态栏（页面整屏延伸到状态栏下面，滚动时内容从状态栏后方穿过被模糊）
        Column(modifier = Modifier.statusBarsPadding(), content = content)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawAuroraOrb(center: Offset, radius: Float, color: Color) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color, color.copy(alpha = color.alpha * 0.55f), color.copy(alpha = 0f)),
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}

// ---------------------------------------------------------------------------
// 2. 液态玻璃卡片（动态：倾斜反光 + 流动扫光 + 按压回弹 / 液滴光晕）
// ---------------------------------------------------------------------------

/**
 * 液态玻璃卡片。
 * - [hero] = true：Hero 卡（24dp 圆角 / 渐变玻璃底 / 24dp 模糊 / 深色投影 / 反光更强）
 * - [hero] = false：普通玻璃卡（20dp 圆角 / rgba(20,28,46,0.68) / 18dp 模糊）
 *
 * 动态效果（见 [LiquidGlass.kt]）：镜面高光方向跟随设备倾斜实时漂移、扫光带缓慢流动、按下时触点晕开
 * 液滴光晕并带欠阻尼弹簧回弹；可点击卡片才有按压反馈，不可点击的卡片仍有倾斜反光与扫光。
 *
 * 不支持实时模糊（Android < 12 或预览/单测没有 HazeState）时，自动降级为同一套半透明渐变底色（#0F172A 系）。
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 20.dp,
    hero: Boolean = false,
    contentPadding: Dp = 12.dp,
    contentPaddingHorizontal: Dp? = null,
    contentPaddingVertical: Dp? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalAppColors.current
    val scrollState = LocalGlassScrollState.current
    val shape = RoundedCornerShape(corner)
    val interactive = onClick != null
    val interactionSource = remember { MutableInteractionSource() }
    val liquid = rememberLiquidGlassDynamics(trackTouch = interactive)
    // v1.20.0 纯白 Coolapk 风格：卡片主体就是白色（Hero 仅极浅的上下渐变），玻璃感只在边缘高光 / 折射与按压反馈
    val fill: Brush = if (hero) {
        Brush.verticalGradient(listOf(colors.glassHeroTop, colors.glassHeroBottom))
    } else {
        SolidColor(colors.glassCard)
    }
    // 顶部也必须有一条可见的卡片边线（之前顶部是纯白，白底上看不到上边框）
    val borderBrush: Brush = Brush.verticalGradient(
        listOf(colors.cardBorderTop, colors.cardBorderMid, colors.cardBorder),
    )
    val hPad = contentPaddingHorizontal ?: contentPadding
    val vPad = contentPaddingVertical ?: contentPadding

    Column(
        modifier = modifier
            // 保留玻璃观感（v1.20.1）：静态边缘玻璃 + 按压反馈 + 节流后的滑动迎光；
            // 不再给每张卡片挂 graphicsLayer，也移除了读取传感器 / 逐帧刷新速度的旧实现。
            .shadow(
                elevation = if (hero) 3.dp else 1.5.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x120F172A),
                spotColor = Color(0x1A0F172A),
            )
            .clip(shape)
            .background(fill, shape)
            .drawBehind {
                drawLiquidGlassOverlay(
                    colors = colors,
                    cornerRadiusPx = corner.toPx(),
                    press = if (interactive) liquid.press.value else 0f,
                    touch = if (interactive && liquid.touch.pressed) liquid.touch.position else null,
                    tilt = Offset.Zero,
                    scrollVelocity = scrollState.velocity,
                    strength = if (hero) 0.95f else 0.80f,
                )
            }
            .border(0.7.dp, borderBrush, shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        onClickLabel = onClickLabel,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            // 触点追踪放在 clickable 之后（更内层）：Main pass 先于 clickable 收到按下事件，且不消费
            .then(if (interactive) Modifier.liquidTouch(liquid.touch) else Modifier)
            .padding(horizontal = hPad, vertical = vPad),
        content = content,
    )
}

// ---------------------------------------------------------------------------
// 3. 悬浮玻璃底部导航（激活胶囊弹簧滑动 + 液态表面动态）
// ---------------------------------------------------------------------------

data class GlassNavItem(
    val route: String,
    val label: String,
    val icon: ImageVector,
)

/** 悬浮胶囊玻璃 Dock：高 64dp、左右 20dp、距底 16dp、圆角 32dp、glassDock + 32dp 模糊、1dp 镜面描边 */
/**
 * 悬浮白底 Dock（v1.19.0 Coolapk 风格）：
 * 与普通卡片同款——纯白胶囊 + 极淡边框 + 轻投影；玻璃感只保留在边缘高光 / 冷色折射，
 * 以及滑动与切换时的动态：激活胶囊是一颗白色玻璃小胶囊，弹簧滑向选中项（带轻微拉伸过冲），
 * 列表滚动时 Dock 边缘迎光、被内容轻轻顶起。
 */
@Composable
fun FloatingGlassBottomNav(
    items: List<GlassNavItem>,
    currentRoute: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    val contentHaze = LocalContentHazeState.current
    val scrollState = LocalGlassScrollState.current
    // 保留玻璃效果（v1.20.1）：Dock 重新接入 Haze 实时背景模糊（半透明胶囊 + 12dp 模糊），
    // 但整个 App 只有 Dock 与吸顶标题栏两处 blur child；卡片仍用轻量边缘玻璃，不挂离屏图层。
    val shape = RoundedCornerShape(32.dp)
    val pillShape = RoundedCornerShape(26.dp)
    val liquid = rememberLiquidGlassDynamics(trackTouch = false)
    val selectedIndex = items.indexOfFirst { it.route == currentRoute }
    val safeIndex = selectedIndex.coerceAtLeast(0)
    val blurModifier = if (contentHaze != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.hazeChild(
            state = contentHaze,
            style = HazeStyle(
                blurRadius = 10.dp,
                backgroundColor = colors.glassDock,
                tints = emptyList(),
                noiseFactor = 0f,
            ),
        )
    } else {
        Modifier
    }

    BoxWithConstraints(
        modifier = modifier
            .height(64.dp)
            .then(blurModifier)
            .shadow(
                elevation = 4.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x160F172A),
                spotColor = Color(0x240F172A),
            )
            .clip(shape)
            .background(
                if (contentHaze != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    colors.glassDock.copy(alpha = 0.88f)
                } else {
                    colors.glassDock
                },
                shape,
            )
            .drawBehind {
                drawLiquidGlassOverlay(
                    colors = colors,
                    cornerRadiusPx = 32.dp.toPx(),
                    press = 0f,
                    touch = null,
                    tilt = Offset.Zero,
                    scrollVelocity = scrollState.velocity,
                    strength = 1.45f,
                )
            }
            .border(
                width = 0.7.dp,
                brush = Brush.verticalGradient(
                    listOf(colors.cardBorderTop, colors.cardBorderMid, colors.cardBorder),
                ),
                shape = shape,
            )
            .padding(6.dp),
        contentAlignment = Alignment.TopStart,
    ) {
        val gap = 4.dp
        val tabWidth = if (items.isEmpty()) 0.dp else (maxWidth - gap * (items.size - 1)) / items.size
        // 激活胶囊：弹簧滑到选中 Tab（欠阻尼 → 到位时轻微过冲，像玻璃小水滴滑过去）
        val indicatorOffset by animateDpAsState(
            targetValue = (tabWidth + gap) * safeIndex,
            animationSpec = spring(dampingRatio = 0.62f, stiffness = 260f),
            label = "glassDockIndicator",
        )
        if (items.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .width(tabWidth)
                    .fillMaxHeight()
                    // 用图形层平移代替 offset 布局：切页时胶囊滑动只更新图层，不触发重新布局
                    .graphicsLayer { translationX = indicatorOffset.toPx() }
                    .shadow(
                        elevation = 0.8.dp,
                        shape = pillShape,
                        clip = false,
                        ambientColor = Color(0x120F172A),
                        spotColor = Color(0x180F172A),
                    )
                    .background(
                        Brush.verticalGradient(
                            listOf(colors.navPillStart, colors.navPillEnd),
                        ),
                        pillShape,
                    )
                    .border(
                        width = 0.5.dp,
                        brush = Brush.verticalGradient(
                            listOf(colors.navPillHighlight, Color.Transparent),
                        ),
                        shape = pillShape,
                    ),
            )
        }
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            items.forEachIndexed { index, item ->
                val selected = item.route == currentRoute
                val active by animateFloatAsState(
                    targetValue = if (selected) 1f else 0f,
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 380f),
                    label = "glassNavActive",
                )
                val tint = androidx.compose.ui.graphics.lerp(colors.navInactive, colors.brandSky, active)
                val itemInteraction = remember(item.route) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(pillShape)
                        .clickable(
                            interactionSource = itemInteraction,
                            indication = null,
                            role = Role.Tab,
                            onClickLabel = item.label,
                        ) {
                            if (!selected) onSelect(item.route)
                        }
                        .semantics { contentDescription = item.label },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier
                            .size(21.dp)
                            .graphicsLayer {
                                // 选中时图标轻微放大回弹
                                val s = 1f + 0.08f * active
                                scaleX = s
                                scaleY = s
                            },
                    )
                    Text(
                        text = item.label,
                        color = tint,
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
// ---------------------------------------------------------------------------
// 4. 小图标（线性 1.75px，风格对齐设计稿 briefcase-chart / pie-wallet / sparkles / gear）
// ---------------------------------------------------------------------------

object GlassIcons {

    private fun strokeIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()

    private fun ImageVector.Builder.pencilPath(block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }

    /** 组合：公文包 + 小折线 */
    val Portfolio: ImageVector by lazy {
        strokeIcon("GlassPortfolio") {
            pencilPath {
                moveTo(5.5f, 7.5f); lineTo(18.5f, 7.5f)
                quadTo(21f, 7.5f, 21f, 10f); lineTo(21f, 18f)
                quadTo(21f, 20.5f, 18.5f, 20.5f); lineTo(5.5f, 20.5f)
                quadTo(3f, 20.5f, 3f, 18f); lineTo(3f, 10f)
                quadTo(3f, 7.5f, 5.5f, 7.5f); close()
                moveTo(8.5f, 7.5f); lineTo(8.5f, 5.5f)
                quadTo(8.5f, 4f, 10f, 4f); lineTo(14f, 4f)
                quadTo(15.5f, 4f, 15.5f, 5.5f); lineTo(15.5f, 7.5f)
                moveTo(7.5f, 16.5f); lineTo(10.4f, 13.6f); lineTo(12.4f, 15.6f); lineTo(16.5f, 11.5f)
            }
        }
    }

    /** 资产：饼图 */
    val Assets: ImageVector by lazy {
        strokeIcon("GlassAssets") {
            pencilPath {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, false, true, 12f, 21f)
                arcTo(9f, 9f, 0f, false, true, 12f, 3f)
                close()
                moveTo(12f, 3f); lineTo(12f, 12f); lineTo(21f, 12f)
            }
        }
    }

    /** AI 诊断：星芒 */
    val Sparkle: ImageVector by lazy {
        strokeIcon("GlassSparkle") {
            pencilPath {
                moveTo(12f, 3f); lineTo(14.5f, 9.5f); lineTo(21f, 12f); lineTo(14.5f, 14.5f)
                lineTo(12f, 21f); lineTo(9.5f, 14.5f); lineTo(3f, 12f); lineTo(9.5f, 9.5f); close()
            }
        }
    }

    /** 设置：齿轮（外圆 + 内圆） */
    val Settings: ImageVector by lazy {
        strokeIcon("GlassSettings") {
            pencilPath {
                moveTo(12f, 3.5f)
                arcTo(8.5f, 8.5f, 0f, false, true, 12f, 20.5f)
                arcTo(8.5f, 8.5f, 0f, false, true, 12f, 3.5f)
                close()
                moveTo(15.2f, 12f)
                arcTo(3.2f, 3.2f, 0f, false, true, 8.8f, 12f)
                arcTo(3.2f, 3.2f, 0f, false, true, 15.2f, 12f)
                close()
            }
        }
    }

    /** 眼睛（显示金额） */
    val Eye: ImageVector by lazy {
        strokeIcon("GlassEye") {
            pencilPath {
                moveTo(2.5f, 12f)
                quadTo(6.5f, 5.5f, 12f, 5.5f); quadTo(17.5f, 5.5f, 21.5f, 12f)
                quadTo(17.5f, 18.5f, 12f, 18.5f); quadTo(6.5f, 18.5f, 2.5f, 12f); close()
                moveTo(15f, 12f)
                arcTo(3f, 3f, 0f, false, true, 9f, 12f)
                arcTo(3f, 3f, 0f, false, true, 15f, 12f)
                close()
            }
        }
    }

    /** 带斜线的眼睛（隐藏金额） */
    val EyeOff: ImageVector by lazy {
        strokeIcon("GlassEyeOff") {
            pencilPath {
                moveTo(2.5f, 12f)
                quadTo(6.5f, 5.5f, 12f, 5.5f); quadTo(17.5f, 5.5f, 21.5f, 12f)
                quadTo(17.5f, 18.5f, 12f, 18.5f); quadTo(6.5f, 18.5f, 2.5f, 12f); close()
                moveTo(15f, 12f)
                arcTo(3f, 3f, 0f, false, true, 9f, 12f)
                arcTo(3f, 3f, 0f, false, true, 15f, 12f)
                close()
                moveTo(4f, 4f); lineTo(20f, 20f)
            }
        }
    }

    /** 信息 ⓘ（已实现盈亏口径说明） */
    val Info: ImageVector by lazy {
        strokeIcon("GlassInfo") {
            pencilPath {
                moveTo(12f, 3.5f)
                arcTo(8.5f, 8.5f, 0f, false, true, 12f, 20.5f)
                arcTo(8.5f, 8.5f, 0f, false, true, 12f, 3.5f)
                close()
                moveTo(12f, 8f); lineTo(12f, 8.2f)
                moveTo(12f, 11.2f); lineTo(12f, 16.2f)
            }
        }
    }

    /** 加号 */
    val Plus: ImageVector by lazy {
        strokeIcon("GlassPlus") {
            pencilPath {
                moveTo(12f, 5f); lineTo(12f, 19f)
                moveTo(5f, 12f); lineTo(19f, 12f)
            }
        }
    }

    /** 滑块（组合筛选条右侧「管理」） */
    val Sliders: ImageVector by lazy {
        strokeIcon("GlassSliders") {
            pencilPath {
                moveTo(4f, 7f); lineTo(12f, 7f); moveTo(16f, 7f); lineTo(20f, 7f)
                moveTo(4f, 17f); lineTo(8f, 17f); moveTo(12f, 17f); lineTo(20f, 17f)
                moveTo(14f, 5f)
                arcTo(2f, 2f, 0f, false, true, 14f, 9f)
                arcTo(2f, 2f, 0f, false, true, 14f, 5f)
                close()
                moveTo(10f, 15f)
                arcTo(2f, 2f, 0f, false, true, 10f, 19f)
                arcTo(2f, 2f, 0f, false, true, 10f, 15f)
                close()
            }
        }
    }
}

/** 通用小胶囊（汇率 / 隐私开关等）：浅灰底 + 极淡描边；按压有轻微回弹 + 触点淡光斑 */
@Composable
fun GlassCapsule(
    modifier: Modifier = Modifier,
    contentColor: Color = LocalAppColors.current.textSecondary,
    background: Color = LocalAppColors.current.chipLightBg,
    borderColor: Color = LocalAppColors.current.cardBorder,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    content: @Composable () -> Unit,
) {
    val appColors = LocalAppColors.current
    val shape = RoundedCornerShape(999.dp)
    val interactive = onClick != null
    val interactionSource = remember { MutableInteractionSource() }
    val liquid = rememberLiquidGlassDynamics(trackTouch = interactive)
    Box(
        modifier = modifier
            .clip(shape)
            .background(background, shape)
            .drawBehind {
                drawLiquidGlassOverlay(
                    colors = appColors,
                    cornerRadiusPx = size.minDimension / 2f,
                    press = if (interactive) liquid.press.value else 0f,
                    touch = if (interactive && liquid.touch.pressed) liquid.touch.position else null,
                    tilt = Offset.Zero,
                    scrollVelocity = 0f,
                    strength = 0.55f,
                )
            }
            .border(1.dp, borderColor, shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClickLabel = onClickLabel,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .then(if (interactive) Modifier.liquidTouch(liquid.touch) else Modifier)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides contentColor,
        ) { content() }
    }
}

/** 主按钮渐变（浅色模式墨黑 #111827 → 深灰 #374151；深色模式浅白 → 浅灰，配深色文字） */
@Composable
fun brandGradientBrush(): Brush {
    val colors = LocalAppColors.current
    return Brush.linearGradient(listOf(colors.brandSky, colors.brandDeep))
}

/** 资产分类扇区渐变（由浅到本色） */
@Composable
fun allocationGradient(index: Int): List<Color> {
    val palette = LocalChartColors
    val base = palette[index % palette.size]
    val lighten = if (LocalAppColors.current.isDark) Color(0xFF0B0E13) else Color.White
    return listOf(lerpColor(base, lighten, 0.22f), base)
}

/** 简单线性插值（避免引入额外工具类） */
private fun lerpColor(start: Color, end: Color, fraction: Float): Color = androidx.compose.ui.graphics.lerp(start, end, fraction)

/** 小圆形状态点（盘中同步：绿点 + 光晕；休市：灰点） */
@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(6.dp)) {
        if (color.alpha > 0.5f) {
            drawCircle(color = color.copy(alpha = 0.25f), radius = size.minDimension * 0.9f)
        }
        drawCircle(color = color, radius = size.minDimension * 0.38f)
    }
}

/** 标签色（ETF / 分红 / 风险等），与设计稿标签一致 */
@Composable
fun tagColorFor(kind: String): Pair<Color, Color> {
    val colors = LocalAppColors.current
    return when (kind) {
        "warning" -> colors.errorBg to colors.errorRed
        "alert" -> colors.bannerCacheBg to colors.bannerCacheText
        else -> colors.chipLightBg to colors.textSecondary
    }
}

/** 涨跌胶囊（11.5sp SemiBold + tnum，背景 14% 透明，圆角 999） */
@Composable
fun PnLPill(
    modifier: Modifier = Modifier,
    color: Color,
    text: String,
) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(color.copy(alpha = 0.14f), shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = color,
            style = com.pfapp.portfolio.core.ui.theme.ObsidianType.PctPill,
            maxLines = 1,
        )
    }
}

/** 小圆形图标按钮（顶部「＋」添加：38dp、sky 15% 底、sky 32% 描边；按压液态回弹 + 光晕） */
@Composable
fun GlassCircleIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
) {
    val colors = LocalAppColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val liquid = rememberLiquidGlassDynamics(trackTouch = true)
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.brandSky.copy(alpha = 0.15f), CircleShape)
            .drawBehind {
                drawLiquidGlassOverlay(
                    colors = colors,
                    cornerRadiusPx = this.size.minDimension / 2f,
                    press = liquid.press.value,
                    touch = if (liquid.touch.pressed) liquid.touch.position else null,
                    tilt = Offset.Zero,
                    scrollVelocity = 0f,
                    strength = 0.85f,
                )
            }
            .border(1.dp, colors.brandSky.copy(alpha = 0.32f), CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClickLabel = contentDescription,
                role = Role.Button,
                onClick = onClick,
            )
            .liquidTouch(liquid.touch),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = colors.brandSky,
            modifier = Modifier.size(18.dp),
        )
    }
}