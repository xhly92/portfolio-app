package com.pfapp.portfolio.feature.home

import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import android.content.Context

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.format.parseSignedDecimal
import com.pfapp.portfolio.core.format.sanitizeSignedDecimalInput
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.Banner
import com.pfapp.portfolio.core.ui.components.EmptyState
import com.pfapp.portfolio.core.ui.components.ErrorFull
import com.pfapp.portfolio.core.ui.components.FilterPill
import com.pfapp.portfolio.core.ui.components.GlassHeaderScaffold
import com.pfapp.portfolio.core.ui.components.GlassIcons
import com.pfapp.portfolio.core.ui.components.GlassScrollHeader
import com.pfapp.portfolio.core.ui.components.HeaderIconButton
import com.pfapp.portfolio.core.ui.components.HeaderPillButton
import com.pfapp.portfolio.core.ui.components.LiquidGlassCard
import com.pfapp.portfolio.core.ui.components.MarketBadge
import com.pfapp.portfolio.core.ui.components.PnLPill
import com.pfapp.portfolio.core.ui.components.PnLText
import com.pfapp.portfolio.core.ui.components.StaleTag
import com.pfapp.portfolio.core.ui.components.brandGradientBrush
import com.pfapp.portfolio.core.ui.components.formatClock
import com.pfapp.portfolio.core.ui.components.formatRelativeTime
import com.pfapp.portfolio.core.ui.components.glassEdge
import com.pfapp.portfolio.core.ui.components.sourceLabel
import com.pfapp.portfolio.core.ui.components.tagColorFor
import com.pfapp.portfolio.core.ui.components.tinyTag
import com.pfapp.portfolio.core.ui.theme.BrandDeep
import com.pfapp.portfolio.core.ui.theme.BrandSky
import com.pfapp.portfolio.core.ui.theme.CardBorder
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.DownGreen
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.LocalAppColors
import com.pfapp.portfolio.core.ui.theme.LocalPnlColors
import com.pfapp.portfolio.core.ui.theme.ObsidianType
import com.pfapp.portfolio.core.ui.theme.PnlColors
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.RiskAccentBar
import com.pfapp.portfolio.core.ui.theme.SurfaceWhite
import com.pfapp.portfolio.core.ui.theme.RiskBannerBg
import com.pfapp.portfolio.core.ui.theme.RiskBannerBorder
import com.pfapp.portfolio.core.ui.theme.TextDecimal
import com.pfapp.portfolio.core.ui.theme.TextOnDarkMuted
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.core.ui.theme.UpRed
import com.pfapp.portfolio.core.ui.theme.WarningYellow
import com.pfapp.portfolio.data.local.portfolio.LocalCalc
import com.pfapp.portfolio.domain.model.Health
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.model.PerformanceCurve
import com.pfapp.portfolio.domain.model.PerformancePoint
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.TodayPnl
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.math.BigDecimal
import java.math.RoundingMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit,
    onOpenAddHolding: (portfolioId: String) -> Unit,
    onOpenManagePortfolios: (portfolioId: String?) -> Unit,
    onOpenHolding: (portfolioId: String, holdingId: String) -> Unit,
    onOpenAsset: (symbolKey: String) -> Unit,
    onOpenTransactions: (portfolioId: String) -> Unit,
    /** 打开组合现金明细页（首页底部「现金」卡「明细 ›」入口） */
    onOpenCashDetail: (portfolioId: String) -> Unit,
    dataChanged: Boolean,
    toastMessage: String?,
    onEventsConsumed: () -> Unit,
    modifier: Modifier = Modifier,
    vm: HomeViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showPicker by remember { mutableStateOf(false) }
    var showManageSheet by remember { mutableStateOf(false) }
    var showRealizedDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.onScreenShown()
    }
    LaunchedEffect(dataChanged) {
        if (dataChanged) {
            vm.reload()
            onEventsConsumed()
        }
    }
    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            snackbarHostState.showSnackbar(toastMessage)
            onEventsConsumed()
        }
    }
    // 前台轮询：每 30 秒尝试一次；是否真正发请求由 vm.pollOnce() 按「盘中 + 空闲」判断
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                delay(30_000)
                vm.pollOnce()
            }
        }
    }

    val onAddClick: () -> Unit = {
        val sel = state.effectivePortfolioId
        when {
            // 「全部组合」是聚合视角，加仓必须落到某个具体组合：只有一个就直接进，多个就让人选
            sel == LocalCalc.ALL_PORTFOLIO_ID -> {
                val only = state.portfolios.singleOrNull()
                if (only != null) onOpenAddHolding(only.id) else showPicker = true
            }
            sel != null -> onOpenAddHolding(sel)
            state.portfolios.isEmpty() -> onOpenManagePortfolios(null)
            else -> showPicker = true
        }
    }

    // Obsidian Glass：页面自身透明，极光背景由根布局（AppNavHost）统一绘制
    Scaffold(
        snackbarHost = { AppSnackbarHost(snackbarHostState, bottomInset = 88.dp) },
        containerColor = Color.Transparent,
        // 整屏延伸到状态栏下面：列表可以一直往上滑进状态栏并被磨砂标题栏动态模糊
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        modifier = modifier,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                !state.initialized -> HomeLoadingPlaceholder()
                else -> {
                    val listState = rememberLazyListState()
                    val scrolled by remember {
                        derivedStateOf {
                            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
                        }
                    }
                    // 同一帧先量标题栏高度，再把 topInset 交给列表（扣除 18dp 底部羽化尾翼，内容滑入标题下方自然淡出）
                    GlassHeaderScaffold(
                        featherOverlap = 18.dp,
                        header = {
                            GlassScrollHeader(
                                scrolled = scrolled && state.hasContent,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                HomeHeader(
                                    onManageClick = { showManageSheet = true },
                                    onOpenSettings = onOpenSettings,
                                )
                                if (state.fromCache) {
                                    Banner(
                                        if (state.cacheSavedAt > 0) {
                                            "网络不可用，显示本机保存的数据（${formatClock(state.cacheSavedAt)} 同步）"
                                        } else {
                                            "网络不可用，显示本机保存的离线数据"
                                        }
                                    )
                                }
                                if (state.syncInterrupted) {
                                    Banner("自动同步中断，请下拉刷新重试", isError = true)
                                }
                            }
                        },
                    ) { topInset ->
                        when {
                            state.errorMessage != null && !state.hasContent -> ErrorFull(state.errorMessage!!, onRetry = { vm.reload() })
                            state.loading && !state.hasContent -> HomeLoadingPlaceholder(topInset + 12.dp)
                            else -> PullToRefreshBox(
                                isRefreshing = state.refreshing,
                                onRefresh = { vm.refresh() },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                HomeContent(
                                    state = state,
                                    onAddClick = onAddClick,
                                    onCreatePortfolio = { onOpenManagePortfolios(null) },
                                    onSelectPortfolio = vm::selectPortfolio,
                                    onManagePortfolios = { showManageSheet = true },
                                    onOpenHolding = onOpenHolding,
                                    onOpenAsset = onOpenAsset,
                                    onEditRealized = { showRealizedDialog = true },
                                    onOpenTransactions = onOpenTransactions,
                                    onOpenCashDetail = onOpenCashDetail,
                                    onOpenSettings = onOpenSettings,
                                    // 首页收益走势卡：周/月/季/年/全部 五档曲线
                                    curve = state.curve,
                                    curveRange = state.curveRange,
                                    curveLoading = state.curveLoading,
                                    onSelectCurveRange = vm::selectCurveRange,
                                    listState = listState,
                                    topInset = topInset,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showPicker) {
            ModalBottomSheet(onDismissRequest = { showPicker = false }) {
                PortfolioPickerContent(
                    portfolios = state.portfolios,
                    onPick = { id ->
                        showPicker = false
                        onOpenAddHolding(id)
                    },
                )
            }
        }
        if (showManageSheet) {
            ModalBottomSheet(onDismissRequest = { showManageSheet = false }) {
                ManageSheetContent(
                    portfolios = state.portfolios,
                    onEdit = { id ->
                        showManageSheet = false
                        onOpenManagePortfolios(id)
                    },
                    onAddHolding = {
                        showManageSheet = false
                        onAddClick()
                    },
                    onCreate = {
                        showManageSheet = false
                        onOpenManagePortfolios(null)
                    },
                )
            }
        }
        if (showRealizedDialog) {
            RealizedPnlDialog(
                currency = state.displayCurrency,
                initial = state.realizedPnl,
                onDismiss = { showRealizedDialog = false },
                onSave = { value ->
                    showRealizedDialog = false
                    vm.saveRealizedPnl(value)
                },
            )
        }
    }
}

/**
 * 顶部栏（Obsidian Glass 设计稿）：页面标题 26sp Bold + 右侧「管理」白色胶囊 + 圆形设置齿轮。
 * 汇率不再挂在标题栏（已移到「家庭资产」页的净资产卡里，作为一行不带底色的说明文字）。
 */
@Composable
private fun HomeHeader(onManageClick: () -> Unit, onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("我的组合", style = ObsidianType.PageTitle, color = TextPrimary, maxLines = 1)
        Spacer(Modifier.weight(1f))
        HeaderPillButton(
            text = "管理",
            onClick = onManageClick,
            onClickLabel = "管理组合",
        )
        Spacer(Modifier.width(8.dp))
        HeaderIconButton(
            icon = GlassIcons.Gear,
            contentDescription = "设置",
            onClick = onOpenSettings,
        )
    }
}

// ---------------------------------------------------------------------------
// 首页收益走势卡（周 / 月 / 季 / 年 / 全部 五档曲线，本机快照口径，已剔除加减仓资金进出）
// ---------------------------------------------------------------------------

private val HOME_CURVE_RANGES = listOf("week", "month", "quarter", "year", "all")
private val HOME_CURVE_LABELS = listOf("周", "月", "季", "年", "全部")

/** 持仓配置调色板：蓝、橙、紫、青、玫、灰蓝（浅色） */
private val ALLOCATION_PALETTE_LIGHT = listOf(
    Color(0xFF6484EA), Color(0xFFF2A43B), Color(0xFF9B7BF0),
    Color(0xFF2FB6A8), Color(0xFFE879A6), Color(0xFF8FA0B8),
)

/** 持仓配置调色板（深色略提亮） */
private val ALLOCATION_PALETTE_DARK = listOf(
    Color(0xFF7E9BFF), Color(0xFFF5B04C), Color(0xFFA894F5),
    Color(0xFF43C7BA), Color(0xFFF08BB4), Color(0xFF9AA9BD),
)

/** 持仓配置色：按持仓顺序取调色板 */
@Composable
private fun allocationColor(index: Int): Color {
    val palette = if (LocalAppColors.current.isDark) ALLOCATION_PALETTE_DARK else ALLOCATION_PALETTE_LIGHT
    return palette[index % palette.size]
}

/** 现金段颜色（占比条 / 图例 / 现金行圆点恒为浅灰蓝） */
@Composable
private fun cashAllocationColor(): Color =
    if (LocalAppColors.current.isDark) Color(0xFF5C6779) else Color(0xFFC7D1DD)

/** 曲线主色（首页收益走势蓝，深色略提亮） */
@Composable
private fun curveAccentColor(): Color =
    if (LocalAppColors.current.isDark) Color(0xFF7E9BFF) else Color(0xFF6484EA)

/**
 * 首页「收益走势」卡：分段切换（周/月/季/年/全部）+ 平滑收益曲线 + 浮动气泡。
 * 点击曲线任意位置可看该点的日期、累计收益金额与区间收益率。
 * 无点位时只留一行灰字占位（不转圈、不弹错——本机还没攒够两天快照时本来就没有曲线）。
 */
@Composable
private fun PerformanceCurveCard(
    curve: PerformanceCurve?,
    range: String,
    currency: String,
    loading: Boolean,
    onSelectRange: (String) -> Unit,
) {
    val colors = LocalAppColors.current
    val accent = curveAccentColor()
    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth(),
        corner = 20.dp,
        contentPaddingHorizontal = 14.dp,
        contentPaddingVertical = 12.dp,
    ) {
        Text("收益走势", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = TextPrimary, maxLines = 1)
        Spacer(Modifier.height(10.dp))
        // 区间分段：左对齐胶囊组，选中项为白胶囊 + 蓝色文字（尺寸按设计稿收紧，避免大字号系统下胶囊发胖）
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(colors.chipLightBg)
                .padding(2.5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HOME_CURVE_RANGES.forEachIndexed { i, key ->
                val selected = key == range
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) colors.surface.copy(alpha = 0.96f) else Color.Transparent)
                        .clickable(onClickLabel = "切换${HOME_CURVE_LABELS[i]}走势") { onSelectRange(key) }
                        .padding(horizontal = 11.dp, vertical = 4.5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = HOME_CURVE_LABELS[i],
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) accent else TextSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        val points = curve?.points.orEmpty()
        if (points.size >= 2) {
            CurveChart(points = points, currency = currency)
        } else {
            Box(Modifier.fillMaxWidth().height(104.dp), contentAlignment = Alignment.Center) {
                if (!loading) {
                    Text(
                        text = if (curve == null) "暂无收益走势" else "还需要再多一天的快照才能画出曲线",
                        fontSize = 12.sp,
                        color = TextTertiary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * 收益曲线：横向网格线 + 零基准虚线 + 右侧竖轴 + 蓝色平滑曲线（Catmull-Rom 转三次贝塞尔）+ 面积渐变。
 * 末端默认选中并显示浮动气泡；点击任意位置选点，气泡跟随到该点（日期 + 累计收益金额 + 区间收益率）。
 */
@Composable
private fun CurveChart(points: List<PerformancePoint>, currency: String) {
    val colors = LocalAppColors.current
    val accent = curveAccentColor()
    val gridColor = colors.dividerColor
    val zeroColor = colors.textTertiary.copy(alpha = 0.55f)
    val n = points.size
    // 点位变化（切区间 / 组合 / 币种）时回到默认选中最后一点（最新日期）
    var selectedIndex by remember(points) { mutableStateOf(points.lastIndex) }
    val values = remember(points) { points.map { it.returnPct.toDouble() } }
    val minValue = remember(values) { minOf(0.0, values.minOrNull() ?: 0.0) }
    val maxValue = remember(values) { maxOf(0.0, values.maxOrNull() ?: 0.0) }
    val span = maxValue - minValue
    // 上下各留 18% 余量：曲线起伏（含样条平滑的轻微过冲）始终落在画布内，不会被裁掉
    val pad = if (span <= 1e-9) 1.0 else span * 0.18
    val lo = minValue - pad
    val hi = maxValue + pad
    val density = LocalDensity.current
    val topPad = with(density) { 6.dp.toPx() }
    val bottomPad = with(density) { 6.dp.toPx() }
    val axisGap = with(density) { 8.dp.toPx() }

    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(104.dp)) {
            val widthPx = constraints.maxWidth.toFloat()
            val heightPx = constraints.maxHeight.toFloat()
            val plotHeight = (heightPx - topPad - bottomPad).coerceAtLeast(1f)
            val axisX = (widthPx - axisGap).coerceAtLeast(1f)
            fun xAt(i: Int): Float = if (n <= 1) 0f else axisX * i / (n - 1)
            fun yAt(v: Double): Float = topPad + ((hi - v) / (hi - lo)).toFloat() * plotHeight

            var bubbleWidthPx by remember(points) { mutableIntStateOf(0) }
            val sel = selectedIndex.coerceIn(0, n - 1)
            val frac = if (n <= 1) 0f else sel.toFloat() / (n - 1)
            val bubbleMargin = with(density) { 12.dp.toPx() }
            val bubbleLift = with(density) { 6.dp.toPx() }
            val bubbleX = (frac * axisX - bubbleWidthPx - bubbleMargin)
                .coerceIn(0f, (widthPx - bubbleWidthPx).coerceAtLeast(0f))

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(points) {
                        detectTapGestures { offset ->
                            val hit = ((offset.x / size.width.toFloat()) * (n - 1)).roundToInt().coerceIn(0, n - 1)
                            selectedIndex = hit
                        }
                    },
            ) {
                // 水平网格线（4 等分）
                for (g in 0..3) {
                    val gy = topPad + plotHeight * g / 3f
                    drawLine(color = gridColor, start = Offset(0f, gy), end = Offset(widthPx, gy), strokeWidth = 1f)
                }
                // 右侧竖直轴
                drawLine(
                    color = gridColor,
                    start = Offset(axisX, topPad),
                    end = Offset(axisX, topPad + plotHeight),
                    strokeWidth = 1f,
                )
                // 零基准虚线
                val zeroY = yAt(0.0)
                if (zeroY in topPad..(topPad + plotHeight)) {
                    drawLine(
                        color = zeroColor,
                        start = Offset(0f, zeroY),
                        end = Offset(axisX, zeroY),
                        strokeWidth = 1.2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f),
                    )
                }

                // 平滑曲线（Catmull-Rom → 三次贝塞尔）；控制点 y 夹在绘图区内，防止陡升陡降时样条冲出画布被裁
                val minPlotY = topPad
                val maxPlotY = topPad + plotHeight
                val linePath = Path().apply {
                    moveTo(xAt(0), yAt(values[0]))
                    for (i in 0 until n - 1) {
                        val i0 = if (i > 0) i - 1 else i
                        val i3 = if (i + 2 < n) i + 2 else i + 1
                        val x0 = xAt(i0); val y0 = yAt(values[i0])
                        val x1 = xAt(i); val y1 = yAt(values[i])
                        val x2 = xAt(i + 1); val y2 = yAt(values[i + 1])
                        val x3 = xAt(i3); val y3 = yAt(values[i3])
                        val c1y = (y1 + (y2 - y0) / 6f).coerceIn(minPlotY, maxPlotY)
                        val c2y = (y2 - (y3 - y1) / 6f).coerceIn(minPlotY, maxPlotY)
                        cubicTo(
                            x1 + (x2 - x0) / 6f, c1y,
                            x2 - (x3 - x1) / 6f, c2y,
                            x2, y2,
                        )
                    }
                }
                // 曲线下面积渐变
                val fillPath = Path().apply {
                    addPath(linePath)
                    lineTo(axisX, topPad + plotHeight)
                    lineTo(xAt(0), topPad + plotHeight)
                    close()
                }
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(accent.copy(alpha = 0.24f), accent.copy(alpha = 0.015f)),
                        startY = topPad,
                        endY = topPad + plotHeight,
                    ),
                )
                drawPath(
                    path = linePath,
                    color = accent,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // 选中点：浅蓝光晕 + 白环 + 蓝芯
                val sx = xAt(sel)
                val sy = yAt(values[sel])
                drawCircle(color = accent.copy(alpha = 0.18f), radius = 7.dp.toPx(), center = Offset(sx, sy))
                drawCircle(color = Color.White, radius = 4.5.dp.toPx(), center = Offset(sx, sy))
                drawCircle(color = accent, radius = 3.dp.toPx(), center = Offset(sx, sy))
            }

            // 浮动气泡：日期 + 累计收益金额 + (区间收益率)
            CurveTooltip(
                point = points[sel],
                currency = currency,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset { IntOffset(bubbleX.roundToInt(), -bubbleLift.roundToInt()) }
                    .onSizeChanged { bubbleWidthPx = it.width },
            )
        }
        Spacer(Modifier.height(6.dp))
        // 日期轴：首 / 约 1/3 / 约 2/3 / 末
        val axisIndices = remember(n) {
            if (n <= 4) (0 until n).toList() else listOf(0, n / 3, n * 2 / 3, n - 1)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            axisIndices.forEach { idx ->
                Text(
                    text = shortCurveDate(points[idx].label),
                    fontSize = 9.sp,
                    color = TextTertiary,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 曲线浮动气泡：白玻璃底 + 轻投影，「12-28  -$5,100.31 (-4.82%)」 */
@Composable
private fun CurveTooltip(point: PerformancePoint, currency: String, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .shadow(6.dp, shape, clip = false, ambientColor = Color(0x1417233A), spotColor = Color(0x2417233A))
            .background(colors.surface.copy(alpha = 0.97f), shape)
            .border(0.5.dp, colors.dividerColor, shape)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(shortCurveDate(point.label), fontSize = 9.5.sp, color = TextSecondary, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Text(
            text = MoneyFormatter.formatWithSymbol(point.profit, currency, signed = true),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextPrimary,
            maxLines = 1,
        )
        Spacer(Modifier.width(3.dp))
        Text(
            text = "(${MoneyFormatter.formatPct(point.returnPct, signed = true)})",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextPrimary,
            maxLines = 1,
        )
    }
}

/** "2026-12-28" → "12-28"（非日期格式的标签原样返回） */
private fun shortCurveDate(label: String): String =
    if (label.length >= 10 && label[4] == '-') label.substring(5) else label

/** 持仓行用：累计收益率保留 1 位小数带正负号（如 -4.8%、+12.3%） */
private fun formatPct1(v: BigDecimal): String {
    val r = v.setScale(1, RoundingMode.HALF_UP)
    val sign = when {
        r.signum() < 0 -> "-"
        r.signum() > 0 -> "+"
        else -> ""
    }
    return sign + r.abs().toPlainString() + "%"
}

@Composable
private fun HomeContent(
    state: HomeUiState,
    onAddClick: () -> Unit,
    onCreatePortfolio: () -> Unit,
    onSelectPortfolio: (String) -> Unit,
    onManagePortfolios: () -> Unit,
    onOpenHolding: (portfolioId: String, holdingId: String) -> Unit,
    onOpenAsset: (symbolKey: String) -> Unit,
    onEditRealized: () -> Unit,
    onOpenTransactions: (portfolioId: String) -> Unit,
    /** 打开组合现金明细页（首页底部「现金」卡「明细 ›」入口） */
    onOpenCashDetail: (portfolioId: String) -> Unit,
    onOpenSettings: () -> Unit,
    /** 首页收益走势卡：曲线 / 区间 / 加载态 / 切换区间 */
    curve: PerformanceCurve? = null,
    curveRange: String = "month",
    curveLoading: Boolean = false,
    onSelectCurveRange: (String) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    topInset: Dp = 0.dp,
) {
    val holdings = state.holdings
    val empty = holdings.isEmpty()

    // 持仓固定按「展示币种」市值从大到小（跨市场/多组合下 ¥5 万的 A 股不会排到 $2 万的美股前面）
    val sortedHoldings = remember(holdings) { holdings.sortedByDescending { it.marketValueDisplay } }
    // Hero 卡头「组合名 · 市场」的市场标签：从当前持仓的 market 推导，多市场用「 · 」连接；无持仓时省略
    val marketLabel = remember(holdings) {
        holdings.map { it.market.uppercase() }.distinct()
            .map { MARKET_SHORT_LABELS[it] ?: it }
            .joinToString(" · ")
            .takeIf { it.isNotBlank() }
    }
    // 现金明细入口：只有具体组合才有独立现金账户，「全部组合」聚合视角不显示明细入口
    val onOpenCash: (() -> Unit)? = state.effectivePortfolioId
        ?.takeIf { it != LocalCalc.ALL_PORTFOLIO_ID }
        ?.let { pid -> { onOpenCashDetail(pid) } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topInset + 8.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "hero") {
            SummaryHeroCard(
                displayCurrency = state.displayCurrency,
                totalValue = state.netAssetValue,
                cashBalance = state.cashBalance,
                totalPnl = state.totalPnl,
                totalPnlPct = state.totalPnlPct,
                todayPnl = state.todayPnl,
                portfolios = state.portfolios,
                selectedPortfolioId = state.effectivePortfolioId,
                allSelected = state.allSelected,
                onSelectPortfolio = onSelectPortfolio,
                onManagePortfolios = onManagePortfolios,
                marketLabel = marketLabel,
                empty = empty,
            )
        }
        // 收益走势卡：曲线按本机每日快照 + 流水现金流算（已剔除加减仓资金进出）
        if (!empty) {
            item(key = "performance_curve") {
                PerformanceCurveCard(
                    curve = curve,
                    range = curveRange,
                    currency = state.displayCurrency,
                    loading = curveLoading,
                    onSelectRange = onSelectCurveRange,
                )
            }
        }
        if (empty && state.portfolios.isEmpty()) {
            item {
                AppCard {
                    EmptyState(
                        title = "还没有组合",
                        subtitle = "先创建一个组合，再添加持仓；换机/重装可直接导入备份",
                        actionText = "新建组合",
                        onAction = onCreatePortfolio,
                    )
                    // 重装恢复入口：本机数据是唯一事实源后，空状态直接给一条去设置页导入的路
                    Text(
                        text = "已有备份？导入恢复 ›",
                        fontSize = 12.sp,
                        color = TextSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClickLabel = "导入备份恢复") { onOpenSettings() }
                            .padding(top = 10.dp, bottom = 2.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else if (empty) {
            item {
                AppCard {
                    EmptyState(
                        title = "还没有持仓",
                        subtitle = "点击下方「添加持仓」添加第一笔持仓",
                        actionText = "添加持仓",
                        onAction = onAddClick,
                    )
                }
            }
            if (state.effectivePortfolioId != null) {
                item(key = "realized_pnl") {
                    CashSection(
                        cash = state.cashBalance,
                        displayCurrency = state.displayCurrency,
                        onOpenCash = state.effectivePortfolioId
                            ?.takeIf { it != LocalCalc.ALL_PORTFOLIO_ID }
                            ?.let { pid -> { onOpenCashDetail(pid) } },
                    )
                }
            }
        } else {
            item(key = "holdings_section") {
                // 持仓合并卡：卡头（持仓标的数 + 口径）+ 占比条 + 图例 + 持仓行 + 现金行（现金不再单独占一张卡）
                HoldingsCard(
                    holdings = sortedHoldings,
                    cash = state.cashBalance,
                    netAssetValue = state.netAssetValue,
                    displayCurrency = state.displayCurrency,
                    onOpenHolding = { h ->
                        val pid = state.effectivePortfolioId
                        if (pid != null && h.id != null) onOpenHolding(pid, h.id) else onOpenAsset(h.symbolKey)
                    },
                    onOpenCash = onOpenCash,
                )
            }
        }
    }
}

/** 市场代码 → 短标签（首页 Hero 卡头「ETF · 美股」） */
private val MARKET_SHORT_LABELS = mapOf("US" to "美股", "CN" to "A股", "HK" to "港股")

/**
 * 首页占位（v1.36.13）：数据都在本机缓存里，进页面几十毫秒内就会被 [HomeViewModel] 的缓存预填铺满，
 * 所以这里不再转圈——用一版静态骨架顶住首帧，避免「转圈一闪」这种观感噪音。骨架不带任何动画。
 */
@Composable
private fun HomeLoadingPlaceholder(topInset: Dp = 108.dp) {
    val colors = LocalAppColors.current
    val blockShape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(top = topInset),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(168.dp)
                .clip(blockShape)
                .background(colors.glassCard),
        )
        repeat(3) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(66.dp)
                    .clip(blockShape)
                    .background(colors.glassCard),
            )
        }
    }
}
@Composable
private fun SummaryHeroCard(
    displayCurrency: String,
    totalValue: BigDecimal,
    /** 组合现金（展示币种）：> 0 时在主数字下方标一行「含现金」 */
    cashBalance: BigDecimal = BigDecimal.ZERO,
    totalPnl: BigDecimal,
    totalPnlPct: BigDecimal,
    todayPnl: List<TodayPnl>,
    portfolios: List<PortfolioBrief>,
    selectedPortfolioId: String?,
    /** 是否处于「全部组合」聚合视角（标题与勾选态都按它走） */
    allSelected: Boolean = false,
    /** 卡头市场标签（「ETF · 美股」里的「美股」），无持仓时 null */
    marketLabel: String? = null,
    onSelectPortfolio: (String) -> Unit,
    onManagePortfolios: () -> Unit,
    empty: Boolean,
) {
    val pnlColors = LocalPnlColors.current
    val selectedName = if (allSelected) {
        LocalCalc.ALL_PORTFOLIO_NAME
    } else {
        portfolios.firstOrNull { it.id == selectedPortfolioId }?.name
            ?: portfolios.firstOrNull()?.name
            ?: "我的组合"
    }
    val titleText = if (marketLabel.isNullOrBlank()) selectedName else "$selectedName · $marketLabel"
    // 有两个以上组合时才给「全部组合」入口；只有一个组合时它和单组合没有区别
    val showAllEntry = portfolios.size > 1
    val switchable = portfolios.size > 1
    var menuOpen by remember { mutableStateOf(false) }

    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth(),
        corner = 22.dp,
        hero = true,
        contentPadding = 12.dp,
    ) {
        // 卡头：组合名（可切换） + 管理
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(enabled = switchable, onClickLabel = "切换组合") { menuOpen = true }
                        .padding(vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = titleText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (showAllEntry) {
                        // 「全部组合」是跨组合合计视角（只读）：放第一位，与单组合同一套选中样式
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = LocalCalc.ALL_PORTFOLIO_NAME,
                                    fontSize = 14.sp,
                                    fontWeight = if (allSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (allSelected) TextPrimary else TextSecondary,
                                )
                            },
                            trailingIcon = if (allSelected) {
                                {
                                    Icon(
                                        imageVector = GlassIcons.Check,
                                        contentDescription = null,
                                        tint = TextPrimary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                menuOpen = false
                                if (!allSelected) onSelectPortfolio(LocalCalc.ALL_PORTFOLIO_ID)
                            },
                        )
                    }
                    portfolios.forEach { p ->
                        val active = !allSelected && p.id == selectedPortfolioId
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = p.name,
                                    fontSize = 14.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (active) TextPrimary else TextSecondary,
                                )
                            },
                            trailingIcon = if (active) {
                                {
                                    Icon(
                                        imageVector = GlassIcons.Check,
                                        contentDescription = null,
                                        tint = TextPrimary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                menuOpen = false
                                if (!active) onSelectPortfolio(p.id)
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClickLabel = "管理组合", onClick = onManagePortfolios)
                    .padding(start = 8.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = GlassIcons.Gear,
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("管理", fontSize = 11.sp, color = TextSecondary, maxLines = 1)
            }
        }
        Spacer(Modifier.height(2.dp))
        Text("总资产净值 ($displayCurrency)", color = TextSecondary, fontSize = 12.sp)
        Spacer(Modifier.height(1.dp))
        HeroBalance(amount = if (empty) null else totalValue, currency = displayCurrency)
        if (!empty && cashBalance.signum() > 0) {
            Spacer(Modifier.height(1.dp))
            Text(
                text = "含现金 ${MoneyFormatter.formatWithSymbol(cashBalance, displayCurrency)}",
                fontSize = 10.sp,
                color = TextTertiary,
                maxLines = 1,
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 5.dp), color = DividerColor, thickness = 0.5.dp)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            // 左列：今日盈亏 —— 按市场逐行展示，永不相加（业务不变量 #2）；金额与涨跌幅胶囊同行
            Column(Modifier.weight(1f)) {
                Text("今日盈亏", color = TextSecondary, fontSize = 10.5.sp)
                Spacer(Modifier.height(3.dp))
                if (empty || todayPnl.isEmpty()) {
                    Text("—", style = ObsidianType.PnlAmount, color = TextPrimary)
                } else {
                    val single = todayPnl.size == 1
                    todayPnl.forEach { row ->
                        TodayPnlInline(row = row, showLabel = !single, pnlColors = pnlColors)
                    }
                }
            }
            Box(
                Modifier
                    .padding(horizontal = 10.dp)
                    .fillMaxHeight()
                    .width(0.5.dp)
                    .background(DividerColor),
            )
            // 右列：累计总收益 —— 金额与涨跌幅胶囊同行
            Column(Modifier.weight(1f)) {
                Text("累计总收益", color = TextSecondary, fontSize = 10.5.sp)
                Spacer(Modifier.height(3.dp))
                if (empty) {
                    Text("—", style = ObsidianType.PnlAmount, color = TextPrimary)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = MoneyFormatter.formatWithSymbol(totalPnl, displayCurrency, signed = true),
                            color = pnlColors.colorFor(totalPnl),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(6.dp))
                        HeroPill(color = pnlColors.colorFor(totalPnlPct), text = MoneyFormatter.formatPct(totalPnlPct, signed = true))
                    }
                }
            }
        }
    }
}

/** Hero 卡紧凑涨跌幅胶囊（与金额同行）：窄内边距 + 小号文字，保证金额和胶囊都能整行显示不被截断 */
@Composable
private fun HeroPill(color: Color, text: String) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(color.copy(alpha = 0.14f), shape)
            .padding(horizontal = 6.dp, vertical = 2.5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 9.5.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** Hero 主金额：币种符号 23sp SemiBold + 整数 36sp Bold + 小数 21sp Medium 弱化（等宽数字） */
@Composable
private fun HeroBalance(amount: BigDecimal?, currency: String) {
    if (amount == null) {
        Text("—", style = ObsidianType.HeroInteger, color = TextPrimary)
        return
    }
    val formatted = MoneyFormatter.formatAmount(amount)
    val dotIndex = formatted.indexOf('.')
    val intPart = if (dotIndex >= 0) formatted.substring(0, dotIndex) else formatted
    val decPart = if (dotIndex >= 0) formatted.substring(dotIndex) else ""
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            text = MoneyFormatter.currencySymbol(currency).trim(),
            style = ObsidianType.HeroCurrency.copy(fontSize = 19.sp, lineHeight = 21.sp),
            color = TextPrimary,
            modifier = Modifier.padding(bottom = 3.dp),
            maxLines = 1,
        )
        Spacer(Modifier.width(2.dp))
        Text(text = intPart, style = ObsidianType.HeroInteger.copy(fontSize = 30.sp, lineHeight = 32.sp), color = TextPrimary, maxLines = 1)
        if (decPart.isNotEmpty()) {
            Text(
                text = decPart,
                style = ObsidianType.HeroDecimal.copy(fontSize = 18.sp, lineHeight = 21.sp),
                color = TextDecimal,
                modifier = Modifier.padding(bottom = 1.dp),
                maxLines = 1,
            )
        }
    }
}

/** Hero 左列「今日盈亏」单行：金额 + 涨跌幅胶囊同行（单市场隐去市场名；多市场每行带市场名，永不相加） */
@Composable
private fun TodayPnlInline(row: TodayPnl, showLabel: Boolean, pnlColors: PnlColors) {
    val color = pnlColors.colorFor(row.amount)
    Row(
        modifier = Modifier.padding(bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showLabel) {
            Text(row.label, color = TextSecondary, fontSize = 10.sp, maxLines = 1)
        }
        Text(
            text = MoneyFormatter.formatWithSymbol(row.amount, row.currency, signed = true),
            color = color,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        HeroPill(color = color, text = MoneyFormatter.formatPct(row.pct, signed = true))
    }
}

/**
 * 持仓合并卡：⓪ 卡头「持仓标的 (N) …… 当前持仓 · 累计盈亏」① 资产配置占比条（蓝/橙/紫… + 现金灰段）与图例
 * ② 持仓行（圆点 + 代码…市值 / 股数·现价…今日涨跌·累计盈亏）③ 现金行并入卡底（含「明细 ›」入口）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HoldingsCard(
    holdings: List<HoldingBasic>,
    cash: BigDecimal,
    netAssetValue: BigDecimal,
    displayCurrency: String,
    onOpenHolding: (HoldingBasic) -> Unit,
    /** 现金行「明细 ›」入口；「全部组合」聚合视角没有单一现金账户，传 null 不显示入口 */
    onOpenCash: (() -> Unit)?,
) {
    val pnlColors = LocalPnlColors.current
    val cashWeight = if (netAssetValue.signum() > 0) {
        cash.multiply(HUNDRED).divide(netAssetValue, 2, RoundingMode.HALF_UP)
    } else BigDecimal.ZERO
    val cashColor = cashAllocationColor()
    val barShape = RoundedCornerShape(99.dp)
    val showCash = cash.signum() > 0 || onOpenCash != null

    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth(),
        corner = 20.dp,
        contentPaddingHorizontal = 12.dp,
        contentPaddingVertical = 10.dp,
    ) {
        // ⓪ 卡头：持仓标的数量 + 口径说明（收进卡片内，不再悬在卡外）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "持仓标的 (${holdings.size})",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "当前持仓 · 累计盈亏",
                fontSize = 10.sp,
                color = TextTertiary,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(10.dp))
        // ① 资产配置占比条：持仓按权重 + 现金灰段
        Row(
            modifier = Modifier.fillMaxWidth().height(8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        ) {
            holdings.forEachIndexed { index, h ->
                val c = allocationColor(index)
                Box(
                    Modifier
                        .weight(h.weight.toFloat().coerceAtLeast(0.01f))
                        .fillMaxHeight()
                        .clip(barShape)
                        .background(Brush.horizontalGradient(listOf(c.copy(alpha = 0.80f), c))),
                )
            }
            if (cash.signum() > 0) {
                // 现金 0.03% 按真实比例只有 0.1dp 看不见，最小给 0.8 的权重让灰段可辨识
                Box(
                    Modifier
                        .weight(cashWeight.toFloat().coerceAtLeast(0.8f))
                        .fillMaxHeight()
                        .clip(barShape)
                        .background(cashColor),
                )
            }
        }
        Spacer(Modifier.height(9.dp))
        // ② 图例：圆点 + 名称 + 占比
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            holdings.forEachIndexed { index, h ->
                AllocationLegendItem(
                    label = h.symbol,
                    pct = MoneyFormatter.formatPct(h.weight),
                    dotColor = allocationColor(index),
                )
            }
            if (cash.signum() > 0) {
                AllocationLegendItem(
                    label = "现金",
                    pct = MoneyFormatter.formatPct(cashWeight),
                    dotColor = cashColor,
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        // ③ 持仓行
        holdings.forEachIndexed { index, h ->
            if (index > 0) HorizontalDivider(color = DividerColor, thickness = 0.5.dp)
            HoldingRow(
                holding = h,
                dotColor = allocationColor(index),
                displayCurrency = displayCurrency,
                pnlColors = pnlColors,
                onClick = { onOpenHolding(h) },
            )
        }
        // ④ 现金行并入卡底
        if (showCash) {
            HorizontalDivider(color = DividerColor, thickness = 0.5.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .then(
                        if (onOpenCash != null) Modifier.clickable(onClickLabel = "查看现金明细", onClick = onOpenCash)
                        else Modifier,
                    )
                    .padding(top = 12.dp, bottom = 8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(cashColor))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "现金 ($displayCurrency)",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = MoneyFormatter.formatWithSymbol(cash, displayCurrency),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 17.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (onOpenCash != null) "账户现金 · 明细 ›" else "账户现金",
                        fontSize = 9.5.sp,
                        color = if (onOpenCash != null) TextSecondary else TextTertiary,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "占比 ${MoneyFormatter.formatPct(cashWeight)}",
                        fontSize = 9.5.sp,
                        color = TextTertiary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 占比条图例：彩色圆点 + 名称（次要色）+ 占比（主色） */
@Composable
private fun AllocationLegendItem(label: String, pct: String, dotColor: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 9.5.sp, color = TextSecondary, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        Text(pct, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary.copy(alpha = 0.78f), maxLines = 1)
    }
}

/**
 * 持仓行（两行式，保证在系统大字号下也不截断）：
 * ① 圆点 + 代码 + 今日涨跌胶囊 …… 市值（展示币种）；
 * ② 股数 · 现价（原币）…… 累计盈亏金额 (1 位小数 %)
 * 成本价 / 占比只在详情页与图例看；涨跌颜色一律走 LocalPnlColors（跟随用户的绿涨红跌设置）
 */
@Composable
private fun HoldingRow(
    holding: HoldingBasic,
    dotColor: Color,
    displayCurrency: String,
    pnlColors: PnlColors,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(8.dp))
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = holding.symbol,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // 今日涨跌幅做成小胶囊放在代码右侧，第二行只留「股数·现价」和「累计盈亏」两段，避免互相挤占
                holding.todayPnlPct?.let { today ->
                    Spacer(Modifier.width(6.dp))
                    HeroPill(color = pnlColors.colorFor(today), text = MoneyFormatter.formatPct(today, signed = true))
                }
                if (holding.stale) {
                    Spacer(Modifier.width(4.dp))
                    StaleTag()
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = MoneyFormatter.formatWithSymbol(holding.marketValueDisplay, displayCurrency),
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 17.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${formatShares(holding.quantity)} 股 · 现价 ${MoneyFormatter.formatWithSymbol(holding.lastPrice, holding.currency)}",
                fontSize = 9.5.sp,
                color = TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "累计 ${MoneyFormatter.formatWithSymbol(holding.pnlDisplay, displayCurrency, signed = true)} (${formatPct1(holding.pnlPct)})",
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = pnlColors.colorFor(holding.pnlDisplay),
                maxLines = 1,
            )
        }
    }
}

/** 列表内的持股数：整股取整（111.0621 → 111），不足 1 股才保留小数（0.5 份不会被四舍五入成 1） */
private fun formatShares(q: BigDecimal): String =
    if (q.abs() >= BigDecimal.ONE) q.setScale(0, RoundingMode.HALF_UP).toPlainString()
    else MoneyFormatter.formatQuantity(q)

private val HUNDRED: BigDecimal = BigDecimal(100)

/**
 * 已实现盈亏压缩条（LiquidGlassCard corner=16）：单行「已实现盈亏 ⓘ …… +$1,280.00 修改」；
 * 口径说明收进 ⓘ 点击展开的深色玻璃 tooltip（不占默认高度）。
 */
/**
 * 组合现金卡（替换原「已实现盈亏」卡）：只展示一个数——现金余额 + 「明细 ›」入口。
 * 已实现盈亏 / 已再投资 / 已取出这些说明全部收进现金明细页顶部，首页不占高度。
 */
@Composable
private fun CashSection(
    cash: BigDecimal,
    displayCurrency: String,
    /** 「明细 ›」入口；「全部组合」聚合视角没有单一现金账户，传 null 就不显示入口 */
    onOpenCash: (() -> Unit)?,
) {
    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth(),
        corner = 18.dp,
        contentPaddingHorizontal = 13.dp,
        contentPaddingVertical = 12.dp,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("现金", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text(
                text = MoneyFormatter.formatWithSymbol(cash, displayCurrency),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = if (cash.signum() == 0) TextSecondary else TextPrimary,
                maxLines = 1,
                modifier = Modifier.padding(end = 4.dp),
            )
            if (onOpenCash != null) {
                Text(
                    text = "明细 ›",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PrimaryBlue,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenCash)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun RealizedPnlSection(
    realizedPnl: BigDecimal,
    displayCurrency: String,
    /** 「流水 ›」入口；「全部组合」聚合视角没有单一账本，传 null 就不显示入口 */
    onOpenLedger: (() -> Unit)?,
) {
    val pnlColors = LocalPnlColors.current
    var showTip by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        LiquidGlassCard(
            modifier = Modifier.fillMaxWidth(),
            corner = 18.dp,
            contentPaddingHorizontal = 13.dp,
            contentPaddingVertical = 12.dp,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("已实现盈亏", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, maxLines = 1)
                Spacer(Modifier.width(2.dp))
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClickLabel = "已实现盈亏口径说明") { showTip = !showTip },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = GlassIcons.Info,
                        contentDescription = "已实现盈亏说明",
                        tint = if (showTip) PrimaryBlue else TextTertiary,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = MoneyFormatter.formatWithSymbol(realizedPnl, displayCurrency, signed = true),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (realizedPnl.signum() == 0) TextSecondary else pnlColors.colorFor(realizedPnl),
                    maxLines = 1,
                    modifier = Modifier.padding(end = 4.dp),
                )
                if (onOpenLedger != null) {
                    Text(
                        text = "流水 ›",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PrimaryBlue,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenLedger)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }
        }
        AnimatedVisibility(visible = showTip) {
            Box(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SurfaceWhite)
                    .glassEdge(cornerRadius = 12.dp, strength = 0.7f)
                    .border(1.dp, PrimaryBlue.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = "之前已卖出持仓的盈亏（$displayCurrency）；现在由「流水」自动结算（期初 + 卖出/分红/费用）。",
                    fontSize = 12.sp,
                    color = TextSecondary,
                    lineHeight = 17.sp,
                )
            }
        }
    }
}

@Composable
private fun RealizedPnlDialog(
    currency: String,
    initial: BigDecimal,
    onDismiss: () -> Unit,
    onSave: (BigDecimal) -> Unit,
) {
    var input by remember {
        mutableStateOf(if (initial.signum() == 0) "" else initial.stripTrailingZeros().toPlainString())
    }
    val parsed: BigDecimal? = if (input.isBlank()) BigDecimal.ZERO else parseSignedDecimal(input)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("已实现盈亏（$currency）", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = sanitizeSignedDecimalInput(it).take(20) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = parsed == null,
                    label = { Text("金额（可填负数）") },
                    placeholder = { Text("例如 120.50 或 -80") },
                    trailingIcon = {
                        TextButton(onClick = {
                            input = if (input.startsWith("-")) input.drop(1) else "-$input"
                        }) { Text("±", fontSize = 16.sp) }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(12.dp),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (parsed == null) "请输入合法数字，最多 6 位小数"
                    else "用于补录之前已卖出持仓的盈亏；单独展示，不计入持仓市值与浮动盈亏。",
                    fontSize = 12.sp,
                    color = if (parsed == null) ErrorRed else TextTertiary,
                    lineHeight = 16.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { parsed?.let(onSave) }, enabled = parsed != null) {
                Text("保存", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun PortfolioPickerContent(portfolios: List<PortfolioBrief>, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
        Text("选择要添加持仓的组合", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        Spacer(Modifier.height(8.dp))
        portfolios.forEach { p ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(p.id) }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(p.name, fontSize = 16.sp, color = TextPrimary, modifier = Modifier.weight(1f))
                Text("${p.baseCurrency} · ${p.holdingsCount} 只", fontSize = 13.sp, color = TextSecondary)
            }
        }
    }
}

@Composable
private fun ManageSheetContent(
    portfolios: List<PortfolioBrief>,
    onEdit: (String) -> Unit,
    onAddHolding: () -> Unit,
    onCreate: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
        Text("组合管理", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        Spacer(Modifier.height(8.dp))
        portfolios.forEach { p ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onEdit(p.id) }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontSize = 16.sp, color = TextPrimary)
                    Text("基准币种 ${p.baseCurrency}", fontSize = 12.sp, color = TextSecondary)
                }
                Text("编辑", fontSize = 14.sp, color = PrimaryBlue)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onAddHolding)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("＋ 添加持仓", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onCreate)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("＋ 新建组合", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        }
    }
}

@Composable
private fun gradeColor(grade: String?): Color = when (grade) {
    "A" -> TextPrimary
    "B" -> PrimaryBlue
    "C" -> WarningYellow
    "D" -> UpRed
    else -> TextTertiary
}
