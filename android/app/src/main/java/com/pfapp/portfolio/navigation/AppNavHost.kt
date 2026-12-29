package com.pfapp.portfolio.navigation

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pfapp.portfolio.core.AppViewModel
import com.pfapp.portfolio.core.perf.obtainPerfLogger
import com.pfapp.portfolio.core.ui.components.AmbientAuroraBackground
import com.pfapp.portfolio.core.ui.components.AppMotion
import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import com.pfapp.portfolio.core.ui.components.FloatingGlassBottomNav
import com.pfapp.portfolio.core.ui.components.GlassBottomScrim
import com.pfapp.portfolio.core.ui.components.GlassIcons
import com.pfapp.portfolio.core.ui.components.GlassNavItem
import com.pfapp.portfolio.core.ui.components.GlassScrollState
import com.pfapp.portfolio.core.ui.components.LocalContentHazeState
import com.pfapp.portfolio.core.ui.components.LocalGlassScrollState
import com.pfapp.portfolio.core.ui.components.LocalHazeState
import com.pfapp.portfolio.core.ui.components.easeOutCubic
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import com.pfapp.portfolio.feature.article.ArticleScreen
import com.pfapp.portfolio.feature.asset.AssetDetailScreen
import com.pfapp.portfolio.feature.cashbook.CashbookReportScreen
import com.pfapp.portfolio.feature.cashbook.CashbookScreen
import com.pfapp.portfolio.feature.familyasset.FamilyAssetAllocationScreen
import com.pfapp.portfolio.feature.familyasset.FamilyAssetDetailScreen
import com.pfapp.portfolio.feature.familyasset.FamilyAssetScreen
import com.pfapp.portfolio.feature.familyasset.FamilyAssetTrendScreen
import com.pfapp.portfolio.feature.holdingadd.AddHoldingScreen
import com.pfapp.portfolio.feature.holdingdetail.HoldingDetailScreen
import com.pfapp.portfolio.feature.home.HomeScreen
import com.pfapp.portfolio.feature.importflow.ImportScreen
import com.pfapp.portfolio.feature.performance.PerformanceScreen
import com.pfapp.portfolio.feature.portfolio.PortfolioManageScreen
import com.pfapp.portfolio.feature.settings.SettingsScreen
import com.pfapp.portfolio.feature.transactions.TransactionsScreen
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze

private val bottomTabs = listOf(
    GlassNavItem(Routes.HOME, "组合", GlassIcons.Portfolio),
    GlassNavItem(Routes.ASSETS, "资产", GlassIcons.Assets),
    GlassNavItem(Routes.CASHBOOK, "收支", GlassIcons.Cashbook),
    GlassNavItem(Routes.SETTINGS, "设置", GlassIcons.Settings),
)

@Composable
fun PortfolioAppRoot(prewarmTabs: Boolean = false, appVm: AppViewModel = hiltViewModel()) {
    val navController = rememberNavController()
    // 诊断日志：只有设置页开关打开时才真正记录（默认关，零开销）
    val appContext = LocalContext.current.applicationContext
    val perfLogger = remember { appContext.obtainPerfLogger() }
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute == Routes.HOME

    val tabs = bottomTabs

    // 每个底部 Tab 各自持有独立的 HazeState，互不干扰；
    // 设置页目前无滚动列表模糊源，切换过去时不给 Dock 挂无效模糊。
    val hazeState = remember { HazeState() }
    val tabHazeStates = remember { bottomTabs.associate { it.route to HazeState() } }
    // 全局滚动速度：页面里的 GlassScrollTracker 写入，卡片与 Dock 在绘制阶段读取（滑动迎光 / 惯性）
    val glassScrollState = remember { GlassScrollState() }

    // 底部 Tab 保活 + 按需首载：第一次访问时组合一次，之后切回零重组、保留滚动位置与已加载数据；
    // 切换时用纯 GPU 位移（无全屏 alpha 离屏层）横向滑入/滑出，彻底避免 NavHost 重建和全屏重绘卡顿。
    // 选中态按 route 记录（Tab 数量会随「极简记账模式」变化），visited 也按 route 记，切模式不丢已加载页面。
    var selectedTabRoute by rememberSaveable { mutableStateOf(Routes.HOME) }
    var outgoingTabRoute by remember { mutableStateOf<String?>(null) }
    val slideDirectionState = remember { mutableIntStateOf(1) }
    val slideProgress = remember { mutableFloatStateOf(1f) }
    val visitedTabs = remember { mutableStateMapOf(Routes.HOME to true) }
    // 应用锁遮挡期间（prewarmTabs=true）：趁解锁前的空档，逐帧把其余 Tab 也标记为已访问，
    // 让它们的 ViewModel 初始化、首屏组合与测量都在锁屏后面完成，解锁后第一次切 Tab 不再卡首帧。
    // 一帧只预载一个 Tab，避免多个首屏同时组合把锁屏那几帧顶卡。
    LaunchedEffect(prewarmTabs) {
        if (!prewarmTabs) return@LaunchedEffect
        withFrameNanos { }
        delay(120)
        bottomTabs.forEach { tab ->
            if (visitedTabs[tab.route] != true) {
                visitedTabs[tab.route] = true
                withFrameNanos { }
                delay(150)
            }
        }
    }

    val selectedTabIndex = tabs.indexOfFirst { it.route == selectedTabRoute }.coerceAtLeast(0)
    val outgoingTabIndex = outgoingTabRoute?.let { route -> tabs.indexOfFirst { it.route == route } } ?: -1
    // 传给 Tab 容器的是 State 而不是即时 Int：容器只在布局/绘制阶段读取它们，
    // 切 Tab 时不会因为父级重组而把已访问的所有页面重新组合一遍。
    val selectedTabIndexState = remember(tabs) {
        derivedStateOf { tabs.indexOfFirst { it.route == selectedTabRoute }.coerceAtLeast(0) }
    }
    val outgoingTabIndexState = remember(tabs) {
        derivedStateOf { outgoingTabRoute?.let { r -> tabs.indexOfFirst { it.route == r } } ?: -1 }
    }

    // 打开极简模式时若正停在 AI Tab，直接回到「组合」
    LaunchedEffect(tabs) {
        if (tabs.none { it.route == selectedTabRoute }) {
            selectedTabRoute = tabs.first().route
            outgoingTabRoute = null
            slideProgress.floatValue = 1f
        }
    }

    val selectTabIndex: (Int, Boolean) -> Unit = { targetIdx, animate ->
        if (targetIdx in tabs.indices && tabs[targetIdx].route != selectedTabRoute) {
            val prevRoute = selectedTabRoute
            val prevIdx = tabs.indexOfFirst { it.route == prevRoute }
            val nextRoute = tabs[targetIdx].route
            perfLogger.log("TAB click from=$prevRoute to=$nextRoute animate=$animate")
            visitedTabs[nextRoute] = true
            glassScrollState.reset()
            if (animate) {
                slideDirectionState.intValue = if (targetIdx > prevIdx) 1 else -1
                outgoingTabRoute = prevRoute
                slideProgress.floatValue = 0f
            } else {
                outgoingTabRoute = null
                slideProgress.floatValue = 1f
            }
            selectedTabRoute = tabs[targetIdx].route
        }
    }

    LaunchedEffect(selectedTabRoute) {
        if (outgoingTabIndex < 0 || outgoingTabIndex == selectedTabIndex) {
            slideProgress.floatValue = 1f
            perfLogger.scene("tab:$selectedTabRoute")
            return@LaunchedEffect
        }
        val fromRoute = outgoingTabRoute
        val toRoute = selectedTabRoute
        perfLogger.scene("tab-anim:$toRoute")
        var elapsedMs = 0f
        var lastFrame = 0L
        var frameCount = 0
        var maxFrameMs = 0f
        var jankFrames = 0
        val animStartNs = System.nanoTime()
        while (true) {
            val now = withFrameNanos { it }
            frameCount++
            if (lastFrame == 0L) {
                lastFrame = now
                elapsedMs += 16f
            } else {
                val deltaMs = ((now - lastFrame) / 1_000_000f)
                if (deltaMs > maxFrameMs) maxFrameMs = deltaMs
                if (deltaMs > 24f) jankFrames++
                elapsedMs += deltaMs.coerceIn(1f, 32f)
                lastFrame = now
            }
            val k = (elapsedMs / AppMotion.TAB_SLIDE_MS).coerceIn(0f, 1f)
            slideProgress.floatValue = easeOutCubic(k)
            if (k >= 1f) break
        }
        val totalMs = (System.nanoTime() - animStartNs) / 1_000_000f
        perfLogger.log(
            "TAB slide from=$fromRoute to=$toRoute durationMs=${totalMs.roundToInt()} " +
                "frames=$frameCount maxFrameMs=${maxFrameMs.roundToInt()} jank(>24ms)=$jankFrames",
        )
        outgoingTabRoute = null
        perfLogger.scene("tab:$toRoute")
    }

    val navigateTab: (String) -> Unit = { route ->
        val targetIdx = tabs.indexOfFirst { it.route == route }
        if (targetIdx >= 0) {
            val onHomeRoot = currentRoute == Routes.HOME
            if (!onHomeRoot) {
                selectTabIndex(targetIdx, false)
                navController.popBackStack(Routes.HOME, inclusive = false)
            } else {
                selectTabIndex(targetIdx, true)
            }
        }
    }

    // 用 rememberUpdatedState 包一层，Tab 容器拿到的引用不变，点击时再取最新实现
    val navigateTabState = rememberUpdatedState(navigateTab)

    // 在非首页 Tab 上按系统返回键时，切回「组合」首页（与原先 NavHost popUpTo 行为一致）
    BackHandler(enabled = showBottomBar && selectedTabRoute != Routes.HOME) {
        navigateTab(Routes.HOME)
    }

    // 任意接口返回 401 → 跳到「设置」页，让它跑一次连接自检（Token 是构建期内置的，只能靠重新打包换）
    LaunchedEffect(Unit) {
        appVm.authEventBus.events.collect {
            navigateTab(Routes.SETTINGS)
            snackbarHostState.showSnackbar("内置凭证已失效，请在设置页运行连接自检")
        }
    }

    val activeRoute = tabs[selectedTabIndex.coerceIn(tabs.indices)].route
    val activeTabHaze = if (activeRoute == Routes.SETTINGS) null else tabHazeStates[activeRoute]

    // 切页滑动期间：内容从悬浮 Dock / 底部羽化层下面整屏平移过去，这两块的 Haze 模糊每帧都要重算，
    // 是滑动掉帧的主因（页面内的吸顶栏与内容同层平移、相对位置不变，不受影响）。
    // 滑动中临时摘掉这两块的 hazeChild（保留半透明底色），结束后再挂回。
    val isSliding by remember { derivedStateOf { slideProgress.floatValue < 1f } }
    val overlayHaze = if (isSliding) null else activeTabHaze

    CompositionLocalProvider(
        LocalHazeState provides hazeState,
        LocalContentHazeState provides activeTabHaze,
        LocalGlassScrollState provides glassScrollState,
    ) {
        Box(Modifier.fillMaxSize()) {
            AmbientAuroraBackground(
                modifier = Modifier.matchParentSize(),
            )
            Scaffold(
                containerColor = Color.Transparent,
                // 只把底部导航栏 inset 交给外层：顶部状态栏不在这里留白，让首页 / 家庭资产可以整屏滚到状态栏下面
                contentWindowInsets = WindowInsets.navigationBars,
                snackbarHost = {
                    AppSnackbarHost(
                        hostState = snackbarHostState,
                        bottomInset = if (showBottomBar) 92.dp else 0.dp,
                    )
                },
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = Routes.HOME,
                    // 注意：contentHazeState 的 haze 源只挂在各页面的滚动列表（glassContentHazeSource）上；
                    // 这里（NavHost）不能挂——吸顶玻璃标题栏在 NavHost 内部，会变成 source 的后代触发 Haze 运行时异常闪退。
                    // 不再在整块 NavHost 上挂 alpha 离屏层，避免切页时全屏重绘和 Haze 逐帧重模糊。
                    modifier = Modifier
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding),
                    enterTransition = { EnterTransition.None },
                    exitTransition = { ExitTransition.None },
                    popEnterTransition = { EnterTransition.None },
                    popExitTransition = { ExitTransition.None },
                ) {
            composable(Routes.HOME) { entry ->
                val savedStateHandle = entry.savedStateHandle
                val dataChanged by savedStateHandle.getStateFlow("data_changed", false).collectAsStateWithLifecycle()
                val toast by savedStateHandle.getStateFlow<String?>("toast", null).collectAsStateWithLifecycle()
                val onEventsConsumed: () -> Unit = remember(savedStateHandle) {
                    {
                        savedStateHandle["data_changed"] = false
                        savedStateHandle["toast"] = null
                    }
                }
                HomeTabPager(
                    navController = navController,
                    tabs = tabs,
                    visitedTabs = visitedTabs,
                    tabHazeStates = tabHazeStates,
                    selectedIndex = selectedTabIndexState,
                    outgoingIndex = outgoingTabIndexState,
                    slideDirection = slideDirectionState,
                    slideProgress = slideProgress,
                    navigateTab = navigateTabState,
                    prewarmDraw = prewarmTabs,
                    dataChanged = dataChanged,
                    toastMessage = toast,
                    onEventsConsumed = onEventsConsumed,
                )
            }
            composable(Routes.ASSET_ALLOCATION) {
                FamilyAssetAllocationScreen(onBack = { navController.popBackStack() })
            }
            composable(
                route = Routes.CASH_PATTERN,
                arguments = listOf(navArgument("portfolioId") { type = NavType.StringType; defaultValue = "" }),
            ) {
                com.pfapp.portfolio.feature.cash.CashDetailScreen(onBack = { navController.popBackStack() })
            }
            composable(
                route = Routes.CASHBOOK_REPORT,
                arguments = listOf(
                    navArgument("year") { type = NavType.StringType; defaultValue = "" },
                    navArgument("month") { type = NavType.StringType; defaultValue = "" },
                ),
            ) {
                CashbookReportScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.ASSET_DETAIL) {
                FamilyAssetDetailScreen(
                    onBack = { navController.popBackStack() },
                    onOpenPortfolios = {
                        navController.popBackStack()
                        navigateTab(Routes.HOME)
                    },
                )
            }
            composable(Routes.ASSET_TREND) {
                FamilyAssetTrendScreen(onBack = { navController.popBackStack() })
            }
            composable(
                route = Routes.ADD_HOLDING_PATTERN,
                arguments = listOf(navArgument("portfolioId") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                AddHoldingScreen(
                    portfolioId = entry.arguments?.getString("portfolioId"),
                    onBack = { navController.popBackStack() },
                    onDone = { merged ->
                        navController.previousBackStackEntry?.savedStateHandle?.apply {
                            set("data_changed", true)
                            set("toast", if (merged) "已合并到现有持仓" else "已添加持仓")
                        }
                        navController.popBackStack()
                    },
                )
            }
            composable(
                route = Routes.HOLDING_DETAIL_PATTERN,
                arguments = listOf(
                    navArgument("portfolioId") { type = NavType.StringType },
                    navArgument("holdingId") { type = NavType.StringType },
                ),
            ) {
                HoldingDetailScreen(
                    onBack = { navController.popBackStack() },
                    onOpenArticle = { url, title -> navController.navigate(Routes.article(url, title)) },
                    onOpenTransactions = { pid, symbolKey ->
                        navController.navigate(Routes.transactions(pid, symbolKey))
                    },
                    onChanged = {
                        navController.previousBackStackEntry?.savedStateHandle?.set("data_changed", true)
                    },
                    onDeleted = {
                        navController.previousBackStackEntry?.savedStateHandle?.apply {
                            set("data_changed", true)
                            set("toast", "已删除持仓")
                        }
                        navController.popBackStack()
                    },
                )
            }
            composable(
                route = Routes.ASSET_DETAIL_PATTERN,
                arguments = listOf(navArgument("symbolKey") { type = NavType.StringType }),
            ) {
                AssetDetailScreen(
                    onBack = { navController.popBackStack() },
                    onOpenArticle = { url, title -> navController.navigate(Routes.article(url, title)) },
                )
            }
            composable(
                route = Routes.ARTICLE_PATTERN,
                arguments = listOf(
                    navArgument("url") { type = NavType.StringType; defaultValue = "" },
                    navArgument("title") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { entry ->
                ArticleScreen(
                    url = entry.arguments?.getString("url").orEmpty(),
                    title = entry.arguments?.getString("title").orEmpty(),
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                route = Routes.TRANSACTIONS_PATTERN,
                arguments = listOf(
                    navArgument("portfolioId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("symbolKey") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("side") { type = NavType.StringType; nullable = true; defaultValue = "" },
                ),
            ) {
                TransactionsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenImport = { navController.navigate(Routes.IMPORT) },
                )
            }
            composable(route = Routes.IMPORT) {
                ImportScreen(onBack = { navController.popBackStack() })
            }
            composable(
                route = Routes.PERFORMANCE_PATTERN,
                arguments = listOf(navArgument("portfolioId") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) {
                PerformanceScreen(onBack = { navController.popBackStack() })
            }
            composable(
                route = Routes.PORTFOLIO_MANAGE_PATTERN,
                arguments = listOf(navArgument("portfolioId") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) {
                PortfolioManageScreen(
                    onBack = { navController.popBackStack() },
                    onDone = { msg ->
                        navController.previousBackStackEntry?.savedStateHandle?.apply {
                            set("data_changed", true)
                            set("toast", msg)
                        }
                        navController.popBackStack()
                    },
                    onDeleted = { msg ->
                        navController.previousBackStackEntry?.savedStateHandle?.apply {
                            set("data_changed", true)
                            set("toast", msg)
                        }
                        navController.popBackStack()
                    },
                )
            }
                }
            }

            if (showBottomBar) {
                // 底部渐隐羽化遮罩：一直铺到屏幕最底端（含系统导航栏），内容滑到底部胶囊下方自然淡出
                GlassBottomScrim(
                    contentHaze = overlayHaze,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                )
                FloatingGlassBottomNav(
                    items = tabs,
                    currentRoute = tabs[selectedTabIndex.coerceIn(tabs.indices)].route,
                    onSelect = { route -> navigateTab(route) },
                    contentHaze = overlayHaze,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                        .fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * 底部 Tab 保活容器（组合 / 资产 / 收支 / AI / 设置）。
 *
 * 关键约束：切 Tab 时不能重组已访问页面的内容。
 * - 选中/离场下标和滑动方向都是 State，只在自定义 Layout 的测量/放置阶段读取（属于布局阶段读，不触发组合）；
 * - 各页面回调用 remember 固定实例，父级重组时已组合过的页面参数不变，Compose 直接跳过；
 * - 所有已访问页面每次都保持 measure（命中 Compose 测量缓存），切回时不会重新 measure/layout 整页；
 * - 只放置当前页与离场页，其余页面测量但不放置、不绘制。
 */
@Composable
private fun HomeTabPager(
    navController: NavHostController,
    tabs: List<GlassNavItem>,
    visitedTabs: SnapshotStateMap<String, Boolean>,
    tabHazeStates: Map<String, HazeState>,
    selectedIndex: State<Int>,
    outgoingIndex: State<Int>,
    slideDirection: IntState,
    slideProgress: MutableFloatState,
    navigateTab: State<(String) -> Unit>,
    /** 锁屏预载阶段：把已访问的 Tab 都放到原点绘制一遍，提前把首次绘制/模糊相关开销付掉 */
    prewarmDraw: Boolean,
    dataChanged: Boolean,
    toastMessage: String?,
    onEventsConsumed: () -> Unit,
) {
    // 导航回调只创建一次：切 Tab 时父级重组不会因为 lambda 实例变化而让已访问页面全部重组
    val onOpenSettings: () -> Unit = remember(navigateTab) { { navigateTab.value(Routes.SETTINGS) } }
    val onOpenHome: () -> Unit = remember(navigateTab) { { navigateTab.value(Routes.HOME) } }
    val onOpenCashbook: () -> Unit = remember(navigateTab) { { navigateTab.value(Routes.CASHBOOK) } }
    val onOpenAddHolding: (String) -> Unit = remember(navController) {
        { pid -> navController.navigate(Routes.addHolding(pid)) }
    }
    val onOpenManagePortfolios: (String?) -> Unit = remember(navController) {
        { pid -> navController.navigate(Routes.portfolioManage(pid)) }
    }
    val onOpenHolding: (String, String) -> Unit = remember(navController) {
        { pid, hid -> navController.navigate(Routes.holdingDetail(pid, hid)) }
    }
    val onOpenAsset: (String) -> Unit = remember(navController) {
        { key -> navController.navigate(Routes.assetDetail(key)) }
    }
    val onOpenTransactions: (String) -> Unit = remember(navController) {
        { pid -> navController.navigate(Routes.transactions(pid)) }
    }
    val onOpenCashDetail: (String) -> Unit = remember(navController) {
        { pid -> navController.navigate(Routes.cashDetail(pid)) }
    }
    val onOpenAssetDetail: () -> Unit = remember(navController) {
        { navController.navigate(Routes.ASSET_DETAIL) }
    }
    val onOpenAssetTrend: () -> Unit = remember(navController) {
        { navController.navigate(Routes.ASSET_TREND) }
    }
    val onOpenAllocation: () -> Unit = remember(navController) {
        { navController.navigate(Routes.ASSET_ALLOCATION) }
    }
    val onOpenReport: (Int, Int) -> Unit = remember(navController) {
        { year, month -> navController.navigate(Routes.cashbookReport(year, month)) }
    }

    Layout(
        content = {
            tabs.forEach { tab ->
                Box(Modifier.fillMaxSize()) {
                    if (visitedTabs[tab.route] == true) {
                        CompositionLocalProvider(
                            LocalContentHazeState provides
                                if (tab.route == Routes.SETTINGS) null else tabHazeStates[tab.route],
                        ) {
                            when (tab.route) {
                                Routes.HOME -> TracedTabScreen("home") {
                                    HomeScreen(
                                        onOpenSettings = onOpenSettings,
                                        onOpenAddHolding = onOpenAddHolding,
                                        onOpenManagePortfolios = onOpenManagePortfolios,
                                        onOpenHolding = onOpenHolding,
                                        onOpenAsset = onOpenAsset,
                                        onOpenTransactions = onOpenTransactions,
                                        onOpenCashDetail = onOpenCashDetail,
                                        dataChanged = dataChanged,
                                        toastMessage = toastMessage,
                                        onEventsConsumed = onEventsConsumed,
                                    )
                                }
                                Routes.ASSETS -> TracedTabScreen("assets") {
                                    FamilyAssetScreen(
                                        onOpenSettings = onOpenSettings,
                                        onOpenDetail = onOpenAssetDetail,
                                        onOpenTrend = onOpenAssetTrend,
                                        onOpenPortfolios = onOpenHome,
                                        onOpenAllocation = onOpenAllocation,
                                        onOpenCashbook = onOpenCashbook,
                                    )
                                }

                                Routes.CASHBOOK -> TracedTabScreen("cashbook") {
                                    CashbookScreen(
                                        onOpenReport = onOpenReport,
                                    )
                                }
                                else -> TracedTabScreen("settings") { SettingsScreen() }
                            }
                        }
                    }
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        // 以下状态全部在测量阶段读取：切 Tab 只让本 Layout 重新测量/放置，不触发内容重组
        val activeIdx = selectedIndex.value
        val outIdx = outgoingIndex.value
        val dir = slideDirection.intValue
        val sliding = outIdx >= 0 && outIdx != activeIdx
        val prewarm = prewarmDraw
        val placeables = arrayOfNulls<Placeable>(measurables.size)
        measurables.forEachIndexed { index, measurable ->
            val route = tabs.getOrNull(index)?.route
            val shouldMeasure = index == activeIdx ||
                (sliding && index == outIdx) ||
                (route != null && visitedTabs[route] == true)
            if (shouldMeasure) {
                placeables[index] = measurable.measure(constraints)
            }
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val width = constraints.maxWidth.toFloat()
            if (prewarm) {
                // 锁屏遮罩下方：把所有已访问 Tab 叠在原点逐页绘制一遍，之后解锁首次切过去不再首绘卡顿
                tabs.forEachIndexed { index, tab ->
                    if (visitedTabs[tab.route] == true) placeables[index]?.placeRelative(0, 0)
                }
            } else if (sliding) {
                // 在 layerBlock 内读取 slideProgress：动画期间跳过测量与布局，只做纯 GPU translationX 更新
                placeables[outIdx]?.placeRelativeWithLayer(0, 0) {
                    translationX = -dir * width * slideProgress.floatValue
                }
                placeables[activeIdx]?.placeRelativeWithLayer(0, 0) {
                    translationX = dir * width * (1f - slideProgress.floatValue)
                }
            } else {
                placeables[activeIdx]?.placeRelative(0, 0)
            }
        }
    }
}

/** 诊断用：记录各 Tab 页面同步组合耗时（仅日志开关打开时输出），用于区分首次进入卡顿在组合还是布局/绘制 */
@Composable
private fun TracedTabScreen(tag: String, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val logger = remember(context) { context.applicationContext.obtainPerfLogger() }
    val t0 = SystemClock.elapsedRealtimeNanos()
    content()
    if (logger.enabled) {
        val ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000.0
        logger.log("TAB compose tag=$tag costMs=${String.format(Locale.US, "%.1f", ms)}")
    }
}