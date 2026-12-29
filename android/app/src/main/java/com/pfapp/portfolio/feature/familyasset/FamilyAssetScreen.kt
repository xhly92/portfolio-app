package com.pfapp.portfolio.feature.familyasset

import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.ui.components.Banner
import com.pfapp.portfolio.feature.cashbook.CashbookSummaryCard
import com.pfapp.portfolio.core.ui.components.ErrorFull
import com.pfapp.portfolio.core.ui.components.GlassCapsule
import com.pfapp.portfolio.core.ui.components.GlassHeaderScaffold
import com.pfapp.portfolio.core.ui.components.GlassIcons
import com.pfapp.portfolio.core.ui.components.GlassScrollTracker
import com.pfapp.portfolio.core.ui.components.glassContentHazeSource
import com.pfapp.portfolio.core.ui.components.GlassScrollHeader
import com.pfapp.portfolio.core.ui.components.formatClock
import com.pfapp.portfolio.core.ui.theme.BrandSky
import com.pfapp.portfolio.core.ui.theme.ObsidianType
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.domain.model.FamilyAssetCategory

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyAssetScreen(
    onOpenSettings: () -> Unit,
    onOpenDetail: () -> Unit,
    onOpenTrend: () -> Unit,
    onOpenPortfolios: () -> Unit,
    onOpenAllocation: () -> Unit,
    onOpenCashbook: () -> Unit,
    modifier: Modifier = Modifier,
    vm: FamilyAssetViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var hideAmounts by rememberSaveable { mutableStateOf(false) }
    var sheetTarget by remember { mutableStateOf<EditTarget?>(null) }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.onScreenShown()
    }

    Scaffold(snackbarHost = { AppSnackbarHost(snackbarHostState, bottomInset = 88.dp) }, containerColor = Color.Transparent, contentWindowInsets = WindowInsets(0, 0, 0, 0), modifier = modifier) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                !state.initialized -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> {
                    // v1.48.9：资产页只有 8 张左右的卡片，改用普通可滚动 Column 替代 LazyColumn。
                    // 慢帧日志显示滚动期间持续出现 8~25ms 的 animate 阶段耗时，draw/layout 都很小，
                    // 原因是 LazyColumn 滑进滑出时反复组合/销毁复杂的玻璃卡片与图表 item；
                    // Column 一次组合后常驻，滑动只做整层平移，不再逐帧重组。
                    val listState = rememberScrollState()
                    GlassScrollTracker(listState)
                    val scrolled by remember {
                        derivedStateOf { listState.value > 0 }
                    }
                    val error = state.errorMessage
                    val summary = state.summary
                    GlassHeaderScaffold(
                        featherOverlap = 18.dp,
                        header = {
                            GlassScrollHeader(
                                scrolled = scrolled && summary != null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
                                        .height(44.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("家庭资产", style = ObsidianType.PageTitle, color = TextPrimary, maxLines = 1)
                                    Spacer(Modifier.weight(1f))
                                    // 隐私开关（CompactGlassPill）：眼睛图标 + 隐藏金额 / 显示金额，仅本页生效
                                    GlassCapsule(
                                        onClick = { hideAmounts = !hideAmounts },
                                        onClickLabel = if (hideAmounts) "显示金额" else "隐藏金额",
                                        contentColor = TextSecondary,
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            androidx.compose.material3.Icon(
                                                imageVector = if (hideAmounts) GlassIcons.EyeOff else GlassIcons.Eye,
                                                contentDescription = null,
                                                tint = if (hideAmounts) com.pfapp.portfolio.core.ui.theme.PrimaryBlue else TextSecondary,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Spacer(Modifier.width(5.dp))
                                            Text(
                                                text = if (hideAmounts) "显示金额" else "隐藏金额",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = TextSecondary,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        },
                    ) { topInset ->
                        when {
                            error != null && summary == null -> ErrorFull(error, onRetry = { vm.reload() })
                            state.loading && summary == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                            summary == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                            else -> PullToRefreshBox(
                                isRefreshing = state.refreshing,
                                onRefresh = { vm.refresh() },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .glassContentHazeSource()
                                        .verticalScroll(listState)
                                        .padding(PaddingValues(start = 16.dp, end = 16.dp, top = topInset + 8.dp, bottom = 108.dp)),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    if (state.fromCache) {
                                        Banner(
                                        if (state.cacheSavedAt > 0) {
                                            "网络不可用，显示本机保存的数据（${formatClock(state.cacheSavedAt)} 同步）"
                                        } else {
                                            "网络不可用，显示本机保存的离线数据"
                                        }
                                    )
                                    }
                                    NetWorthHeroCard(summary = summary, hidden = hideAmounts, fx = state.fx)
                                    // 本月日常收支：一眼看收入/支出/结余，点进去是「收支」Tab
                                    state.cashbook?.let { cash ->
                                        CashbookSummaryCard(
                                            summary = cash,
                                            topCategory = state.cashbookTop,
                                            hidden = hideAmounts,
                                            onClick = onOpenCashbook,
                                        )
                                    }
                                    // 固收 / 定存 7 天内到期（或已到期未处理）：置顶提醒，一键转入现金
                                    val dueFixed = summary.items.filter { item ->
                                        item.category == FamilyAssetCategory.FIXED &&
                                            (item.daysToMaturity ?: Int.MAX_VALUE) <= 7
                                    }
                                    if (dueFixed.isNotEmpty()) {
                                        MaturityDueCard(
                                            items = dueFixed,
                                            hidden = hideAmounts,
                                            onRollIntoCash = { vm.rollIntoCash(it) },
                                        )
                                    }
                                    if (summary.isEmpty) {
                                        EmptyGuideCard(onStart = onOpenDetail)
                                    } else {
                                        if ((summary.category("fixed")?.count ?: 0) > 0 && summary.fixedRatedAmount.signum() == 0) {
                                            Banner(
                                                message = "固收还没填年化利率，补上就能算加权年化与到期提醒。",
                                                actionText = "去补",
                                                onAction = onOpenDetail,
                                            )
                                        }
                                        AllocationPlanCard(
                                            summary = summary,
                                            hidden = hideAmounts,
                                            onClick = onOpenAllocation,
                                        )
                                        AssetCompositionCard(summary = summary, hidden = hideAmounts)
                                        CategoryRowsCard(
                                            summary = summary,
                                            hidden = hideAmounts,
                                            onOpenCategory = { cat ->
                                                if (cat == FamilyAssetCategory.INVESTMENT) onOpenPortfolios() else onOpenDetail()
                                            },
                                            onOpenAll = onOpenDetail,
                                        )
                                        TrendEntryCard(onClick = onOpenTrend, snapshots = state.snapshots, hidden = hideAmounts)
                                        AddItemButton(onClick = {
                                            sheetTarget = EditTarget(null, FamilyAssetCategory.CASH)
                                        })
                                        Text(
                                            text = "只盘点不记流水，改余额时顺手更新即可；投资按实时市值计算，随组合行情一起刷新。",
                                            fontSize = 11.sp,
                                            color = com.pfapp.portfolio.core.ui.theme.TextTertiary,
                                            modifier = Modifier.padding(horizontal = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    sheetTarget?.let { target ->
        FamilyAssetEditSheet(
            initial = target.item,
            presetCategory = target.category,
            saving = state.saving,
            onDismiss = { sheetTarget = null },
            onSave = { draft ->
                vm.saveItem(target.item?.id, draft)
                sheetTarget = null
            },
        )
    }
}
