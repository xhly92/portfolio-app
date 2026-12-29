package com.pfapp.portfolio.feature.cashbook

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import com.pfapp.portfolio.core.ui.components.ConfirmDialog
import com.pfapp.portfolio.core.ui.components.EmptyState
import com.pfapp.portfolio.core.perf.obtainPerfLogger
import com.pfapp.portfolio.core.ui.components.GlassHeaderScaffold
import com.pfapp.portfolio.core.ui.components.GlassIcons
import com.pfapp.portfolio.core.ui.components.GlassRefreshIndicator
import com.pfapp.portfolio.core.ui.components.GlassScrollHeader
import com.pfapp.portfolio.core.ui.components.HeaderIconButton
import com.pfapp.portfolio.core.ui.components.HeaderPillButton
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.DownGreen
import com.pfapp.portfolio.core.ui.theme.ObsidianType
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.data.local.portfolio.CashbookCalc
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * 收支页（底栏「收支」Tab）：月份切换 + 本月结余 + 支出构成 + 按日明细。
 *
 * 布局与资产页/流水页同一套语言：玻璃卡片、克制的灰阶进度条、支出用正文黑、收入只用一点绿。
 * 记一笔是页头右侧的深色胶囊（Tab 页底部有悬浮导航栏，再堆一条底部 CTA 会显得笨重）。
 */
@Suppress("DEPRECATION")
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun CashbookScreen(
    onOpenReport: (year: Int, month: Int) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    /** 底栏「＋」快捷记一笔的自增计数：大于 0 且发生变化时打开记一笔面板 */
    quickAddTick: Int = 0,
    vm: CashbookViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showSheet by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CashbookCalc.Tx?>(null) }
    var deleting by remember { mutableStateOf<CashbookCalc.Tx?>(null) }

    LaunchedEffect(Unit) {
        vm.messages.collect { msg ->
            val result = snackbarHostState.showSnackbar(
                message = msg.text,
                actionLabel = msg.actionLabel,
                duration = if (msg.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) msg.onAction?.invoke()
        }
    }
    // 底栏「＋」：任意页点按都能直接弹记一笔面板
    LaunchedEffect(quickAddTick) {
        if (quickAddTick > 0) {
            editing = null
            showSheet = true
        }
    }
    Scaffold(
        snackbarHost = { AppSnackbarHost(snackbarHostState, bottomInset = 96.dp) },
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val listState = rememberLazyListState()
            val scrolled by remember {
                derivedStateOf {
                    listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
                }
            }
            // v1.48.14：与资产页同一套下拉优化——
            // 1) 关闭 Compose 默认的拉伸 overscroll（Android 12+ 到顶继续下拉时整块滚动容器走 RuntimeShader 离屏拉伸，是「下拉比上滑更卡」的方向性开销）；
            // 2) 到顶下拉改由 PullToRefreshBox 承接，只驱动轻量自绘指示器（GlassRefreshIndicator，无阴影层、只更新 layer）；
            // 3) 松手刷新 = 静默重读本机 Room 流水/现金条目（不切整页 loading）。
            val ptrState = rememberPullToRefreshState()
            // 诊断日志开启时把滚动方向 / 下拉进度写进慢帧 tag=，用于区分「下拉 / 上滑」哪一侧更卡（只属于 tab:cashbook 场景）
            val appContext = LocalContext.current.applicationContext
            val perfLogger = remember(appContext) { appContext.obtainPerfLogger() }
            if (perfLogger.enabled) {
                LaunchedEffect(listState, ptrState) {
                    var lastIndex = listState.firstVisibleItemIndex
                    var lastOffset = listState.firstVisibleItemScrollOffset
                    snapshotFlow {
                        Triple(
                            listState.firstVisibleItemIndex,
                            listState.firstVisibleItemScrollOffset,
                            ptrState.distanceFraction,
                        )
                    }.collect { (index, off, pull) ->
                        val dir = when {
                            index > lastIndex || (index == lastIndex && off > lastOffset) -> "up"
                            index < lastIndex || (index == lastIndex && off < lastOffset) -> "down"
                            else -> "idle"
                        }
                        lastIndex = index
                        lastOffset = off
                        val pullPct = (pull.coerceIn(0f, 1f) * 100f).toInt()
                        perfLogger.setUiTag("dir=$dir idx=$index off=$off pull=$pullPct", ownerScene = "tab:cashbook")
                    }
                }
                DisposableEffect(Unit) {
                    onDispose { perfLogger.setUiTag("") }
                }
            }
            GlassHeaderScaffold(
                featherOverlap = 18.dp,
                header = {
                    GlassScrollHeader(
                        scrolled = scrolled && state.hasRows,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        CashbookHeader(
                            label = state.summary.label,
                            canGoNext = state.canGoNext,
                            isCurrentMonth = state.isCurrentMonth,
                            onPrev = vm::prevMonth,
                            onNext = vm::nextMonth,
                            onBackToCurrent = vm::backToCurrentMonth,
                            onOpenReport = { onOpenReport(state.year, state.month) },
                            onOpenSettings = onOpenSettings,
                        )
                    }
                },
            ) { topInset ->
                if (state.loading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    return@GlassHeaderScaffold
                }
                CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
                    PullToRefreshBox(
                        isRefreshing = state.refreshing,
                        onRefresh = { vm.refresh() },
                        state = ptrState,
                        modifier = Modifier.fillMaxSize(),
                        indicator = {
                            GlassRefreshIndicator(
                                state = ptrState,
                                isRefreshing = state.refreshing,
                                topInset = topInset,
                            )
                        },
                    ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topInset + 4.dp, bottom = 108.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "summary") {
                    BalanceCard(summary = state.summary, previous = state.report?.previous, isCurrent = state.isCurrentMonth)
                }

                if (state.report?.expenseRank?.isNotEmpty() == true) {
                    item(key = "rank") {
                        ExpenseRankCard(
                            stats = state.report?.expenseRank.orEmpty(),
                            ownership = state.ownership,
                            onOpenReport = { onOpenReport(state.year, state.month) },
                        )
                    }
                }

                if (!state.hasRows) {
                    item(key = "empty") {
                        AppCard(contentPadding = 4.dp) {
                            EmptyState(
                                title = "这个月还没有收支",
                                subtitle = "记一笔就能看到结余和支出构成",
                                actionText = "＋ 记一笔",
                                onAction = {
                                    editing = null
                                    showSheet = true
                                },
                            )
                        }
                    }
                } else {
                    state.groups.forEach { group ->
                        item(key = "date_${group.date}") {
                            DateHeader(group = group)
                        }
                        item(key = "rows_${group.date}") {
                            AppCard(contentPadding = 0.dp) {
                                Column {
                                    group.items.forEachIndexed { index, tx ->
                                        CashRow(
                                            tx = tx,
                                            onEdit = {
                                                editing = tx
                                                showSheet = true
                                            },
                                            onDelete = { deleting = tx },
                                        )
                                        if (index != group.items.lastIndex) {
                                            Box(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 52.dp, end = 14.dp)
                                                    .height(0.6.dp)
                                                    .background(com.pfapp.portfolio.core.ui.theme.DividerColor),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "footnote") {
                    Text(
                        text = "只统计日常收支；买卖、分红、手续费仍记在「流水」里，两边互不进对方的数。",
                        fontSize = 11.sp,
                        color = TextTertiary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
                }
                    }
                }
            }
        }
    }

    if (showSheet) {
        CashTxSheet(
            editing = editing,
            cashItems = state.cashItems,
            saving = state.saving,
            allRows = vm.allRows(),
            lastCashItemId = state.lastCashItemId,
            onDismiss = { showSheet = false },
            onSubmit = { direction, amount, category, date, note, cashItemId, tag ->
                vm.submit(editing?.id, direction, amount, category, date, note, cashItemId, tag)
                showSheet = false
            },
        )
    }

    deleting?.let { tx ->
        ConfirmDialog(
            title = "删除这一笔？",
            text = "${tx.date} · ${CashbookCalc.directionLabel(tx.direction)} · " +
                CashbookCalc.canonicalCategory(tx.direction, tx.category) + " · " +
                MoneyFormatter.formatWithSymbol(tx.amount, "CNY") +
                if (tx.cashItemId.isNullOrBlank()) "" else "（现金余额会一起还原）",
            confirmText = "删除",
            onConfirm = {
                vm.delete(tx)
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }
}

/**
 * 收支页顶部栏（设计稿）：大标题「收支」+ 月份胶囊（点开切换上/下个月、回到本月）
 * + 右侧「月报」白色胶囊 + 圆形设置齿轮。记一笔改由底部 Dock 右侧「＋」入口触发。
 */
@Composable
private fun CashbookHeader(
    label: String,
    canGoNext: Boolean,
    isCurrentMonth: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onBackToCurrent: () -> Unit,
    onOpenReport: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var monthMenuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("收支", style = ObsidianType.PageTitle, color = TextPrimary, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Box {
            HeaderPillButton(
                text = label,
                trailingIcon = GlassIcons.ChevronDown,
                onClick = { monthMenuOpen = true },
                onClickLabel = "切换月份",
                contentPaddingHorizontal = 10.dp,
                fontSize = 12.sp,
            )
            DropdownMenu(expanded = monthMenuOpen, onDismissRequest = { monthMenuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("上个月", fontSize = 14.sp, color = TextPrimary) },
                    onClick = {
                        monthMenuOpen = false
                        onPrev()
                    },
                )
                if (canGoNext) {
                    DropdownMenuItem(
                        text = { Text("下个月", fontSize = 14.sp, color = TextPrimary) },
                        onClick = {
                            monthMenuOpen = false
                            onNext()
                        },
                    )
                }
                if (!isCurrentMonth) {
                    DropdownMenuItem(
                        text = { Text("回到本月", fontSize = 14.sp, color = TextPrimary) },
                        onClick = {
                            monthMenuOpen = false
                            onBackToCurrent()
                        },
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        HeaderPillButton(
            text = "月报",
            onClick = onOpenReport,
            onClickLabel = "收支月报",
        )
        Spacer(Modifier.width(8.dp))
        HeaderIconButton(
            icon = GlassIcons.Gear,
            contentDescription = "设置",
            onClick = onOpenSettings,
        )
    }
}

@Composable
private fun BalanceCard(summary: CashbookCalc.MonthSummary, previous: CashbookCalc.MonthSummary?, isCurrent: Boolean) {
    AppCard(contentPadding = 14.dp) {
        Column {
            Text("本月结余", fontSize = 11.5.sp, color = TextSecondary)
            Text(
                text = MoneyFormatter.formatWithSymbol(summary.balance, "CNY"),
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                modifier = Modifier.padding(top = 2.dp),
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "收入 " + MoneyFormatter.formatWithSymbol(summary.income, "CNY"),
                    fontSize = 11.5.sp,
                    color = TextSecondary,
                )
                Text(" · ", fontSize = 11.5.sp, color = TextTertiary)
                Text(
                    "支出 " + MoneyFormatter.formatWithSymbol(summary.expense, "CNY"),
                    fontSize = 11.5.sp,
                    color = TextSecondary,
                )
                val mom = if (previous != null && previous.balance.signum() != 0) {
                    summary.balance.subtract(previous.balance)
                        .multiply(BigDecimal(100))
                        .divide(previous.balance.abs(), 1, java.math.RoundingMode.HALF_UP)
                } else {
                    null
                }
                if (mom != null) {
                    Text(" · ", fontSize = 11.5.sp, color = TextTertiary)
                    Text(
                        "较上月 " + (if (mom.signum() > 0) "+" else "") + mom.toPlainString() + "%",
                        fontSize = 11.5.sp,
                        color = if (mom.signum() >= 0) DownGreen else TextSecondary,
                    )
                }
            }
            if (summary.isEmpty && isCurrent) {
                Text(
                    "这个月还没记过，先记一笔试试",
                    fontSize = 11.sp,
                    color = TextTertiary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ExpenseRankCard(
    stats: List<CashbookCalc.CategoryStat>,
    ownership: CashbookCalc.OwnershipSummary,
    onOpenReport: () -> Unit,
) {
    AppCard(contentPadding = 12.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("支出构成", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                Text(
                    text = "全部 ›",
                    fontSize = 11.5.sp,
                    color = TextTertiary,
                    modifier = Modifier.clickable(onClick = onOpenReport).padding(4.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            val total = stats.fold(BigDecimal.ZERO) { acc, s -> acc.add(s.amount) }
            stats.take(4).forEach { stat ->
                // 每个分类一个固定强调色：进度条 + 百分比同色，和下面明细行的图标色一一对应
                val accent = CashCategoryIcons.color(stat.category)
                Row(
                    Modifier.fillMaxWidth().height(32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stat.category, fontSize = 12.5.sp, color = TextPrimary, modifier = Modifier.width(52.dp))
                    Box(
                        Modifier
                            .weight(1f)
                            .height(6.dp)
                            .background(ChipLightBg, RoundedCornerShape(50)),
                    ) {
                        val fraction = if (total.signum() == 0) 0f else {
                            stat.amount.divide(total, 4, java.math.RoundingMode.HALF_UP).toFloat().coerceIn(0f, 1f)
                        }
                        Box(
                            Modifier
                                .fillMaxWidth(fraction)
                                .fillMaxHeight()
                                .background(
                                    accent.copy(alpha = 0.9f),
                                    RoundedCornerShape(50),
                                ),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "${stat.ratio}%",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = accent,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(30.dp),
                    )
                    Text(
                        MoneyFormatter.formatAmountInt(stat.amount),
                        fontSize = 12.5.sp,
                        color = TextPrimary,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(58.dp),
                    )
                }
            }
            // 归属脚注：家庭合计（自己/家庭记账时已分好），整张卡只展示一行；右侧入口跳月报看完整「支出归属」
            if (!ownership.isEmpty) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 7.dp)
                        .height(0.6.dp)
                        .background(com.pfapp.portfolio.core.ui.theme.DividerColor),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "家庭 ¥" + MoneyFormatter.formatAmountInt(ownership.family),
                        fontSize = 11.5.sp,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "按归属 ›",
                        fontSize = 11.5.sp,
                        color = TextTertiary,
                        modifier = Modifier.clickable(onClick = onOpenReport).padding(4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DateHeader(group: CashbookCalc.DateGroup) {
    val fmt = remember { DateTimeFormatter.ofPattern("MM-dd") }
    val today = LocalDate.now()
    val label = when (group.date) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> group.date.format(fmt)
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 11.5.sp, color = TextTertiary)
        Spacer(Modifier.width(8.dp))
        val parts = buildList {
            if (group.income.signum() > 0) add("收 " + MoneyFormatter.formatAmountInt(group.income))
            if (group.expense.signum() > 0) add("支 " + MoneyFormatter.formatAmountInt(group.expense))
        }
        Text(parts.joinToString(" · "), fontSize = 11.sp, color = TextTertiary)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CashRow(tx: CashbookCalc.Tx, onEdit: () -> Unit, onDelete: () -> Unit) {
    // 老的收入「其他」按「其他收入」显示
    val catLabel = CashbookCalc.canonicalCategory(tx.direction, tx.category)
    val subtitle = buildList {
        add(CashbookCalc.directionLabel(tx.direction))
        add(catLabel)
        // 现金联动是默认行为，行内不再提示「已联动现金」，只在有归属时补「家庭」
        if (!tx.isIncome && CashbookCalc.canonicalTag(tx.tag) == CashbookCalc.TAG_FAMILY) {
            add("家庭")
        }
    }.joinToString(" · ")
    val accent = CashCategoryIcons.color(catLabel)
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onEdit, onLongClick = onDelete)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 与「记一笔」面板同一套分类图标；图标与软底用分类色，一眼扫出钱花在哪一类
        Box(
            Modifier
                .size(28.dp)
                .background(CashCategoryIcons.softBg(accent), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = CashCategoryIcons.of(catLabel),
                contentDescription = catLabel,
                tint = accent,
                modifier = Modifier.size(15.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = tx.note?.takeIf { it.isNotBlank() } ?: catLabel,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = TextTertiary,
                maxLines = 1,
            )
        }
        Text(
            text = (if (tx.isIncome) "+" else "−") + MoneyFormatter.formatAmount(tx.amount),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (tx.isIncome) DownGreen else TextPrimary,
        )
    }
}

/** 资产页的「本月收支」小卡（入口，点整张卡切到收支 Tab）。 */
@Composable
fun CashbookSummaryCard(
    summary: CashbookCalc.MonthSummary,
    topCategory: CashbookCalc.CategoryStat?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    hidden: Boolean = false,
) {
    fun amount(v: BigDecimal): String = if (hidden) "••••" else MoneyFormatter.formatAmountInt(v)
    AppCard(modifier = modifier, contentPadding = 12.dp, onClick = onClick) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("本月收支", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${summary.month}月 · 明细 ›",
                    fontSize = 11.5.sp,
                    color = TextTertiary,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Top) {
                MetricCell("收入", "+" + amount(summary.income), DownGreen, Modifier.weight(1f))
                MetricCell("支出", "−" + amount(summary.expense), TextPrimary, Modifier.weight(1f))
                MetricCell("结余", amount(summary.balance), TextPrimary, Modifier.weight(1f))
            }
            if (topCategory != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .height(0.6.dp)
                        .background(com.pfapp.portfolio.core.ui.theme.DividerColor),
                )
                Text(
                    text = "支出最多 · ${topCategory.category} " +
                        (if (hidden) "••••" else MoneyFormatter.formatWithSymbol(topCategory.amount, "CNY")) +
                        "（${topCategory.ratio}%）",
                    fontSize = 11.sp,
                    color = TextTertiary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun MetricCell(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, fontSize = 11.sp, color = TextTertiary)
        Text(
            value,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}