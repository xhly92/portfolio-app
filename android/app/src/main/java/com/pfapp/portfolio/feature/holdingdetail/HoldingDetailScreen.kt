package com.pfapp.portfolio.feature.holdingdetail

import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.format.parsePositiveDecimal
import com.pfapp.portfolio.core.format.sanitizeDecimalInput
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.ConfirmDialog
import com.pfapp.portfolio.core.ui.components.InfoRow
import com.pfapp.portfolio.core.ui.components.InsightsSections
import com.pfapp.portfolio.core.ui.components.PageHeader
import com.pfapp.portfolio.core.ui.components.PnLText
import com.pfapp.portfolio.core.ui.components.SectionTitle
import com.pfapp.portfolio.core.ui.components.StaleTag
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.LocalPnlColors
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.data.local.portfolio.LedgerCalc
import com.pfapp.portfolio.feature.transactions.TransactionSheet
import com.pfapp.portfolio.domain.model.AssetDetail
import com.pfapp.portfolio.domain.model.HoldingBasic

@Composable
fun HoldingDetailScreen(
    onBack: () -> Unit,
    onChanged: () -> Unit,
    onDeleted: () -> Unit,
    onOpenArticle: (url: String, title: String?) -> Unit,
    onOpenTransactions: (portfolioId: String, symbolKey: String) -> Unit = { _, _ -> },
    vm: HoldingDetailViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showEdit by remember { mutableStateOf(false) }
    var showSector by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(snackbarHost = { AppSnackbarHost(snackbarHostState) }, containerColor = Color.Transparent) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            PageHeader(title = "持仓详情", onBack = onBack)
            val holding = state.holding
            when {
                state.loading -> Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.soldOut -> Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("已清仓", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "这笔持仓已全部卖出，账目与已实现盈亏在流水页「已清仓」里还能查。",
                        fontSize = 12.5.sp,
                        color = TextSecondary,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = onBack, shape = RoundedCornerShape(50)) { Text("返回") }
                        Button(
                            onClick = { onOpenTransactions(state.portfolioId, "") },
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = OnChipDark),
                        ) { Text("看流水") }
                    }
                }
                state.errorMessage != null || holding == null -> Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(state.errorMessage ?: "加载失败", fontSize = 14.sp, color = TextSecondary)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { vm.load() }, shape = RoundedCornerShape(50)) { Text("重试") }
                }
                else -> {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HoldingHeroCard(holding = holding, displayCurrency = state.displayCurrency)

                        // 记一笔：本页直接开面板，并按点的那颗胶囊预选 买入 / 卖出 / 分红
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LedgerChip("＋ 买入", Modifier.weight(1f)) {
                                vm.openLedger(LedgerCalc.SIDE_BUY)
                            }
                            LedgerChip("－ 卖出", Modifier.weight(1f)) {
                                vm.openLedger(LedgerCalc.SIDE_SELL)
                            }
                            LedgerChip("＋ 分红", Modifier.weight(1f)) {
                                vm.openLedger(LedgerCalc.SIDE_DIVIDEND)
                            }
                        }
                        Text(
                            text = "该标的流水 ›",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary.copy(alpha = 0.72f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClickLabel = "查看该标的流水") {
                                    onOpenTransactions(state.portfolioId, holding.symbolKey)
                                }
                                .padding(vertical = 2.dp, horizontal = 2.dp),
                        )

                        AppCard {
                            Column {
                                SectionTitle("持仓信息")
                                Spacer(Modifier.height(4.dp))
                                val pnlColors = LocalPnlColors.current
                                InfoRow("持仓数量", "${MoneyFormatter.formatQuantity(holding.quantity)} 股")
                                InfoRow("成本价", MoneyFormatter.formatWithSymbol(holding.avgCost, holding.currency))
                                InfoRow("最新价", MoneyFormatter.formatWithSymbol(holding.lastPrice, holding.currency))
                                InfoRow("持仓市值", MoneyFormatter.formatWithSymbol(holding.marketValueDisplay, state.displayCurrency))
                                InfoRow(
                                    "持仓盈亏",
                                    "${MoneyFormatter.formatWithSymbol(holding.pnlDisplay, state.displayCurrency, signed = true)}（${MoneyFormatter.formatPct(holding.pnlPct, signed = true)}）",
                                    valueColor = pnlColors.colorFor(holding.pnlDisplay),
                                )
                                // ---- 今日表现：每股涨跌额 / 今日盈亏 / 对组合的贡献（百分点）----
                                val todayPct = holding.todayPnlPct
                                if (todayPct != null) {
                                    val change = holding.todayChange?.let { MoneyFormatter.formatWithSymbol(it, holding.currency, signed = true) }
                                    val text = if (change != null) "$change（${MoneyFormatter.formatPct(todayPct, signed = true)}）"
                                    else MoneyFormatter.formatPct(todayPct, signed = true)
                                    InfoRow("今日涨跌", text, valueColor = pnlColors.colorFor(todayPct))
                                }
                                holding.todayPnlDisplay?.let { tp ->
                                    val approx = if (state.displayCurrency != holding.currency) {
                                        "（原币 ${holding.todayPnl?.let { MoneyFormatter.formatWithSymbol(it, holding.currency, signed = true) } ?: "—"}）"
                                    } else ""
                                    InfoRow(
                                        "今日盈亏",
                                        MoneyFormatter.formatWithSymbol(tp, state.displayCurrency, signed = true) + approx,
                                        valueColor = pnlColors.colorFor(tp),
                                    )
                                }
                                holding.todayContributionPct?.let { c ->
                                    InfoRow(
                                        "对组合贡献",
                                        MoneyFormatter.formatContributionPct(c),
                                        valueColor = if (c.signum() == 0) TextPrimary else pnlColors.colorFor(c),
                                    )
                                }
                                InfoRow("占组合比例", MoneyFormatter.formatPct(holding.weight))
                                InfoRow("所属组合", state.portfolioName ?: "—")
                            }
                        }

                        AppCard {
                            Column {
                                SectionTitle("标的信息")
                                Spacer(Modifier.height(4.dp))
                                val detail: AssetDetail? = state.detail
                                InfoRow("市场", if (holding.market.equals("US", true)) "美股" else "A股")
                                InfoRow("类型", if (holding.assetType.equals("ETF", true)) "ETF" else "股票")
                                InfoRow("交易币种", holding.currency)
                                val sector = detail?.sector ?: holding.sector
                                val source = detail?.sectorSource
                                InfoRow("行业分类", (sector?.ifBlank { "未分类" } ?: "未分类") + if (source == "manual") "（手动修正）" else "")
                                if (detail != null) {
                                    InfoRow("行情时间", MoneyFormatter.formatDateTime(detail.priceTs))
                                    InfoRow("行情来源", detail.priceSource ?: "—")
                                }
                                val detailError = state.detailError
                                if (detailError != null) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(detailError, fontSize = 12.sp, color = ErrorRed, modifier = Modifier.weight(1f))
                                        TextButton(onClick = { vm.load() }) { Text("重试", fontSize = 12.sp) }
                                    }
                                }
                            }
                        }

                        // ---- 风险提示 / 机构评级 / 分红 / 相关新闻（极简记账模式整块隐藏）----
                        if (!state.minimalMode) {
                            InsightsSections(
                                insights = state.insights,
                                loading = state.insightsLoading,
                                error = state.insightsError,
                                onRetry = { vm.loadInsights() },
                                onOpenUrl = onOpenArticle,
                            )
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = { showEdit = true },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f).height(48.dp),
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = OnChipDark),
                            ) { Text("修改持仓") }
                            OutlinedButton(
                                onClick = { showSector = true },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f).height(48.dp),
                                shape = RoundedCornerShape(50),
                            ) { Text("修改行业") }
                        }
                        TextButton(
                            onClick = { showDelete = true },
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("删除持仓", color = ErrorRed) }
                    }
                }
            }
        }
    }

    val holding = state.holding
    // 快捷记一笔：面板直接开在本页，标的锁定为当前持仓，side 由点的那颗胶囊决定
    val ledgerSide = state.ledgerSide
    val ledgerPage = state.ledgerPage
    if (ledgerSide != null && ledgerPage != null && holding != null) {
        TransactionSheet(
            candidates = ledgerPage.candidates.takeIf { it.isNotEmpty() } ?: ledgerPage.holdings,
            presetSymbolKey = holding.symbolKey,
            presetSide = ledgerSide,
            editing = null,
            submitting = state.ledgerBusy,
            onDismiss = { vm.closeLedger() },
            onSubmit = { symbolKey, draft, editingId, meta ->
                vm.saveTransaction(symbolKey, draft, editingId, meta) { onChanged() }
            },
            books = ledgerPage.books,
            onSearch = vm::searchSymbols,
        )
    }
    if (showEdit && holding != null) {
        EditHoldingDialog(
            holding = holding,
            busy = state.busy,
            onDismiss = { showEdit = false },
            onConfirm = { q, c ->
                // 只有改动过的字段才提交（null = 不改）
                val newQ = q.takeIf { it.compareTo(holding.quantity) != 0 }
                val newC = c.takeIf { it.compareTo(holding.avgCost) != 0 }
                if (newQ == null && newC == null) {
                    showEdit = false
                } else {
                    vm.updateHolding(newQ, newC) {
                        showEdit = false
                        onChanged()
                    }
                }
            },
        )
    }
    if (showSector && holding != null) {
        SectorDialog(
            initial = state.detail?.sector ?: holding.sector ?: "",
            onDismiss = { showSector = false },
            onConfirm = { text ->
                vm.updateSector(text) {
                    showSector = false
                    onChanged()
                }
            },
        )
    }
    if (showDelete && holding != null) {
        ConfirmDialog(
            title = "删除持仓",
            text = "确定删除「${holding.name}（${holding.symbol}）」的这笔持仓吗？此操作不可恢复。",
            confirmText = "删除",
            onConfirm = {
                showDelete = false
                vm.deleteHolding { onDeleted() }
            },
            onDismiss = { showDelete = false },
        )
    }
}

@Composable
private fun HoldingHeroCard(holding: HoldingBasic, displayCurrency: String) {
    val pnlColors = LocalPnlColors.current
    AppCard(corner = 24.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(holding.symbol, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary, maxLines = 1)
                Spacer(Modifier.weight(1f))
                if (holding.stale) StaleTag()
            }
            Spacer(Modifier.height(4.dp))
            Text(holding.name, fontSize = 14.sp, color = TextSecondary, maxLines = 1)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = MoneyFormatter.formatWithSymbol(holding.lastPrice, holding.currency),
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                )
                Spacer(Modifier.width(10.dp))
                val todayPct = holding.todayPnlPct
                if (todayPct != null) {
                    PnLText(value = todayPct, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "今日盈亏 ${holding.todayPnl?.let { MoneyFormatter.formatWithSymbol(it, holding.currency, signed = true) } ?: "—"}（${holding.todayPnlPct?.let { MoneyFormatter.formatPct(it, signed = true) } ?: "—"}）· 展示币种 $displayCurrency",
                fontSize = 12.sp,
                color = TextSecondary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "累计盈亏 ${MoneyFormatter.formatWithSymbol(holding.pnlDisplay, displayCurrency, signed = true)}（${MoneyFormatter.formatPct(holding.pnlPct, signed = true)}）",
                fontSize = 13.sp,
                color = pnlColors.colorFor(holding.pnlDisplay),
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun EditHoldingDialog(
    holding: HoldingBasic,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (quantity: java.math.BigDecimal, avgCost: java.math.BigDecimal) -> Unit,
) {
    var quantityText by remember { mutableStateOf(MoneyFormatter.formatQuantity(holding.quantity)) }
    var costText by remember { mutableStateOf(MoneyFormatter.formatQuantity(holding.avgCost)) }
    val q = parsePositiveDecimal(quantityText)
    val c = parsePositiveDecimal(costText)
    val valid = q != null && c != null

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("修改持仓") },
        text = {
            Column {
                OutlinedTextField(
                    value = quantityText,
                    onValueChange = { quantityText = sanitizeDecimalInput(it) },
                    label = { Text("持仓数量（股 / 份）") },
                    singleLine = true,
                    isError = quantityText.isNotEmpty() && q == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = costText,
                    onValueChange = { costText = sanitizeDecimalInput(it) },
                    label = { Text("成本价（原币种）") },
                    singleLine = true,
                    isError = costText.isNotEmpty() && c == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                if (!valid) {
                    Spacer(Modifier.height(6.dp))
                    Text("数量与成本价都需大于 0，最多 6 位小数", fontSize = 12.sp, color = ErrorRed)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (valid && !busy) onConfirm(q!!, c!!) }, enabled = valid && !busy) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}

@Composable
private fun SectorDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val valid = text.trim().isNotEmpty() && text.trim().length <= 64
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改行业分类") },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 64) text = it },
                    label = { Text("行业名称（1–64 个字符）") },
                    singleLine = true,
                    isError = !valid,
                    supportingText = { Text("修改后将标记为“手动修正”，不会自动改回") },
                )
            }
        },
        confirmButton = { TextButton(onClick = { if (valid) onConfirm(text) }, enabled = valid) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Hero 卡下方的记账入口胶囊：与首页/流水页同一套浅底玻璃观感 */
@Composable
private fun LedgerChip(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(50))
            .background(ChipLightBg)
            .border(0.5.dp, TextPrimary.copy(alpha = 0.10f), RoundedCornerShape(50))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
    }
}
