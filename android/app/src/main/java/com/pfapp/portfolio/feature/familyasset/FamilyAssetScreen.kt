package com.pfapp.portfolio.feature.familyasset

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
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
import com.pfapp.portfolio.core.ui.components.EmptyState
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

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.padding(bottom = 84.dp)) }, containerColor = Color.Transparent, contentWindowInsets = WindowInsets(0, 0, 0, 0), modifier = modifier) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                !state.initialized -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                state.unconfigured -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        title = "还没有连接服务器",
                        subtitle = "请先在「设置」页填写服务器地址和 API Token",
                        actionText = "去设置",
                        onAction = onOpenSettings,
                    )
                }
                else -> {
                    val listState = rememberLazyListState()
                    GlassScrollTracker(listState)
                    val scrolled by remember {
                        derivedStateOf {
                            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
                        }
                    }
                    val error = state.errorMessage
                    val summary = state.summary
                    // 同一帧先量标题栏高度再把 topInset 交给列表：切到本页时金额不会先闪到顶部标题栏再落下来
                    GlassHeaderScaffold(
                        header = {
                            // 吸顶玻璃标题栏：滚动时卡片 / 图表从它下方穿过、被实时模糊（顶部时完全透明）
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
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize().glassContentHazeSource(),
                                    state = listState,
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topInset + 8.dp, bottom = 104.dp),
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    if (state.fromCache) {
                                        item(key = "cache_banner") {
                                            Banner("网络不可用，正在显示 ${formatClock(state.cacheSavedAt)} 的缓存数据")
                                        }
                                    }
                                    item(key = "hero") {
                                        NetWorthHeroCard(summary = summary, hidden = hideAmounts)
                                    }
                                    if (summary.isEmpty) {
                                        item(key = "empty_guide") {
                                            EmptyGuideCard(onStart = onOpenDetail)
                                        }
                                    } else {
                                        if (summary.hintBigAssetWithoutLiability) {
                                            item(key = "hint_liability") {
                                                Banner(
                                                    message = "已记录大件资产，但没有记录任何负债。房贷已经还清了吗？",
                                                    actionText = "记负债",
                                                    onAction = {
                                                        sheetTarget = EditTarget(null, FamilyAssetCategory.LIABILITY)
                                                    },
                                                )
                                            }
                                        }
                                        item(key = "composition") {
                                            AssetCompositionCard(summary = summary, hidden = hideAmounts)
                                        }
                                        item(key = "categories") {
                                            CategoryRowsCard(
                                                summary = summary,
                                                hidden = hideAmounts,
                                                onOpenCategory = { cat ->
                                                    if (cat == FamilyAssetCategory.INVESTMENT) onOpenPortfolios() else onOpenDetail()
                                                },
                                                onOpenAll = onOpenDetail,
                                            )
                                        }
                                        item(key = "trend") {
                                            TrendEntryCard(onClick = onOpenTrend, snapshots = state.snapshots)
                                        }
                                        item(key = "add") {
                                            AddItemButton(onClick = {
                                                sheetTarget = EditTarget(null, FamilyAssetCategory.CASH)
                                            })
                                        }
                                        item(key = "footnote") {
                                            Text(
                                                text = "只盘点不记流水，改余额时顺手更新即可；投资资产自动同步自投资组合。",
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
    }

    sheetTarget?.let { target ->
        FamilyAssetEditSheet(
            initial = target.item,
            presetCategory = target.category,
            saving = state.saving,
            onDismiss = { sheetTarget = null },
            onSave = { category, name, amount, currency, note ->
                vm.saveItem(target.item?.id, category, name, amount, currency, note)
                sheetTarget = null
            },
        )
    }
}