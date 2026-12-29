package com.pfapp.portfolio.feature.cashbook

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.format.parsePositiveDecimal
import com.pfapp.portfolio.core.format.sanitizeDecimalInput
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.ChipSelectedBg
import com.pfapp.portfolio.core.ui.theme.ChipSelectedBorder
import com.pfapp.portfolio.core.ui.theme.LocalAppColors
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.data.local.portfolio.CashbookCalc
import com.pfapp.portfolio.domain.repository.CashAccount
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 「记一笔」收支面板（收支页底部 CTA 打开）。
 *
 * 与投资「记一笔」同构但更轻：金额是主角，分类点两下就选完；
 * 现金联动结果在提交前就写清楚（「¥12,345 → ¥12,217」），默认从选中的银行卡扣款，选「只记账」则不动资产。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CashTxSheet(
    editing: CashbookCalc.Tx?,
    cashItems: List<CashAccount>,
    saving: Boolean,
    allRows: List<CashbookCalc.Tx>,
    /** 上次记账用过的现金条目 id（设置里记着），打开面板时优先选中 */
    lastCashItemId: String? = null,
    onDismiss: () -> Unit,
    onSubmit: (
        direction: String,
        amount: BigDecimal,
        category: String,
        date: LocalDate,
        note: String?,
        cashItemId: String?,
        tag: String,
    ) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val initDirection = editing?.direction ?: CashbookCalc.DIRECTION_EXPENSE
    var direction by remember { mutableStateOf(initDirection) }
    var amountText by remember {
        val initAmount = editing?.amount
        mutableStateOf(initAmount?.takeIf { it.signum() > 0 }?.stripTrailingZeros()?.toPlainString() ?: "")
    }
    var category by remember {
        // 老数据兼容：v1.42.1 及以前的收入「其他」按新分类「其他收入」选中
        mutableStateOf(
            CashbookCalc.canonicalCategory(
                initDirection,
                editing?.category ?: CashbookCalc.defaultCategory(initDirection),
            ),
        )
    }
    var date by remember { mutableStateOf(editing?.date ?: LocalDate.now()) }
    var note by remember { mutableStateOf(editing?.note.orEmpty()) }
    // 支出归属：自己（默认）/ 家庭；编辑老记录时原样带出，收入不参与归属
    var tag by remember {
        mutableStateOf(
            if (editing?.direction == CashbookCalc.DIRECTION_EXPENSE) {
                CashbookCalc.canonicalTag(editing.tag)
            } else {
                CashbookCalc.TAG_SELF
            },
        )
    }
    // 扣款账户：默认联动现金，优先上次用过的卡；null = 只记账（不动资产）
    var cashItemId by remember {
        mutableStateOf(
            when {
                editing != null -> editing.cashItemId?.takeIf { id -> cashItems.any { it.id == id } }
                else -> CashbookCalc.pickCashItemId(
                    availableIds = cashItems.map { it.id },
                    rememberedId = lastCashItemId,
                    editingId = null,
                )
            },
        )
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var noteEditing by remember { mutableStateOf(false) }
    var duplicate by remember { mutableStateOf<CashbookCalc.Tx?>(null) }

    val amount = parsePositiveDecimal(amountText)
    val canSubmit = amount != null && !saving
    val selectedCash = cashItems.firstOrNull { it.id == cashItemId }

    fun switchDirection(dir: String) {
        direction = dir
        // 换方向后分类若不在新方向的列表里，回到该方向的第一个分类
        if (!CashbookCalc.categories(dir).contains(category)) category = CashbookCalc.defaultCategory(dir)
        // 归属只对支出有意义：切到收入时归零为「自己」
        if (dir == CashbookCalc.DIRECTION_INCOME) tag = CashbookCalc.TAG_SELF
    }

    fun performSubmit() {
        val v = amount ?: return
        val finalTag = if (direction == CashbookCalc.DIRECTION_INCOME) {
            CashbookCalc.TAG_SELF
        } else {
            CashbookCalc.canonicalTag(tag)
        }
        onSubmit(
            direction,
            v,
            category,
            date,
            note.trim().takeIf { it.isNotEmpty() },
            if (cashItemId != null && cashItems.any { it.id == cashItemId }) cashItemId else null,
            finalTag,
        )
    }

    fun trySubmit() {
        val v = amount ?: return
        val dup = CashbookCalc.duplicateOf(
            txs = allRows,
            date = date,
            direction = direction,
            category = category,
            amount = v,
            excludeId = editing?.id,
        )
        if (dup != null) duplicate = dup else performSubmit()
    }

    if (showDatePicker) {
        val todayEndMillis = LocalDate.now().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() - 1
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= todayEndMillis
            },
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let {
                        date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("取消") } },
        ) {
            DatePicker(state = pickerState)
        }
    }

    duplicate?.let { dup ->
        AlertDialog(
            onDismissRequest = { duplicate = null },
            title = { Text("疑似重复记录") },
            text = {
                Text(
                    "${dup.date} 已经有一笔 ${CashbookCalc.directionLabel(dup.direction)} · ${dup.category} · " +
                        MoneyFormatter.formatWithSymbol(dup.amount, "CNY") + "，确定要再记一笔吗？",
                    fontSize = 13.sp,
                    color = TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    duplicate = null
                    performSubmit()
                }) { Text("仍要记录") }
            },
            dismissButton = {
                TextButton(onClick = { duplicate = null }) { Text("返回检查") }
            },
        )
    }

    val scrollState = rememberScrollState()
    // 分类 4 列 × 2 行一页：支出 16 类分 2 页左右滑，收入 8 类 1 页
    val cats = remember(direction) { CashbookCalc.categories(direction) }
    val catPages = remember(cats) { cats.chunked(8) }
    val initialCatPage = remember { catPages.indexOfFirst { category in it }.coerceAtLeast(0) }
    val pagerState = rememberPagerState(initialPage = initialCatPage, pageCount = { catPages.size })
    var pagerDirection by remember { mutableStateOf(direction) }
    // 切换支出 / 收入时回到顶部、分类回到第一页；首帧保留编辑分类所在页
    LaunchedEffect(direction) {
        if (direction != pagerDirection) {
            pagerDirection = direction
            scrollState.scrollTo(0)
            pagerState.scrollToPage(0)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PageBg,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = null,
    ) {
        // 固定面板高度只能加在内容 Column 上（加在 ModalBottomSheet 的 modifier 上会让面板顶到屏幕最上面、不贴底）：
        // 支出 / 收入两个方向外框一致，不随分类多少上下跳
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.72f)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Box(
                Modifier
                    .padding(top = 8.dp)
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .background(TextTertiary, RoundedCornerShape(50)),
            )
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (editing == null) "记一笔" else "编辑收支",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                    )
                }
                Box(
                    Modifier.size(26.dp).background(ChipLightBg, CircleShape).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✕", fontSize = 12.sp, color = TextSecondary)
                }
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 16.dp),
            ) {
                // 支出 / 收入
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(ChipLightBg, RoundedCornerShape(50))
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    CashbookCalc.DIRECTIONS.forEach { dir ->
                        val selected = dir == direction
                        Box(
                            Modifier
                                .weight(1f)
                                .height(30.dp)
                                .background(
                                    if (selected) ChipSelectedBg else androidx.compose.ui.graphics.Color.Transparent,
                                    RoundedCornerShape(50),
                                )
                                .then(
                                    if (selected) {
                                        Modifier.border(0.5.dp, ChipSelectedBorder, RoundedCornerShape(50))
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable { switchDirection(dir) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = CashbookCalc.directionLabel(dir),
                                fontSize = 12.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) TextPrimary else TextSecondary,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // 金额
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("¥", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                    Spacer(Modifier.width(4.dp))
                    Box(Modifier.weight(1f)) {
                        if (amountText.isEmpty()) {
                            Text("0.00", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = TextTertiary)
                        }
                        BasicTextField(
                            value = amountText,
                            onValueChange = { amountText = sanitizeDecimalInput(it) },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary,
                            ),
                            cursorBrush = SolidColor(TextPrimary),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                // 联动结果预告：提交前就把「扣完是多少」写清楚
                val preview = if (selectedCash != null && amount != null) {
                    val delta = if (direction == CashbookCalc.DIRECTION_INCOME) amount else amount.negate()
                    val after = selectedCash.balance.add(delta)
                    (if (direction == CashbookCalc.DIRECTION_INCOME) "入账到「${selectedCash.name}」"
                    else "从「${selectedCash.name}」扣款") + " · " +
                        MoneyFormatter.formatWithSymbol(selectedCash.balance, selectedCash.currency) + " → " +
                        MoneyFormatter.formatWithSymbol(after, selectedCash.currency)
                } else if (cashItems.isEmpty()) {
                    "暂无现金条目，这笔只记账"
                } else {
                    "只记账，不动家庭资产"
                }
                Text(
                    text = preview,
                    fontSize = 11.5.sp,
                    color = TextTertiary,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                )

                // 分类：4 列 × 2 行一页的图标网格，只占两行高；放不下的类别左右滑（支出 16 类 = 2 页，收入 8 类 = 1 页）
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxWidth(),
                    pageSpacing = 16.dp,
                ) { pageIndex ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        catPages[pageIndex].chunked(4).forEach { rowCats ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                rowCats.forEach { cat ->
                                    CashCategoryCell(
                                        category = cat,
                                        selected = cat == category,
                                        onClick = { category = cat },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(4 - rowCats.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                if (catPages.size > 1) {
                    // 页码小点：提示还有下一页，当前页拉长成短条
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(catPages.size) { index ->
                            val selected = pagerState.currentPage == index
                            Box(
                                Modifier
                                    .padding(horizontal = 3.dp)
                                    .size(width = if (selected) 14.dp else 5.dp, height = 5.dp)
                                    .background(
                                        if (selected) TextPrimary else TextTertiary.copy(alpha = 0.4f),
                                        RoundedCornerShape(50),
                                    ),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))

                // 这笔算谁的：只有支出需要标归属（自己 / 家庭），收入不显示
                if (direction == CashbookCalc.DIRECTION_EXPENSE) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(ChipLightBg, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("这笔算谁的", fontSize = 13.sp, color = TextSecondary, modifier = Modifier.weight(1f))
                            Row(
                                Modifier
                                    .background(
                                        LocalAppColors.current.textPrimary.copy(alpha = 0.05f),
                                        RoundedCornerShape(50),
                                    )
                                    .padding(2.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                CashbookCalc.TAGS.forEach { option ->
                                    val selected = CashbookCalc.canonicalTag(tag) == option
                                    Box(
                                        Modifier
                                            .width(52.dp)
                                            .height(26.dp)
                                            .background(
                                                if (selected) ChipSelectedBg else androidx.compose.ui.graphics.Color.Transparent,
                                                RoundedCornerShape(50),
                                            )
                                            .then(
                                                if (selected) {
                                                    Modifier.border(0.5.dp, ChipSelectedBorder, RoundedCornerShape(50))
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .clickable { tag = option },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = CashbookCalc.tagLabel(option),
                                            fontSize = 12.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (selected) TextPrimary else TextSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                // 日期
                SheetField(label = "日期", hint = "点选", onClick = { showDatePicker = true }) {
                    Text(date.toString(), fontSize = 13.5.sp, color = TextPrimary)
                }
                Spacer(Modifier.height(8.dp))

                // 备注
                SheetField(
                    label = "备注",
                    hint = if (note.isEmpty()) "可选，最多 ${CashbookCalc.NOTE_MAX} 字" else "修改",
                    onClick = { noteEditing = true },
                ) {
                    if (note.isNotEmpty()) {
                        Text(note, fontSize = 13.5.sp, color = TextPrimary, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(8.dp))

                // 扣款银行卡（始终走资产联动）：一行多张卡 + 首项「只记账」= 这笔不动资产
                if (cashItems.isEmpty()) {
                    Text(
                        text = "资产页还没有现金条目，这笔只记账",
                        fontSize = 11.5.sp,
                        color = TextTertiary,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                } else {
                    // null 代表「只记账」，其余是各张现金卡
                    val options: List<Pair<String?, String>> =
                        listOf<Pair<String?, String>>(null to "只记账") + cashItems.map { it.id to it.name }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        options.chunked(4).forEach { rowItems ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowItems.forEach { (id, name) ->
                                    val selected = id == cashItemId
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .height(32.dp)
                                            .background(
                                                if (selected) ChipSelectedBg else ChipLightBg,
                                                RoundedCornerShape(50),
                                            )
                                            .then(
                                                if (selected) {
                                                    Modifier.border(0.5.dp, ChipSelectedBorder, RoundedCornerShape(50))
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .clickable { cashItemId = id },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = name,
                                            fontSize = 11.5.sp,
                                            color = if (selected) TextPrimary else TextSecondary,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
            }

            // 保存固定在面板底部，不随分类区滚动：支出分类多时也不用下滑就能点保存
            Box(
                Modifier
                    .padding(horizontal = 16.dp)
                    .padding(top = 10.dp)
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(if (canSubmit) ChipDark else ChipLightBg, RoundedCornerShape(50))
                    .clickable(enabled = canSubmit) { trySubmit() },
                contentAlignment = Alignment.Center,
            ) {
                if (saving) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = OnChipDark, strokeWidth = 2.dp)
                } else {
                    Text(
                        text = "保存",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canSubmit) OnChipDark else TextTertiary,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    // 备注编辑：点这一行弹一个小输入框（保持面板结构简单，不额外做二级面板）
    if (noteEditing) {
        NoteDialog(
            initial = note,
            onDismiss = { noteEditing = false },
            onConfirm = {
                note = it.take(CashbookCalc.NOTE_MAX)
                noteEditing = false
            },
        )
    }
}

/**
 * 分类网格的一格：40dp 圆形软底 + 20dp 线稿图标 + 10.5sp 标签。
 * 未选中是软底灰图标；选中是实心圆（浅色墨黑 / 深色深蓝灰，都走主题 token）+ 反色图标 + 标签加粗。
 */
@Composable
private fun CashCategoryCell(
    category: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.clickable(onClick = onClick).padding(vertical = 1.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val accent = CashCategoryIcons.color(category)
        Box(
            Modifier
                .size(40.dp)
                .background(if (selected) ChipDark else CashCategoryIcons.softBg(accent), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = CashCategoryIcons.of(category),
                contentDescription = category,
                tint = if (selected) OnChipDark else accent,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = category,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) TextPrimary else TextSecondary,
            maxLines = 1,
        )
    }
}

/** 备注输入小弹窗（不额外开二级面板，保持「记一笔」一步内完成）。 */
@Composable
private fun NoteDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("备注") },
        text = {
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(CashbookCalc.NOTE_MAX) },
                singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, color = TextPrimary),
                cursorBrush = SolidColor(TextPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ChipLightBg, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 面板里的一行「标签 + 内容」，点整行触发 [onClick]。 */
@Composable
private fun SheetField(
    label: String,
    hint: String,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(ChipLightBg, RoundedCornerShape(12.dp))
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = TextSecondary)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { content() }
        if (hint.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(hint, fontSize = 11.sp, color = TextTertiary)
        }
    }
}