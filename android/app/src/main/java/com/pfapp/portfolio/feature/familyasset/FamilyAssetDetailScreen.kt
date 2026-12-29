package com.pfapp.portfolio.feature.familyasset

import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.Banner
import com.pfapp.portfolio.core.ui.components.ConfirmDialog
import com.pfapp.portfolio.core.ui.components.ErrorFull
import com.pfapp.portfolio.core.ui.components.formatClock
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.core.ui.theme.UpRed
import com.pfapp.portfolio.domain.model.FamilyAssetCategory
import com.pfapp.portfolio.domain.model.FamilyAssetItem
import com.pfapp.portfolio.domain.model.FamilyAssetSummary

@Composable
fun FamilyAssetDetailScreen(
    onBack: () -> Unit,
    onOpenPortfolios: () -> Unit,
    modifier: Modifier = Modifier,
    vm: FamilyAssetViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var sheetTarget by remember { mutableStateOf<EditTarget?>(null) }
    var pendingDelete by remember { mutableStateOf<FamilyAssetItem?>(null) }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.onScreenShown()
    }

    Scaffold(snackbarHost = { AppSnackbarHost(snackbarHostState) }, containerColor = Color.Transparent, modifier = modifier) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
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
                Text("资产明细", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { sheetTarget = EditTarget(null, FamilyAssetCategory.CASH) }) {
                    Text("＋ 添加", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = PrimaryBlue)
                }
            }
            if (state.fromCache) {
                Banner("网络不可用，正在显示 ${formatClock(state.cacheSavedAt)} 的缓存数据")
            }
            val error = state.errorMessage
            val summary = state.summary
            when {
                error != null && summary == null -> ErrorFull(error, onRetry = { vm.reload() })
                summary == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // 按占比从高到低排序；负债不是资产，始终排在最后
                    val ordered = FamilyAssetCategory.entries
                        .filter { !it.isLiability }
                        .sortedByDescending { summary.category(it.key)?.value ?: java.math.BigDecimal.ZERO } +
                        FamilyAssetCategory.entries.filter { it.isLiability }
                    items(ordered, key = { it.key }) { cat ->
                        when (cat) {
                            FamilyAssetCategory.INVESTMENT -> InvestmentGroupCard(
                                summary = summary,
                                onOpenPortfolios = onOpenPortfolios,
                            )
                            else -> CategoryGroupCard(
                                category = cat,
                                summary = summary,
                                onAdd = { sheetTarget = EditTarget(null, cat) },
                                onEdit = { item -> sheetTarget = EditTarget(item, cat) },
                            )
                        }
                    }
                    item(key = "footnote") {
                        Text(
                            text = "点任意条目可修改或删除；负债填剩余本金。投资组合里的现金已计入「投资」分类，在组合页「现金 明细」里改。",
                            fontSize = 11.sp,
                            color = TextTertiary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { item ->
        ConfirmDialog(
            title = "删除条目",
            text = "确定删除「${item.name}」吗？删除后不可恢复。",
            confirmText = "删除",
            onConfirm = {
                pendingDelete = null
                sheetTarget = null
                vm.deleteItem(item.id)
            },
            onDismiss = { pendingDelete = null },
        )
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
            onDeleteRequest = target.item?.let { item -> { pendingDelete = item } },
        )
    }
}

@Composable
private fun CategoryGroupCard(
    category: FamilyAssetCategory,
    summary: FamilyAssetSummary,
    onAdd: () -> Unit,
    onEdit: (FamilyAssetItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = summary.itemsOf(category)
    val total = summary.category(category.key)?.value ?: java.math.BigDecimal.ZERO
    AppCard(modifier = modifier, contentPadding = 12.dp) {
        // 去掉左侧色点：标题行 + 条目都从卡片左内边距起排；右边不再放铅笔图标，整行可点
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(category.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (category.isLiability) "-¥${MoneyFormatter.formatAmount(total)}" else "¥${MoneyFormatter.formatAmount(total)}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (category.isLiability) UpRed else TextPrimary,
                )
            }
            Spacer(Modifier.height(8.dp))
            if (items.isEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("还没有记录", fontSize = 13.sp, color = TextTertiary)
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "＋ 添加",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = PrimaryBlue,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAdd).padding(4.dp),
                    )
                }
            } else {
                items.forEach { item ->
                    ItemRow(
                        item = item,
                        isLiability = category.isLiability,
                        onClick = { onEdit(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ItemRow(item: FamilyAssetItem, isLiability: Boolean, onClick: () -> Unit) {
    // 名称 + 金额一行，说明文字（品种/年化、利息、起息到期）独占下面的整行宽度，避免被金额挤到换行
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            // 上下各 2dp：相邻两条记录之间正好 4dp
            .padding(vertical = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = item.name,
                fontSize = 13.sp,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = (if (isLiability) "-¥" else "¥") + MoneyFormatter.formatAmount(item.amountCny),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isLiability) UpRed else TextPrimary,
                    maxLines = 1,
                )
                if (item.currency != "CNY") {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${MoneyFormatter.currencySymbol(item.currency)}${MoneyFormatter.formatAmount(item.amount)}",
                        fontSize = 10.5.sp,
                        color = TextTertiary,
                        maxLines = 1,
                    )
                }
            }
        }
        val subtitle = itemSubtitle(item)
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontSize = 10.5.sp,
                color = TextTertiary,
                lineHeight = 14.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun InvestmentGroupCard(
    summary: FamilyAssetSummary,
    onOpenPortfolios: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AppCard(contentPadding = 12.dp, 
        modifier = modifier,
        onClick = onOpenPortfolios,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("投资", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "来自投资组合（含现金）· ${summary.investmentPortfoliosCount} 个组合",
                    fontSize = 12.sp,
                    color = TextSecondary,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "¥${MoneyFormatter.formatAmount(summary.investmentValue)}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
                Text("查看组合 ›", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PrimaryBlue)
            }
        }
    }
}
