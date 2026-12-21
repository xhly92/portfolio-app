package com.pfapp.portfolio.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.feature.aidiagnosis.AiDiagnosisPlaceholderScreen
import com.pfapp.portfolio.feature.asset.AssetDetailScreen
import com.pfapp.portfolio.feature.health.HealthScreen
import com.pfapp.portfolio.feature.holdingadd.AddHoldingScreen
import com.pfapp.portfolio.feature.holdingdetail.HoldingDetailScreen
import com.pfapp.portfolio.feature.home.HomeScreen
import com.pfapp.portfolio.feature.portfolio.PortfolioManageScreen
import com.pfapp.portfolio.feature.settings.SettingsScreen

private data class BottomTab(val route: String, val label: String, val icon: ImageVector)

private val bottomTabs = listOf(
    BottomTab(Routes.HOME, "组合", Icons.Filled.Home),
    BottomTab(Routes.HEALTH, "体检", Icons.Filled.Favorite),
    BottomTab(Routes.AI, "AI 诊断", Icons.Filled.Star),
    BottomTab(Routes.SETTINGS, "设置", Icons.Filled.Settings),
)

@Composable
fun PortfolioAppRoot(appVm: AppViewModel = hiltViewModel()) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute in Routes.bottomTabRoutes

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

    Scaffold(
        containerColor = PageBg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                    bottomTabs.forEach { tab ->
                        val selected = currentRoute == tab.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = { if (!selected) navigateTab(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label, fontSize = 11.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = ChipDark,
                                selectedTextColor = ChipDark,
                                indicatorColor = ChipLightBg,
                                unselectedIconColor = TextSecondary,
                                unselectedTextColor = TextSecondary,
                            ),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = Modifier.padding(innerPadding),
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
                    dataChanged = dataChanged,
                    toastMessage = toast,
                    onEventsConsumed = {
                        entry.savedStateHandle["data_changed"] = false
                        entry.savedStateHandle["toast"] = null
                    },
                )
            }
            composable(Routes.HEALTH) {
                HealthScreen(onOpenSettings = { navigateTab(Routes.SETTINGS) })
            }
            composable(Routes.AI) {
                AiDiagnosisPlaceholderScreen(onOpenHealth = { navigateTab(Routes.HEALTH) })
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
                AssetDetailScreen(onBack = { navController.popBackStack() })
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
}