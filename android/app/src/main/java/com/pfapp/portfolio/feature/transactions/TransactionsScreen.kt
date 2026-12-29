package com.pfapp.portfolio.feature.transactions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.format.parseSignedDecimal
import com.pfapp.portfolio.core.format.sanitizeSignedDecimalInput
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import com.pfapp.portfolio.core.ui.components.CompactSegmented
import com.pfapp.portfolio.core.ui.components.EmptyState
import com.pfapp.portfolio.core.ui.components.LiquidGlassCard
import com.pfapp.portfolio.core.ui.components.PageHeader
import com.pfapp.portfolio.data.local.portfolio.LedgerCalc
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.LocalAppColors
import com.pfapp.portfolio.core.ui.theme.LocalPnlColors
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.domain.model.ClosedPosition
import com.pfapp.portfolio.domain.model.TransactionDraft
import com.pfapp.portfolio.domain.model.TxPeriodStat
import com.pfapp.portfolio.domain.model.TransactionRecord
import java.math.BigDecimal
import kotlinx.coroutines.launch

private val FILTER_LABELS = listOf("全部", "买入", "卖出", "分红", "费用", "拆股")
private val FILTER_KEYS = listOf(
    "",
    LedgerCalc.SIDE_BUY,
    LedgerCalc.SIDE_SELL,
    LedgerCalc.SIDE_DIVIDEND,
    LedgerCalc.SIDE_FEE,
    LedgerCalc.SIDE_SPLIT,
)

/** 流水页：累计已实现 + 期间筛选 + 按日期分组的流水明细。 */
@Composable
fun TransactionsScreen(
    onBack: () -> Unit,
    onOpenImport: () -> Unit = {},
    vm: TransactionsViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showSheet by remember { mutableStateOf(vm.presetSide.isNotBlank()) }
    var editing by remember { mutableStateOf<TransactionRecord?>(null) }
    var deleting by remember { mutableStateOf<TransactionRecord?>(null) }
    var showOpeningDialog by remember { mutableStateOf(false) }
    // 从「已清仓」区点某个标的进来时预选它（不锁定，仍可在面板里换标的）
    var presetSymbol by remember { mutableStateOf<String?>(null) }
    // 导出 CSV 对账单：先算好内容，再让系统弹「另存为」（SAF，不需要存储权限）
    val exportContext = LocalContext.current
    val exportScope = rememberCoroutineScope()
    var pendingStatement by remember { mutableStateOf<TransactionsViewModel.Statement?>(null) }
    val saveCsv = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        val st = pendingStatement
        pendingStatement = null
        if (st == null) return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            exportContext.contentResolver.openOutputStream(uri)?.use {
                it.write(st.content.toByteArray(Charsets.UTF_8))
            } ?: error("打不开这个位置")
        }.isSuccess
        exportScope.launch {
            snackbarHostState.showSnackbar(if (ok) "已导出 ${st.fileName}" else "导出失败，换个位置再试")
        }
    }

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

    val page = state.page
    val rows = (page?.rows ?: emptyList())
        .filter { state.symbolFilter.isBlank() || it.symbolKey == state.symbolFilter }
        .filter { state.filter.isBlank() || it.side == state.filter }
    val grouped = rows.groupBy { it.tradeDate }
    // 底部「记一笔」条：浅色模式白玻璃，深色模式暗玻璃 + 浅字（避免白底白字看不见）
    val dark = LocalAppColors.current.isDark
    val ctaBg = if (dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.86f)
    val ctaBorder = if (dark) Color.White.copy(alpha = 0.16f) else Color.Transparent

    Scaffold(
        snackbarHost = { AppSnackbarHost(snackbarHostState, bottomInset = 84.dp) },
        containerColor = Color.Transparent,
        bottomBar = {
            Box(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .height(48.dp)
                    .background(ctaBg, RoundedCornerShape(50))
                    .border(0.5.dp, ctaBorder, RoundedCornerShape(50))
                    .clickable { editing = null; showSheet = true },
                contentAlignment = Alignment.Center,
            ) {
                Text("＋ 记一笔", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            PageHeader(
                title = if (state.symbolFilter.isBlank()) "流水" else "流水 · ${state.symbolFilter.substringAfter(':')}",
                onBack = onBack,
            )
            when {
                state.loading && page == null -> Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                state.errorMessage != null && page == null -> Column(
                    Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(state.errorMessage ?: "加载失败", fontSize = 14.sp, color = TextSecondary)
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = { vm.reload() }) { Text("重试") }
                }
                else -> {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item(key = "summary") {
                            SummaryCard(
                                total = page?.total ?: BigDecimal.ZERO,
                                opening = page?.opening ?: BigDecimal.ZERO,
                                ledger = page?.ledgerSum ?: BigDecimal.ZERO,
                                count = page?.rows?.count { !it.archived } ?: 0,
                                currency = page?.baseCurrency ?: "CNY",
                                portfolioName = page?.portfolioName.orEmpty(),
                                onEditOpening = { showOpeningDialog = true },
                            )
                        }
                        item(key = "filter") {
                            Column {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        text = "导出 CSV",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = TextSecondary,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .clickable {
                                                val st = vm.buildStatement()
                                                if (st == null) {
                                                    exportScope.launch {
                                                        snackbarHostState.showSnackbar("还没有可导出的数据")
                                                    }
                                                } else {
                                                    pendingStatement = st
                                                    saveCsv.launch(st.fileName)
                                                }
                                            }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                    Text(
                                        text = "批量导入 ›",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = TextSecondary,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .clickable(onClick = onOpenImport)
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                CompactSegmented(
                                    options = FILTER_LABELS,
                                    selectedIndex = FILTER_KEYS.indexOf(state.filter).coerceAtLeast(0),
                                    onSelect = { vm.setFilter(FILTER_KEYS[it]) },
                                )
                            }
                        }
                        if (!page?.stats.isNullOrEmpty()) {
                            item(key = "stats") {
                                StatsCard(
                                    stats = page.stats,
                                    currency = page.baseCurrency,
                                    archivedCount = page.archivedCount,
                                )
                            }
                        }
                        if (state.symbolFilter.isBlank() && !page?.closed.isNullOrEmpty()) {
                            item(key = "closed") {
                                ClosedSection(
                                    closed = page.closed,
                                    currency = page.baseCurrency,
                                    onPick = { key ->
                                        // 点已清仓标的：直接开面板补记（默认「买入」，可以改成分红 / 费用）
                                        editing = null
                                        showSheet = true
                                        presetSymbol = key
                                    },
                                )
                            }
                        }
                        if (rows.isEmpty()) {
                            item(key = "empty") {
                                AppCard {
                                    EmptyState(
                                        title = "还没有流水记录",
                                        subtitle = "记一笔买入 / 卖出 / 分红，已实现盈亏会自动结算",
                                        actionText = "记一笔",
                                        onAction = { editing = null; showSheet = true },
                                    )
                                }
                            }
                        }
                        grouped.forEach { (date, dayRows) ->
                            item(key = "date_$date") {
                                Text(
                                    text = date,
                                    fontSize = 12.sp,
                                    color = TextTertiary,
                                    modifier = Modifier.padding(top = 4.dp, start = 2.dp),
                                )
                            }
                            items(dayRows, key = { "tx_${it.id}" }) { row ->
                                TransactionRow(
                                    row = row,
                                    onClick = {
                                        if (row.archived) return@TransactionRow
                                        if (row.autoGenerated) {
                                            vm.hint("这是分红再投资自动生成的买入，请改对应的那笔分红")
                                            return@TransactionRow
                                        }
                                        editing = row
                                        showSheet = true
                                    },
                                    onLongClick = {
                                        if (row.archived) return@TransactionRow
                                        if (row.autoGenerated) {
                                            vm.hint("这是分红再投资自动生成的买入，删对应的那笔分红会一起删掉")
                                            return@TransactionRow
                                        }
                                        deleting = row
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSheet) {
        TransactionSheet(
            // 当前持仓 + 已清仓的老标的都能选（补记历史流水），还能直接搜新标的
            candidates = page?.candidates?.takeIf { it.isNotEmpty() } ?: page?.holdings ?: emptyList(),
            presetSymbolKey = state.symbolFilter.takeIf { it.isNotBlank() } ?: editing?.symbolKey,
            initialSymbolKey = presetSymbol,
            presetSide = vm.presetSide.takeIf { it.isNotBlank() },
            editing = editing,
            submitting = state.busy,
            onDismiss = { showSheet = false; editing = null; presetSymbol = null },
            onSubmit = { symbolKey, draft, editingId, meta ->
                vm.save(symbolKey, draft, editingId, meta) {
                    showSheet = false
                    editing = null
                    presetSymbol = null
                }
            },
            books = page?.books ?: emptyMap(),
            onSearch = vm::searchSymbols,
            initialDividendMode = state.dividendMode,
            baseCurrency = page?.baseCurrency ?: "USD",
        )
    }

    deleting?.let { row ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除这笔流水？", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "删除后会按剩余流水重新结算数量和已实现盈亏，不会静默改动其它数据。",
                    fontSize = 13.sp,
                    color = TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(row.id)
                    deleting = null
                }) { Text("删除", color = Color(0xFFD9534F)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }

    if (showOpeningDialog) {
        OpeningDialog(
            currency = page?.baseCurrency ?: "CNY",
            initial = page?.opening ?: BigDecimal.ZERO,
            onDismiss = { showOpeningDialog = false },
            onSave = {
                vm.setOpening(it)
                showOpeningDialog = false
            },
        )
    }
}

@Composable
private fun StatsCard(
    stats: List<TxPeriodStat>,
    currency: String,
    archivedCount: Int,
) {
    var index by remember { mutableStateOf(2) } // 默认「全部」，与「累计」直觉一致
    val stat = stats.getOrNull(index) ?: return
    val pnlColors = LocalPnlColors.current
    AppCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("流水统计", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                Text("${stat.count} 笔", fontSize = 11.5.sp, color = TextTertiary)
            }
            Spacer(Modifier.height(8.dp))
            CompactSegmented(
                options = stats.map { it.label },
                selectedIndex = index.coerceIn(0, (stats.size - 1).coerceAtLeast(0)),
                onSelect = { index = it },
            )
            Spacer(Modifier.height(10.dp))
            StatLine("已实现盈亏", MoneyFormatter.formatWithSymbol(stat.realized, currency, signed = true),
                valueColor = if (stat.realized.signum() == 0) TextPrimary else pnlColors.colorFor(stat.realized))
            StatLine("累计分红", MoneyFormatter.formatWithSymbol(stat.dividend, currency))
            StatLine("累计费用", MoneyFormatter.formatWithSymbol(stat.fee, currency))
            StatLine("净现金流", MoneyFormatter.formatWithSymbol(stat.netCashFlow, currency, signed = true),
                valueColor = if (stat.netCashFlow.signum() == 0) TextPrimary else pnlColors.colorFor(stat.netCashFlow))
            if (archivedCount > 0) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "另有 $archivedCount 笔已并入期初，不计入上方统计",
                    fontSize = 11.sp,
                    color = TextTertiary,
                )
            }
        }
    }
}

@Composable
private fun StatLine(label: String, value: String, valueColor: Color = TextPrimary) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.5.sp, color = TextSecondary, modifier = Modifier.weight(1f))
        Text(value, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = valueColor)
    }
}

@Composable
private fun ClosedSection(
    closed: List<ClosedPosition>,
    currency: String,
    onPick: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val pnlColors = LocalPnlColors.current
    AppCard {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "已清仓标的（${closed.size}）",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                    )
                    Text(
                        text = "清仓后已归档，账目与已实现盈亏都还在",
                        fontSize = 11.sp,
                        color = TextTertiary,
                    )
                }
                Text(
                    text = if (expanded) "收起" else "展开",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PrimaryBlue,
                )
            }
            if (expanded) {
                closed.forEach { c ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onPick(c.symbolKey) }
                            .padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "${c.symbol}  ${c.name}",
                                fontSize = 13.sp,
                                color = TextPrimary,
                                maxLines = 1,
                            )
                            Text(
                                text = buildString {
                                    append("${c.tradeCount} 笔")
                                    if (!c.lastDate.isNullOrBlank()) append(" · 最后 ${c.lastDate}")
                                },
                                fontSize = 11.sp,
                                color = TextTertiary,
                                maxLines = 1,
                            )
                        }
                        Text(
                            text = MoneyFormatter.formatWithSymbol(c.realizedBase, currency, signed = true),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (c.realizedBase.signum() == 0) TextSecondary else pnlColors.colorFor(c.realizedBase),
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    text = "点一行可以给这个标的补记流水（买入 / 分红 / 费用）",
                    fontSize = 11.sp,
                    color = TextTertiary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun SummaryCard(
    total: BigDecimal,
    opening: BigDecimal,
    ledger: BigDecimal,
    count: Int,
    currency: String,
    portfolioName: String,
    onEditOpening: () -> Unit,
) {
    val pnlColors = LocalPnlColors.current
    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth(),
        corner = 18.dp,
        contentPaddingHorizontal = 13.dp,
        contentPaddingVertical = 12.dp,
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (portfolioName.isBlank()) "累计已实现" else "累计已实现 · $portfolioName",
                    fontSize = 12.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "期初",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PrimaryBlue,
                    modifier = Modifier
                        .clickable(onClick = onEditOpening)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = MoneyFormatter.formatWithSymbol(total, currency, signed = true),
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = if (total.signum() == 0) TextPrimary else pnlColors.colorFor(total),
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiniStat("期初", MoneyFormatter.formatWithSymbol(opening, currency, signed = true))
                Spacer(Modifier.width(14.dp))
                MiniStat("流水", MoneyFormatter.formatWithSymbol(ledger, currency, signed = true))
                Spacer(Modifier.width(14.dp))
                MiniStat("笔数", "$count 笔")
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "摊薄成本法 · 买入费用摊进成本，卖出手续费冲减已实现",
                fontSize = 11.sp,
                color = TextTertiary,
            )
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label ", fontSize = 11.5.sp, color = TextTertiary)
        Text(value, fontSize = 11.5.sp, color = TextSecondary, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TransactionRow(
    row: TransactionRecord,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val pnlColors = LocalPnlColors.current
    val sideColor = when (row.side) {
        LedgerCalc.SIDE_BUY -> PrimaryBlue
        LedgerCalc.SIDE_SELL -> Color(0xFFE8836B)
        LedgerCalc.SIDE_DIVIDEND -> Color(0xFF2E9E5B)
        else -> TextTertiary
    }
    AppCard(modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(28.dp)
                    .background(sideColor.copy(alpha = 0.12f), RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(LedgerCalc.sideLabel(row.side).take(1), fontSize = 12.sp, color = sideColor, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.symbol, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, maxLines = 1)
                    Spacer(Modifier.width(5.dp))
                    Text(row.name, fontSize = 12.sp, color = TextTertiary, maxLines = 1)
                    if (row.archived) {
                        Spacer(Modifier.width(5.dp))
                        Text("已并入期初", fontSize = 10.5.sp, color = TextTertiary)
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitleOf(row),
                    fontSize = 11.5.sp,
                    color = TextTertiary,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = MoneyFormatter.formatWithSymbol(row.cashFlow, row.currency, signed = true),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                    maxLines = 1,
                )
                if (row.realizedDelta.signum() != 0) {
                    Text(
                        text = "已实现 ${MoneyFormatter.formatWithSymbol(row.realizedDelta, row.currency, signed = true)}",
                        fontSize = 11.sp,
                        color = pnlColors.colorFor(row.realizedDelta),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun subtitleOf(row: TransactionRecord): String = when (row.side) {
    LedgerCalc.SIDE_BUY, LedgerCalc.SIDE_SELL ->
        "${LedgerCalc.sideLabel(row.side)} ${MoneyFormatter.formatQuantity(row.quantity)} 股 @ ${MoneyFormatter.formatQuantity(row.price)}" +
            if (row.fee.signum() > 0) " · 费 ${MoneyFormatter.formatQuantity(row.fee)}" else ""
    LedgerCalc.SIDE_SPLIT ->
        "拆股 比例 ×${MoneyFormatter.formatQuantity(row.quantity)}（股数与成本价按比例调整）"
    else ->
        "${LedgerCalc.sideLabel(row.side)} ${MoneyFormatter.formatQuantity(row.amount)} ${row.currency}" +
            if (row.fee.signum() > 0) " · 费 ${MoneyFormatter.formatQuantity(row.fee)}" else ""
}

@Composable
private fun OpeningDialog(
    currency: String,
    initial: BigDecimal,
    onDismiss: () -> Unit,
    onSave: (BigDecimal) -> Unit,
) {
    var input by remember {
        mutableStateOf(if (initial.signum() == 0) "" else initial.stripTrailingZeros().toPlainString())
    }
    val parsed = if (input.isBlank()) BigDecimal.ZERO else parseSignedDecimal(input)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("期初已实现盈亏（$currency）", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = sanitizeSignedDecimalInput(it).take(20) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = parsed == null,
                    label = { Text("金额（可填负数）") },
                    placeholder = { Text("启用流水之前的历史盈亏") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(12.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "这是流水之前的已卖出盈亏；之后每笔卖出 / 分红都会自动累加到合计里。",
                    fontSize = 11.5.sp,
                    color = TextTertiary,
                    lineHeight = 16.sp,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsed != null,
                onClick = { parsed?.let(onSave) },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}