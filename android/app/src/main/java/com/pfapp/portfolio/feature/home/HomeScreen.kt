package com.pfapp.portfolio.feature.home

import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import android.content.Context

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.pfapp.portfolio.core.ui.components.GlassScrollTracker
import com.pfapp.portfolio.core.ui.components.glassContentHazeSource
import com.pfapp.portfolio.core.ui.components.Banner
import com.pfapp.portfolio.core.ui.components.EmptyState
import com.pfapp.portfolio.core.ui.components.ErrorFull
import com.pfapp.portfolio.core.ui.components.FilterPill
import com.pfapp.portfolio.core.ui.components.GlassCircleIconButton
import com.pfapp.portfolio.core.ui.components.GlassHeaderScaffold
import com.pfapp.portfolio.core.ui.components.GlassIcons
import com.pfapp.portfolio.core.ui.components.GlassScrollHeader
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
import com.pfapp.portfolio.domain.model.AiDiagnosisState
import com.pfapp.portfolio.domain.model.FeedItem
import com.pfapp.portfolio.domain.model.Health
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.TodayPnl
import com.pfapp.portfolio.domain.model.Warning
import com.pfapp.portfolio.feature.aidiagnosis.AiDiagnosisViewModel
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
    onOpenArticle: (url: String, title: String) -> Unit,
    onOpenAiDiagnosis: () -> Unit,
    onOpenPerformance: (portfolioId: String?) -> Unit,
    onOpenTransactions: (portfolioId: String) -> Unit,
    dataChanged: Boolean,
    toastMessage: String?,
    onEventsConsumed: () -> Unit,
    modifier: Modifier = Modifier,
    vm: HomeViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    // 首页「组合体检」卡上要展示 AI 体检结果：复用 AI 诊断页的 ViewModel（GET 不消耗次数），
    // 回到首页时静默拉一次，AI 那边刚生成完的报告能立刻反映到卡片上
    val aiVm: AiDiagnosisViewModel = hiltViewModel()
    val aiState by aiVm.uiState.collectAsStateWithLifecycle()
    // 极简记账模式不展示 AI 入口，也就不在进页面时多拉一次诊断状态
    LaunchedEffect(state.minimalMode) {
        if (!state.minimalMode) aiVm.onScreenShown()
    }
    // 每次回到前台/切回本页都静默拉一次服务端 AI 体检状态，保证首页卡片和 AI 诊断页永远是同一份数据
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) aiVm.onScreenShown()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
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
                    GlassScrollTracker(listState)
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
                                HomeHeader(onAddClick = onAddClick)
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
                                    onOpenArticle = onOpenArticle,
                                    onOpenAiDiagnosis = onOpenAiDiagnosis,
                                    aiCheck = aiState.state,
                                    // 「全部组合」的收益曲线走「所有组合按日加总」（portfolioId = null）
                                    onOpenPerformance = {
                                        onOpenPerformance(
                                            state.effectivePortfolioId
                                                ?.takeIf { it != LocalCalc.ALL_PORTFOLIO_ID },
                                        )
                                    },
                                    onEditRealized = { showRealizedDialog = true },
                                    onOpenTransactions = onOpenTransactions,
                                    onRetryFeed = { vm.loadFeed(force = true) },
                                    onOpenSettings = onOpenSettings,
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
 * 顶部栏（Obsidian Glass）：页面标题 26sp Bold + 右侧 38dp 圆形「＋」按钮。
 * 汇率不再挂在标题栏（已移到「家庭资产」页的净资产卡里，作为一行不带底色的说明文字）。
 */
@Composable
private fun HomeHeader(onAddClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("我的组合", style = ObsidianType.PageTitle, color = TextPrimary, maxLines = 1)
        Spacer(Modifier.weight(1f))
        GlassCircleIconButton(
            onClick = onAddClick,
            icon = GlassIcons.Plus,
            contentDescription = "添加持仓",
        )
    }
}

/** 收益走势入口：一行白玻璃条，右侧小字说明口径 */
@Composable
private fun PerformanceEntryRow(onClick: () -> Unit) {
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("收益走势", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            Text(
                text = "周 / 月 / 季 / 年 · 已剔除加减仓 ›",
                fontSize = 11.5.sp,
                color = TextTertiary,
                maxLines = 1,
            )
        }
    }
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
    onOpenArticle: (url: String, title: String) -> Unit,
    onOpenAiDiagnosis: () -> Unit,
    aiCheck: AiDiagnosisState?,
    onOpenPerformance: () -> Unit,
    onEditRealized: () -> Unit,
    onOpenTransactions: (portfolioId: String) -> Unit,
    onRetryFeed: () -> Unit,
    onOpenSettings: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
    topInset: Dp = 0.dp,
) {
    val holdings = state.holdings
    val empty = holdings.isEmpty()
    val health = state.overview?.health ?: state.summary?.health
    val healthWarnings = health?.warnings.orEmpty()

    // 排序：默认按市值（仓位大小）从大到小；切到「涨跌幅」按今日涨跌幅从高到低（无今日数据的排最后）
    var sortByChange by remember { mutableStateOf(false) }
    val sortedHoldings = remember(holdings, sortByChange) {
        // 跨市场/多组合下必须按「展示币种」的市值排序，否则 ¥5 万的 A 股会排到 $2 万（≈¥14 万）的美股前面
        if (!sortByChange) holdings.sortedByDescending { it.marketValueDisplay }
        else holdings.sortedWith { a, b ->
            val av = a.todayPnlPct ?: MISSING_CONTRIBUTION
            val bv = b.todayPnlPct ?: MISSING_CONTRIBUTION
            bv.compareTo(av)
        }
    }

    // 「持仓动态」筛选与折叠
    var feedFilter by remember { mutableStateOf(FEED_FILTER_ALL) }
    var feedExpanded by remember { mutableStateOf(false) }
    val feedItems = state.feedItems

    // 体检 warnings 已经以「紧凑风险预警条」置顶展示（不再在统一资讯流里重复出现）
    fun isHealthWarning(item: FeedItem): Boolean =
        item.kind == "warning" && (item.source == "体检" || item.id.startsWith("health:"))

    val filteredFeed = remember(feedItems, feedFilter) {
        when (feedFilter) {
            FEED_FILTER_NEWS -> feedItems.filter { it.kind == "news" }
            FEED_FILTER_COMMUNITY -> feedItems.filter { it.kind == "community" }
            FEED_FILTER_RATING -> feedItems.filter { it.kind == "rating" }
            FEED_FILTER_DIVIDEND -> feedItems.filter { it.kind == "dividend" }
            FEED_FILTER_WARNING -> feedItems.filter { it.kind == "warning" && !isHealthWarning(it) }
            else -> feedItems.filter { !isHealthWarning(it) }
        }
    }
    // v1.20.0：社区筛选也先折叠 5 条，点「展开全部」再渲染，避免一次性组合上百条帖子造成滑动卡顿
    val showAllFeed = feedExpanded
    val shownFeed = if (showAllFeed) filteredFeed else filteredFeed.take(FEED_COLLAPSED_COUNT)
    // 风险预警条：全部 / 风险筛选下展示；在「全部」里点「忽略」后，这条风险不再出现在全部下（风险页仍全部展示）
    val context = LocalContext.current
    val riskPrefs = remember { context.applicationContext.getSharedPreferences("home_risk_prefs", Context.MODE_PRIVATE) }
    var ignoredRiskKeys by remember {
        mutableStateOf(riskPrefs.getStringSet("ignored", emptySet())?.toSet() ?: emptySet())
    }
    fun riskKey(w: Warning): String = w.code + "|" + w.title
    val visibleRiskWarnings = if (feedFilter == FEED_FILTER_WARNING) healthWarnings else healthWarnings.filter { riskKey(it) !in ignoredRiskKeys }
    val showRiskBanners = visibleRiskWarnings.isNotEmpty() && (feedFilter == FEED_FILTER_ALL || feedFilter == FEED_FILTER_WARNING)
    // 已有内容后后台刷新失败/刷新中都不隐藏旧列表；只有首次加载（无内容）才显示加载/失败态
    // 极简记账模式：整块「持仓动态」都不出现（也不会有请求）
    val showFeed = !state.minimalMode && (feedItems.isNotEmpty() || state.feedLoading || state.feedError != null)

    LazyColumn(
        modifier = Modifier.fillMaxSize().glassContentHazeSource(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topInset + 8.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "hero") {
            SummaryHeroCard(
                displayCurrency = state.displayCurrency,
                totalValue = state.totalValue,
                totalPnl = state.totalPnl,
                totalPnlPct = state.totalPnlPct,
                todayPnl = state.todayPnl,
                portfolios = state.portfolios,
                selectedPortfolioId = state.effectivePortfolioId,
                allSelected = state.allSelected,
                onSelectPortfolio = onSelectPortfolio,
                onManagePortfolios = onManagePortfolios,
                empty = empty,
            )
        }
        if (!empty && !state.minimalMode) {
            item(key = "health_entry") {
                HealthEntryCard(aiCheck = aiCheck, onClick = onOpenAiDiagnosis)
            }
        }
        // 收益走势入口：曲线按本机每日快照 + 流水现金流算（已剔除加减仓资金进出）
        if (!empty) {
            item(key = "performance_entry") {
                PerformanceEntryRow(onClick = onOpenPerformance)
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
                        subtitle = "点击右上角 + 添加第一笔持仓",
                        actionText = "添加持仓",
                        onAction = onAddClick,
                    )
                }
            }
            if (state.effectivePortfolioId != null) {
                item(key = "realized_pnl") {
                    RealizedPnlSection(
                        realizedPnl = state.realizedPnl,
                        displayCurrency = state.displayCurrency,
                        onOpenLedger = state.effectivePortfolioId
                            ?.takeIf { it != LocalCalc.ALL_PORTFOLIO_ID }
                            ?.let { pid -> { onOpenTransactions(pid) } },
                    )
                }
            }
        } else {
            item(key = "holdings_section") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("持仓标的（${holdings.size}）", style = ObsidianType.SectionTitle, color = TextPrimary)
                        Spacer(Modifier.weight(1f))
                        SortOption("当前股价", selected = !sortByChange) { sortByChange = false }
                        Text(" · ", style = ObsidianType.SectionMeta, color = TextTertiary)
                        SortOption("涨跌幅", selected = sortByChange) { sortByChange = true }
                    }
                    // 设计稿：所有持仓放在同一张液态玻璃卡片里，行与行之间用 0.5dp 分隔线
                    LiquidGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        corner = 20.dp,
                        contentPaddingHorizontal = 12.dp,
                        contentPaddingVertical = 0.dp,
                    ) {
                        sortedHoldings.forEachIndexed { index, h ->
                            if (index > 0) {
                                HorizontalDivider(color = DividerColor, thickness = 0.5.dp)
                            }
                            HoldingCard(
                                holding = h,
                                displayCurrency = state.displayCurrency,
                                onClick = {
                                    val pid = state.effectivePortfolioId
                                    if (pid != null && h.id != null) onOpenHolding(pid, h.id) else onOpenAsset(h.symbolKey)
                                },
                            )
                        }
                    }
                }
            }
            if (state.effectivePortfolioId != null) {
                item(key = "realized_pnl") {
                    RealizedPnlSection(
                        realizedPnl = state.realizedPnl,
                        displayCurrency = state.displayCurrency,
                        onOpenLedger = state.effectivePortfolioId
                            ?.takeIf { it != LocalCalc.ALL_PORTFOLIO_ID }
                            ?.let { pid -> { onOpenTransactions(pid) } },
                    )
                }
            }
            if (showFeed) {
                item(key = "feed_header") {
                    FeedSectionHeader(
                        loading = state.feedLoading,
                        filter = feedFilter,
                        onFilter = { feedFilter = it },
                    )
                }
                if (showRiskBanners) {
                    item(key = "risk_banners") {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            visibleRiskWarnings.forEach { w ->
                                RiskAlertBanner(
                                    warning = w,
                                    onClick = onOpenAiDiagnosis,
                                    onIgnore = if (feedFilter == FEED_FILTER_ALL) {
                                        {
                                            val next = ignoredRiskKeys + riskKey(w)
                                            ignoredRiskKeys = next
                                            riskPrefs.edit().putStringSet("ignored", next).apply()
                                        }
                                    } else null,
                                )
                            }
                        }
                    }
                }
                if (filteredFeed.isEmpty() && state.feedError != null && !state.feedLoading) {
                    item(key = "feed_error") {
                        AppCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "动态加载失败：${state.feedError}",
                                    fontSize = 13.sp,
                                    color = TextSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "重试",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PrimaryBlue,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(onClick = onRetryFeed)
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                } else if (filteredFeed.isEmpty() && state.feedLoading) {
                    item(key = "feed_loading") {
                        AppCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = PrimaryBlue)
                                Spacer(Modifier.width(8.dp))
                                Text("正在加载持仓相关的新闻、社区讨论、评级与风险提示…", fontSize = 13.sp, color = TextSecondary)
                            }
                        }
                    }
                } else if (filteredFeed.isEmpty() && !showRiskBanners) {
                    item(key = "feed_empty") {
                        AppCard { Text(feedEmptyText(feedFilter), fontSize = 13.sp, color = TextSecondary) }
                    }
                } else {
                    if (showAllFeed) {
                        // v1.20.1：展开全部 / 社区长列表时改为拆成独立的 LazyColumn item 懒加载，
                        // 不再把几十上百条 FeedRow 全塞进同一张 LiquidGlassCard（超高 item 会在滑动时持续整块重绘 / 测量）。
                        itemsIndexed(
                            items = filteredFeed,
                            key = { index, item -> "feed_${index}_${item.id}" },
                        ) { _, item ->
                            FeedRowCard(
                                item = item,
                                onOpenUrl = { url ->
                                    url?.takeIf { it.isNotBlank() }?.let { onOpenArticle(it, item.title) }
                                },
                            )
                        }
                    } else if (shownFeed.isNotEmpty()) {
                        // 折叠态（≤5 条）：保留统一资讯流合卡 + 0.5dp 分隔线，高阅读密度且高度可控
                        item(key = "feed_unified_card") {
                            LiquidGlassCard(
                                modifier = Modifier.fillMaxWidth(),
                                corner = 20.dp,
                                contentPaddingHorizontal = 12.dp,
                                contentPaddingVertical = 4.dp,
                            ) {
                                shownFeed.forEachIndexed { index, item ->
                                    if (index > 0) {
                                        HorizontalDivider(color = DividerColor, thickness = 0.5.dp)
                                    }
                                    FeedRow(
                                        item = item,
                                        onOpenUrl = { url ->
                                            url?.takeIf { it.isNotBlank() }?.let { onOpenArticle(it, item.title) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                    if (filteredFeed.size > FEED_COLLAPSED_COUNT) {
                        item(key = "feed_toggle") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { feedExpanded = !feedExpanded }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (feedExpanded) "收起" else "展开全部（${filteredFeed.size} 条）",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = PrimaryBlue,
                                )
                            }
                        }
                    }
                    item(key = "feed_disclaimer") {
                        Text(
                            text = "资讯、评级与分红来自第三方公开来源（Finnhub / Yahoo Finance / Google News / 东方财富）；社区讨论来自 Bluesky / 雪球 / Hacker News / 东方财富股吧，为用户个人观点、不代表事实；以上内容可能存在延迟或缺失，仅供参考，不构成投资建议。",
                            fontSize = 11.sp,
                            color = TextTertiary,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

private const val FEED_COLLAPSED_COUNT = 5
private const val FEED_FILTER_ALL = 0
private const val FEED_FILTER_NEWS = 1
private const val FEED_FILTER_RATING = 2
private const val FEED_FILTER_DIVIDEND = 3
private const val FEED_FILTER_WARNING = 4
private const val FEED_FILTER_COMMUNITY = 5
private val MISSING_CONTRIBUTION: BigDecimal = BigDecimal("-999999")

@Composable
private fun SortOption(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = text,
        style = ObsidianType.SectionMeta,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) TextPrimary else TextSecondary,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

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
private fun FeedSectionHeader(loading: Boolean, filter: Int, onFilter: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("持仓动态", style = ObsidianType.SectionTitle, color = TextPrimary)
            Spacer(Modifier.width(8.dp))
            Text("新闻 · 社区 · 评级 · 分红 · 风险", style = ObsidianType.SectionMeta, color = TextTertiary, maxLines = 1)
            Spacer(Modifier.weight(1f))
            if (loading) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = PrimaryBlue)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterPill(text = "全部", selected = filter == FEED_FILTER_ALL, onClick = { onFilter(FEED_FILTER_ALL) })
            FilterPill(text = "新闻", selected = filter == FEED_FILTER_NEWS, onClick = { onFilter(FEED_FILTER_NEWS) })
            FilterPill(text = "社区", selected = filter == FEED_FILTER_COMMUNITY, onClick = { onFilter(FEED_FILTER_COMMUNITY) })
            FilterPill(text = "评级", selected = filter == FEED_FILTER_RATING, onClick = { onFilter(FEED_FILTER_RATING) })
            FilterPill(text = "分红", selected = filter == FEED_FILTER_DIVIDEND, onClick = { onFilter(FEED_FILTER_DIVIDEND) })
            FilterPill(text = "风险", selected = filter == FEED_FILTER_WARNING, onClick = { onFilter(FEED_FILTER_WARNING) })
        }
    }
}

/** 紧凑风险预警条：rgba(251,113,133,0.09) 底 + 1dp rgba(251,113,133,0.22) 描边 + 3dp 左侧发光竖条 */
@Composable
private fun RiskAlertBanner(warning: Warning, onClick: () -> Unit, onIgnore: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(RiskBannerBg)
            .glassEdge(cornerRadius = 14.dp, strength = 0.8f)
            .border(1.dp, RiskBannerBorder, shape)
            .clickable(onClickLabel = "查看组合体检", onClick = onClick)
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(RiskAccentBar, RiskAccentBar.copy(alpha = 0.45f)))),
        )
        Row(
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0x1FF43F5E))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text("风险", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ErrorRed, maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = warning.title.ifBlank { warning.message },
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (onIgnore != null) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "忽略",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextTertiary,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onIgnore)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.width(6.dp))
            Text("体检 ›", fontSize = 12.sp, color = TextSecondary, maxLines = 1)
        }
    }
}

/** 展开后的单条资讯卡片：独立 LazyColumn item，避免长列表全部堆在一张玻璃卡里造成滑动卡顿 */
@Composable
private fun FeedRowCard(item: FeedItem, onOpenUrl: (String?) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(SurfaceWhite)
            .glassEdge(cornerRadius = 16.dp, strength = 0.72f)
            .border(0.7.dp, CardBorder, shape)
            .padding(horizontal = 16.dp, vertical = 2.dp),
    ) {
        FeedRow(item = item, onOpenUrl = onOpenUrl)
    }
}

/** 持仓动态统一流里的一条（无自身卡片背景，由外层合卡提供玻璃底与分隔线） */
@Composable
private fun FeedRow(item: FeedItem, onOpenUrl: (String?) -> Unit) {
    val hasUrl = !item.url.isNullOrBlank()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (hasUrl) Modifier.clickable { onOpenUrl(item.url) } else Modifier)
            .padding(vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (bg, fg) = tagColorFor(item.kind)
            tinyTag(feedKindLabel(item.kind), bg, fg)
            if (!item.symbolKey.isNullOrBlank()) {
                Spacer(Modifier.width(6.dp))
                val symbol = item.symbolKey.substringAfter(":").ifBlank { item.symbolKey }
                Text(symbol, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, maxLines = 1)
            }
            // 新闻情绪（后端词表自算）：只在有明显倾向时露标签，中性不占位
            val mood = item.sentiment?.trim().orEmpty()
            if (item.kind == "news" && (mood == "利多" || mood == "利空")) {
                Spacer(Modifier.width(6.dp))
                val moodColor = if (mood == "利多") UpRed else DownGreen
                tinyTag(mood, moodColor.copy(alpha = 0.12f), moodColor)
            }
            Spacer(Modifier.weight(1f))
            val time = formatRelativeTime(item.publishedAt)
            val meta = listOfNotNull(sourceLabel(item.source), time.ifBlank { null }).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(meta, fontSize = 11.sp, color = TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = feedDisplayTitle(item),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextPrimary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 19.sp,
        )
        val summary = item.summary?.trim()
        if (!summary.isNullOrEmpty() && summary != item.title.trim() && item.kind != "warning") {
            Spacer(Modifier.height(4.dp))
            Text(summary, fontSize = 12.sp, color = TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
        }
    }
}

private fun feedKindLabel(kind: String): String = when (kind.lowercase()) {
    "rating" -> "评级"
    "dividend" -> "分红"
    "warning" -> "风险"
    "alert" -> "提醒"
    "community" -> "社区"
    else -> "新闻"
}

private fun feedDisplayTitle(item: FeedItem): String {
    val title = item.title.trim()
    if (title.isNotEmpty()) return title
    return when (item.kind.lowercase()) {
        "warning" -> item.summary ?: "风险提示"
        "dividend" -> "分红信息"
        "rating" -> "评级变动"
        else -> "资讯"
    }
}

/**
 * 总资产净值 Hero 卡（LiquidGlassHeroCard）：22dp 圆角、12dp 内边距、渐变玻璃底 + 镜面高光描边。
 *
 * 卡头承担「组合身份」：左侧当前组合名 + 下拉箭头（点多组合时弹菜单切换），右侧一枚很轻的「管理」入口；
 * 下面才是「总资产净值（币种）」说明与主金额。原来单独占据一整条的组合胶囊行已经移除，
 * 市场开闭状态（休市中）也不再在首页展示。
 *
 * 主金额整数 30sp Bold / 小数 21sp Medium（tnum 等宽数字）；0.5dp 分隔线下方是
 * 「今日盈亏 | 累计总收益」两列对称盈亏区。
 */
@Composable
private fun SummaryHeroCard(
    displayCurrency: String,
    totalValue: BigDecimal,
    totalPnl: BigDecimal,
    totalPnlPct: BigDecimal,
    todayPnl: List<TodayPnl>,
    portfolios: List<PortfolioBrief>,
    selectedPortfolioId: String?,
    /** 是否处于「全部组合」聚合视角（标题与勾选态都按它走） */
    allSelected: Boolean = false,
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
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = selectedName,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (switchable) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = GlassIcons.ChevronDown,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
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
                    .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = GlassIcons.Sliders,
                    contentDescription = null,
                    tint = TextTertiary,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("管理", fontSize = 12.sp, color = TextTertiary, maxLines = 1)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("总资产净值（$displayCurrency）", color = TextSecondary, fontSize = 12.sp)
        Spacer(Modifier.height(3.dp))
        HeroBalance(amount = if (empty) null else totalValue, currency = displayCurrency)
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = DividerColor, thickness = 0.5.dp)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            // 左列：今日盈亏 —— 按市场逐行展示，永不相加（业务不变量 #2）
            Column(Modifier.weight(1f)) {
                Text("今日盈亏", color = TextSecondary, fontSize = 11.5.sp)
                Spacer(Modifier.height(3.dp))
                if (empty || todayPnl.isEmpty()) {
                    Text("—", style = ObsidianType.PnlAmount, color = TextPrimary)
                } else {
                    todayPnl.forEach { row ->
                        TodayPnlBlock(row = row, displayCurrency = displayCurrency, pnlColors = pnlColors)
                    }
                }
            }
            Box(
                Modifier
                    .padding(horizontal = 14.dp)
                    .fillMaxHeight()
                    .width(0.5.dp)
                    .background(DividerColor),
            )
            // 右列：累计总收益 —— 金额 19sp Bold + 涨跌幅胶囊
            Column(Modifier.weight(1f)) {
                Text("累计总收益", color = TextSecondary, fontSize = 11.5.sp)
                Spacer(Modifier.height(3.dp))
                if (empty) {
                    Text("—", style = ObsidianType.PnlAmount, color = TextPrimary)
                } else {
                    Text(
                        text = MoneyFormatter.formatWithSymbol(totalPnl, displayCurrency, signed = true),
                        color = pnlColors.colorFor(totalPnl),
                        style = ObsidianType.PnlAmount,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    PnLPill(color = pnlColors.colorFor(totalPnlPct), text = MoneyFormatter.formatPct(totalPnlPct, signed = true))
                }
            }
        }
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
            style = ObsidianType.HeroCurrency.copy(fontSize = 19.sp, lineHeight = 22.sp),
            color = TextPrimary,
            modifier = Modifier.padding(bottom = 4.dp),
            maxLines = 1,
        )
        Spacer(Modifier.width(2.dp))
        Text(text = intPart, style = ObsidianType.HeroInteger.copy(fontSize = 30.sp, lineHeight = 34.sp), color = TextPrimary, maxLines = 1)
        if (decPart.isNotEmpty()) {
            Text(
                text = decPart,
                style = ObsidianType.HeroDecimal.copy(fontSize = 18.sp, lineHeight = 22.sp),
                color = TextDecimal,
                modifier = Modifier.padding(bottom = 2.dp),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TodayPnlBlock(row: TodayPnl, displayCurrency: String, pnlColors: PnlColors) {
    val color = pnlColors.colorFor(row.amount)
    Column(Modifier.padding(bottom = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${row.label} ", color = TextSecondary, fontSize = 11.5.sp, maxLines = 1)
            Text(
                text = MoneyFormatter.formatWithSymbol(row.amount, row.currency, signed = true),
                color = color,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PnLPill(color = color, text = MoneyFormatter.formatPct(row.pct, signed = true))
            if (displayCurrency != row.currency) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "≈ ${MoneyFormatter.formatWithSymbol(row.amountDisplay, displayCurrency, signed = true)}",
                    color = TextOnDarkMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun HoldingCard(holding: HoldingBasic, displayCurrency: String, onClick: () -> Unit) {
    // 设计稿：①「代码 …… 当前股价」同排加粗，②「占比 · 股数 …… 涨跌幅」，③ 整卡宽的占比条
    // 成本价只在持仓详情页看；本身不带背景，作为「持仓标的」玻璃卡内的一行，行间由父级画 0.5dp 分隔线
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = holding.symbol,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (holding.stale) {
                    Spacer(Modifier.width(4.dp))
                    StaleTag()
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = MoneyFormatter.formatWithSymbol(holding.lastPrice, holding.currency),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(5.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "占比 ${MoneyFormatter.formatPct(holding.weight)} · ${formatShares(holding.quantity)} 股",
                fontSize = 12.sp,
                color = TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            val pct = holding.todayPnlPct
            if (pct != null) {
                PnLText(
                    value = pct,
                    text = MoneyFormatter.formatPct(pct, signed = true),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            } else {
                Text("—", fontSize = 12.sp, color = TextTertiary, maxLines = 1)
            }
        }
        Spacer(Modifier.height(8.dp))
        WeightBar(
            fraction = holding.weight.divide(HUNDRED).coerceIn(BigDecimal.ZERO, BigDecimal.ONE).toFloat(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 列表内的持股数：整股取整（111.0621 → 111），不足 1 股才保留小数（0.5 份不会被四舍五入成 1） */
private fun formatShares(q: BigDecimal): String =
    if (q.abs() >= BigDecimal.ONE) q.setScale(0, RoundingMode.HALF_UP).toPlainString()
    else MoneyFormatter.formatQuantity(q)

private val HUNDRED: BigDecimal = BigDecimal(100)

/** 持仓占比进度条：整行宽 × 4dp 圆角轨道（7% 墨色）+ 低饱和灰蓝渐变填充 */
@Composable
private fun WeightBar(fraction: Float, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(2.dp)
    Box(
        modifier = modifier
            .height(4.dp)
            .clip(shape)
            .background(DividerColor),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(TextTertiary, TextSecondary)), shape),
        )
    }
}

private fun feedEmptyText(filter: Int): String = when (filter) {
    FEED_FILTER_NEWS -> "近期暂无相关新闻"
    FEED_FILTER_COMMUNITY -> "近期暂无相关社区讨论"
    FEED_FILTER_RATING -> "暂无机构评级（指数 ETF 通常没有分析师评级）"
    FEED_FILTER_DIVIDEND -> "暂无分红记录"
    FEED_FILTER_WARNING -> "当前没有风险提示"
    else -> "该分类下暂无内容"
}

/**
 * 已实现盈亏压缩条（LiquidGlassCard corner=16）：单行「已实现盈亏 ⓘ …… +$1,280.00 修改」；
 * 口径说明收进 ⓘ 点击展开的深色玻璃 tooltip（不占默认高度）。
 */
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

/**
 * 首页「AI 体检」入口卡（HealthEntryCard）：
 * 46dp 细环 + 「AI 体检」标题 + 等级小字（如「高风险」，不再重复 AI 前缀）+ 摘要 + 右侧「查看AI诊断 ›」。
 * 只展示 AI 体检结果（总分 / 等级 / 一句话结论）；普通规则体检已下线，没有 AI 报告时提示去生成。
 */
@Composable
private fun HealthEntryCard(aiCheck: AiDiagnosisState?, onClick: () -> Unit) {
    val report = aiCheck?.report
    val aiScore: Double? = report?.totalScore ?: report?.healthScore?.toDouble()
    val aiGrade: String? = report?.grade?.takeIf { it.isNotBlank() }
    val aiLine: String? = when {
        report == null -> null
        !report.headline.isBlank() -> report.headline
        !report.summary.isBlank() -> report.summary
        else -> null
    }

    val score: Int? = aiScore?.roundToInt()
    val color: Color = when {
        aiScore == null -> TextTertiary
        aiScore >= 80 -> PrimaryBlue
        aiScore >= 60 -> WarningYellow
        else -> UpRed
    }

    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth(),
        corner = 20.dp,
        contentPadding = 12.dp,
        onClick = onClick,
        onClickLabel = "查看 AI 诊断",
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreGauge(score = score, color = color)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("AI 体检", style = ObsidianType.CardTitle, color = TextPrimary, maxLines = 1)
                    // 等级只写等级本身（「高风险」/「亚健康」/「健康」），不再重复 AI 前缀
                    val badgeText = if (aiScore != null) aiGrade else null
                    if (badgeText != null) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = badgeText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Normal,
                            color = TextTertiary,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = when {
                        aiLine != null -> aiLine
                        aiScore != null -> "AI 体检总分 ${aiScore.roundToInt()} · 点击查看详情"
                        else -> "还没有 AI 体检 · 点击生成"
                    },
                    fontSize = 12.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text("查看AI诊断 ›", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = PrimaryBlue, maxLines = 1)
        }
    }
}

/** 体检得分环：46dp、2.8dp 细描边，轨道 7% 墨色，进度色与中心分数同色 */
@Composable
private fun ScoreGauge(score: Int?, color: Color) {
    Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
        val trackColor = DividerColor
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 2.8.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            if (score != null) {
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = 360f * (score.coerceIn(0, 100) / 100f),
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
        Text(
            text = score?.toString() ?: "—",
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = if (score != null) color else TextTertiary,
            maxLines = 1,
        )
    }
}
