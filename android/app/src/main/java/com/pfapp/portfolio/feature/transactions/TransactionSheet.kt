package com.pfapp.portfolio.feature.transactions

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.format.parsePositiveDecimal
import com.pfapp.portfolio.core.format.sanitizeDecimalInput
import com.pfapp.portfolio.core.ui.components.CompactSegmented
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.data.local.portfolio.LedgerCalc
import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.LedgerBook
import com.pfapp.portfolio.domain.model.LedgerHolding
import com.pfapp.portfolio.domain.model.TransactionDraft
import com.pfapp.portfolio.domain.model.TransactionRecord
import kotlinx.coroutines.delay
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private val SIDE_LABELS = listOf("买入", "卖出", "分红", "费用", "拆股")
private val SIDE_KEYS = listOf(
    LedgerCalc.SIDE_BUY,
    LedgerCalc.SIDE_SELL,
    LedgerCalc.SIDE_DIVIDEND,
    LedgerCalc.SIDE_FEE,
    LedgerCalc.SIDE_SPLIT,
)

/**
 * 记一笔面板（买入 / 卖出 / 分红 / 费用）。
 *
 * 与「添加条目」面板同款结构：浅灰底 + 抓手 + 18dp 白卡 + 44dp 输入行 + 深色主按钮；
 * 底部固定「结算后」预览，让用户在保存前就看到这笔会怎么改数量 / 成本 / 已实现。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionSheet(
    /** 可选标的：当前持仓在前，已清仓的老标的在后（都可以补记流水） */
    candidates: List<LedgerHolding>,
    presetSymbolKey: String?,
    editing: TransactionRecord?,
    submitting: Boolean,
    onDismiss: () -> Unit,
    /** [meta] 只在「搜出来一支还没入过库的新标的」时有值：带上名称 / 类型 / 参考价，落库时一起写进本机标的表 */
    onSubmit: (symbolKey: String, draft: TransactionDraft, editingId: String?, meta: AssetOption?) -> Unit,
    books: Map<String, LedgerBook> = emptyMap(),
    /** 预设 side（BUY / SELL / DIVIDEND / FEE）：从持仓详情「买入 / 卖出 / 分红」直接进来时用 */
    presetSide: String? = null,
    /** 只是「先选中这个标的」，不锁定（区别 [presetSymbolKey]）：从已清仓区点进来时用 */
    initialSymbolKey: String? = null,
    /** 搜索新标的（本机目录 + 腾讯联想 + 手填兜底）；null 表示不提供搜索 */
    onSearch: (suspend (String) -> List<AssetOption>)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val initialSide = SIDE_KEYS.indexOf(presetSide).takeIf { it >= 0 }
        ?: SIDE_KEYS.indexOf(editing?.side).takeIf { it >= 0 }
        ?: 0
    val initialSymbol = editing?.symbolKey ?: presetSymbolKey ?: initialSymbolKey
        ?: candidates.firstOrNull()?.symbolKey

    var sideIndex by remember { mutableStateOf(initialSide) }
    var symbolKey by remember { mutableStateOf(initialSymbol) }
    var dateText by remember { mutableStateOf(editing?.tradeDate ?: LocalDate.now().toString()) }
    var showDatePicker by remember { mutableStateOf(false) }
    // 搜索新标的（补记历史 / 建仓一只还没持有过的标的）
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<LedgerHolding>>(emptyList()) }
    // 搜索结果里带的完整元数据（名称 / 类型 / 参考价）：选中新标的时随流水一起落库
    var searchMeta by remember { mutableStateOf<Map<String, AssetOption>>(emptyMap()) }
    var searching by remember { mutableStateOf(false) }
    var qtyText by remember {
        mutableStateOf(editing?.quantity?.takeIf { it.signum() > 0 }?.stripTrailingZeros()?.toPlainString() ?: "")
    }
    var priceText by remember {
        mutableStateOf(editing?.price?.takeIf { it.signum() > 0 }?.stripTrailingZeros()?.toPlainString() ?: "")
    }
    var amountText by remember {
        mutableStateOf(editing?.amount?.takeIf { it.signum() > 0 }?.stripTrailingZeros()?.toPlainString() ?: "")
    }
    var feeText by remember {
        mutableStateOf(editing?.fee?.takeIf { it.signum() > 0 }?.stripTrailingZeros()?.toPlainString() ?: "")
    }
    // 成交总额 ↔ 单价双向联动：券商成交单多数只有「股数 + 成交总额」，定投也按固定金额买
    var totalText by remember {
        mutableStateOf(
            editing?.let { e ->
                if (e.quantity.signum() > 0 && e.price.signum() > 0) {
                    e.quantity.multiply(e.price).stripTrailingZeros().toPlainString()
                } else {
                    ""
                }
            } ?: "",
        )
    }
    var noteText by remember { mutableStateOf(editing?.note.orEmpty()) }

    val side = SIDE_KEYS[sideIndex]
    // 可选标的 = 持仓 / 已清仓 ∩ 搜索结果（同一个标的只留一条，持仓信息优先）
    val choices = remember(candidates, searchResults) {
        val merged = LinkedHashMap<String, LedgerHolding>()
        candidates.forEach { merged[it.symbolKey] = it }
        searchResults.forEach { merged.putIfAbsent(it.symbolKey, it) }
        merged.values.toList()
    }
    val holding = choices.firstOrNull { it.symbolKey == symbolKey }

    // 搜索防抖（300ms）：锁定标的（编辑 / 从持仓详情进来）时不提供搜索
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty() || onSearch == null || presetSymbolKey != null) {
            searchResults = emptyList()
            searchMeta = emptyMap()
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(300)
        val found = runCatching { onSearch(q) }.getOrDefault(emptyList())
        searchResults = found.map { o ->
            LedgerHolding(
                symbolKey = o.symbolKey,
                symbol = o.symbol,
                name = o.name,
                quantity = BigDecimal.ZERO,
                avgCost = BigDecimal.ZERO,
                currency = o.currency,
                lastPrice = o.lastPrice,
            )
        }
        searchMeta = found.associateBy { it.symbolKey }
        searching = false
    }
    val isTrade = side == LedgerCalc.SIDE_BUY || side == LedgerCalc.SIDE_SELL
    // 拆股：数量×比例、均价÷比例，不产生现金流与已实现（这一行的 「数量」框填的是比例）
    val isSplit = side == LedgerCalc.SIDE_SPLIT
    val qty = parsePositiveDecimal(qtyText)
    val price = parsePositiveDecimal(priceText)
    val amount = parsePositiveDecimal(amountText)
    val fee = parsePositiveDecimal(feeText) ?: BigDecimal.ZERO
    val dateValid = runCatching { LocalDate.parse(dateText.trim()) }.isSuccess
    val splitRatioValid = !isSplit || (qty != null && LedgerCalc.isValidSplitRatio(qty))

    /** 改了数量 / 单价 → 总额跟着变（取 4 位有效小数，不制造一串零）。 */
    fun syncTotalFromPrice() {
        val q = parsePositiveDecimal(qtyText)
        val p = parsePositiveDecimal(priceText)
        totalText = if (q != null && p != null) {
            q.multiply(p).stripTrailingZeros().toPlainString()
        } else {
            ""
        }
    }

    /** 改了总额 → 按数量反算单价（数量还没填就只记住总额，等填了数量再算）。 */
    fun applyTotal(raw: String) {
        totalText = raw
        val t = parsePositiveDecimal(raw) ?: return
        val q = parsePositiveDecimal(qtyText) ?: return
        if (q.signum() <= 0) return
        priceText = t.divide(q, 4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    // 该标的的台账上下文：期初 + 未归档流水（升序）。没有台账（只存在于旧持仓）时退化成当前持仓。
    val book = symbolKey?.let { books[it] }
    val bookTxs = remember(book) {
        book?.txs.orEmpty().map {
            LedgerCalc.Tx(
                side = it.side,
                quantity = it.quantity,
                price = it.price,
                amount = it.amount,
                fee = it.fee,
            )
        }
    }
    // 正在编辑的那一笔在流水里的位置；-1 表示新记一笔（或这一笔不在未归档流水里）
    val editingIndex = remember(book, editing) {
        if (editing == null) -1 else book?.txs?.indexOfFirst { it.id == editing.id } ?: -1
    }
    /**
     * 编辑时把日期改掉 = 这一笔在台账里的位置也变了（流水按日期升序重放）。
     * 此时先把它从列表里摘出来，再按新日期算出插入下标，预检与预览都按「插入」而不是「按原下标替换」来算，
     * 否则表单预检会挤掉另一笔、和保存后本机重算的结果对不上。
     */
    val reinserted = editing != null && editingIndex >= 0 && dateText.trim() != editing.tradeDate
    val calcTxs = remember(bookTxs, editingIndex, reinserted) {
        if (reinserted && editingIndex in bookTxs.indices) {
            bookTxs.filterIndexed { i, _ -> i != editingIndex }
        } else {
            bookTxs
        }
    }
    val calcIndex = remember(calcTxs, editingIndex, reinserted, dateText, book) {
        when {
            reinserted -> {
                val d = dateText.trim()
                // ISO 日期字符串可直接比较；同一天插在同日流水之后，与落库时的排序（日期 + 行序）一致
                book?.txs.orEmpty()
                    .filterIndexed { i, _ -> i != editingIndex }
                    .count { it.tradeDate <= d }
            }
            editingIndex >= 0 -> editingIndex
            else -> calcTxs.size
        }
    }

    /**
     * 「这笔最多能卖多少」：不是当前持仓（当前持仓已经被这笔以及之后的流水扣过了），
     * 而是「期初 + 这一笔之前的所有流水」重放出来的数量。这样改三个月前的一笔卖出不会被误判超仓。
     */
    val availableQuantity: BigDecimal? = when {
        book != null -> LedgerCalc.availableQuantity(
            openQuantity = book.openQuantity,
            openAvgCost = book.openAvgCost,
            txs = calcTxs,
            beforeIndex = calcIndex,
        )

        else -> holding?.quantity
    }
    val tooMuchToSell = side == LedgerCalc.SIDE_SELL && qty != null &&
        availableQuantity != null && qty > availableQuantity
    // 拆股前必须真的持有：否则重放时数量为 0，拆股等于什么都没做
    val splitAllowed = !isSplit || (availableQuantity ?: BigDecimal.ZERO).signum() > 0
    val canSubmit = symbolKey != null && dateValid && !submitting && !tooMuchToSell &&
        splitRatioValid && splitAllowed && when (side) {
        LedgerCalc.SIDE_BUY, LedgerCalc.SIDE_SELL -> qty != null && price != null
        LedgerCalc.SIDE_SPLIT -> qty != null
        else -> amount != null
    }

    // 结算预览：有台账时把这一笔放进流水的正确位置整体重放（精确）；没有台账时以当前持仓为起点（近似）
    val preview = remember(side, symbolKey, qtyText, priceText, amountText, feeText, book, calcIndex, reinserted) {
        val draft = LedgerCalc.Tx(
            side = side,
            quantity = qty ?: BigDecimal.ZERO,
            price = price ?: BigDecimal.ZERO,
            amount = amount ?: BigDecimal.ZERO,
            fee = fee,
        )
        if (book != null) {
            runCatching {
                if (reinserted) {
                    LedgerCalc.previewInsert(
                        openQuantity = book.openQuantity,
                        openAvgCost = book.openAvgCost,
                        openRealized = BigDecimal.ZERO,
                        txs = calcTxs,
                        insertIndex = calcIndex,
                        draft = draft,
                    )
                } else {
                    LedgerCalc.previewAt(
                        openQuantity = book.openQuantity,
                        openAvgCost = book.openAvgCost,
                        openRealized = BigDecimal.ZERO,
                        txs = calcTxs,
                        index = calcIndex,
                        draft = draft,
                    )
                }
            }.getOrNull()
        } else if (holding != null) {
            runCatching {
                LedgerCalc.preview(
                    openQuantity = holding.quantity,
                    openAvgCost = holding.avgCost,
                    openRealized = BigDecimal.ZERO,
                    existing = emptyList(),
                    draft = draft,
                )
            }.getOrNull()
        } else {
            null
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = runCatching {
                LocalDate.parse(dateText.trim()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            }.getOrNull() ?: System.currentTimeMillis(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let {
                        dateText = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()
                    }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PageBg,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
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
                Text(
                    text = if (editing == null) "记一笔" else "编辑流水",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier.size(26.dp).background(ChipLightBg, CircleShape).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✕", fontSize = 12.sp, color = TextSecondary)
                }
            }

            Column(
                Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                CompactSegmented(
                    options = SIDE_LABELS,
                    selectedIndex = sideIndex,
                    onSelect = { sideIndex = it },
                )
                Spacer(Modifier.height(12.dp))

                SheetCardBox {
                    Column {
                        // 标的
                        if (presetSymbolKey == null) {
                            TxLabel("标的")
                            Spacer(Modifier.height(6.dp))
                            if (onSearch != null) {
                                // 搜索框：可以找新标的（手填代码也能兜底），也可以直接点下面的持仓 / 已清仓标的
                                TxField(
                                    label = "搜索",
                                    value = query,
                                    onValueChange = { query = it.take(20) },
                                    placeholder = "代码 / 名称，或手填 600519、AAPL",
                                    trailing = if (searching) "搜索中…" else null,
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                            val shown = choices.take(8)
                            if (shown.isEmpty()) {
                                Text(
                                    text = if (query.isBlank()) "还没有持仓，先在首页添加一只标的" else "没找到相关标的，可直接输入代码手填",
                                    fontSize = 12.sp,
                                    color = TextTertiary,
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    shown.forEach { h ->
                                        val selected = h.symbolKey == symbolKey
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .background(
                                                    if (selected) ChipLightBg else Color.Transparent,
                                                    RoundedCornerShape(10.dp),
                                                )
                                                .clickable { symbolKey = h.symbolKey }
                                                .padding(horizontal = 8.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "${h.symbol}  ${h.name}",
                                                fontSize = 13.sp,
                                                color = if (selected) TextPrimary else TextSecondary,
                                                maxLines = 1,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                text = when {
                                                    h.closed -> "已清仓"
                                                    h.quantity.signum() > 0 ->
                                                        "${MoneyFormatter.formatQuantity(h.quantity)} 股"
                                                    else -> "未持有"
                                                },
                                                fontSize = 12.sp,
                                                color = TextTertiary,
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                        } else {
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = holding?.let { "${it.symbol}  ${it.name}" } ?: presetSymbolKey,
                                    fontSize = 14.sp,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                )
                                if (holding != null) {
                                    Text(
                                        text = if (holding.closed) "已清仓"
                                        else "持有 ${MoneyFormatter.formatQuantity(holding.quantity)} 股",
                                        fontSize = 12.sp,
                                        color = TextTertiary,
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }

                        TxTapField(
                            label = "日期",
                            value = dateText,
                            hint = "点选",
                            onClick = { showDatePicker = true },
                        )
                        Spacer(Modifier.height(8.dp))
                        if (isSplit) {
                            // 拆股 / 送转 / 合股：只填比例（这一行的「数量」存的就是比例）
                            TxField(
                                label = "比例",
                                value = qtyText,
                                onValueChange = { qtyText = sanitizeDecimalInput(it) },
                                placeholder = "1 拆 2 填 2，2 合 1 填 0.5",
                                suffix = "×",
                                numeric = true,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "拆股只按比例改股数与成本价，市值、成本总额与已实现盈亏都不变。",
                                fontSize = 11.sp,
                                color = TextTertiary,
                            )
                        } else if (isTrade) {
                            TxField(
                                label = "数量",
                                value = qtyText,
                                onValueChange = {
                                    qtyText = sanitizeDecimalInput(it)
                                    // 数量变了，总额按「数量 × 当前单价」跟着走
                                    syncTotalFromPrice()
                                },
                                placeholder = "股数",
                                suffix = "股",
                                numeric = true,
                                // 卖出时一键填满「可卖数量」= 期初 + 这笔之前的流水，正好清仓
                                action = if (side == LedgerCalc.SIDE_SELL &&
                                    (availableQuantity ?: BigDecimal.ZERO).signum() > 0
                                ) "清仓" else null,
                                onAction = {
                                    availableQuantity?.let {
                                        qtyText = it.stripTrailingZeros().toPlainString()
                                        syncTotalFromPrice()
                                    }
                                },
                            )
                            Spacer(Modifier.height(8.dp))
                            TxField(
                                label = "价格",
                                value = priceText,
                                onValueChange = {
                                    priceText = sanitizeDecimalInput(it)
                                    syncTotalFromPrice()
                                },
                                placeholder = "成交价",
                                suffix = holding?.currency.orEmpty(),
                                numeric = true,
                                action = if (holding?.lastPrice != null) "最新价" else null,
                                onAction = {
                                    holding?.lastPrice?.let {
                                        priceText = it.stripTrailingZeros().toPlainString()
                                        syncTotalFromPrice()
                                    }
                                },
                            )
                            Spacer(Modifier.height(8.dp))
                            // 成交总额：填了它就不用再算单价（数量 × 单价 ↔ 总额，两个方向都能填）
                            TxField(
                                label = "总金额",
                                value = totalText,
                                onValueChange = { applyTotal(sanitizeDecimalInput(it)) },
                                placeholder = "可填总额自动反算单价",
                                suffix = holding?.currency.orEmpty(),
                                numeric = true,
                            )
                            Spacer(Modifier.height(8.dp))
                            TxField(
                                label = "费用",
                                value = feeText,
                                onValueChange = { feeText = sanitizeDecimalInput(it) },
                                placeholder = "可选，默认 0",
                                suffix = holding?.currency.orEmpty(),
                                numeric = true,
                            )
                        } else {
                            TxField(
                                label = if (side == LedgerCalc.SIDE_DIVIDEND) "分红金额" else "费用金额",
                                value = amountText,
                                onValueChange = { amountText = sanitizeDecimalInput(it) },
                                placeholder = "金额",
                                suffix = holding?.currency.orEmpty(),
                                numeric = true,
                            )
                            Spacer(Modifier.height(8.dp))
                            TxField(
                                label = "费用",
                                value = feeText,
                                onValueChange = { feeText = sanitizeDecimalInput(it) },
                                placeholder = "可选，默认 0",
                                suffix = holding?.currency.orEmpty(),
                                numeric = true,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        TxField(
                            label = "备注",
                            value = noteText,
                            onValueChange = { noteText = it.take(50) },
                            placeholder = "可选",
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                if (preview != null) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(ChipLightBg, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text("结算后", fontSize = 11.sp, color = TextTertiary)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = previewText(side, preview, holding?.currency ?: editing?.currency.orEmpty()),
                            fontSize = 12.5.sp,
                            color = if (tooMuchToSell) Color(0xFFD9534F) else TextSecondary,
                            lineHeight = 18.sp,
                        )
                    }
                }
                if (tooMuchToSell) {
                    // 改历史流水时提示「这笔之前」的持仓，避免让用户以为自己现在真的还拿着这么多
                    val scope = if (editingIndex >= 0) "这笔之前可卖" else "当前可卖"
                    Text(
                        text = "$scope ${
                            availableQuantity?.stripTrailingZeros()?.toPlainString().orEmpty()
                        } 股，卖出数量超了，请检查",
                        fontSize = 12.sp,
                        color = Color(0xFFD9534F),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (!splitAllowed) {
                    Text(
                        text = "这个标的在这一天之前没有持股，拆股不会生效",
                        fontSize = 12.sp,
                        color = Color(0xFFD9534F),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (!splitRatioValid) {
                    Text(
                        text = "拆股比例需大于 0 且不等于 1（1 拆 2 填 2，2 合 1 填 0.5）",
                        fontSize = 12.sp,
                        color = Color(0xFFD9534F),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (!dateValid) {
                    Text(
                        text = "日期格式应为 2026-12-26",
                        fontSize = 12.sp,
                        color = Color(0xFFD9534F),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .height(48.dp)
                    .background(
                        if (canSubmit) ChipDark else ChipLightBg,
                        RoundedCornerShape(50),
                    )
                    .clickable(enabled = canSubmit) {
                        val key = symbolKey ?: return@clickable
                        onSubmit(
                            key,
                            TransactionDraft(
                                side = side,
                                tradeDate = dateText.trim(),
                                quantity = if (isTrade || isSplit) qty ?: BigDecimal.ZERO else BigDecimal.ZERO,
                                price = if (isTrade) price ?: BigDecimal.ZERO else BigDecimal.ZERO,
                                amount = if (isTrade) BigDecimal.ZERO else amount ?: BigDecimal.ZERO,
                                fee = fee,
                                note = noteText.trim().takeIf { it.isNotEmpty() },
                            ),
                            editing?.id,
                            // 只有「搜出来、还没入过库的新标的」才需要带元数据（持仓 / 已清仓标的库里已有正式名称与类型）
                            searchMeta[key]?.takeIf { editing == null && candidates.none { c -> c.symbolKey == key } },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (submitting) "保存中…" else if (editing == null) "记 一 笔" else "保 存 修 改",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSubmit) OnChipDark else TextTertiary,
                )
            }
        }
    }
}

private fun previewText(
    side: String,
    step: LedgerCalc.Step,
    currency: String,
): String = when (side) {
    LedgerCalc.SIDE_BUY ->
        "数量 ${MoneyFormatter.formatQuantity(step.quantityAfter)} 股 · 成本 ${MoneyFormatter.formatWithSymbol(step.avgCostAfter, currency)}"
    LedgerCalc.SIDE_SPLIT ->
        "数量 ${MoneyFormatter.formatQuantity(step.quantityAfter)} 股 · 成本 ${MoneyFormatter.formatWithSymbol(step.avgCostAfter, currency)}（已实现不变）"
    LedgerCalc.SIDE_SELL ->
        "已实现 ${MoneyFormatter.formatWithSymbol(step.realizedDelta, currency, signed = true)} · 剩余 ${MoneyFormatter.formatQuantity(step.quantityAfter)} 股" +
            if (step.quantityAfter.signum() == 0) "（本次清仓）" else ""
    else -> "已实现 ${MoneyFormatter.formatWithSymbol(step.realizedDelta, currency, signed = true)}"
}

@Composable
private fun SheetCardBox(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .border(0.5.dp, ChipLightBg, RoundedCornerShape(18.dp))
            .background(PageBg, RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        content()
    }
}

@Composable
private fun TxLabel(text: String) {
    Text(text, fontSize = 12.sp, color = TextTertiary)
}

@Composable
private fun TxField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    suffix: String = "",
    numeric: Boolean = false,
    /** 行尾只读小字（如「搜索中…」） */
    trailing: String? = null,
    /** 一键填充按钮（清仓 / 最新价） */
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(ChipLightBg, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = TextSecondary)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(placeholder, fontSize = 13.sp, color = TextTertiary, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, color = TextPrimary),
                cursorBrush = SolidColor(ChipDark),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (suffix.isNotBlank()) {
            Text(suffix, fontSize = 12.sp, color = TextTertiary)
        }
        if (trailing != null) {
            Text(trailing, fontSize = 11.sp, color = TextTertiary, maxLines = 1)
        }
        if (action != null && onAction != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = action,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextSecondary,
                maxLines = 1,
                modifier = Modifier
                    .background(PageBg, RoundedCornerShape(6.dp))
                    .border(0.5.dp, TextTertiary, RoundedCornerShape(6.dp))
                    .clickable(onClickLabel = action, onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
    }
}

/** 只读 + 点击触发的输入行（日期点选）：手打 YYYY-MM-DD 容易错，直接开系统日期选择器 */
@Composable
private fun TxTapField(
    label: String,
    value: String,
    hint: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(ChipLightBg, RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "选择$label", onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = TextSecondary)
        Spacer(Modifier.width(10.dp))
        Text(value, fontSize = 14.sp, color = TextPrimary, maxLines = 1, modifier = Modifier.weight(1f))
        Text(hint, fontSize = 12.sp, color = TextTertiary)
    }
}