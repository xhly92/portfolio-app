package com.pfapp.portfolio.feature.holdingadd

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.format.sanitizeDecimalInput
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.FilterPill
import com.pfapp.portfolio.core.ui.components.MarketBadge
import com.pfapp.portfolio.core.ui.components.PageHeader
import com.pfapp.portfolio.core.ui.components.glassEdge
import com.pfapp.portfolio.core.ui.components.PnLText
import com.pfapp.portfolio.core.ui.theme.BannerCacheBg
import com.pfapp.portfolio.core.ui.theme.BannerCacheText
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.domain.model.AssetOption

@Composable
fun AddHoldingScreen(
    portfolioId: String?,
    onBack: () -> Unit,
    onDone: (merged: Boolean) -> Unit,
    vm: AddHoldingViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.start(portfolioId) }

    Scaffold(containerColor = Color.Transparent) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            PageHeader(title = "添加持仓", onBack = onBack)

            Column(Modifier.padding(horizontal = 16.dp)) {
                // 1. 组合
                Text("组合", fontSize = 13.sp, color = TextSecondary)
                Spacer(Modifier.height(6.dp))
                if (state.portfolios.isEmpty()) {
                    Text("还没有组合，请先返回首页新建组合。", fontSize = 14.sp, color = TextSecondary)
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.portfolios.forEach { p ->
                            FilterPill(text = p.name, selected = p.id == state.portfolioId, onClick = { vm.selectPortfolio(p.id) })
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))

                // 2. 搜索
                Text("搜索标的", fontSize = 13.sp, color = TextSecondary)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = state.query,
                    onValueChange = vm::onQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("代码 / 名称 / 拼音首字母，如 NVDA、gzmt", fontSize = 14.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = TextSecondary) },
                    trailingIcon = {
                        when {
                            state.searching -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            state.query.isNotEmpty() -> IconButton(onClick = { vm.onQueryChange("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "清空", tint = TextSecondary)
                            }
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))

                val selected = state.selected
                val searchError = state.searchError
                if (selected != null) {
                    SelectedAssetCard(asset = selected, onClear = vm::clearSelection)
                } else {
                    when {
                        searchError != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(searchError, fontSize = 13.sp, color = ErrorRed, modifier = Modifier.weight(1f))
                            TextButton(onClick = vm::retrySearch) { Text("重试") }
                        }

                        state.results.isNotEmpty() -> AppCard(corner = 16.dp) {
                            Column {
                                state.results.forEachIndexed { index, item ->
                                    if (index > 0) {
                                        Box(Modifier.fillMaxWidth().height(1.dp).background(DividerColor))
                                    }
                                    AssetResultRow(item = item, onClick = { vm.selectAsset(item) })
                                }
                            }
                        }

                        state.searched && !state.searching -> Text(
                            text = "没有找到匹配的标的，试试输入完整代码或拼音首字母。",
                            fontSize = 13.sp,
                            color = TextSecondary,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))

                // 3. 数量与成本
                Text("持仓信息", fontSize = 13.sp, color = TextSecondary)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = state.quantity,
                    onValueChange = { vm.onQuantityChange(sanitizeDecimalInput(it)) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("持仓数量（股 / 份）") },
                    singleLine = true,
                    isError = state.quantity.isNotEmpty() && state.quantityValue == null,
                    supportingText = {
                        if (state.quantity.isNotEmpty() && state.quantityValue == null) {
                            Text("请输入大于 0 的数字，最多 6 位小数")
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = state.avgCost,
                    onValueChange = { vm.onAvgCostChange(sanitizeDecimalInput(it)) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("持仓成本价（每股单价，原币种）") },
                    singleLine = true,
                    isError = state.avgCost.isNotEmpty() && state.avgCostValue == null,
                    supportingText = {
                        if (state.avgCost.isNotEmpty() && state.avgCostValue == null) {
                            Text("请输入大于 0 的数字，最多 6 位小数")
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(14.dp),
                )
                // 总金额：只按「数量 × 成本价」显示；改它就直接反算成本价（定投按固定金额买入时少按几次计算器）
                val q = state.quantityValue
                val c = state.avgCostValue
                var totalInput by remember { mutableStateOf<String?>(null) }
                val derivedTotal = if (q != null && c != null) {
                    q.multiply(c).stripTrailingZeros().toPlainString()
                } else {
                    ""
                }
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = totalInput ?: derivedTotal,
                    onValueChange = { raw ->
                        val text = sanitizeDecimalInput(raw)
                        totalInput = text
                        val total = text.toBigDecimalOrNull()
                        if (total != null && q != null && q.signum() > 0) {
                            vm.onAvgCostChange(
                                total.divide(q, 6, java.math.RoundingMode.HALF_UP)
                                    .stripTrailingZeros()
                                    .toPlainString(),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("持仓总金额（可选，填了自动反算成本价）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(14.dp),
                )
                if (state.willMerge) {
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(BannerCacheBg)
                            .glassEdge(cornerRadius = 12.dp, strength = 0.5f)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = "当前组合已持有该标的：再次添加会合并数量，并按加权平均重算成本价。",
                            fontSize = 12.sp,
                            color = BannerCacheText,
                        )
                    }
                }
                val submitError = state.submitError
                if (submitError != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(submitError, fontSize = 13.sp, color = ErrorRed)
                }
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { vm.submit(onDone) },
                    enabled = state.canSubmit,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = OnChipDark),
                ) {
                    if (state.submitting) {
                        CircularProgressIndicator(Modifier.size(20.dp), color = OnChipDark, strokeWidth = 2.dp)
                    } else {
                        Text("添加持仓", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedAssetCard(asset: AssetOption, onClear: () -> Unit) {
    AppCard(corner = 16.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MarketBadge(asset.assetType, asset.market)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(asset.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(asset.symbolKey, fontSize = 12.sp, color = TextSecondary)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = asset.lastPrice?.let { MoneyFormatter.formatWithSymbol(it, asset.currency) } ?: "—",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                    )
                    if (asset.pctChg != null) PnLText(value = asset.pctChg, fontSize = 13.sp)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onClear) { Text("换一个", fontSize = 13.sp) }
            }
        }
    }
}

@Composable
private fun AssetResultRow(item: AssetOption, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MarketBadge(item.assetType, item.market)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.symbolKey, fontSize = 12.sp, color = TextSecondary, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = item.lastPrice?.let { MoneyFormatter.formatWithSymbol(it, item.currency) } ?: "—",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
            )
            if (item.pctChg != null) PnLText(value = item.pctChg, fontSize = 13.sp)
        }
    }
}