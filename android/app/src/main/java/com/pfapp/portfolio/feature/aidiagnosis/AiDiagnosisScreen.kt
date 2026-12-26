package com.pfapp.portfolio.feature.aidiagnosis

import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.Banner
import com.pfapp.portfolio.core.ui.components.ConfirmDialog
import com.pfapp.portfolio.core.ui.components.EmptyState
import com.pfapp.portfolio.core.ui.components.ErrorFull
import com.pfapp.portfolio.core.ui.components.FilterPill
import com.pfapp.portfolio.core.ui.components.GlassCapsule
import com.pfapp.portfolio.core.ui.components.GlassHeaderScaffold
import com.pfapp.portfolio.core.ui.components.GlassIcons
import com.pfapp.portfolio.core.ui.components.GlassScrollHeader
import com.pfapp.portfolio.core.ui.components.GlassScrollTracker
import com.pfapp.portfolio.core.ui.components.glassContentHazeSource
import com.pfapp.portfolio.core.ui.theme.CardBorder
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.IconSoftBg
import com.pfapp.portfolio.core.ui.theme.ObsidianType
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.core.ui.theme.WarningYellow
import com.pfapp.portfolio.domain.model.AiDimension
import com.pfapp.portfolio.domain.model.AiReport
import com.pfapp.portfolio.domain.model.AiRisk
import com.pfapp.portfolio.domain.model.AiRiskItem
import com.pfapp.portfolio.domain.model.AiSuggestion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiDiagnosisScreen(
    onOpenSettings: () -> Unit,
    onOpenHome: () -> Unit,

    modifier: Modifier = Modifier,
    vm: AiDiagnosisViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    var showRegenerateConfirm by remember { mutableStateOf(false) }

    GlassScrollTracker(listState)
    LaunchedEffect(Unit) { vm.onScreenShown() }

    val scrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
    }

    val onRequestRegenerate: () -> Unit = {
        val current = state.state
        when {
            state.generating -> Unit
            current != null && !current.quota.unlimited && current.quota.remaining <= 0 -> {
                scope.launch { snackbarHostState.showSnackbar("今日 AI 诊断次数已用完，明天 00:00 重置") }
            }
            else -> showRegenerateConfirm = true
        }
    }
    val onCopyReport: (AiReport) -> Unit = { report ->
        clipboard.setText(AnnotatedString(report.toCopyText()))
        scope.launch { snackbarHostState.showSnackbar("已复制全文") }
    }

    if (showRegenerateConfirm) {
        val quota = state.state?.quota
        ConfirmDialog(
            title = "重新生成 AI 诊断？",
            text = if (quota?.unlimited == true) "将重新调用 AI 生成一份新报告。" else "将消耗 1 次今日生成次数（当前剩余 ${quota?.remaining ?: 0} 次）。",
            confirmText = "重新生成",
            onConfirm = {
                showRegenerateConfirm = false
                vm.generate(force = true)
            },
            onDismiss = { showRegenerateConfirm = false },
            danger = false,
        )
    }

    Scaffold(
        snackbarHost = {
            AppSnackbarHost(snackbarHostState, bottomInset = 88.dp)
        },
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        modifier = modifier,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                !state.initialized -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }

                state.unconfigured -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        title = "服务未连接",
                        subtitle = "安装包里没有内置服务配置，请重新安装应用",
                        actionText = "去设置",
                        onAction = onOpenSettings,
                    )
                }

                else -> GlassHeaderScaffold(
                    featherOverlap = 18.dp,
                    header = {
                        GlassScrollHeader(
                            scrolled = scrolled && state.state != null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
                                    .height(44.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("AI 诊断", style = ObsidianType.PageTitle, color = TextPrimary, maxLines = 1)
                                Spacer(Modifier.weight(1f))
                                GlassCapsule(contentColor = TextSecondary) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = GlassIcons.Sparkle,
                                            contentDescription = null,
                                            tint = PrimaryBlue,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = "数据已脱敏",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = TextSecondary,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    },
                ) { topInset ->
                    when {
                        state.errorMessage != null && state.state == null -> ErrorFull(
                            message = state.errorMessage!!,
                            onRetry = { vm.reload() },
                        )

                        state.loading && state.state == null -> Box(
                            Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator() }

                        else -> PullToRefreshBox(
                            isRefreshing = state.refreshing,
                            onRefresh = { vm.refresh() },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize().glassContentHazeSource(),
                                state = listState,
                                contentPadding = PaddingValues(
                                    start = 16.dp, end = 16.dp, top = topInset + 8.dp, bottom = 108.dp,
                                ),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                item(key = "chips") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        FilterPill(
                                            text = "全部资产",
                                            selected = state.selectedPortfolioId == null,
                                            onClick = { vm.selectPortfolio(null) },
                                        )
                                        state.portfolios.forEach { p ->
                                            FilterPill(
                                                text = p.name,
                                                selected = p.id == state.selectedPortfolioId,
                                                onClick = { vm.selectPortfolio(p.id) },
                                            )
                                        }
                                    }
                                }

                                val st = state.state
                                when {
                                    st == null -> item(key = "placeholder") {
                                        AppCard {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(18.dp),
                                                    strokeWidth = 2.dp,
                                                    color = PrimaryBlue,
                                                )
                                                Spacer(Modifier.width(10.dp))
                                                Text("正在读取 AI 诊断状态…", fontSize = 13.sp, color = TextSecondary)
                                            }
                                        }
                                    }

                                    st.reason == "empty" -> item(key = "empty") {
                                        AppCard(corner = 24.dp) {
                                            EmptyState(
                                                title = "还没有持仓",
                                                subtitle = "先添加一笔持仓，再来生成 AI 诊断。",
                                                actionText = "去添加持仓",
                                                onAction = onOpenHome,
                                            )
                                        }
                                    }

                                    !st.enabled -> item(key = "not_configured") {
                                        NotConfiguredCard()
                                    }

                                    st.report == null -> {
                                        if (st.canGenerate) {
                                            if (state.generating) {
                                                item(key = "generating") {
                                                    GeneratingCard(regenerating = false, startedAt = state.generatingSince)
                                                }
                                            } else {
                                                item(key = "intro") {
                                                    IntroCard(
                                                        remaining = st.quota.remaining,
                                                        unlimited = st.quota.unlimited,
                                                        onGenerate = { vm.generate(force = false) },
                                                    )
                                                }
                                            }
                                        }
                                        state.actionError?.let { err ->
                                            item(key = "action_error") { Banner(err, isError = true) }
                                        }
                                    }

                                    else -> {
                                        val report = st.report
                                        if (st.isStale) {
                                            item(key = "stale_banner") {
                                                Banner(
                                                    message = "持仓结构已变化，这份报告基于 ${formatAiTime(report.createdAt)} 的持仓",
                                                    actionText = "立即更新",
                                                    onAction = onRequestRegenerate,
                                                )
                                            }
                                        }
                                        if (state.generating) {
                                            item(key = "generating") {
                                                GeneratingCard(regenerating = true, startedAt = state.generatingSince)
                                            }
                                        }
                                        item(key = "report") {
                                            ReportCard(report = report)
                                        }
                                        state.actionError?.let { err ->
                                            item(key = "action_error") { Banner(err, isError = true) }
                                        }
                                        item(key = "actions") {
                                            ReportActions(
                                                remaining = st.quota.remaining,
                                                unlimited = st.quota.unlimited,
                                                generating = state.generating,
                                                onRegenerate = onRequestRegenerate,
                                                onCopy = { onCopyReport(report) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HintLine(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        color = TextTertiary,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    )
}

@Composable
private fun NotConfiguredCard() {
    AppCard(corner = 24.dp) {
        Column(Modifier.fillMaxWidth()) {
            Text("AI 诊断未开启", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "服务端还没有配置模型密钥。请在服务端 .env 中填写 LLM_API_KEY（默认使用免费的智谱 GLM-4.7-Flash），重启服务后再试。",
                fontSize = 13.sp,
                color = TextSecondary,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun IntroCard(remaining: Int, unlimited: Boolean, onGenerate: () -> Unit) {
    AppCard(corner = 24.dp) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier.size(52.dp).clip(CircleShape).background(IconSoftBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GlassIcons.Sparkle,
                    contentDescription = null,
                    tint = PrimaryBlue,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text("生成你的 AI 诊断", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "AI 会读取持仓代码、权重、行业、收益率、健康分与预警，为你写一份看得懂的诊断建议。",
                fontSize = 13.sp,
                color = TextSecondary,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ChipLightBg)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text("不会上传：金额、股数、成本与账户信息", fontSize = 12.sp, color = TextSecondary)
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onGenerate,
                enabled = unlimited || remaining > 0,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ChipDark,
                    contentColor = OnChipDark,
                    disabledContainerColor = ChipLightBg,
                    disabledContentColor = TextTertiary,
                ),
            ) {
                Text("生成 AI 诊断", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = when {
                    unlimited -> "不限次数 · 数据已脱敏"
                    remaining > 0 -> "今日剩余 $remaining 次 · 数据已脱敏"
                    else -> "今日次数已用完，明天 00:00 重置"
                },
                fontSize = 12.sp,
                color = TextTertiary,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun GeneratingCard(regenerating: Boolean, startedAt: Long?) {
    val steps = listOf("正在读取组合结构…", "正在解读集中度与配置…", "正在整理调整思路…")
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3000)
            step = (step + 1) % steps.size
        }
    }
    // 已等待秒数：切页面回来也能对上真实进度，避免用户以为卡住
    var elapsed by remember(startedAt) { mutableLongStateOf(0L) }
    LaunchedEffect(startedAt) {
        while (true) {
            elapsed = startedAt?.let { ((System.currentTimeMillis() - it) / 1000L).coerceAtLeast(0L) } ?: 0L
            delay(1000)
        }
    }
    AppCard(corner = 24.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = PrimaryBlue)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (regenerating) "正在重新生成诊断…" else "正在生成诊断…",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    if (elapsed > 0) {
                        Text("${elapsed}s", fontSize = 12.sp, color = TextTertiary)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(steps[step], fontSize = 13.sp, color = TextSecondary)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "可以切到其他页面或退到后台，生成会继续，回来还能看到结果。",
                    fontSize = 12.sp,
                    color = TextTertiary,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun ReportCard(report: AiReport) {
    val hasV3 = report.dimensions.isNotEmpty()
    AppCard(corner = 24.dp) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val total = report.totalScore
                    val scoreText = when {
                        total != null -> "体检总分 ${fmt1(total)} · ${report.grade ?: scoreGrade(total)}"
                        report.healthScore != null -> "健康分 ${report.healthScore} · ${gradeLabel(report.healthScore)}"
                        else -> "组合体检 —"
                    }
                    Text(
                        text = scoreText,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "报告时间 ${formatAiTime(report.createdAt)} · 已脱敏",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextSecondary,
                    )
                }

            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = DividerColor)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = GlassIcons.Sparkle,
                    contentDescription = null,
                    tint = PrimaryBlue,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("一句话结论", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PrimaryBlue)
            }
            Spacer(Modifier.height(6.dp))
            Text(report.headline, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary, lineHeight = 26.sp)

            if (hasV3) {
                ReportSectionTitle("一、组合概览")
                Text(
                    text = report.overview.ifBlank { report.summary },
                    fontSize = 14.sp,
                    color = TextSecondary,
                    lineHeight = 22.sp,
                )

                ReportSectionTitle("二、七维诊断")
                report.dimensions.forEach { dim -> DimensionBlock(dim) }

                ReportSectionTitle("三、评分卡")
                ScorecardHeader()
                report.dimensions.forEach { dim -> ScorecardRow(dim) }

                if (report.riskList.isNotEmpty()) {
                    ReportSectionTitle("四、风险清单")
                    listOf(
                        "immediate" to "立即处理",
                        "month" to "30天内",
                        "quarter" to "下一季度",
                    ).forEach { (key, label) ->
                        val items = report.riskList.filter { it.priority == key }
                        if (items.isNotEmpty()) {
                            PriorityLabel(label, key)
                            items.forEachIndexed { index, item -> RiskItemBlock(index + 1, item) }
                        }
                    }
                }

                if (report.suggestions.isNotEmpty()) {
                    ReportSectionTitle("五、优化建议")
                    var idx = 0
                    listOf(
                        "now" to "立即可做",
                        "step" to "逐步调整",
                        "later" to "长期机制",
                    ).forEach { (key, label) ->
                        val items = report.suggestions.filter { (it.stage ?: "step") == key }
                        if (items.isNotEmpty()) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PrimaryBlue,
                                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                            )
                            items.forEach { s ->
                                idx += 1
                                SuggestionRow(idx, s)
                            }
                        }
                    }
                }

                if (report.watch.isNotEmpty()) {
                    ReportSectionTitle("继续观察")
                    report.watch.forEach { item -> BulletLine(item) }
                }

                if (report.infoGaps.isNotEmpty()) {
                    ReportSectionTitle("信息缺口")
                    Text(
                        text = "补充以下数据可提高诊断精度：",
                        fontSize = 12.sp,
                        color = TextTertiary,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    report.infoGaps.forEach { item -> BulletLine(item) }
                }
            } else {
                if (report.summary.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(report.summary, fontSize = 14.sp, color = TextSecondary, lineHeight = 22.sp)
                }
                if (report.risks.isNotEmpty()) {
                    ReportSectionTitle("主要风险")
                    report.risks.forEach { risk -> RiskRow(risk) }
                }
                if (report.suggestions.isNotEmpty()) {
                    ReportSectionTitle("调整思路")
                    report.suggestions.forEachIndexed { index, suggestion -> SuggestionRow(index + 1, suggestion) }
                }
                if (report.watch.isNotEmpty()) {
                    ReportSectionTitle("继续观察")
                    report.watch.forEach { item -> BulletLine(item) }
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = DividerColor)
            Spacer(Modifier.height(10.dp))
            Text(report.disclaimer, fontSize = 11.sp, color = TextTertiary, lineHeight = 17.sp)
        }
    }
}

private fun fmt1(v: Double): String = String.format(Locale.CHINA, "%.1f", v)

private fun scoreGrade(total: Double): String = when {
    total >= 80.0 -> "健康"
    total >= 60.0 -> "亚健康"
    else -> "高风险"
}

@Composable
private fun BulletLine(text: String) {
    Text(
        text = "· $text",
        fontSize = 13.sp,
        color = TextSecondary,
        lineHeight = 21.sp,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}

@Composable
private fun DimensionBlock(dim: AiDimension) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(dim.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, modifier = Modifier.weight(1f))
            Text(
                text = "${fmt1(dim.score)} 分 · 权重 ${(dim.weight * 100).roundToInt()}%",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (dim.score < 60.0) ErrorRed else if (dim.score < 80.0) WarningYellow else PrimaryBlue,
            )
        }
        if (dim.status.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text("现状：${dim.status}", fontSize = 13.sp, color = TextSecondary, lineHeight = 20.sp)
        }
        if (dim.problems.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text("问题：${dim.problems}", fontSize = 13.sp, color = TextSecondary, lineHeight = 20.sp)
        }
        if (dim.basis.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text("依据：${dim.basis}", fontSize = 12.sp, color = TextTertiary, lineHeight = 19.sp)
        }
        if (dim.infoGap.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text("缺口：${dim.infoGap}", fontSize = 12.sp, color = WarningYellow, lineHeight = 19.sp)
        }
    }
}

@Composable
private fun ScorecardHeader() {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Text("维度", fontSize = 11.sp, color = TextTertiary, modifier = Modifier.weight(2.2f))
        Text("得分", fontSize = 11.sp, color = TextTertiary, modifier = Modifier.weight(0.9f), textAlign = TextAlign.End)
        Text("权重", fontSize = 11.sp, color = TextTertiary, modifier = Modifier.weight(0.9f), textAlign = TextAlign.End)
        Text("加权", fontSize = 11.sp, color = TextTertiary, modifier = Modifier.weight(0.9f), textAlign = TextAlign.End)
    }
}

@Composable
private fun ScorecardRow(dim: AiDimension) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(dim.name, fontSize = 12.sp, color = TextSecondary, modifier = Modifier.weight(2.2f))
        Text(fmt1(dim.score), fontSize = 12.sp, color = TextPrimary, modifier = Modifier.weight(0.9f), textAlign = TextAlign.End)
        Text("${(dim.weight * 100).roundToInt()}%", fontSize = 12.sp, color = TextSecondary, modifier = Modifier.weight(0.9f), textAlign = TextAlign.End)
        Text(fmt1(dim.weighted), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, modifier = Modifier.weight(0.9f), textAlign = TextAlign.End)
    }
}

@Composable
private fun PriorityLabel(label: String, key: String) {
    val color = when (key) {
        "immediate" -> ErrorRed
        "month" -> WarningYellow
        else -> PrimaryBlue
    }
    Text(
        text = label,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
    )
}

@Composable
private fun RiskItemBlock(index: Int, item: AiRiskItem) {
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Text("$index. ${item.risk}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        if (item.impact.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text("影响：${item.impact}", fontSize = 13.sp, color = TextSecondary, lineHeight = 20.sp)
        }
        if (item.trigger.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text("触发条件：${item.trigger}", fontSize = 12.sp, color = TextTertiary, lineHeight = 19.sp)
        }
    }
}

@Composable
private fun ReportSectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = TextPrimary,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
    )
}

@Composable
private fun RiskRow(risk: AiRisk) {
    val dotColor = when (risk.level) {
        "red" -> ErrorRed
        "yellow" -> WarningYellow
        else -> TextTertiary
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape).background(dotColor))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            if (risk.title.isNotBlank()) {
                Text(risk.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            }
            if (risk.detail.isNotBlank()) {
                Text(risk.detail, fontSize = 13.sp, color = TextSecondary, lineHeight = 20.sp)
            }
        }
    }
}

@Composable
private fun SuggestionRow(index: Int, suggestion: AiSuggestion) {
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier.padding(top = 1.dp).size(20.dp).clip(CircleShape).background(IconSoftBg),
            contentAlignment = Alignment.Center,
        ) {
            Text("$index", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = PrimaryBlue)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(suggestion.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            if (suggestion.detail.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(suggestion.detail, fontSize = 13.sp, color = TextSecondary, lineHeight = 20.sp)
            }
        }
    }
}

@Composable
private fun ReportActions(
    remaining: Int,
    unlimited: Boolean,
    generating: Boolean,
    onRegenerate: () -> Unit,
    onCopy: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onRegenerate,
            enabled = !generating && (unlimited || remaining > 0),
            modifier = Modifier.weight(1f).height(46.dp),
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(
                containerColor = ChipDark,
                contentColor = OnChipDark,
                disabledContainerColor = ChipLightBg,
                disabledContentColor = TextTertiary,
            ),
        ) {
            Text(
                text = when {
                    unlimited -> "重新生成"
                    remaining > 0 -> "重新生成（今日剩 $remaining 次）"
                    else -> "今日次数已用完"
                },
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        OutlinedButton(
            onClick = onCopy,
            modifier = Modifier.height(46.dp),
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, CardBorder),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
        ) {
            Text("复制全文", fontSize = 14.sp)
        }
    }
}

private fun gradeLabel(score: Int): String = when {
    score >= 85 -> "A 优秀"
    score >= 70 -> "B 良好"
    score >= 55 -> "C 一般"
    else -> "D 需关注"
}

private val AI_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

private fun formatAiTime(instant: Instant?): String = instant?.let { AI_TIME_FMT.format(it) } ?: "—"

private fun AiReport.toCopyText(): String = buildString {
    appendLine(headline)
    appendLine("报告时间：${formatAiTime(createdAt)}")
    if (totalScore != null) appendLine("总分：${fmt1(totalScore)} · ${grade ?: scoreGrade(totalScore)}")
    appendLine()
    if (dimensions.isNotEmpty()) {
        appendLine("【组合概览】")
        appendLine(overview.ifBlank { summary })
        appendLine()
        appendLine("【七维诊断】")
        dimensions.forEach { d ->
            appendLine("${d.name}：${fmt1(d.score)} 分（权重 ${(d.weight * 100).roundToInt()}%）")
            if (d.status.isNotBlank()) appendLine("  现状：${d.status}")
            if (d.problems.isNotBlank()) appendLine("  问题：${d.problems}")
            if (d.basis.isNotBlank()) appendLine("  依据：${d.basis}")
            if (d.infoGap.isNotBlank()) appendLine("  缺口：${d.infoGap}")
        }
        appendLine()
        if (riskList.isNotEmpty()) {
            appendLine("【风险清单】")
            listOf("immediate" to "立即处理", "month" to "30天内", "quarter" to "下一季度").forEach { (key, label) ->
                val items = riskList.filter { it.priority == key }
                if (items.isNotEmpty()) {
                    appendLine("$label：")
                    items.forEachIndexed { i, r ->
                        appendLine("${i + 1}. ${r.risk}｜影响：${r.impact}｜触发条件：${r.trigger}")
                    }
                }
            }
            appendLine()
        }
        if (suggestions.isNotEmpty()) {
            appendLine("【优化建议】")
            listOf("now" to "立即可做", "step" to "逐步调整", "later" to "长期机制").forEach { (key, label) ->
                val items = suggestions.filter { (it.stage ?: "step") == key }
                if (items.isNotEmpty()) {
                    appendLine("$label：")
                    items.forEachIndexed { i, s -> appendLine("${i + 1}. ${s.title}：${s.detail}") }
                }
            }
            appendLine()
        }
        if (watch.isNotEmpty()) {
            appendLine("【继续观察】")
            watch.forEach { appendLine("· $it") }
            appendLine()
        }
        if (infoGaps.isNotEmpty()) {
            appendLine("【信息缺口】")
            infoGaps.forEach { appendLine("· $it") }
            appendLine()
        }
    } else {
        if (summary.isNotBlank()) {
            appendLine(summary)
            appendLine()
        }
        if (risks.isNotEmpty()) {
            appendLine("【主要风险】")
            risks.forEachIndexed { i, r -> appendLine("${i + 1}. ${r.title}：${r.detail}") }
            appendLine()
        }
        if (suggestions.isNotEmpty()) {
            appendLine("【调整思路】")
            suggestions.forEachIndexed { i, s -> appendLine("${i + 1}. ${s.title}：${s.detail}") }
            appendLine()
        }
        if (watch.isNotEmpty()) {
            appendLine("【继续观察】")
            watch.forEach { appendLine("· $it") }
            appendLine()
        }
    }
    appendLine(disclaimer)
}
