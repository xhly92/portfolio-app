package com.pfapp.portfolio.feature.cash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import com.pfapp.portfolio.core.ui.components.ConfirmDialog
import com.pfapp.portfolio.core.ui.components.ErrorFull
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.LocalPnlColors
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.core.ui.theme.UpRed
import com.pfapp.portfolio.data.local.portfolio.PortfolioCashCalc
import com.pfapp.portfolio.data.local.portfolio.LocalStore
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 组合现金明细页：余额 + 已实现 / 已再投资 / 已取出 三项统计 + 现金流水 + 底部「存入 / 取出」。
 *
 * 入口：首页底部「现金 $X 明细 ›」。
 * 分红到账行只读（去流水页改 / 删那笔分红）；手动存入 / 取出可点开改或删。
 */
@Composable
fun CashDetailScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    vm: CashDetailViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var editing by remember { mutableStateOf<PortfolioCashCalc.CashTx?>(null) }
    var adding by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<PortfolioCashCalc.CashTx?>(null) }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        snackbarHost = { AppSnackbarHost(snackbarHostState) },
        containerColor = Color.Transparent,
        modifier = modifier,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).navigationBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 6.dp)
                    .height(44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = TextPrimary)
                }
                Text("现金明细", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                state.page?.let {
                    Text("${it.portfolioName}组合", fontSize = 12.sp, color = TextTertiary)
                }
            }
            val error = state.errorMessage
            val page = state.page
            when {
                error != null && page == null -> ErrorFull(error, onRetry = { vm.load() })
                page == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> {
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        BalanceCard(page)
                        CashTxCard(
                            page = page,
                            onTap = { tx ->
                                if (tx.kind == PortfolioCashCalc.KIND_DIVIDEND) {
                                    vm.hint("分红存入跟着那笔分红走，去流水页改 / 删那笔分红即可")
                                } else {
                                    editing = tx
                                }
                            },
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    // 底部两个并排按钮：存入 / 取出
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CashActionButton(
                            text = "存入",
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f),
                            onClick = { adding = PortfolioCashCalc.KIND_DEPOSIT },
                        )
                        CashActionButton(
                            text = "取出",
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (page.balance.signum() <= 0) vm.hint("当前没有可取出的现金") else adding = PortfolioCashCalc.KIND_WITHDRAW
                            },
                        )
                    }
                }
            }
        }
    }

    adding?.let { kind ->
        CashTxDialog(
            kind = kind,
            initial = null,
            currency = state.page?.baseCurrency ?: "USD",
            onDismiss = { adding = null },
            onSave = { amount, date, note ->
                adding = null
                vm.addEntry(kind, amount, date, note)
            },
        )
    }

    editing?.let { tx ->
        CashTxDialog(
            kind = tx.kind,
            initial = tx,
            currency = state.page?.baseCurrency ?: "USD",
            onDismiss = { editing = null },
            onSave = { amount, date, note ->
                editing = null
                vm.updateEntry(tx.id, tx.kind, amount, date, note)
            },
            onDelete = { deleting = tx; editing = null },
        )
    }

    deleting?.let { tx ->
        ConfirmDialog(
            title = "删除这笔现金流水？",
            text = "删除后组合现金会按剩余流水重算，家庭资产里的组合现金也会同步变化。",
            confirmText = "删除",
            onConfirm = {
                deleting = null
                vm.deleteEntry(tx.id)
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun BalanceCard(page: LocalStore.PortfolioCashPage) {
    val pnlColors = LocalPnlColors.current
    AppCard(contentPadding = 14.dp) {
        Column(Modifier.fillMaxWidth()) {
            Text("组合现金（${page.baseCurrency}）", fontSize = 12.sp, color = TextSecondary)
            Spacer(Modifier.height(3.dp))
            Text(
                text = MoneyFormatter.formatWithSymbol(page.balance, page.baseCurrency),
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                maxLines = 1,
            )
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = DividerColor, thickness = 0.5.dp)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth()) {
                StatCell(
                    label = "已实现盈亏",
                    value = MoneyFormatter.formatWithSymbol(page.realized, page.baseCurrency, signed = true),
                    color = if (page.realized.signum() == 0) TextSecondary else pnlColors.colorFor(page.realized),
                    modifier = Modifier.weight(1f),
                )
                StatCell(
                    label = "已再投资",
                    value = MoneyFormatter.formatWithSymbol(page.reinvested, page.baseCurrency),
                    color = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                StatCell(
                    label = "已取出",
                    value = MoneyFormatter.formatWithSymbol(page.summary.withdrawn, page.baseCurrency),
                    color = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.Start) {
        Text(label, fontSize = 10.5.sp, color = TextTertiary, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(value, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
    }
}

@Composable
private fun CashTxCard(page: LocalStore.PortfolioCashPage, onTap: (PortfolioCashCalc.CashTx) -> Unit) {
    AppCard(contentPadding = 14.dp) {
        Column(Modifier.fillMaxWidth()) {
            Text("现金流水", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Spacer(Modifier.height(8.dp))
            if (page.txs.isEmpty()) {
                Text("还没有现金流水。分红选「现金到账」会自动进这里，也可以点底部「存入」。", fontSize = 12.sp, color = TextTertiary)
            } else {
                page.txs.forEachIndexed { index, tx ->
                    if (index > 0) HorizontalDivider(color = DividerColor, thickness = 0.5.dp)
                    CashTxRow(tx = tx, currency = page.baseCurrency, onClick = { onTap(tx) })
                }
            }
        }
    }
}

@Composable
private fun CashTxRow(tx: PortfolioCashCalc.CashTx, currency: String, onClick: () -> Unit) {
    val positive = tx.kind != PortfolioCashCalc.KIND_WITHDRAW
    val title = when (tx.kind) {
        PortfolioCashCalc.KIND_DIVIDEND -> "分红存入" + (tx.note?.takeIf { it.isNotBlank() }?.let { " · ${it.substringAfter(':')}" } ?: "")
        PortfolioCashCalc.KIND_DEPOSIT -> "存入"
        else -> "取出"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(tx.tradeDate, fontSize = 10.5.sp, color = TextTertiary)
        }
        Text(
            text = (if (positive) "+" else "−") + MoneyFormatter.formatWithSymbol(tx.amount, tx.currency.ifBlank { currency }),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (positive) TextPrimary else TextSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun CashActionButton(text: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(46.dp)
            .background(if (enabled) ChipDark else ChipLightBg, RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) OnChipDark else TextTertiary)
    }
}

@Composable
private fun CashTxDialog(
    kind: String,
    initial: PortfolioCashCalc.CashTx?,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (BigDecimal, String, String?) -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val isWithdraw = kind == PortfolioCashCalc.KIND_WITHDRAW
    var amountText by remember {
        mutableStateOf(initial?.amount?.takeIf { it.signum() > 0 }?.stripTrailingZeros()?.toPlainString().orEmpty())
    }
    var dateText by remember { mutableStateOf(initial?.tradeDate ?: LocalDate.now().toString()) }
    var noteText by remember { mutableStateOf(initial?.note.orEmpty()) }
    val amount = amountText.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
    val dateOk = runCatching { LocalDate.parse(dateText.trim()) }.isSuccess
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = when {
                    initial != null -> if (isWithdraw) "改取出" else "改存入"
                    isWithdraw -> "取出到银行卡"
                    else -> "存入组合现金"
                },
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter { c -> c.isDigit() || c == '.' }.take(16) },
                    label = { Text("金额（$currency）") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it.take(10) },
                    label = { Text("日期 2026-12-29") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it.take(50) },
                    label = { Text("备注（可选）") },
                    singleLine = true,
                )
                if (isWithdraw) {
                    Text("取出只是把组合现金减掉；银行卡余额请在「资产」页手动加上。", fontSize = 11.sp, color = TextTertiary)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = amount != null && dateOk,
                onClick = { amount?.let { onSave(it, dateText.trim(), noteText.trim().takeIf { t -> t.isNotEmpty() }) } },
            ) { Text("保存", color = if (amount != null && dateOk) PrimaryBlue else TextTertiary) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("删除", color = UpRed) }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

/** 小屏底部内边距（避免最后一条流水贴到按钮上） */
@Suppress("unused")
private val BottomPad = PaddingValues(bottom = 8.dp)
