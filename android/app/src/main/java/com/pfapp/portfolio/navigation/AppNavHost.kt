package com.pfapp.portfolio.navigation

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pfapp.portfolio.core.AppViewModel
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
import kotlin.math.roundToInt
import com.pfapp.portfolio.feature.aidiagnosis.AiDiagnosisScreen
import com.pfapp.portfolio.feature.article.ArticleScreen
import com.pfapp.portfolio.feature.asset.AssetDetailScreen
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
    GlassNavItem(Routes.AI, "AI 诊断", GlassIcons.Sparkle),
    GlassNavItem(Routes.SETTINGS, "设置", GlassIcons.Settings),
)

@Composable
fun PortfolioAppRoot(appVm: AppViewModel = hiltViewModel()) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute == Routes.HOME

    val settings by appVm.settings.collectAsStateWithLifecycle()
    // 极简记账模式：底栏去掉 AI（诊断页仍能从设置页等入口进入，不影响已有数据）
    val tabs = remember(settings.minimalMode) {
        if (settings.minimalMode) bottomTabs.filterNot { it.route == Routes.AI } else bottomTabs
    }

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
    var slideDirection by remember { mutableIntStateOf(1) }
    val slideProgress = remember { mutableFloatStateOf(1f) }
    val visitedTabs = remember { mutableStateMapOf(Routes.HOME to true) }

    val selectedTabIndex = tabs.indexOfFirst { it.route == selectedTabRoute }.coerceAtLeast(0)
    val outgoingTabIndex = outgoingTabRoute?.let { route -> tabs.indexOfFirst { it.route == route } } ?: -1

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
            visitedTabs[tabs[targetIdx].route] = true
            glassScrollState.reset()
            if (animate) {
                slideDirection = if (targetIdx > prevIdx) 1 else -1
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
            val k = (elapsedMs / AppMotion.TAB_SLIDE_MS).coerceIn(0f, 1f)
            slideProgress.floatValue = easeOutCubic(k)
            if (k >= 1f) break
        }
        outgoingTabRoute = null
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
                val dataChanged by entry.savedStateHandle.getStateFlow("data_changed", false).collectAsStateWithLifecycle()
                val toast by entry.savedStateHandle.getStateFlow<String?>("toast", null).collectAsStateWithLifecycle()
                // 自定义保活布局：平时只测量并放置当前激活 Tab（其余 Tab 零布局/绘制开销但保留状态）；
                // 切换瞬间同时放置离场/进场两页，用 placeRelativeWithLayer 做纯 GPU 横向滑动（不触发 alpha 离屏层）。
                val outIdx = outgoingTabIndex
                val activeIdx = selectedTabIndex
                val dir = slideDirection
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
                                            Routes.HOME -> HomeScreen(
                                                onOpenSettings = { navigateTab(Routes.SETTINGS) },
                                                onOpenAddHolding = { pid -> navController.navigate(Routes.addHolding(pid)) },
                                                onOpenManagePortfolios = { pid -> navController.navigate(Routes.portfolioManage(pid)) },
                                                onOpenHolding = { pid, hid -> navController.navigate(Routes.holdingDetail(pid, hid)) },
                                                onOpenAsset = { key -> navController.navigate(Routes.assetDetail(key)) },
                                                onOpenArticle = { url, title -> navController.navigate(Routes.article(url, title)) },
                                                onOpenAiDiagnosis = { navigateTab(Routes.AI) },
                                                onOpenPerformance = { pid -> navController.navigate(Routes.performance(pid)) },
                                                onOpenTransactions = { pid -> navController.navigate(Routes.transactions(pid)) },
                                                dataChanged = dataChanged,
                                                toastMessage = toast,
                                                onEventsConsumed = {
                                                    entry.savedStateHandle["data_changed"] = false
                                                    entry.savedStateHandle["toast"] = null
                                                },
                                            )
                                            Routes.ASSETS -> FamilyAssetScreen(
                                                onOpenSettings = { navigateTab(Routes.SETTINGS) },
                                                onOpenDetail = { navController.navigate(Routes.ASSET_DETAIL) },
                                                onOpenTrend = { navController.navigate(Routes.ASSET_TREND) },
                                                onOpenPortfolios = { navigateTab(Routes.HOME) },
                                                onOpenAllocation = { navController.navigate(Routes.ASSET_ALLOCATION) },
                                            )
                                            Routes.AI -> AiDiagnosisScreen(
                                                onOpenSettings = { navigateTab(Routes.SETTINGS) },
                                                onOpenHome = { navigateTab(Routes.HOME) },
                                            )
                                            else -> SettingsScreen()
                                        }
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                ) { measurables, constraints ->
                    val placeables = arrayOfNulls<Placeable>(measurables.size)
                    val sliding = outIdx >= 0 && outIdx != activeIdx
                    measurables.forEachIndexed { index, measurable ->
                        if (index == activeIdx || (sliding && index == outIdx)) {
                            placeables[index] = measurable.measure(constraints)
                        }
                    }
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val width = constraints.maxWidth.toFloat()
                        if (sliding) {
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
            composable(Routes.ASSET_ALLOCATION) {
                FamilyAssetAllocationScreen(onBack = { navController.popBackStack() })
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
                    contentHaze = activeTabHaze,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                )
                FloatingGlassBottomNav(
                    items = tabs,
                    currentRoute = tabs[selectedTabIndex.coerceIn(tabs.indices)].route,
                    onSelect = { route -> navigateTab(route) },
                    contentHaze = activeTabHaze,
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
