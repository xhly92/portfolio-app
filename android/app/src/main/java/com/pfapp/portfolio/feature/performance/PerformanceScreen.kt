package com.pfapp.portfolio.feature.performance

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.PageHeader
import com.pfapp.portfolio.core.ui.components.ReturnRateChart
import com.pfapp.portfolio.core.ui.components.SegmentedTabs
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.LocalPnlColors
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.domain.model.PerformanceCurve
import java.math.BigDecimal

private val RANGE_KEYS = listOf("week", "month", "quarter", "year")
private val RANGE_LABELS = listOf("周", "月", "季", "年")

private fun rangeCaption(range: String): String = when (range) {
    "week" -> "近 1 周（本机每天采样一次组合市值）"
    "quarter" -> "近 3 个月（本机每天采样一次组合市值）"
    "year" -> "近 1 年（本机每天采样一次组合市值）"
    else -> "近 1 个月（本机每天采样一次组合市值）"
}

@Composable
fun PerformanceScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    vm: PerformanceViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val pnlColors = LocalPnlColors.current

    Column(modifier = modifier.fillMaxSize().statusBarsPadding()) {
        PageHeader(title = "收益走势", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = state.portfolioName ?: if (state.portfolioId == null) "全部资产" else "组合",
                    fontSize = 14.sp,
                    color = TextSecondary,
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(ChipLightBg)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(state.currency, fontSize = 12.sp, color = TextSecondary)
                }
            }
            Spacer(Modifier.height(12.dp))

            val curve: PerformanceCurve? = state.curve
            Text("累计收益率（已剔除加减仓资金进出）", fontSize = 13.sp, color = TextSecondary)
            Spacer(Modifier.height(4.dp))
            val retPct = curve?.rangeReturnPct ?: BigDecimal.ZERO
            Text(
                text = if (curve != null) MoneyFormatter.formatPct(retPct, signed = true) else "--",
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = pnlColors.colorFor(retPct),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (curve != null) {
                    "累计收益 ${MoneyFormatter.formatWithSymbol(curve.rangeReturn, curve.currency, signed = true)}"
                } else {
                    " "
                },
                fontSize = 14.sp,
                color = pnlColors.colorFor(curve?.rangeReturn ?: BigDecimal.ZERO),
            )
            Spacer(Modifier.height(10.dp))

            SegmentedTabs(
                options = RANGE_LABELS,
                selectedIndex = RANGE_KEYS.indexOf(state.range).coerceAtLeast(0),
                onSelect = { vm.selectRange(RANGE_KEYS[it]) },
            )
            Spacer(Modifier.height(8.dp))
            Text(rangeCaption(state.range), fontSize = 12.sp, color = TextSecondary)
            Spacer(Modifier.height(6.dp))

            AppCard(contentPadding = 12.dp) {
                when {
                    state.loading && curve == null -> Box(
                        modifier = Modifier.fillMaxWidth().height(220.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }

                    state.errorMessage != null && curve == null -> Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(state.errorMessage ?: "", fontSize = 13.sp, color = ErrorRed, textAlign = TextAlign.Center)
                        TextButton(onClick = vm::retry) { Text("重试") }
                    }

                    curve == null || curve.points.size < 2 -> Text(
                        text = "还没有足够的历史点位：本机每天采样一次组合市值，攒够两天就能画线（也可在资产页下拉刷新触发当天采样）",
                        fontSize = 13.sp,
                        color = TextSecondary,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )

                    else -> Column {
                        ReturnRateChart(points = curve.points, currency = curve.currency)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "区间 ${curve.startDate} → ${curve.endDate}",
                            fontSize = 11.sp,
                            color = TextTertiary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "说明：收益率 = 累计收益 ÷ 累计投入本金；每个快照点采样时同时记下当时的市值与台账累计净现金流，累计投入本金 = 区间起点市值 − 两个时点的累计净现金流之差（买入使本金增加，卖出 / 分红使本金减少），因此中途加仓不会把收益率虚高、取钱也不会被当成亏损，已并入期初的归档流水同样计入。快照按行情交易日归属：美股盘中打开会更新当天点，收盘后落定为收盘市值；当天补记或修改历史流水只从改动当天起生效，不改写历史点。" +
                    "周 / 月 / 季 / 年分别看近 7 天、30 天、90 天、365 天，攒到几个点就画几个点。",
                fontSize = 12.sp,
                color = TextTertiary,
                lineHeight = 18.sp,
            )
        }
    }
}