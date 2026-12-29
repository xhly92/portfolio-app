package com.pfapp.portfolio.feature.familyasset

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.EmptyState
import com.pfapp.portfolio.core.ui.components.ErrorFull
import com.pfapp.portfolio.core.ui.components.GlassIcons
import com.pfapp.portfolio.core.ui.components.SectionTitle
import com.pfapp.portfolio.core.ui.components.SegmentedTabs
import com.pfapp.portfolio.core.ui.theme.LocalAppColors
import com.pfapp.portfolio.core.ui.theme.LocalPnlColors
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.domain.model.MonthlyChange
import com.pfapp.portfolio.domain.model.NetWorthPoint
import com.pfapp.portfolio.domain.model.NetWorthSeries
import com.pfapp.portfolio.domain.repository.FamilyAssetRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject

/** 区间选项：key 走接口，label 上界面 */
private val RANGE_OPTIONS = listOf(
    "1M" to "1个月",
    "3M" to "3个月",
    "6M" to "6个月",
    "1Y" to "1年",
    "ALL" to "全部",
)

data class FamilyAssetTrendUiState(
    val loading: Boolean = true,
    val range: String = "6M",
    val series: NetWorthSeries? = null,
    val monthly: List<MonthlyChange> = emptyList(),
    val errorMessage: String? = null,
    val backfilling: Boolean = false,
    val backfillError: String? = null,
    val backfillDone: Boolean = false,
)

@HiltViewModel
class FamilyAssetTrendViewModel @Inject constructor(
    private val repository: FamilyAssetRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FamilyAssetTrendUiState())
    val uiState: StateFlow<FamilyAssetTrendUiState> = _uiState.asStateFlow()

    init {
        boot()
    }

    /** 首次进入：先补写今天的点位（失败不阻塞），再拉序列 */
    private fun boot() {
        viewModelScope.launch {
            runCatching { repository.ensureTodayNetWorthPoint() }
            load()
        }
    }

    fun load(range: String = _uiState.value.range) {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, range = range, errorMessage = null) }
            // 无论成功、失败还是被取消，loading 都要复位，避免一直转圈
            try {
                val series = repository.netWorthSeries(range)
                val monthly = repository.monthlyChanges(12)
                _uiState.update {
                    it.copy(loading = false, series = series, monthly = monthly, errorMessage = null)
                }
            } catch (e: AppError) {
                _uiState.update { it.copy(loading = false, errorMessage = e.userMessage()) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _uiState.update {
                    it.copy(loading = false, errorMessage = "走势加载失败，请稍后重试")
                }
            } finally {
                if (_uiState.value.loading) _uiState.update { it.copy(loading = false) }
            }
        }
    }

    fun selectRange(range: String) {
        if (range == _uiState.value.range) return
        load(range)
    }

    fun backfill(month: String, netWorth: BigDecimal?, totalAssets: BigDecimal?, totalLiabilities: BigDecimal?) {
        viewModelScope.launch {
            _uiState.update { it.copy(backfilling = true, backfillError = null) }
            try {
                repository.backfillNetWorth(month, netWorth, totalAssets, totalLiabilities)
                val series = repository.netWorthSeries(_uiState.value.range)
                val monthly = repository.monthlyChanges(12)
                _uiState.update {
                    it.copy(
                        backfilling = false,
                        backfillError = null,
                        backfillDone = true,
                        loading = false,
                        series = series,
                        monthly = monthly,
                    )
                }
            } catch (e: AppError) {
                _uiState.update { it.copy(backfilling = false, backfillError = e.userMessage()) }
            }
        }
    }

    fun consumeBackfillDone() {
        _uiState.update { it.copy(backfillDone = false) }
    }

    fun deleteManualPoint(date: String) {
        viewModelScope.launch {
            try {
                repository.deleteNetWorthPoint(date)
                load()
            } catch (e: AppError) {
                _uiState.update { it.copy(errorMessage = e.userMessage()) }
            }
        }
    }
}

@Composable
fun FamilyAssetTrendScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    vm: FamilyAssetTrendViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    var hideAmounts by rememberSaveable { mutableStateOf(false) }
    var showBackfill by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.backfillDone) {
        if (state.backfillDone) {
            showBackfill = false
            vm.consumeBackfillDone()
        }
    }

    Scaffold(containerColor = Color.Transparent, modifier = modifier) { padding ->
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
                Text(
                    "净资产时间轴",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { hideAmounts = !hideAmounts }) {
                    Icon(
                        imageVector = if (hideAmounts) GlassIcons.EyeOff else GlassIcons.Eye,
                        contentDescription = if (hideAmounts) "显示金额" else "隐藏金额",
                        tint = if (hideAmounts) PrimaryBlue else TextSecondary,
                    )
                }
            }

            val series = state.series
            val error = state.errorMessage
            when {
                state.loading && series == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null && series == null -> ErrorFull(error, onRetry = { vm.load() })
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "range") {
                            SegmentedTabs(
                                options = RANGE_OPTIONS.map { it.second },
                                selectedIndex = RANGE_OPTIONS.indexOfFirst { it.first == state.range }.coerceAtLeast(0),
                                onSelect = { vm.selectRange(RANGE_OPTIONS[it].first) },
                            )
                        }

                        val points = series?.points.orEmpty()
                        if (points.isEmpty()) {
                            item(key = "empty") {
                                AppCard(contentPadding = 12.dp) {
                                    EmptyState(
                                        title = "还没有净资产记录",
                                        subtitle = "每天早 6:00 会自动记录一条；历史月份可以手动补录。",
                                        actionText = "补录历史月份",
                                        onAction = { showBackfill = true },
                                    )
                                }
                            }
                        } else {
                            item(key = "chart") {
                                NetWorthChartCard(
                                    series = series!!,
                                    hidden = hideAmounts,
                                    loading = state.loading,
                                )
                            }
                            item(key = "summary") {
                                NetWorthSummaryCard(
                                    series = series!!,
                                    hidden = hideAmounts,
                                    monthly = state.monthly,
                                )
                            }
                            item(key = "monthly") {
                                MonthlyChangesCard(
                                    monthly = state.monthly,
                                    hidden = hideAmounts,
                                    onBackfill = { showBackfill = true },
                                    onDeleteManual = vm::deleteManualPoint,
                                )
                            }
                            item(key = "footnote") {
                                Text(
                                    text = "每天 06:00 自动记录一次净资产（现金 + 固收 + 贵金属 + 投资 − 负债）；" +
                                        "条目增删改也会补写当日点位。超过 12 个月的区间按月末聚合显示。",
                                    fontSize = 11.sp,
                                    color = TextTertiary,
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBackfill) {
        FamilyNetWorthBackfillSheet(
            saving = state.backfilling,
            errorMessage = state.backfillError,
            latestMonth = state.monthly.lastOrNull()?.month,
            onDismiss = { showBackfill = false },
            onSubmit = { month, netWorth, assets, liabilities ->
                vm.backfill(month, netWorth, assets, liabilities)
            },
        )
    }
}

// ---------------------------------------------------------------------------
// 1. 走势卡：净值 + 区间变化 + 真实时间轴折线（按住出竖线 + 气泡）
// ---------------------------------------------------------------------------

@Composable
private fun NetWorthChartCard(
    series: NetWorthSeries,
    hidden: Boolean,
    loading: Boolean,
) {
    val points = series.points
    val summary = series.summary
    val pnl = LocalPnlColors.current
    val latest = summary.last ?: points.last().netWorth
    val change = summary.change
    val changePct = summary.changePct

    AppCard(contentPadding = 12.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when (series.granularity) {
                        "day" -> "最新 · 日采样"
                        else -> "按月 · 月末净值"
                    },
                    fontSize = 12.sp,
                    color = TextSecondary,
                )
                Spacer(Modifier.weight(1f))
                if (loading) {
                    Text("更新中…", fontSize = 11.sp, color = TextTertiary)
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = maskAmountIf(hidden, "¥${MoneyFormatter.formatAmount(latest)}"),
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    maxLines = 1,
                )
            }
            if (change != null) {
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = maskAmountIf(
                            hidden,
                            MoneyFormatter.formatWithSymbol(change, "CNY", signed = true) +
                                (changePct?.let { "（${MoneyFormatter.formatPct(it, signed = true)}）" } ?: ""),
                        ),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = pnl.colorFor(change),
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = rangeCaption(summary.firstDate, summary.lastDate),
                        fontSize = 11.sp,
                        color = TextTertiary,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            NetWorthTimeChart(
                points = points,
                granularity = series.granularity,
                hidden = hidden,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp),
            )
        }
    }
}

private fun rangeCaption(first: String?, last: String?): String {
    if (first == null || last == null) return ""
    return "${shortDate(first)} - ${shortDate(last)}"
}

private fun shortDate(iso: String): String {
    val d = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return iso
    return "${d.monthValue}/${d.dayOfMonth}"
}

@Composable
private fun NetWorthTimeChart(
    points: List<NetWorthPoint>,
    granularity: String,
    hidden: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    val pnl = LocalPnlColors.current
    val textMeasurer = rememberTextMeasurer()
    val lineColor = PrimaryBlue
    val tertiary = TextTertiary
    var selected by remember(points) { mutableStateOf<Int?>(null) }

    val parsed = remember(points) { points.map { runCatching { LocalDate.parse(it.date) }.getOrNull() } }
    val firstDay = parsed.firstOrNull { it != null } ?: LocalDate.now()
    val lastDay = parsed.lastOrNull { it != null } ?: LocalDate.now()
    val totalDays = ChronoUnit.DAYS.between(firstDay, lastDay).coerceAtLeast(1)

    val values = points.map { it.netWorth.toDouble() }
    val rawMin = values.minOrNull() ?: 0.0
    val rawMax = values.maxOrNull() ?: 0.0
    val span = (rawMax - rawMin).let { if (it <= 0.0) kotlin.math.max(rawMax * 0.02, 1.0) else it }
    val minV = rawMin - span * 0.12
    val maxV = rawMax + span * 0.12

    val shown = selected?.let { points.getOrNull(it) } ?: points.last()
    val shownDelta = shown.delta

    // 顶部信息行：选中哪一天就显示哪一天
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (granularity == "day") formatDayLabel(shown.date) else formatMonthLabel(shown.month),
            fontSize = 11.sp,
            color = TextTertiary,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = maskAmountIf(hidden, "¥${MoneyFormatter.formatAmount(shown.netWorth)}"),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextPrimary,
            maxLines = 1,
        )
        if (shownDelta != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = maskAmountIf(hidden, MoneyFormatter.formatWithSymbol(shownDelta, "CNY", signed = true)),
                fontSize = 11.sp,
                color = pnl.colorFor(shownDelta),
                maxLines = 1,
            )
        }
    }

    Canvas(
        modifier = modifier.pointerInput(points) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                selected = nearestIndex(down.position.x, size.width.toFloat(), parsed, firstDay, totalDays)
                var event: PointerEvent
                do {
                    event = awaitPointerEvent()
                    val point = event.changes.firstOrNull()
                    if (point != null) {
                        selected = nearestIndex(point.position.x, size.width.toFloat(), parsed, firstDay, totalDays)
                    }
                } while (event.changes.any { it.pressed })
            }
        },
    ) {
        val bottomLabel = 15.dp.toPx()
        val topPad = 6.dp.toPx()
        val chartBottom = size.height - bottomLabel
        val chartHeight = chartBottom - topPad
        fun xOf(index: Int): Float {
            val day = parsed.getOrNull(index) ?: firstDay
            val frac = (ChronoUnit.DAYS.between(firstDay, day).toFloat() / totalDays).coerceIn(0f, 1f)
            return if (points.size == 1) size.width / 2f else frac * size.width
        }
        fun yOf(v: Double): Float =
            (topPad + ((maxV - v) / (maxV - minV)).toFloat() * chartHeight).coerceIn(topPad, chartBottom)

        // 3 条网格 + 左侧 ¥ 标签
        listOf(1f, 0.5f, 0f).forEach { f ->
            val v = minV + (maxV - minV) * f
            val y = yOf(v)
            drawLine(
                color = colors.dividerColor,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1f,
            )
            val layout = textMeasurer.measure(
                text = androidx.compose.ui.text.AnnotatedString(axisLabel(BigDecimal.valueOf(v))),
                style = androidx.compose.ui.text.TextStyle(fontSize = 9.sp, color = tertiary),
            )
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(2.dp.toPx(), (y - layout.size.height - 1.dp.toPx()).coerceAtLeast(0f)),
            )
        }

        // 面积 + 折线
        if (points.size >= 2) {
            val area = Path()
            val line = Path()
            points.indices.forEach { i ->
                val x = xOf(i)
                val y = yOf(values[i])
                if (i == 0) {
                    line.moveTo(x, y)
                    area.moveTo(x, y)
                } else {
                    line.lineTo(x, y)
                    area.lineTo(x, y)
                }
            }
            area.lineTo(xOf(points.lastIndex), chartBottom)
            area.lineTo(xOf(0), chartBottom)
            area.close()
            drawPath(
                path = area,
                brush = Brush.verticalGradient(
                    colors = listOf(lineColor.copy(alpha = 0.22f), lineColor.copy(alpha = 0.01f)),
                    startY = topPad,
                    endY = chartBottom,
                ),
            )
            drawPath(
                path = line,
                color = lineColor,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }

        // 末点
        drawCircle(
            color = lineColor,
            radius = 3.5.dp.toPx(),
            center = Offset(xOf(points.lastIndex), yOf(values[points.lastIndex])),
        )

        // 选中竖线 + 圆点
        selected?.let { idx ->
            if (idx in points.indices) {
                val x = xOf(idx)
                drawLine(
                    color = lineColor.copy(alpha = 0.5f),
                    start = Offset(x, topPad),
                    end = Offset(x, chartBottom),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                )
                drawCircle(color = Color.White, radius = 5.dp.toPx(), center = Offset(x, yOf(values[idx])))
                drawCircle(color = lineColor, radius = 3.dp.toPx(), center = Offset(x, yOf(values[idx])))
            }
        }

        // 底部 3 个时间刻度
        val tickIndices = pickTicks(points.size)
        tickIndices.forEach { i ->
            val label = if (granularity == "day") shortDate(points[i].date) else monthTick(points[i].month)
            val layout = textMeasurer.measure(
                text = androidx.compose.ui.text.AnnotatedString(label),
                style = androidx.compose.ui.text.TextStyle(fontSize = 9.sp, color = tertiary),
            )
            val x = (xOf(i) - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
            drawText(textLayoutResult = layout, topLeft = Offset(x, chartBottom + 3.dp.toPx()))
        }
    }
}

private fun pickTicks(size: Int): List<Int> = when {
    size <= 1 -> listOf(0)
    size == 2 -> listOf(0, 1)
    else -> listOf(0, size / 2, size - 1).distinct()
}

private fun nearestIndex(
    x: Float,
    width: Float,
    parsed: List<LocalDate?>,
    firstDay: LocalDate,
    totalDays: Long,
): Int? {
    if (parsed.isEmpty() || width <= 0f) return null
    val frac = (x / width).coerceIn(0f, 1f)
    val targetDay = firstDay.plusDays((frac * totalDays).toLong())
    var best = 0
    var bestDiff = Long.MAX_VALUE
    parsed.forEachIndexed { i, d ->
        if (d != null) {
            val diff = kotlin.math.abs(ChronoUnit.DAYS.between(targetDay, d))
            if (diff < bestDiff) {
                bestDiff = diff
                best = i
            }
        }
    }
    return best
}

/** "2026-12-24" → "12月24日" */
private fun formatDayLabel(iso: String): String {
    val d = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return iso
    return "${d.monthValue}月${d.dayOfMonth}日"
}

/** "2026-12" → "26年12月" */
private fun monthTick(month: String): String {
    val parts = month.split("-")
    if (parts.size != 2) return month
    return "${parts[0].takeLast(2)}年${parts[1].toIntOrNull() ?: return month}月"
}

/** Y 轴刻度：¥x.x万 / ¥x.xx亿 / 元 */
private fun axisLabel(v: BigDecimal): String {
    fun trim(d: BigDecimal): String = d.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    val abs = v.abs()
    val wan = BigDecimal("10000")
    val yi = BigDecimal("100000000")
    return when {
        abs >= yi -> "¥${trim(v.divide(yi, 4, RoundingMode.HALF_UP))}亿"
        abs >= wan -> "¥${trim(v.divide(wan, 4, RoundingMode.HALF_UP))}万"
        else -> "¥${v.setScale(0, RoundingMode.HALF_UP)}"
    }
}

// ---------------------------------------------------------------------------
// 2. 区间摘要：涨跌 / 最高 / 最低 / 最大回撤 / 月均变化
// ---------------------------------------------------------------------------

@Composable
private fun NetWorthSummaryCard(
    series: NetWorthSeries,
    hidden: Boolean,
    monthly: List<MonthlyChange>,
) {
    val s = series.summary
    val pnl = LocalPnlColors.current
    AppCard(contentPadding = 12.dp) {
        Column {
            SectionTitle("区间摘要")
            Spacer(Modifier.height(2.dp))
            Text(
                text = listOfNotNull(s.firstDate, s.lastDate).joinToString(" → ") { shortDate(it) },
                fontSize = 11.sp,
                color = TextTertiary,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryCell(
                    label = "区间涨跌",
                    value = if (s.change == null) "—" else maskAmountIf(
                        hidden,
                        MoneyFormatter.formatWithSymbol(s.change, "CNY", signed = true),
                    ),
                    valueColor = s.change?.let { pnl.colorFor(it) } ?: TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                SummaryCell(
                    label = "最大回撤",
                    value = if (s.maxDrawdown == null) "—" else maskAmountIf(
                        hidden,
                        MoneyFormatter.formatPct(s.maxDrawdown, signed = false),
                    ),
                    valueColor = if ((s.maxDrawdown ?: BigDecimal.ZERO).signum() < 0) pnl.down else TextPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryCell(
                    label = "区间最高",
                    value = if (s.max == null) "—" else maskAmountIf(hidden, "¥${MoneyFormatter.formatAmount(s.max)}"),
                    valueColor = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                SummaryCell(
                    label = "区间最低",
                    value = if (s.min == null) "—" else maskAmountIf(hidden, "¥${MoneyFormatter.formatAmount(s.min)}"),
                    valueColor = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
            val avg = s.avgMonthlyChange ?: averageOf(monthly)
            if (avg != null) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("月均变化", fontSize = 12.sp, color = TextSecondary, modifier = Modifier.weight(1f))
                    Text(
                        text = maskAmountIf(hidden, MoneyFormatter.formatWithSymbol(avg, "CNY", signed = true)),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = pnl.colorFor(avg),
                    )
                }
            }
        }
    }
}

private fun averageOf(monthly: List<MonthlyChange>): BigDecimal? {
    val deltas = monthly.mapNotNull { it.delta }
    if (deltas.isEmpty()) return null
    return deltas.reduce { a, b -> a + b }.divide(BigDecimal(deltas.size), 2, RoundingMode.HALF_UP)
}

@Composable
private fun SummaryCell(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(LocalAppColors.current.surface.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(label, fontSize = 11.sp, color = TextSecondary)
        Spacer(Modifier.height(3.dp))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = valueColor, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------
// 3. 月度变化：金额 + 环比% + 迷你条，点开看分类贡献
// ---------------------------------------------------------------------------

private val CATEGORY_LABELS = listOf(
    "cash" to "现金",
    "fixed" to "固收",
    "metal" to "贵金属",
    "invest" to "投资",
    "investment" to "投资",
    "liability" to "负债",
)

@Composable
private fun MonthlyChangesCard(
    monthly: List<MonthlyChange>,
    hidden: Boolean,
    onBackfill: () -> Unit,
    onDeleteManual: (String) -> Unit,
) {
    val colors = LocalAppColors.current
    val pnl = LocalPnlColors.current
    var expanded by rememberSaveable { mutableStateOf("") }
    val maxAbs = monthly.mapNotNull { it.delta?.abs() }.maxOrNull() ?: BigDecimal.ZERO

    AppCard(contentPadding = 12.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("月度变化", modifier = Modifier.weight(1f))
                Text("点开看分类贡献", fontSize = 11.sp, color = TextTertiary)
            }
            if (monthly.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("还没有月度数据，补录一个历史月份就能看到对比。", fontSize = 12.sp, color = TextSecondary)
            } else {
                monthly.asReversed().forEach { row ->
                    val delta = row.delta
                    val open = expanded == row.month
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { expanded = if (open) "" else row.month }
                            .padding(vertical = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = formatMonthLabel(row.month),
                                        fontSize = 14.sp,
                                        color = TextPrimary,
                                    )
                                    if (row.source == "manual") {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            "补录",
                                            fontSize = 9.sp,
                                            color = TextTertiary,
                                            modifier = Modifier
                                                .background(colors.surface.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                                                .padding(horizontal = 4.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = maskAmountIf(hidden, "¥${MoneyFormatter.formatAmount(row.netWorth)}"),
                                    fontSize = 12.sp,
                                    color = TextSecondary,
                                    maxLines = 1,
                                )
                            }
                            // 迷你条：宽度按 |变化| 占最大值比例
                            val ratio = if (maxAbs.signum() > 0 && delta != null) {
                                delta.abs().divide(maxAbs, 4, RoundingMode.HALF_UP).toFloat().coerceIn(0f, 1f)
                            } else 0f
                            Box(
                                Modifier
                                    .width(44.dp)
                                    .height(6.dp)
                                    .background(colors.dividerColor, RoundedCornerShape(3.dp)),
                            ) {
                                if (ratio > 0f && delta != null) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth(ratio)
                                            .height(6.dp)
                                            .background(pnl.colorFor(delta), RoundedCornerShape(3.dp)),
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (delta == null) "首期" else maskAmountIf(
                                    hidden,
                                    MoneyFormatter.formatWithSymbol(delta, "CNY", signed = true) +
                                        (row.deltaPct?.let { " · ${MoneyFormatter.formatPct(it, signed = true)}" } ?: ""),
                                ),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (delta == null) TextTertiary else pnl.colorFor(delta),
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(120.dp),
                                maxLines = 1,
                            )
                        }

                        if (open) {
                            Spacer(Modifier.height(8.dp))
                            // 方案二「波动拆解」：总变化 = 投入变化（存取钱 + 投资买卖净额）+ 市场波动（行情涨跌）
                            val inputDelta = row.inputDelta
                            val marketDelta = row.marketDelta
                            if (inputDelta != null && marketDelta != null) {
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("投入变化", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextPrimary, modifier = Modifier.width(64.dp))
                                    Text(
                                        text = maskAmountIf(hidden, MoneyFormatter.formatWithSymbol(inputDelta, "CNY", signed = true)),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = TextPrimary,
                                        modifier = Modifier.weight(1f),
                                        textAlign = TextAlign.End,
                                    )
                                }
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("市场波动", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextPrimary, modifier = Modifier.width(64.dp))
                                    Text(
                                        text = maskAmountIf(hidden, MoneyFormatter.formatWithSymbol(marketDelta, "CNY", signed = true)),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = pnl.colorFor(marketDelta),
                                        modifier = Modifier.weight(1f),
                                        textAlign = TextAlign.End,
                                    )
                                }
                                Text(
                                    text = "投入＝存钱/花钱与投资买卖净额；市场波动＝行情涨跌（含汇率）",
                                    fontSize = 10.5.sp,
                                    color = TextTertiary,
                                )
                                if (row.changeBy != null) {
                                    Spacer(Modifier.height(6.dp))
                                    HorizontalDivider(color = colors.dividerColor, thickness = 0.5.dp)
                                    Spacer(Modifier.height(2.dp))
                                }
                            }
                            val by = row.changeBy
                            if (by == null) {
                                Text(
                                    text = "这期有补录/自动混合的数据，分类贡献不单独拆分。",
                                    fontSize = 11.sp,
                                    color = TextTertiary,
                                )
                            } else {
                                CATEGORY_LABELS.forEach { (key, label) ->
                                    val v = by[key] ?: return@forEach
                                    if (v.signum() == 0) return@forEach
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(label, fontSize = 12.sp, color = TextSecondary, modifier = Modifier.width(56.dp))
                                        Text(
                                            text = maskAmountIf(hidden, MoneyFormatter.formatWithSymbol(v, "CNY", signed = true)),
                                            fontSize = 12.sp,
                                            color = pnl.colorFor(v),
                                            modifier = Modifier.weight(1f),
                                            textAlign = TextAlign.End,
                                        )
                                    }
                                }
                            }
                            if (row.source == "manual") {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "删除这条补录",
                                    fontSize = 11.sp,
                                    color = pnl.down,
                                    modifier = Modifier.clickable { onDeleteManual(row.date) },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(colors.chipDark, RoundedCornerShape(999.dp))
                    .clickable(onClick = onBackfill),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "＋ 补录历史月份",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onChipDark,
                )
            }
        }
    }
}