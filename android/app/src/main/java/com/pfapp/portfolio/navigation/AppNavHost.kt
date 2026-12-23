package com.pfapp.portfolio.navigation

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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pfapp.portfolio.core.AppViewModel
import com.pfapp.portfolio.core.ui.components.AmbientAuroraBackground
import com.pfapp.portfolio.core.ui.components.FloatingGlassBottomNav
import com.pfapp.portfolio.core.ui.components.GlassIcons
import com.pfapp.portfolio.core.ui.components.GlassNavItem
import com.pfapp.portfolio.core.ui.components.GlassScrollState
import com.pfapp.portfolio.core.ui.components.LocalGlassScrollState
import com.pfapp.portfolio.core.ui.components.LocalContentHazeState
import com.pfapp.portfolio.core.ui.components.LocalHazeState
import com.pfapp.portfolio.feature.aidiagnosis.AiDiagnosisScreen
import com.pfapp.portfolio.feature.article.ArticleScreen
import com.pfapp.portfolio.feature.asset.AssetDetailScreen
import com.pfapp.portfolio.feature.familyasset.FamilyAssetDetailScreen
import com.pfapp.portfolio.feature.familyasset.FamilyAssetScreen
import com.pfapp.portfolio.feature.familyasset.FamilyAssetTrendScreen
import com.pfapp.portfolio.feature.health.HealthScreen
import com.pfapp.portfolio.feature.holdingadd.AddHoldingScreen
import com.pfapp.portfolio.feature.holdingdetail.HoldingDetailScreen
import com.pfapp.portfolio.feature.home.HomeScreen
import com.pfapp.portfolio.feature.performance.PerformanceScreen
import com.pfapp.portfolio.feature.portfolio.PortfolioManageScreen
import com.pfapp.portfolio.feature.settings.SettingsScreen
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
    val showBottomBar = currentRoute in Routes.bottomTabRoutes
    // Obsidian Glass：hazeState 以全屏极光背景为 blur source（玻璃卡片模糊极光）；contentHazeState 以页面内容层为 blur source（
    // 悬浮 Dock / 吸顶玻璃标题栏在滚动时实时模糊从下方穿过的卡片与文字）。两个 source 互为兄弟，互不为祖先。
    val hazeState = remember { HazeState() }
    // 全局滚动速度：页面里的 GlassScrollTracker 写入，卡片与 Dock 在绘制阶段读取（滑动迎光 / 惯性）
    val glassScrollState = remember { GlassScrollState() }
    val contentHazeState = remember { HazeState() }

    val navigateTab: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // 任意接口返回 401 → 提示并跳到「设置」页重新填写 Token
    LaunchedEffect(Unit) {
        appVm.authEventBus.events.collect {
            navigateTab(Routes.SETTINGS)
            snackbarHostState.showSnackbar("登录已失效，请重新填写 Token")
        }
    }

    CompositionLocalProvider(
        LocalHazeState provides hazeState,
        LocalContentHazeState provides contentHazeState,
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
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.padding(bottom = if (showBottomBar) 92.dp else 0.dp),
                    )
                },
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = Routes.HOME,
                    // 注意：contentHazeState 的 haze 源只挂在各页面的滚动列表（glassContentHazeSource）上；
                    // 这里（NavHost）不能挂——吸顶玻璃标题栏在 NavHost 内部，会变成 source 的后代触发 Haze 运行时异常闪退。
                    // consumeWindowInsets：外层 Scaffold 已处理状态栏/导航栏 inset，消费掉之后各页面自己的 Scaffold 不再重复加一遍
                    // （否则标题栏会同时吃到两层状态栏高度，离状态栏远了一大截）
                    modifier = Modifier
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding),
                    // 关闭页面切换的默认 700ms 淡入淡出：切换瞬间新页面仍是半透明，旧页面透过背景，
                    // 表现为「加载时标题栏/状态栏颜色发白、标题看不见」。改为即时切换后颜色与标题首帧即稳定。
                    enterTransition = { EnterTransition.None },
                    exitTransition = { ExitTransition.None },
                    popEnterTransition = { EnterTransition.None },
                    popExitTransition = { ExitTransition.None },
                ) {
            composable(Routes.HOME) { entry ->
                val dataChanged by entry.savedStateHandle.getStateFlow("data_changed", false).collectAsStateWithLifecycle()
                val toast by entry.savedStateHandle.getStateFlow<String?>("toast", null).collectAsStateWithLifecycle()
                HomeScreen(
                    onOpenSettings = { navigateTab(Routes.SETTINGS) },
                    onOpenAddHolding = { pid -> navController.navigate(Routes.addHolding(pid)) },
                    onOpenManagePortfolios = { pid -> navController.navigate(Routes.portfolioManage(pid)) },
                    onOpenHolding = { pid, hid -> navController.navigate(Routes.holdingDetail(pid, hid)) },
                    onOpenAsset = { key -> navController.navigate(Routes.assetDetail(key)) },
                    onOpenArticle = { url, title -> navController.navigate(Routes.article(url, title)) },
                    onOpenHealth = { navController.navigate(Routes.HEALTH) },
                    onOpenPerformance = { pid -> navController.navigate(Routes.performance(pid)) },
                    dataChanged = dataChanged,
                    toastMessage = toast,
                    onEventsConsumed = {
                        entry.savedStateHandle["data_changed"] = false
                        entry.savedStateHandle["toast"] = null
                    },
                )
            }
            composable(Routes.ASSETS) {
                FamilyAssetScreen(
                    onOpenSettings = { navigateTab(Routes.SETTINGS) },
                    onOpenDetail = { navController.navigate(Routes.ASSET_DETAIL) },
                    onOpenTrend = { navController.navigate(Routes.ASSET_TREND) },
                    onOpenPortfolios = { navigateTab(Routes.HOME) },
                )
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
            composable(Routes.HEALTH) {
                HealthScreen(
                    onOpenSettings = { navigateTab(Routes.SETTINGS) },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.AI) {
                AiDiagnosisScreen(
                    onOpenSettings = { navigateTab(Routes.SETTINGS) },
                    onOpenHome = { navigateTab(Routes.HOME) },
                    onOpenHealth = { navController.navigate(Routes.HEALTH) },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen()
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
                FloatingGlassBottomNav(
                    items = bottomTabs,
                    currentRoute = currentRoute,
                    onSelect = { route -> navigateTab(route) },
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