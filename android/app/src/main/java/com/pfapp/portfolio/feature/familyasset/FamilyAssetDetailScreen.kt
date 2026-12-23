package com.pfapp.portfolio.feature.familyasset

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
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

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }, containerColor = Color.Transparent, modifier = modifier) { padding ->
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
                    items(FamilyAssetCategory.entries.toList(), key = { it.key }) { cat ->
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
                    item(key = "add_bottom") {
                        AddItemButton(onClick = { sheetTarget = EditTarget(null, FamilyAssetCategory.CASH) })
                    }
                    item(key = "footnote") {
                        Text(
                            text = "点任意条目可修改或删除；负债填剩余本金。",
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
            onSave = { category, name, amount, currency, note ->
                vm.saveItem(target.item?.id, category, name, amount, currency, note)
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
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(categoryColor(category.key)))
                Spacer(Modifier.width(8.dp))
                Text(category.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (category.isLiability) "-¥${MoneyFormatter.formatAmount(total)}" else "¥${MoneyFormatter.formatAmount(total)}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (category.isLiability) UpRed else TextPrimary,
                )
            }
            Spacer(Modifier.height(4.dp))
            if (items.isEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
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
                    ItemRow(item = item, isLiability = category.isLiability, onClick = { onEdit(item) })
                }
            }
        }
    }
}

@Composable
private fun ItemRow(item: FamilyAssetItem, isLiability: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = item.name,
                fontSize = 14.sp,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val note = item.note
            if (!note.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = note,
                    fontSize = 11.sp,
                    color = TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = (if (isLiability) "-¥" else "¥") + MoneyFormatter.formatAmount(item.amountCny),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = if (isLiability) UpRed else TextPrimary,
                maxLines = 1,
            )
            if (item.currency != "CNY") {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${MoneyFormatter.currencySymbol(item.currency)}${MoneyFormatter.formatAmount(item.amount)}",
                    fontSize = 11.sp,
                    color = TextTertiary,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Filled.Edit,
            contentDescription = "编辑",
            tint = TextTertiary,
            modifier = Modifier.size(16.dp),
        )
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
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(categoryColor(FamilyAssetCategory.INVESTMENT.key)))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("投资", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "来自投资组合 · ${summary.investmentPortfoliosCount} 个组合",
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