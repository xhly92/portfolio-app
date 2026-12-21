package com.pfapp.portfolio.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.components.Banner
import com.pfapp.portfolio.core.ui.components.EmptyState
import com.pfapp.portfolio.core.ui.components.ErrorFull
import com.pfapp.portfolio.core.ui.components.FilterPill
import com.pfapp.portfolio.core.ui.components.MarketBadge
import com.pfapp.portfolio.core.ui.components.PnLText
import com.pfapp.portfolio.core.ui.components.StaleTag
import com.pfapp.portfolio.core.ui.components.StatusChip
import com.pfapp.portfolio.core.ui.components.formatClock
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.HeroEnd
import com.pfapp.portfolio.core.ui.theme.HeroStart
import com.pfapp.portfolio.core.ui.theme.LocalPnlColors
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.PnlColors
import com.pfapp.portfolio.core.ui.theme.TextOnDarkMuted
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.TodayPnl
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.math.BigDecimal

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit,
    onOpenAddHolding: (portfolioId: String) -> Unit,
    onOpenManagePortfolios: (portfolioId: String?) -> Unit,
    onOpenHolding: (portfolioId: String, holdingId: String) -> Unit,
    onOpenAsset: (symbolKey: String) -> Unit,
    dataChanged: Boolean,
    toastMessage: String?,
    onEventsConsumed: () -> Unit,
    modifier: Modifier = Modifier,
    vm: HomeViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showPicker by remember { mutableStateOf(false) }
    var showManageSheet by remember { mutableStateOf(false) }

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
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                delay(30_000)
                vm.pollOnce()
            }
        }
    }

    val onAddClick: () -> Unit = {
        val sel = state.selectedPortfolioId
        when {
            sel != null -> onOpenAddHolding(sel)
            state.portfolios.isEmpty() -> onOpenManagePortfolios(null)
            else -> showPicker = true
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }, containerColor = PageBg, modifier = modifier) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                !state.initialized -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.unconfigured -> UnconfiguredGuide(onOpenSettings = onOpenSettings)
                else -> Column(Modifier.fillMaxSize()) {
                    HomeHeader(
                        fxText = state.fx?.let { "汇率 ${MoneyFormatter.formatFx(it.usdCny)}" },
                        onAddClick = onAddClick,
                    )
                    if (state.fromCache) {
                        Banner("网络不可用，正在显示 ${formatClock(state.cacheSavedAt)} 的缓存数据")
                    }
                    if (state.syncInterrupted) {
                        Banner("自动同步中断，请下拉刷新重试", isError = true)
                    }
                    PortfolioChipBar(
                        portfolios = state.portfolios,
                        selectedId = state.selectedPortfolioId,
                        onSelect = vm::selectPortfolio,
                        onManage = { showManageSheet = true },
                    )
                    when {
                        state.errorMessage != null && !state.hasContent -> ErrorFull(state.errorMessage!!, onRetry = { vm.reload() })
                        state.loading && !state.hasContent -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        else -> PullToRefreshBox(
                            isRefreshing = state.refreshing,
                            onRefresh = { vm.refresh() },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            HomeContent(
                                state = state,
                                onAddClick = onAddClick,
                                onCreatePortfolio = { onOpenManagePortfolios(null) },
                                onOpenHolding = onOpenHolding,
                                onOpenAsset = onOpenAsset,
                            )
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
    }
}

@Composable
private fun UnconfiguredGuide(onOpenSettings: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        EmptyState(
            title = "还没有连接服务器",
            subtitle = "请先在「设置」页填写服务器地址和 API Token",
            actionText = "去设置",
            onAction = onOpenSettings,
        )
    }
}

@Composable
private fun HomeHeader(fxText: String?, onAddClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 6.dp)
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("我的组合", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
        if (fxText != null) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(ChipLightBg)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(fxText, fontSize = 12.sp, color = TextSecondary, maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Color(0xFFE8ECF9))
                .clickable(onClick = onAddClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Add, contentDescription = "添加持仓", tint = ChipDark)
        }
    }
}

@Composable
private fun PortfolioChipBar(
    portfolios: List<PortfolioBrief>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    onManage: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterPill(text = "全部资产", selected = selectedId == null, onClick = { onSelect(null) })
        portfolios.forEach { p ->
            FilterPill(text = p.name, selected = p.id == selectedId, onClick = { onSelect(p.id) })
        }
        FilterPill(text = "管理", selected = false, onClick = onManage)
    }
}

@Composable
private fun HomeContent(
    state: HomeUiState,
    onAddClick: () -> Unit,
    onCreatePortfolio: () -> Unit,
    onOpenHolding: (portfolioId: String, holdingId: String) -> Unit,
    onOpenAsset: (symbolKey: String) -> Unit,
) {
    val holdings = state.holdings
    val empty = holdings.isEmpty()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SummaryHeroCard(
                displayCurrency = state.displayCurrency,
                totalValue = state.totalValue,
                totalPnl = state.totalPnl,
                totalPnlPct = state.totalPnlPct,
                todayPnl = state.todayPnl,
                marketOpen = state.marketOpen,
                empty = empty,
            )
        }
        if (empty && state.portfolios.isEmpty() && state.selectedPortfolioId == null) {
            item {
                EmptyState(
                    title = "还没有组合",
                    subtitle = "先创建一个组合，再添加持仓",
                    actionText = "新建组合",
                    onAction = onCreatePortfolio,
                )
            }
        } else if (empty) {
            item {
                EmptyState(
                    title = "还没有持仓",
                    subtitle = "点击右上角 + 添加第一笔持仓",
                    actionText = "添加持仓",
                    onAction = onAddClick,
                )
            }
        } else {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("持仓标的（${holdings.size}）", fontSize = 13.sp, color = TextSecondary)
                    Text("最新价 / 盈亏", fontSize = 13.sp, color = TextSecondary)
                }
            }
            items(items = holdings, key = { it.symbolKey }) { h ->
                HoldingCard(
                    holding = h,
                    onClick = {
                        val pid = state.selectedPortfolioId
                        if (pid != null && h.id != null) onOpenHolding(pid, h.id) else onOpenAsset(h.symbolKey)
                    },
                )
            }
        }
    }
}

@Composable
private fun SummaryHeroCard(
    displayCurrency: String,
    totalValue: BigDecimal,
    totalPnl: BigDecimal,
    totalPnlPct: BigDecimal,
    todayPnl: List<TodayPnl>,
    marketOpen: Boolean,
    empty: Boolean,
) {
    val pnlColors = LocalPnlColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(HeroStart, HeroEnd)))
            .padding(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("总资产净值（$displayCurrency）", color = TextOnDarkMuted, fontSize = 14.sp)
            StatusChip(isOpen = marketOpen, onDark = true)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (empty) "—" else "${MoneyFormatter.currencySymbol(displayCurrency)}${MoneyFormatter.formatAmount(totalValue)}",
            color = Color.White,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        HorizontalDivider(Modifier.padding(vertical = 14.dp), color = Color.White.copy(alpha = 0.12f))
        Row(Modifier.fillMaxWidth()) {
            // 今日盈亏：按市场逐行展示，永不相加
            Column(Modifier.weight(1.2f)) {
                Text("今日盈亏", color = TextOnDarkMuted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                if (empty || todayPnl.isEmpty()) {
                    Text("—", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                } else {
                    todayPnl.forEach { row -> TodayPnlLine(row = row, displayCurrency = displayCurrency, pnlColors = pnlColors) }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("累计总收益", color = TextOnDarkMuted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                if (empty) {
                    Text("—", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                } else {
                    Text(
                        text = MoneyFormatter.formatWithSymbol(totalPnl, displayCurrency, signed = true),
                        color = pnlColors.colorFor(totalPnl),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "(${MoneyFormatter.formatPct(totalPnlPct, signed = true)})",
                        color = pnlColors.colorFor(totalPnlPct),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun TodayPnlLine(row: TodayPnl, displayCurrency: String, pnlColors: PnlColors) {
    val color = pnlColors.colorFor(row.amount)
    Column(Modifier.padding(bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${row.label} ", color = TextOnDarkMuted, fontSize = 12.sp)
            Text(
                text = MoneyFormatter.formatWithSymbol(row.amount, row.currency, signed = true),
                color = color,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = MoneyFormatter.formatPct(row.pct, signed = true),
                color = color,
                fontSize = 12.sp,
            )
            if (displayCurrency != row.currency) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "≈ ${MoneyFormatter.formatWithSymbol(row.amountDisplay, displayCurrency, signed = true)}",
                    color = TextOnDarkMuted,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

@Composable
private fun HoldingCard(holding: HoldingBasic, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MarketBadge(assetType = holding.assetType, market = holding.market)
                Spacer(Modifier.width(8.dp))
                Text(holding.symbol, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextPrimary, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "占比 ${MoneyFormatter.formatPct(holding.weight)}",
                    fontSize = 13.sp,
                    color = TextSecondary,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${holding.name} · ${MoneyFormatter.formatQuantity(holding.quantity)} 股",
                    fontSize = 14.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (holding.stale) {
                    Spacer(Modifier.width(6.dp))
                    StaleTag()
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = MoneyFormatter.formatWithSymbol(holding.lastPrice, holding.currency),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                maxLines = 1,
            )
            Spacer(Modifier.height(6.dp))
            PnLText(value = holding.pnlPct)
        }
    }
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
                Text("编辑", fontSize = 14.sp, color = ChipDark)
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