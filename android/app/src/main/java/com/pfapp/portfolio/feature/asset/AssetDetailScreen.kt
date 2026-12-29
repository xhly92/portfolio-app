package com.pfapp.portfolio.feature.asset

import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.InfoRow
import com.pfapp.portfolio.core.ui.components.InsightsSections
import com.pfapp.portfolio.core.ui.components.MarketBadge
import com.pfapp.portfolio.core.ui.components.PageHeader
import com.pfapp.portfolio.core.ui.components.PnLText
import com.pfapp.portfolio.core.ui.components.SectionTitle
import com.pfapp.portfolio.core.ui.components.StaleTag
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.OnChipDark

@Composable
fun AssetDetailScreen(
    onBack: () -> Unit,
    onOpenArticle: (url: String, title: String?) -> Unit,
    vm: AssetDetailViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showSector by remember { mutableStateOf(false) }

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
            PageHeader(title = "标的详情", onBack = onBack)
            val d = state.detail
            when {
                state.loading -> Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.errorMessage != null || d == null -> Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(state.errorMessage ?: "加载失败", fontSize = 14.sp, color = TextSecondary)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { vm.load() }, shape = RoundedCornerShape(50)) { Text("重试") }
                }
                else -> Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppCard(corner = 24.dp) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                MarketBadge(assetType = d.assetType, market = d.market)
                                Spacer(Modifier.width(8.dp))
                                Text(d.symbol, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                                Spacer(Modifier.weight(1f))
                                if (d.stale) StaleTag()
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(d.name, fontSize = 14.sp, color = TextSecondary)
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = d.lastPrice?.let { MoneyFormatter.formatWithSymbol(it, d.currency) } ?: "—",
                                    fontSize = 30.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary,
                                )
                                Spacer(Modifier.width(10.dp))
                                if (d.pctChg != null) {
                                    PnLText(value = d.pctChg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
                                }
                            }
                            if (d.prevClose != null) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "昨收 ${MoneyFormatter.formatWithSymbol(d.prevClose, d.currency)}",
                                    fontSize = 12.sp,
                                    color = TextSecondary,
                                )
                            }
                        }
                    }
                    AppCard {
                        Column {
                            SectionTitle("标的信息")
                            Spacer(Modifier.height(4.dp))
                            InfoRow("代码", d.symbolKey)
                            InfoRow("市场", if (d.market.equals("US", true)) "美股" else "A股")
                            InfoRow("类型", if (d.assetType.equals("ETF", true)) "ETF" else "股票")
                            InfoRow("交易币种", d.currency)
                            InfoRow("行业分类", (d.sector?.ifBlank { "未分类" } ?: "未分类") + if (d.sectorSource == "manual") "（手动修正）" else "")
                            InfoRow("行情时间", MoneyFormatter.formatDateTime(d.priceTs))
                            InfoRow("行情来源", d.priceSource ?: "—")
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
                    Button(
                        onClick = { showSector = true },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = OnChipDark),
                    ) { Text("修改行业分类") }
                    Text(
                        text = "提示：在“全部资产”视图里，同一标的的持仓是跨组合合并展示的，不能在此修改数量或成本；请切换到具体组合后再点持仓进行编辑。",
                        fontSize = 12.sp,
                        color = TextSecondary,
                    )
                }
            }
        }
    }

    val d = state.detail
    if (showSector && d != null) {
        var text by remember { mutableStateOf(d.sector ?: "") }
        val valid = text.trim().isNotEmpty() && text.trim().length <= 64
        AlertDialog(
            onDismissRequest = { showSector = false },
            title = { Text("修改行业分类") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 64) text = it },
                    label = { Text("行业名称（1–64 个字符）") },
                    singleLine = true,
                    isError = !valid,
                    supportingText = { Text("修改后将标记为“手动修正”，不会自动改回") },
                )
            },
            confirmButton = {
                TextButton(onClick = { if (valid) vm.updateSector(text) { showSector = false } }, enabled = valid) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showSector = false }) { Text("取消") } },
        )
    }
}
