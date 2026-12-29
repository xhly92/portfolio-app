package com.pfapp.portfolio.core.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas as GraphicsCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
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
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * v1.18.0 / v1.18.1 Obsidian Glass 共享视觉组件（docs/design/README_AI_HANDOFF.md）：
 * - [AmbientAuroraBackground]：根级极光光晕背景（1/4 分辨率离屏位图缓存，静态低开销）
 * - [LiquidGlassCard]：静态边缘玻璃卡片（Hero / 普通两套）：边缘折射细线 + 按压液滴光晕 / 触点反馈
 * - [FloatingGlassBottomNav]：悬浮胶囊玻璃 Dock，激活胶囊带弹簧滑动
 *
 * v1.48.12：内容层 Haze 实时模糊已整体移除（源节点每帧整页离屏重录 + 三处 hazeChild 合成开销是资产页滑动
 * 不跟手的主因）；吸顶标题栏 / 底部遮罩 / Dock 改用页面底色渐隐 + 近不透明磨砂底保持原有玻璃观感。
 */

// ---------------------------------------------------------------------------
// 1. 极光背景（静态柔焦光斑，1/4 分辨率离屏位图缓存）
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// 1. 极光背景（静态柔焦光斑，1/4 分辨率离屏位图缓存）
// ---------------------------------------------------------------------------

/**
 * 根级背景（轻盈玻璃 v2）：#F4F6FA 浅灰底 + 5 处极淡光斑（蓝 / 杏 / 淡紫）。
 * 光斑压在卡片边缘下方，卡片的 42% 白玻璃才有东西可折射，观感才是"薄、透"而不是灰白塑料板。
 * 深色模式保持纯深底，不铺光斑。
 *
 * v1.48.12：光斑是极大半径的柔焦径向渐变，原来每帧在全屏 Canvas 上直接画 5 个 shader（高分屏
 * 5 倍全屏像素过绘，gpu 常驻 4.5~9ms）。改为在 drawWithCache 里按 1/4 分辨率一次性画进 ImageBitmap
 * 缓存，之后每帧只画一次图片，像素着色量降 16 倍。
 *
 * v1.48.13：新日志里 gpu 仍有 ~6.8ms 的固定底噪。再省两笔全屏开销：
 * 1) 页面底色直接烘进位图，每帧从「整屏矩形 + 整屏双线性贴图」减为只贴 1 次图；
 * 2) 位图改 1/2 分辨率 + 最近邻采样（FilterQuality.None）：光斑是超大半径柔焦渐变，相邻半分辨率像素色差<1%，
 *    最近邻放大的 2px 台阶肉眼不可见，但纹理采样从 4-tap 双线性降为 1-tap，省掉大半全屏采样带宽。
 */
@Composable
fun AmbientAuroraBackground(modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    androidx.compose.foundation.layout.Spacer(
        modifier = modifier.drawWithCache {
            val dark = colors.isDark
            val pageBg = colors.pageBg
            val auroraBlue = colors.auroraBlue
            val auroraCyan = colors.auroraCyan
            val auroraIndigo = colors.auroraIndigo
            // 离屏位图按 1/2 分辨率绘制，底色烘进位图（仅依赖 size 与主题色，缓存失效时重建）
            val bitmap: ImageBitmap? = if (dark) {
                null
            } else {
                runCatching {
                    val bw = (size.width / 2f).roundToInt().coerceAtLeast(1)
                    val bh = (size.height / 2f).roundToInt().coerceAtLeast(1)
                    val bmp = ImageBitmap(bw, bh)
                    val canvas = GraphicsCanvas(bmp)
                    CanvasDrawScope().draw(
                        density = this,
                        layoutDirection = LayoutDirection.Ltr,
                        canvas = canvas,
                        size = Size(bw.toFloat(), bh.toFloat()),
                    ) {
                        drawRect(pageBg)
                        val w = size.width
                        val h = size.height
                        drawAuroraOrb(Offset(w * -0.08f, h * -0.02f), w * 1.10f, auroraBlue)
                        drawAuroraOrb(Offset(w * 1.04f, h * 0.08f), w * 0.92f, auroraCyan)
                        drawAuroraOrb(Offset(w * 1.06f, h * 0.44f), w * 0.86f, auroraIndigo)
                        drawAuroraOrb(Offset(w * -0.08f, h * 0.70f), w * 0.98f, auroraBlue)
                        drawAuroraOrb(Offset(w * 0.62f, h * 1.04f), w * 1.20f, auroraIndigo)
                    }
                    bmp
                }.getOrNull()
            }
            onDrawBehind {
                if (bitmap != null) {
                    drawImage(
                        image = bitmap,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                        filterQuality = FilterQuality.None,
                    )
                } else {
                    drawRect(pageBg)
                }
            }
        },
    )
}

/**
 * 给任意自绘的圆角 / 胶囊表面（筛选胶囊、分段控件底、风险条、提示条等）补上与卡片一致的玻璃边缘 + 按压反馈；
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
    return this.drawBehind {
        drawLiquidGlassOverlay(
            colors = colors,
            cornerRadiusPx = cornerRadius.toPx(),
            press = press,
            touch = touch,
            tilt = Offset.Zero,
            // 固定 0：避免每个胶囊/分段控件读取滚动速度后在滚动时每 96ms 重绘一次
            scrollVelocity = 0f,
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
    /** 标题栏下方预留的纯视觉渐隐羽化尾翼高度，不计入列表的 topInset */
    featherOverlap: Dp = 0.dp,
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
        val topInset = (headerHeightPx.toDp() - featherOverlap).coerceAtLeast(0.dp)
        val contentPlaceables = subcompose("glass_content") { content(topInset) }.map { it.measure(constraints) }
        layout(width, height) {
            contentPlaceables.forEach { it.placeRelative(0, 0) }
            headerPlaceables.forEach { it.placeRelative(0, 0) }
        }
    }
}

/**
 * 吸顶渐隐标题栏（对齐 ColorOS / iOS 顶部渐隐雾面效果）：
 * - 列表在顶部时完全透明，与页面背景无缝衔接；
 * - 向上滚动时顶部浮现柔和的竖向渐隐雾面，内容滚入顶部下方自然淡出，无生硬边界。
 * - 支持传 [collapseProgress]（0f..1f 实时跟手）或 [scrolled] 布尔值。
 *
 * v1.48.12：不再挂 hazeChild 实时模糊（滚动期间整屏 Haze 离屏重录 + 该处 95%+ 不透明的底色上开模糊几乎白费 GPU），
 * 只保留页面底色渐隐；同时去掉组合期读取 animProgress.value 的写法与动态增删修饰符链，全程只重绘不重组。
 */
@Composable
fun GlassScrollHeader(
    scrolled: Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = androidx.compose.ui.graphics.RectangleShape,
    /** 底部向下延伸的渐隐羽化高度，用于柔化刚滚入顶部的列表内容 */
    featherHeight: Dp = 18.dp,
    /** 可选的实时滚动折叠进度（0f..1f），提供时优先于 [scrolled] 动画 */
    collapseProgress: Float? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalAppColors.current
    val animProgress = rememberFrameAnim(
        target = if (scrolled) 1f else 0f,
        durationMillis = 200,
    )
    // 渐隐底色 Brush 只按页面底色缓存一次，每帧仅在绘制阶段用 alpha 调制（不再每帧重建 4 段渐变对象）
    val fadeBrush = remember(colors.pageBg) {
        Brush.verticalGradient(
            0.0f to colors.pageBg.copy(alpha = 0.98f),
            0.55f to colors.pageBg.copy(alpha = 0.90f),
            0.80f to colors.pageBg.copy(alpha = 0.52f),
            1.0f to colors.pageBg.copy(alpha = 0f),
        )
    }
    Column(
        modifier = modifier
            .clip(shape)
            .drawBehind {
                val p = (collapseProgress ?: animProgress.value).coerceIn(0f, 1f)
                if (p > 0.001f) {
                    // 顶部接近页面底色保证居中标题清晰，向下柔和羽化到完全透明，让滚上去的文字自然淡出
                    drawRect(brush = fadeBrush, alpha = p)
                }
            },
    ) {
        Column(modifier = Modifier.statusBarsPadding(), content = content)
        if (featherHeight > 0.dp) {
            androidx.compose.foundation.layout.Spacer(Modifier.height(featherHeight))
        }
    }
}

/**
 * 顶部紧凑操作栏（只放右侧操作按钮；标题由 [MorphingScrollTitle] 叠加在外部负责平滑位移与缩放）。
 */
@Composable
fun CollapsingHeaderBar(
    title: String = "",
    collapseProgress: () -> Float = { 0f },
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(48.dp),
    ) {
        Box(modifier = Modifier.align(Alignment.CenterEnd)) {
            trailing()
        }
    }
}

/**
 * 丝滑缩放位移标题（iOS / ColorOS 风格）：
 * 单个 Text 节点从左下方大标题（28sp Bold）沿 smoothstep 曲线平滑滑向顶部栏正中央（视觉 17sp），
 * 全程只在 graphicsLayer 绘制阶段更新 transform，零裁剪、零双标题跳变、零重组开销。
 *
 * 注意：请放在 [GlassScrollHeader] 的 `.clip()` **外侧**作为兄弟节点叠加，避免展开态在下方被裁剪。
 */
@Composable
fun MorphingScrollTitle(
    title: String,
    collapseProgress: () -> Float,
    modifier: Modifier = Modifier,
    expandedOffsetY: Dp = 44.dp,
) {
    val colors = LocalAppColors.current
    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    var textWidthPx by remember { mutableFloatStateOf(0f) }
    val targetScale = 17f / 28f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .height(48.dp)
            .onSizeChanged { containerWidthPx = it.width.toFloat() },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = title,
            color = colors.textPrimary,
            fontSize = 28.sp,
            lineHeight = 36.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
            maxLines = 1,
            modifier = Modifier
                .onSizeChanged { textWidthPx = it.width.toFloat() }
                .graphicsLayer {
                    val raw = collapseProgress().coerceIn(0f, 1f)
                    // Smoothstep S 型曲线：起步柔和、收尾轻盈落位到正中
                    val p = raw * raw * (3f - 2f * raw)
                    transformOrigin = TransformOrigin(0f, 0.5f)
                    val scale = 1f + (targetScale - 1f) * p
                    scaleX = scale
                    scaleY = scale
                    val targetX = if (containerWidthPx > 0f && textWidthPx > 0f) {
                        ((containerWidthPx - textWidthPx * targetScale) / 2f).coerceAtLeast(0f)
                    } else {
                        0f
                    }
                    translationX = targetX * p
                    translationY = expandedOffsetY.toPx() * (1f - p)
                },
        )
    }
}

/**
 * 列表顶部大标题占位：与 [MorphingScrollTitle] 的展开态高度对齐，
 * 让首张卡片在展开态舒适地排在大标题下方，滚动时自然上推。
 */
@Composable
fun LargeScrollTitle(
    title: String,
    collapseProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    androidx.compose.foundation.layout.Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp),
    )
}

/**
 * 底部渐隐羽化遮罩（对齐附件录屏）：
 * 列表滚到底部悬浮胶囊下方时，通过柔和的竖向页面底色渐隐自然淡出，
 * 既能看到内容平滑滑过底部边缘，又保持悬浮导航栏干净通透。
 * v1.48.12：去掉底部 hazeChild 实时模糊（Dock 本身已是 94% 不透明白底），只保留页面底色渐隐。
 */
@Composable
fun GlassBottomScrim(
    modifier: Modifier = Modifier,
    height: Dp = 116.dp,
) {
    val colors = LocalAppColors.current
    val fadeBrush = remember(colors.pageBg) {
        Brush.verticalGradient(
            0.0f to colors.pageBg.copy(alpha = 0f),
            0.28f to colors.pageBg.copy(alpha = 0.24f),
            0.60f to colors.pageBg.copy(alpha = 0.70f),
            0.84f to colors.pageBg.copy(alpha = 0.93f),
            1.0f to colors.pageBg.copy(alpha = 0.98f),
        )
    }
    Box(
        modifier = modifier
            .height(height)
            .drawBehind { drawRect(brush = fadeBrush) },
    )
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
    /** 竖直内边距默认只给 [contentPadding] 的一半：卡片左右留白够、上下更紧凑，整体不会显高 */
    contentPaddingVertical: Dp? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalAppColors.current
    val shape = RoundedCornerShape(corner)
    val interactive = onClick != null
    val interactionSource = remember { MutableInteractionSource() }
    val liquid = rememberLiquidGlassDynamics(trackTouch = interactive)
    // v1.20.0 纯白 Coolapk 风格：卡片主体就是白色（Hero 仅极浅的上下渐变），玻璃感只在边缘高光 / 折射与按压反馈
    // v1.48.6：卡片底色/边线 Brush 按主题颜色缓存，列表滚动反复重组时不再每次新建渐变对象
    val fill: Brush = remember(hero, colors.glassHeroTop, colors.glassHeroBottom, colors.glassCard) {
        if (hero) {
            Brush.verticalGradient(listOf(colors.glassHeroTop, colors.glassHeroBottom))
        } else {
            SolidColor(colors.glassCard)
        }
    }
    // 顶部也必须有一条可见的卡片边线（之前顶部是纯白，白底上看不到上边框）
    val borderBrush: Brush = remember(colors.cardBorderTop, colors.cardBorderMid, colors.cardBorder) {
        Brush.verticalGradient(
            listOf(colors.cardBorderTop, colors.cardBorderMid, colors.cardBorder),
        )
    }
    val hPad = contentPaddingHorizontal ?: contentPadding
    val vPad = contentPaddingVertical ?: (contentPadding / 2)

    Column(
        modifier = modifier
            // 保留玻璃观感（v1.48.8）：静态边缘玻璃 + 按压反馈；
            // 只有 Hero 主卡保留投影，普通列表卡去掉 elevation 阴影减少每个滚动帧的合成层开销；
            // 卡片不再读取滚动速度（滑动迎光只保留在底部 Dock 与胶囊上），避免滚动时成片重绘。
            .then(
                if (hero) {
                    Modifier.shadow(
                        elevation = 6.dp,
                        shape = shape,
                        clip = false,
                        ambientColor = Color(0x0A17233A),
                        spotColor = Color(0x0D17233A),
                    )
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(fill, shape)
            // v1.48.12：边缘玻璃叠层改 drawWithCache：渐变 Brush / 圆角 / 描边宽度按尺寸与主题色缓存，
            // 每帧只回放绘制指令；按压与触点仍只在绘制阶段读取（只重绘、不重组）。
            // 非 Hero 普通卡片只保留 0.6dp 镜面边（+ 外层 .border），省掉 2 层全周长细描边。
            // v1.48.13：浅色普通卡的整卡渐变厚度影（3.6% 透明，几乎看不见）与内圈 0.6dp 镜面边（白底上不可见）
            // 每帧各多一次整卡填充 / 周长描边；外层 .border 已经给出卡片轮廓，浅色普通卡只留底色 + 边线 + 按压反馈，
            // Hero 卡与深色模式保留完整玻璃叠层。
            .drawWithCache {
                val paint = buildLiquidGlassPaint(
                    colors = colors,
                    w = size.width,
                    h = size.height,
                    cornerRadiusPx = corner.toPx(),
                    strength = if (hero) 0.95f else 0.80f,
                    includeBloom = hero,
                    includeShadow = hero || colors.isDark,
                    includeEdge = hero || colors.isDark,
                )
                onDrawBehind {
                    drawLiquidGlassPaint(
                        paint = paint,
                        press = if (interactive) liquid.press.value else 0f,
                        touch = if (interactive && liquid.touch.pressed) liquid.touch.position else null,
                    )
                }
            }
            .border(0.5.dp, borderBrush, shape)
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

/**
 * 悬浮全圆角磨砂玻璃胶囊 Dock：
 * - 外层全圆角胶囊（[CircleShape]，高 62dp）：近不透明白底磨砂底 + 镜面高光细边；
 * - 内层同心圆角滑动胶囊：由按帧积分的二阶物理弹簧（[rememberFrameSpring]）驱动平滑位移，高速切换时带液态拉伸与弹性回弹；
 * - 交互：支持点击切换（按下缩放 + 选中图标轻弹 + 轻震动），也支持按住底栏左右拖动实时滑动切 Tab。
 * v1.48.12：不再挂 hazeChild 实时模糊（避免滚动中整屏离屏重录 + 停滑瞬间三处高斯模糊尖峰）；
 * Dock 底色本身已经接近不透明，视觉基本无差。
 */
@Composable
fun FloatingGlassBottomNav(
    items: List<GlassNavItem>,
    currentRoute: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val colors = LocalAppColors.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current

    val selectedIndex = items.indexOfFirst { it.route == currentRoute }.coerceAtLeast(0)
    var isDragging by remember { mutableStateOf(false) }
    var dragHighlightIndex by remember { mutableIntStateOf(selectedIndex) }

    val pillSpring = rememberFrameSpring(
        target = selectedIndex.toFloat(),
        stiffness = AppMotion.NAV_PILL_STIFFNESS,
        dampingRatio = AppMotion.NAV_PILL_DAMPING,
        active = !isDragging,
    )
    // 拖拽底栏时胶囊轻微浮起放大（点击按压反馈放在各 Tab 内部，避免触发整个 Dock 重组）
    val pillLift = rememberFrameAnim(
        target = if (isDragging) 1f else 0f,
        durationMillis = if (isDragging) 100 else 160,
    )

    val pillShape = CircleShape

    val dockBorderBrush = remember(colors.isDark) {
        if (colors.isDark) {
            Brush.verticalGradient(
                listOf(
                    Color(0x3DFFFFFF),
                    Color(0x18FFFFFF),
                    Color(0x0DFFFFFF),
                ),
            )
        } else {
            Brush.verticalGradient(
                listOf(
                    Color(0xFFFFFFFF),
                    Color(0xD8F1F5F9),
                    Color(0xA6E2E8F0),
                ),
            )
        }
    }

    val pillFillBrush = remember(colors.navPillStart, colors.navPillEnd) {
        Brush.verticalGradient(listOf(colors.navPillStart, colors.navPillEnd))
    }

    val pillBorderBrush = remember(colors.isDark, colors.navPillHighlight) {
        if (colors.isDark) {
            Brush.verticalGradient(
                listOf(
                    colors.navPillHighlight,
                    Color(0x14FFFFFF),
                    Color(0x08FFFFFF),
                ),
            )
        } else {
            // 浅色模式下选中态是干净的浅灰胶囊，用极淡描边即可
            Brush.verticalGradient(
                listOf(
                    Color(0x080F172A),
                    Color(0x040F172A),
                ),
            )
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .height(62.dp)
            .shadow(
                elevation = if (colors.isDark) 8.dp else 10.dp,
                shape = pillShape,
                clip = false,
                ambientColor = if (colors.isDark) Color(0x44000000) else Color(0x160F172A),
                spotColor = if (colors.isDark) Color(0x55000000) else Color(0x1E0F172A),
            )
            .clip(pillShape)
            .background(colors.glassDock, pillShape)
            .drawBehind {
                drawLiquidGlassOverlay(
                    colors = colors,
                    cornerRadiusPx = size.height / 2f,
                    press = 0f,
                    touch = null,
                    tilt = Offset.Zero,
                    // v1.48.11：Dock 不再读取滚动速度（滚动迎光一并移除），
                    // 避免滚动期间每 96ms 让整个 Dock 重绘一次；Dock 只保留按压/切 Tab 动态。
                    scrollVelocity = 0f,
                    strength = if (colors.isDark) 0.50f else 0.45f,
                )
            }
            .border(width = 0.75.dp, brush = dockBorderBrush, shape = pillShape)
            .padding(4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val count = items.size
        val tabWidth = maxWidth / count
        val tabWidthPx = with(density) { tabWidth.toPx() }.coerceAtLeast(1f)
        val lastIdx = (count - 1).toFloat()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(count, tabWidthPx) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            val raw = (offset.x / tabWidthPx - 0.5f).coerceIn(0f, lastIdx)
                            pillSpring.snapTo(raw)
                            dragHighlightIndex = raw.roundToInt().coerceIn(0, count - 1)
                        },
                        onHorizontalDrag = { change, _ ->
                            val raw = change.position.x / tabWidthPx - 0.5f
                            // 两端橡胶微阻尼
                            val clamped = when {
                                raw < 0f -> raw * 0.22f
                                raw > lastIdx -> lastIdx + (raw - lastIdx) * 0.22f
                                else -> raw
                            }
                            pillSpring.snapTo(clamped)
                            val nearest = clamped.roundToInt().coerceIn(0, count - 1)
                            if (nearest != dragHighlightIndex) {
                                dragHighlightIndex = nearest
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        onDragEnd = {
                            val targetIdx = pillSpring.value.roundToInt().coerceIn(0, count - 1)
                            isDragging = false
                            val targetRoute = items[targetIdx].route
                            if (targetRoute != currentRoute) {
                                onSelect(targetRoute)
                            }
                        },
                        onDragCancel = {
                            isDragging = false
                        },
                    )
                },
        ) {
            // 1. 底层滑动选中胶囊：不挂动态 shadow（避免每帧平移+缩放时重算硬件阴影导致掉帧）
            Box(
                modifier = Modifier
                    .width(tabWidth)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val pos = pillSpring.value
                        val speed = abs(pillSpring.velocity)
                        val stretch = (speed * 0.010f).coerceIn(0f, 0.12f)
                        val lift = pillLift.value
                        translationX = pos * tabWidthPx
                        scaleX = 1f + stretch + lift * 0.04f
                        scaleY = 1f - stretch * 0.25f + lift * 0.04f
                    }
                    .clip(pillShape)
                    .background(brush = pillFillBrush, shape = pillShape)
                    .border(width = 0.6.dp, brush = pillBorderBrush, shape = pillShape),
            )

            // 2. 前景 Tab 图标与文字
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEachIndexed { index, item ->
                    val isHighlighted = if (isDragging) index == dragHighlightIndex else index == selectedIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        GlassNavTab(
                            item = item,
                            selected = isHighlighted,
                            onSelect = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(item.route)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 单个 Tab：按下时图标与文字柔和收缩 + 极淡按压光晕；选中落位时图标轻快弹性回弹。 */
@Composable
private fun GlassNavTab(
    item: GlassNavItem,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val colors = LocalAppColors.current
    val pillShape = CircleShape
    val interaction = remember(item.route) { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    // 选中回弹：带一点 easeOutBack 过冲，驱动图标落位轻弹
    val selectBounce = rememberFrameAnim(
        target = if (selected) 1f else 0f,
        durationMillis = if (selected) AppMotion.TAB_SELECT_MS else AppMotion.TAB_DESELECT_MS,
        easing = if (selected) ::easeOutBack else ::easeOutCubic,
    )
    // 按压缩放与光晕
    val pressProgress = rememberFrameAnim(
        target = if (pressed) 1f else 0f,
        durationMillis = if (pressed) AppMotion.TAB_PRESS_MS else AppMotion.TAB_RELEASE_MS,
    )
    val tint = if (selected) colors.brandSky else colors.navInactive

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(pillShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClickLabel = item.label,
            ) {
                if (!selected) onSelect()
            }
            .semantics { contentDescription = item.label },
        contentAlignment = Alignment.Center,
    ) {
        // 非选中态按下时的柔和光晕反馈（常驻节点，靠 graphicsLayer alpha 控制，切换不增删节点）
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    alpha = if (selected) 0f else pressProgress.value.coerceIn(0f, 1f)
                }
                .background(colors.navTabPress, pillShape),
        )
        Column(
            modifier = Modifier.graphicsLayer {
                val pressScale = 1f - 0.09f * pressProgress.value
                scaleX = pressScale
                scaleY = pressScale
            },
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier
                    .size(21.dp)
                    .graphicsLayer {
                        val over = (selectBounce.value - 1f).coerceIn(0f, 0.5f)
                        val s = 1f + 0.55f * over
                        scaleX = s
                        scaleY = s
                        translationY = -1.5.dp.toPx() * over
                    },
            )
            Text(
                text = item.label,
                color = tint,
                fontSize = 10.5.sp,
                lineHeight = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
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

    /** 收支：账本外框 + 一进一出两个箭头 */
    val Cashbook: ImageVector by lazy {
        strokeIcon("GlassCashbook") {
            pencilPath {
                moveTo(6.5f, 3.5f); lineTo(17.5f, 3.5f)
                quadTo(20f, 3.5f, 20f, 6f); lineTo(20f, 18f)
                quadTo(20f, 20.5f, 17.5f, 20.5f); lineTo(6.5f, 20.5f)
                quadTo(4f, 20.5f, 4f, 18f); lineTo(4f, 6f)
                quadTo(4f, 3.5f, 6.5f, 3.5f); close()
                moveTo(9f, 16.5f); lineTo(9f, 9.5f)
                moveTo(6.8f, 11.7f); lineTo(9f, 9.5f); lineTo(11.2f, 11.7f)
                moveTo(15f, 7.5f); lineTo(15f, 14.5f)
                moveTo(12.8f, 12.3f); lineTo(15f, 14.5f); lineTo(17.2f, 12.3f)
            }
        }
    }

    /** 星芒图标（保留给后续功能复用） */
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

    /** 下拉展开箭头（Hero 卡里的组合切换） */
    val ChevronDown: ImageVector by lazy {
        strokeIcon("GlassChevronDown") {
            pencilPath {
                moveTo(6f, 9.5f); lineTo(12f, 15.5f); lineTo(18f, 9.5f)
            }
        }
    }

    /** 勾选（组合下拉里标记当前选中项） */
    val Check: ImageVector by lazy {
        strokeIcon("GlassCheck") {
            pencilPath {
                moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f)
            }
        }
    }

    /** 齿轮（首页 Hero 卡右上「管理」） */
    val Gear: ImageVector by lazy {
        strokeIcon("GlassGear") {
            pencilPath {
                moveTo(18.5f, 12f)
                arcTo(6.5f, 6.5f, 0f, false, true, 5.5f, 12f)
                arcTo(6.5f, 6.5f, 0f, false, true, 18.5f, 12f)
                close()
                moveTo(14.6f, 12f)
                arcTo(2.6f, 2.6f, 0f, false, true, 9.4f, 12f)
                arcTo(2.6f, 2.6f, 0f, false, true, 14.6f, 12f)
                close()
                moveTo(12f, 3.2f); lineTo(12f, 5.5f)
                moveTo(12f, 18.5f); lineTo(12f, 20.8f)
                moveTo(3.2f, 12f); lineTo(5.5f, 12f)
                moveTo(18.5f, 12f); lineTo(20.8f, 12f)
                moveTo(5.8f, 5.8f); lineTo(7.4f, 7.4f)
                moveTo(16.6f, 16.6f); lineTo(18.2f, 18.2f)
                moveTo(18.2f, 5.8f); lineTo(16.6f, 7.4f)
                moveTo(7.4f, 16.6f); lineTo(5.8f, 18.2f)
            }
        }
    }

    /** 右箭头（首页「已剔除加减仓 ›」「明细 ›」） */
    val ChevronRight: ImageVector by lazy {
        strokeIcon("GlassChevronRight") {
            pencilPath {
                moveTo(9.5f, 6f); lineTo(15.5f, 12f); lineTo(9.5f, 18f)
            }
        }
    }
}

/** 通用小胶囊（汇率 / 隐私开关等）：白色 55% 玻璃底 + 0.5dp 白色边缘光；按压有轻微回弹 + 触点淡光斑 */
@Composable
fun GlassCapsule(
    modifier: Modifier = Modifier,
    contentColor: Color = LocalAppColors.current.textSecondary,
    background: Color = LocalAppColors.current.surface.copy(alpha = 0.55f),
    borderColor: Color = Color.White.copy(alpha = 0.9f),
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
            .shadow(
                elevation = 2.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x0817233A),
                spotColor = Color(0x0A17233A),
            )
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
            .border(0.5.dp, borderColor, shape)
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

/**
 * 主按钮渐变：
 * - 浅色模式：墨黑 #12151A → 深灰 #374151，白字（原口径）；
 * - 深色模式：深蓝灰 #3A4557 → #262E3B，浅字。原来深色模式是 #F3F4F6 → #CBD5E1 近白，
 *   在 #0B0E13 的底上整屏最亮、很刺眼，改成深玻璃胶囊（文字用 OnChipDark，深色模式下已是浅色）。
 */
@Composable
fun brandGradientBrush(): Brush {
    val colors = LocalAppColors.current
    return if (colors.isDark) {
        Brush.linearGradient(listOf(Color(0xFF3A4557), Color(0xFF262E3B)))
    } else {
        Brush.linearGradient(listOf(colors.brandSky, colors.brandDeep))
    }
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

/**
 * 顶部栏白色胶囊按钮（设计稿：我的组合「管理」/ 家庭资产「隐藏」/ 收支「月报」「月份」）：
 * 白底胶囊 + 柔和投影，按下轻微收缩。仅用于页面大标题右侧的头部操作。
 */
@Composable
fun HeaderPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    onClickLabel: String? = null,
    contentPaddingHorizontal: Dp = 11.dp,
    fontSize: TextUnit = 12.5.sp,
) {
    val colors = LocalAppColors.current
    val shape = RoundedCornerShape(999.dp)
    val interaction = remember { MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState()
    Row(
        modifier = modifier
            .height(34.dp)
            .graphicsLayer {
                val s = if (pressed.value) 0.95f else 1f
                scaleX = s
                scaleY = s
            }
            .shadow(
                elevation = 5.dp,
                shape = shape,
                clip = false,
                ambientColor = if (colors.isDark) Color(0x66000000) else Color(0x12172233),
                spotColor = if (colors.isDark) Color(0x77000000) else Color(0x18172233),
            )
            .clip(shape)
            .background(colors.surface, shape)
            .border(
                width = 0.5.dp,
                color = if (colors.isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.92f),
                shape = shape,
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = onClickLabel ?: text,
                onClick = onClick,
            )
            .padding(horizontal = contentPaddingHorizontal),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = colors.textPrimary,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = text,
            fontSize = fontSize,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Medium,
            color = colors.textPrimary,
            maxLines = 1,
            softWrap = false,
        )
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

/** 顶部栏圆形图标按钮（设计稿：右上角设置齿轮）：白底圆形 + 柔和投影，尺寸与 [HeaderPillButton] 同高。 */
@Composable
fun HeaderIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
) {
    val colors = LocalAppColors.current
    val shape = CircleShape
    val interaction = remember { MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState()
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val s = if (pressed.value) 0.95f else 1f
                scaleX = s
                scaleY = s
            }
            .shadow(
                elevation = 6.dp,
                shape = shape,
                clip = false,
                ambientColor = if (colors.isDark) Color(0x66000000) else Color(0x12172233),
                spotColor = if (colors.isDark) Color(0x77000000) else Color(0x18172233),
            )
            .clip(shape)
            .background(colors.surface, shape)
            .border(
                width = 0.5.dp,
                color = if (colors.isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.92f),
                shape = shape,
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = colors.textPrimary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * 底部导航栏右侧的独立圆形「＋」快捷按钮（设计稿）：深色渐变圆 + 白色加号，
 * 与 Dock 同高（62dp），点击直达「记一笔」收支面板。
 */
@Composable
fun QuickAddCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "记一笔",
) {
    val colors = LocalAppColors.current
    val haptics = LocalHapticFeedback.current
    val shape = CircleShape
    val interaction = remember { MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState()
    // 与卡片同款的边缘玻璃：贴边折射高光 + 厚度影 + 按压液滴光斑（绘制阶段读取，不触发重组）
    val liquid = rememberLiquidGlassDynamics(trackTouch = true)
    val fill = brandGradientBrush()
    Box(
        modifier = modifier
            .size(62.dp)
            .graphicsLayer {
                val s = if (pressed.value) 0.94f else 1f
                scaleX = s
                scaleY = s
            }
            .shadow(
                elevation = if (colors.isDark) 8.dp else 10.dp,
                shape = shape,
                clip = false,
                ambientColor = if (colors.isDark) Color(0x66000000) else Color(0x260F172A),
                spotColor = if (colors.isDark) Color(0x77000000) else Color(0x33172233),
            )
            .clip(shape)
            .background(fill, shape)
            .drawBehind {
                drawLiquidGlassOverlay(
                    colors = colors,
                    cornerRadiusPx = size.minDimension / 2f,
                    press = liquid.press.value,
                    touch = if (liquid.touch.pressed) liquid.touch.position else null,
                    tilt = Offset.Zero,
                    scrollVelocity = 0f,
                    strength = if (colors.isDark) 0.85f else 0.95f,
                )
            }
            .border(0.5.dp, Color.White.copy(alpha = if (colors.isDark) 0.16f else 0.22f), shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = contentDescription,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .then(Modifier.liquidTouch(liquid.touch)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = GlassIcons.Plus,
            contentDescription = contentDescription,
            tint = colors.onChipDark,
            modifier = Modifier.size(26.dp),
        )
    }
}

/** 小圆形图标按钮（顶部「＋」添加：34dp、白色 62% 玻璃底 + 0.5dp 白色边缘光；按压液态回弹 + 光晕） */
@Composable
fun GlassCircleIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
) {
    val colors = LocalAppColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val liquid = rememberLiquidGlassDynamics(trackTouch = true)
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.surface.copy(alpha = 0.62f), CircleShape)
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
            .border(0.5.dp, Color.White.copy(alpha = 0.92f), CircleShape)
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
