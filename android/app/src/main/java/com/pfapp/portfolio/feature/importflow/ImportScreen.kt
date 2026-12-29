package com.pfapp.portfolio.feature.importflow

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.PageHeader
import com.pfapp.portfolio.core.ui.components.SegmentedTabs
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.data.local.portfolio.ImportParser
import com.pfapp.portfolio.data.local.portfolio.LedgerCalc

/**
 * CSV / 券商持仓文本批量导入：粘贴或选文件 → 预检 → 写入本机库。
 * 只做「预检 + 确认」，解析口径全在 [ImportParser]（纯函数，单测覆盖）。
 */
@Composable
fun ImportScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    vm: ImportViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val pickCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        vm.loadCsv(uri)
    }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize().statusBarsPadding(),
        containerColor = PageBg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = { PageHeader(title = "批量导入", onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppCard {
                Column {
                    Text("粘贴内容", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "持仓：代码, 名称, 数量, 成本价\n流水：日期, 类型, 代码, 数量, 价格, 费用\n" +
                            "分隔符用逗号 / 制表符 / 空格都行，第一行可以带表头。",
                        fontSize = 11.5.sp,
                        color = TextTertiary,
                        lineHeight = 17.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = state.text,
                        onValueChange = vm::onTextChange,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 132.dp),
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.5.sp),
                        placeholder = { Text("在这里粘贴券商导出的持仓或成交记录…", fontSize = 12.5.sp) },
                        singleLine = false,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("选择 CSV 文件", filled = false) { pickCsv.launch(arrayOf("text/*", "text/csv", "application/csv")) }
                        Pill("清空", filled = false) { vm.onTextChange("") }
                    }
                }
            }

            AppCard {
                Column {
                    Text("导入内容", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                    Spacer(Modifier.height(8.dp))
                    SegmentedTabs(
                        options = ImportKind.entries.map { it.label },
                        selectedIndex = ImportKind.entries.indexOf(state.kind),
                        onSelect = { vm.onKindChange(ImportKind.entries[it]) },
                    )
                    if (state.portfolios.size > 1) {
                        Spacer(Modifier.height(10.dp))
                        Text("导入到组合", fontSize = 12.sp, color = TextSecondary)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.portfolios.forEach { p ->
                                Pill(p.name, filled = p.id == state.portfolioId) { vm.selectPortfolio(p.id) }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill(if (state.parsing) "解析中…" else "预检", filled = true) { vm.parse() }
                    }
                }
            }

            val result = state.result
            if (result != null) {
                PreviewCard(
                    result = result,
                    duplicateTxLines = state.duplicateTxLines,
                    duplicateHoldingKeys = state.duplicateHoldingKeys,
                    includeDuplicates = state.includeDuplicates,
                    effectiveCount = state.effectiveCount,
                    onToggleDuplicates = vm::toggleIncludeDuplicates,
                )
                if (state.failed.isNotEmpty()) {
                    AppCard {
                        Column {
                            Text("没写进去的行", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ErrorRed)
                            Spacer(Modifier.height(6.dp))
                            state.failed.take(10).forEach {
                                Text(it, fontSize = 11.5.sp, color = ErrorRed, lineHeight = 16.sp)
                            }
                        }
                    }
                }
                if (state.importedHoldings + state.importedTxs > 0 || state.skippedDuplicates > 0) {
                    AppCard {
                        Text(
                            text = "已导入 ${state.importedHoldings} 条持仓、${state.importedTxs} 笔流水" +
                                if (state.skippedDuplicates > 0) "，跳过 ${state.skippedDuplicates} 条疑似重复" else "",
                            fontSize = 13.sp,
                            color = TextSecondary,
                        )
                    }
                }
                PrimaryButton(
                    text = when {
                        state.importing -> "正在写入…"
                        state.parsedCount == 0 -> "没有可导入的行"
                        state.effectiveCount == 0 -> "全部疑似已存在（可勾选包含重复）"
                        else -> "确认导入 ${state.effectiveCount} 条"
                    },
                    enabled = state.canImport,
                    onClick = vm::commit,
                )
            }

            Text(
                text = "说明：持仓会以「现存持仓」并入该标的（已有持仓则按加权成本加仓），流水会按日期重放并结算持仓数量与成本；解析不了的行不会猜，会在预检里列出原因。",
                fontSize = 11.sp,
                color = TextTertiary,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun PreviewCard(
    result: ImportParser.Result,
    duplicateTxLines: Set<Int>,
    duplicateHoldingKeys: Set<String>,
    includeDuplicates: Boolean,
    effectiveCount: Int,
    onToggleDuplicates: () -> Unit,
) {
    val dupCount = result.txs.count { it.line in duplicateTxLines } +
        result.holdings.count { it.symbolKey in duplicateHoldingKeys }
    AppCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (result.mode == ImportParser.Mode.HOLDINGS) "持仓预检" else "流水预检",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "可导入 $effectiveCount 条" + if (result.errors.isNotEmpty()) " · 失败 ${result.errors.size} 行" else "",
                    fontSize = 11.5.sp,
                    color = TextTertiary,
                )
            }
            if (dupCount > 0) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "$dupCount 条与库内已有记录完全相同，" + if (includeDuplicates) "将一并导入" else "默认跳过",
                        fontSize = 11.5.sp,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Pill(
                        text = if (includeDuplicates) "跳过疑似重复" else "包含疑似重复",
                        filled = includeDuplicates,
                        onClick = onToggleDuplicates,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            result.holdings.forEach { row ->
                val dup = row.symbolKey in duplicateHoldingKeys
                val dim = dup && !includeDuplicates
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "${row.symbolKey}  ${row.name.orEmpty()}",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (dim) TextTertiary else TextPrimary,
                            maxLines = 1,
                        )
                        Text(
                            text = "第 ${row.line} 行" + if (row.mergedFrom > 1) " · 合并 ${row.mergedFrom} 行" else "",
                            fontSize = 10.5.sp,
                            color = TextTertiary,
                        )
                    }
                    if (dup) {
                        Text("疑似已存在", fontSize = 10.5.sp, color = ErrorRed)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = "${MoneyFormatter.formatQuantity(row.quantity)} 股 @ ${MoneyFormatter.formatQuantity(row.avgCost)}",
                        fontSize = 12.sp,
                        color = if (dim) TextTertiary else TextSecondary,
                    )
                }
            }
            result.txs.forEach { row ->
                val dup = row.line in duplicateTxLines
                val dim = dup && !includeDuplicates
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "${row.tradeDate}  ${LedgerCalc.sideLabel(row.side)}  ${row.symbolKey}",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (dim) TextTertiary else TextPrimary,
                            maxLines = 1,
                        )
                        Text("第 ${row.line} 行", fontSize = 10.5.sp, color = TextTertiary)
                    }
                    if (dup) {
                        Text("疑似已存在", fontSize = 10.5.sp, color = ErrorRed)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = when (row.side) {
                            LedgerCalc.SIDE_BUY, LedgerCalc.SIDE_SELL ->
                                "${MoneyFormatter.formatQuantity(row.quantity)} @ ${MoneyFormatter.formatQuantity(row.price)}"
                            LedgerCalc.SIDE_SPLIT -> "比例 ×${MoneyFormatter.formatQuantity(row.quantity)}"
                            else -> MoneyFormatter.formatQuantity(row.amount)
                        },
                        fontSize = 12.sp,
                        color = if (dim) TextTertiary else TextSecondary,
                    )
                }
            }
            if (result.errors.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                result.errors.take(10).forEach { e ->
                    Text(
                        text = "第 ${e.line} 行：${e.reason}（${e.text.take(24)}）",
                        fontSize = 11.sp,
                        color = ErrorRed,
                        lineHeight = 16.sp,
                    )
                }
                if (result.errors.size > 10) {
                    Text("还有 ${result.errors.size - 10} 行错误未展示", fontSize = 11.sp, color = TextTertiary)
                }
            }
        }
    }
}

@Composable
private fun Pill(text: String, filled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) ChipDark else ChipLightBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (filled) OnChipDark else TextPrimary,
            maxLines = 1,
        )
    }
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (enabled) ChipDark else ChipLightBg)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) OnChipDark else TextTertiary,
            )
        }
    }
}