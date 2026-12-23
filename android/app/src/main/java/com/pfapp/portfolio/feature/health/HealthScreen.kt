package com.pfapp.portfolio.feature.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.components.GlassScrollTracker
import com.pfapp.portfolio.core.ui.components.AllocationLegend
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.Banner
import com.pfapp.portfolio.core.ui.components.DonutChart
import com.pfapp.portfolio.core.ui.components.EmptyState
import com.pfapp.portfolio.core.ui.components.ErrorFull
import com.pfapp.portfolio.core.ui.components.FilterPill
import com.pfapp.portfolio.core.ui.components.SectionTitle
import com.pfapp.portfolio.core.ui.components.SegmentedTabs
import com.pfapp.portfolio.core.ui.components.SnapshotLineChart
import com.pfapp.portfolio.core.ui.components.StatusChip
import com.pfapp.portfolio.core.ui.components.glassEdge
import com.pfapp.portfolio.core.ui.components.formatClock
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.DownGreen
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.SurfaceWhite
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.core.ui.theme.UpRed
import com.pfapp.portfolio.core.ui.theme.WarningYellow
import com.pfapp.portfolio.domain.model.Allocation
import com.pfapp.portfolio.domain.model.Health
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.Warning
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.math.BigDecimal

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthScreen(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    vm: HealthViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.onScreenShown()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                delay(30_000)
                vm.pollOnce()
            }
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }, containerColor = Color.Transparent, modifier = modifier) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                !state.initialized -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.unconfigured -> Column(Modifier.fillMaxSize()) {
                    if (onBack != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 6.dp)
                                .height(44.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = TextPrimary)
                            }
                        }
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        EmptyState(
                            title = "还没有连接服务器",
                            subtitle = "请先在「设置」页填写服务器地址和 API Token",
                            actionText = "去设置",
                            onAction = onOpenSettings,
                        )
                    }
                }
                else -> Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = if (onBack != null) 4.dp else 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp)
                            .height(44.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = TextPrimary)
                            }
                        }
                        Text("组合体检", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                        Spacer(Modifier.weight(1f))
                        StatusChip(isOpen = state.marketOpen)
                    }
                    if (state.fromCache) {
                        Banner("网络不可用，正在显示 ${formatClock(state.cacheSavedAt)} 的缓存数据")
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterPill(text = "全部资产", selected = state.selectedPortfolioId == null, onClick = { vm.selectPortfolio(null) })
                        state.portfolios.forEach { p ->
                            FilterPill(text = p.name, selected = p.id == state.selectedPortfolioId, onClick = { vm.selectPortfolio(p.id) })
                        }
                    }
                    when {
                        state.errorMessage != null && !state.hasContent -> ErrorFull(state.errorMessage!!, onRetry = { vm.reload() })
                        state.loading && !state.hasContent -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        else -> PullToRefreshBox(
                            isRefreshing = state.refreshing,
                            onRefresh = { vm.refresh() },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            HealthContent(
                                state = state,
                                onSelectDays = vm::selectDays,
                                onRecord = vm::recordSnapshot,
                                onRetrySnapshots = { vm.selectDays(state.snapshotDays) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthContent(
    state: HealthUiState,
    onSelectDays: (Int) -> Unit,
    onRecord: () -> Unit,
    onRetrySnapshots: () -> Unit,
) {
    val health = state.health
    val allocation = state.allocation
    val warnings = health?.warnings ?: emptyList()
    val listState = rememberLazyListState()
    GlassScrollTracker(listState)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            HealthScoreCard(health = health, empty = state.isEmptyPortfolio, holdingsCount = state.holdingsCount)
        }
        if (health?.score != null) {
            item { SectionTitle("风险预警（${warnings.size}）", modifier = Modifier.padding(top = 4.dp)) }
            if (warnings.isEmpty()) {
                item {
                    AppCard { Text("未触发任何预警，组合结构健康。", fontSize = 14.sp, color = TextSecondary) }
                }
            } else {
                items(
                    items = warnings,
                    key = { w -> w.code + ":" + w.symbols.joinToString(",") + ":" + w.deducted },
                ) { w -> WarningCard(w) }
            }
        }
        if (allocation != null) {
            item { AllocationSection(allocation = allocation, totalValue = state.totalValue, currency = state.displayCurrency) }
        }
        if (state.canShowSnapshots) {
            item { SnapshotChartCard(state = state, onSelectDays = onSelectDays, onRecord = onRecord, onRetry = onRetrySnapshots) }
        } else if (state.selectedPortfolioId == null) {
            item {
                AppCard {
                    Text(
                        text = "提示：选择某个具体组合后，可以查看该组合最近 30/90/180 天的净值曲线。",
                        fontSize = 13.sp,
                        color = TextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun HealthScoreCard(health: Health?, empty: Boolean, holdingsCount: Int) {
    val score = health?.score
    val gradeColor = gradeColor(health?.grade)
    AppCard(corner = 24.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreRing(score = score, color = gradeColor)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("组合健康分", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.height(6.dp))
                if (score == null) {
                    Text(if (empty) "暂无持仓，无法体检" else "暂无体检结果", fontSize = 15.sp, color = TextSecondary)
                } else {
                    Text(
                        text = listOfNotNull(health.grade, health.gradeLabel).joinToString(" · "),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = gradeColor,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "共 $holdingsCount 只持仓 · 满分 100，扣完为止",
                        fontSize = 12.sp,
                        color = TextSecondary,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text("由确定性规则计算，不构成投资建议", fontSize = 11.sp, color = TextTertiary)
            }
        }
    }
}

@Composable
private fun gradeColor(grade: String?): Color = when (grade) {
    "A" -> DownGreen
    "B" -> PrimaryBlue
    "C" -> WarningYellow
    "D" -> ErrorRed
    else -> TextTertiary
}

@Composable
private fun ScoreRing(score: Int?, color: Color, diameter: Dp = 116.dp) {
    val trackColor = DividerColor
    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(diameter)) {
            val stroke = 11.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            val topLeft = Offset(inset, inset)
            drawArc(
                color = trackColor,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            if (score != null) {
                val sweep = 270f * score.coerceIn(0, 100) / 100f
                drawArc(
                    color = color,
                    startAngle = 135f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (score == null) "—" else score.toString(),
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
            )
            Text("健康分", fontSize = 11.sp, color = TextSecondary)
        }
    }
}

@Composable
private fun WarningCard(w: Warning) {
    val barColor = if (w.level == "red") UpRed else WarningYellow
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(16.dp))
            .background(SurfaceWhite)
            .glassEdge(cornerRadius = 16.dp, strength = 0.8f),
    ) {
        Box(
            Modifier
                .width(4.dp)
                .fillMaxHeight()
                .background(barColor),
        )
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = w.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "-${w.deducted} 分",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = barColor,
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(w.message, fontSize = 13.sp, color = TextSecondary)
        }
    }
}

@Composable
private fun AllocationSection(allocation: Allocation, totalValue: BigDecimal, currency: String) {
    var tab by remember { mutableStateOf(0) }
    val slices = when (tab) {
        0 -> allocation.byAssetType
        1 -> allocation.byMarket
        2 -> allocation.byCurrency
        else -> allocation.bySector
    }
    AppCard {
        Column {
            SectionTitle("资产分布")
            Spacer(Modifier.height(10.dp))
            SegmentedTabs(
                options = listOf("按类型", "按市场", "按币种", "按行业"),
                selectedIndex = tab,
                onSelect = { tab = it },
            )
            Spacer(Modifier.height(14.dp))
            if (slices.isEmpty()) {
                Text(
                    text = "暂无分布数据",
                    fontSize = 13.sp,
                    color = TextSecondary,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    textAlign = TextAlign.Center,
                )
            } else {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    DonutChart(
                        slices = slices,
                        centerTitle = "总市值",
                        centerValue = MoneyFormatter.formatWithSymbol(totalValue, currency),
                    )
                }
                Spacer(Modifier.height(16.dp))
                AllocationLegend(slices = slices, currency = currency)
            }
        }
    }
}

@Composable
private fun SnapshotChartCard(
    state: HealthUiState,
    onSelectDays: (Int) -> Unit,
    onRecord: () -> Unit,
    onRetry: () -> Unit,
) {
    val ranges = listOf(30, 90, 180)
    val idx = ranges.indexOf(state.snapshotDays).let { if (it < 0) 1 else it }
    AppCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("历史净值", modifier = Modifier.weight(1f))
                TextButton(onClick = onRecord) { Text("记录今日快照", fontSize = 13.sp) }
            }
            Spacer(Modifier.height(4.dp))
            SegmentedTabs(
                options = listOf("30 天", "90 天", "180 天"),
                selectedIndex = idx,
                onSelect = { onSelectDays(ranges[it]) },
            )
            Spacer(Modifier.height(14.dp))
            when {
                state.snapshotsLoading -> Box(
                    Modifier.fillMaxWidth().height(160.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }

                state.snapshotsError != null -> Column(
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(state.snapshotsError, fontSize = 13.sp, color = ErrorRed)
                    TextButton(onClick = onRetry) { Text("重试") }
                }

                state.snapshots.isEmpty() -> Text(
                    text = "暂无历史快照（每天 05:35 自动记录，也可点右上角立即记录今日快照）",
                    fontSize = 13.sp,
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 20.dp),
                )

                else -> SnapshotLineChart(points = state.snapshots, currency = state.displayCurrency)
            }
        }
    }
}