package com.pfapp.portfolio.feature.cashbook

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.AppSnackbarHost
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.DownGreen
import com.pfapp.portfolio.core.ui.theme.LocalAppColors
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.data.local.portfolio.CashbookCalc
import com.pfapp.portfolio.data.local.portfolio.CashbookCsv
import com.pfapp.portfolio.domain.repository.CashbookRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 月报 VM：月份由导航参数带入，只读，不参与编辑。 */
@HiltViewModel
class CashbookReportViewModel @Inject constructor(
    private val repository: CashbookRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val year: Int = savedStateHandle.get<String>("year")?.toIntOrNull() ?: LocalDate.now().year
    val month: Int = savedStateHandle.get<String>("month")?.toIntOrNull() ?: LocalDate.now().monthValue

    private val _report = MutableStateFlow<CashbookCalc.MonthReport?>(null)
    val report: StateFlow<CashbookCalc.MonthReport?> = _report.asStateFlow()

    private val _rows = MutableStateFlow<List<CashbookCalc.Tx>>(emptyList())
    val rows: StateFlow<List<CashbookCalc.Tx>> = _rows.asStateFlow()

    private val _ownership = MutableStateFlow(CashbookCalc.OwnershipSummary())
    val ownership: StateFlow<CashbookCalc.OwnershipSummary> = _ownership.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            val txs = runCatching { repository.transactions() }.getOrDefault(emptyList())
            val cash = runCatching { repository.cashItems() }.getOrDefault(emptyList())
            val kinshipIds = cash.filter { it.isKinship }.map { it.id }.toSet()
            _rows.value = CashbookCalc.monthRows(txs, year, month)
            _report.value = CashbookCalc.report(txs, year, month)
            _ownership.value = CashbookCalc.ownership(txs, year, month, kinshipIds)
        }
    }
}

/**
 * 月报（从收支页右上「月报」进入）：本月收支三栏 + 与上月对比 + 支出/收入分类排行 + 导出 CSV。
 * 只统计日常收支，投资流水不在这里。
 */
@Composable
fun CashbookReportScreen(
    onBack: () -> Unit,
    vm: CashbookReportViewModel = hiltViewModel(),
) {
    val report by vm.report.collectAsStateWithLifecycle()
    val rows by vm.rows.collectAsStateWithLifecycle()
    val ownership by vm.ownership.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<Pair<String, String>?>(null) }

    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val payload = pending
        pending = null
        if (uri == null || payload == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(payload.second.toByteArray(Charsets.UTF_8)) }
                ?: error("打不开这个位置")
        }.isSuccess
        scope.launch {
            snackbarHostState.showSnackbar(if (ok) "已导出 ${payload.first}" else "导出失败，换个位置再试")
        }
    }

    Scaffold(
        snackbarHost = { AppSnackbarHost(snackbarHostState) },
        containerColor = Color.Transparent,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(start = 8.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "‹",
                    fontSize = 22.sp,
                    color = TextPrimary,
                    modifier = Modifier
                        .width(40.dp)
                        .background(Color.Transparent)
                        .padding(start = 12.dp)
                        .clickableText(onBack),
                )
                Text("月报", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                Text(
                    text = "导出 CSV",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextSecondary,
                    modifier = Modifier
                        .clickableText {
                            val r = report ?: return@clickableText
                            val content = CashbookCsv.build(rows, r.summary)
                            val name = CashbookCsv.fileName(r.summary.year, r.summary.month)
                            pending = name to content
                            saveCsv.launch(name)
                        }
                        .padding(vertical = 6.dp),
                )
            }

            val r = report
            if (r == null) return@Column

            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "month") {
                    Text(
                        r.summary.label,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        textAlign = TextAlign.Center,
                    )
                }
                item(key = "summary") {
                    AppCard(contentPadding = 14.dp) {
                        Column {
                            Row(verticalAlignment = Alignment.Top) {
                                ReportMetric("收入", r.summary.income, DownGreen, Modifier.weight(1f))
                                ReportMetric("支出", r.summary.expense, TextPrimary, Modifier.weight(1f))
                                ReportMetric("结余", r.summary.balance, TextPrimary, Modifier.weight(1f))
                            }
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp)
                                    .height(0.6.dp)
                                    .background(DividerColor),
                            )
                            Text(
                                text = momLine(r),
                                fontSize = 11.sp,
                                color = TextTertiary,
                            )
                        }
                    }
                }
                item(key = "ownership") {
                    OwnershipCard(
                        ownership = ownership,
                        // 「家庭公共开销里买菜占多少」：只统计归家庭且分类是买菜的支出
                        groceryTotal = rows
                            .filter {
                                !it.isIncome &&
                                    CashbookCalc.canonicalTag(it.tag) == CashbookCalc.TAG_FAMILY &&
                                    CashbookCalc.canonicalCategory(it.direction, it.category) == "买菜"
                            }
                            .fold(BigDecimal.ZERO) { acc, tx -> acc.add(tx.amount) },
                    )
                }
                item(key = "expense_rank") {
                    RankCard("支出构成", r.expenseRank, emptyText = "这个月没有支出")
                }
                item(key = "income_rank") {
                    RankCard("收入构成", r.incomeRank, emptyText = "这个月没有收入")
                }
                item(key = "footnote") {
                    Text(
                        text = "只统计日常收支；买卖、分红、手续费仍记在「流水」里，不计入本期收支。",
                        fontSize = 11.sp,
                        color = TextTertiary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

private fun momLine(r: CashbookCalc.MonthReport): String {
    fun fmt(v: BigDecimal?): String = when {
        v == null -> "上月为 0，无法算环比"
        else -> (if (v.signum() > 0) "+" else "") + v.toPlainString() + "%"
    }
    val expenseDiff = r.summary.expense.subtract(r.previous.expense)
    val incomeDiff = r.summary.income.subtract(r.previous.income)
    return "较上月：支出 " + (if (expenseDiff.signum() >= 0) "+" else "−") +
        MoneyFormatter.formatAmountInt(expenseDiff.abs()) + "（" + fmt(r.expenseMom) + "）· 收入 " +
        (if (incomeDiff.signum() >= 0) "+" else "−") + MoneyFormatter.formatAmountInt(incomeDiff.abs()) +
        "（" + fmt(r.incomeMom) + "）"
}

@Composable
private fun ReportMetric(label: String, value: BigDecimal, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, fontSize = 11.sp, color = TextTertiary)
        Text(
            MoneyFormatter.formatAmountInt(value),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun RankCard(title: String, stats: List<CashbookCalc.CategoryStat>, emptyText: String) {
    AppCard(contentPadding = 12.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                Text("${stats.size} 类", fontSize = 11.5.sp, color = TextTertiary)
            }
            if (stats.isEmpty()) {
                Text(
                    emptyText,
                    fontSize = 12.sp,
                    color = TextTertiary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                )
            } else {
                Spacer(Modifier.height(4.dp))
                stats.forEach { stat ->
                    Row(
                        Modifier.fillMaxWidth().height(32.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stat.category, fontSize = 12.5.sp, color = TextPrimary, modifier = Modifier.width(58.dp))
                        Box(
                            Modifier.weight(1f).height(6.dp).background(ChipLightBg, RoundedCornerShape(50)),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth((stat.ratio / 100f).coerceIn(0f, 1f))
                                    .fillMaxHeight()
                                    .background(
                                        LocalAppColors.current.textPrimary.copy(alpha = 0.34f),
                                        RoundedCornerShape(50),
                                    ),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "${stat.ratio}%",
                            fontSize = 11.sp,
                            color = TextTertiary,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(30.dp),
                        )
                        Text(
                            MoneyFormatter.formatAmountInt(stat.amount),
                            fontSize = 12.5.sp,
                            color = TextPrimary,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(58.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 月报「支出归属」卡：自己 / 家庭两行（占比条 + 金额），自己下方小字单列「其中亲情卡」。
 * 口径：亲情卡小计只算归「自己」且联动了亲情卡现金条目的支出。
 */
@Composable
private fun OwnershipCard(ownership: CashbookCalc.OwnershipSummary, groceryTotal: BigDecimal) {
    AppCard(contentPadding = 12.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("支出归属", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                Text(
                    "共 " + MoneyFormatter.formatAmountInt(ownership.total),
                    fontSize = 11.5.sp,
                    color = TextTertiary,
                )
            }
            if (ownership.isEmpty) {
                Text(
                    "这个月没有支出",
                    fontSize = 12.sp,
                    color = TextTertiary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                )
            } else {
                Spacer(Modifier.height(4.dp))
                OwnershipRow(
                    label = "自己",
                    amount = ownership.self,
                    ratio = ownership.ratioOf(ownership.self),
                )
                if (ownership.kinshipCount > 0) {
                    Text(
                        text = "其中亲情卡 ¥" + MoneyFormatter.formatAmountInt(ownership.kinship) +
                            "（${ownership.kinshipCount} 笔）",
                        fontSize = 11.sp,
                        color = TextTertiary,
                        modifier = Modifier.padding(start = 62.dp, bottom = 3.dp),
                    )
                }
                OwnershipRow(
                    label = "家庭",
                    amount = ownership.family,
                    ratio = ownership.ratioOf(ownership.family),
                )
                val grocery = if (groceryTotal.signum() > 0) {
                    "（其中买菜 ¥" + MoneyFormatter.formatAmountInt(groceryTotal) + "）"
                } else {
                    ""
                }
                Text(
                    text = "家庭＝公共开销$grocery；亲情卡支出算「自己」",
                    fontSize = 11.sp,
                    color = TextTertiary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun OwnershipRow(label: String, amount: BigDecimal, ratio: Int) {
    Row(
        Modifier.fillMaxWidth().height(32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.5.sp, color = TextPrimary, modifier = Modifier.width(58.dp))
        Box(
            Modifier.weight(1f).height(6.dp).background(ChipLightBg, RoundedCornerShape(50)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth((ratio / 100f).coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(
                        LocalAppColors.current.textPrimary.copy(alpha = 0.34f),
                        RoundedCornerShape(50),
                    ),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            "${ratio}%",
            fontSize = 11.sp,
            color = TextTertiary,
            textAlign = TextAlign.End,
            modifier = Modifier.width(30.dp),
        )
        Text(
            MoneyFormatter.formatAmountInt(amount),
            fontSize = 12.5.sp,
            color = TextPrimary,
            textAlign = TextAlign.End,
            modifier = Modifier.width(58.dp),
        )
    }
}

/** 极简可点文字（避免到处拼 clickable + indication）。 */
private fun Modifier.clickableText(onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)