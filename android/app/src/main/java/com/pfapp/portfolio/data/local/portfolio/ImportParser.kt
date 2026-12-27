package com.pfapp.portfolio.data.local.portfolio

import java.math.BigDecimal
import java.time.LocalDate

/**
 * 券商持仓 / 流水的粘贴文本、CSV 解析（纯函数：不碰 Room、不碰 Android，方便 JVM 单测）。
 *
 * 支持的两种形态（自动识别，也可以由界面锁定）：
 * 1. **持仓**：`代码, 名称, 数量, 成本价`（券商 App 里「持仓」页复制出来的常见顺序）；
 * 2. **流水**：`日期, 类型, 代码, 数量, 价格, 费用`（卖出/分红/费用可只给金额）。
 *
 * 容错约定：
 * - 分隔符自动识别：逗号 / 制表符 / 连续空格；
 * - 表头行（含「代码/名称/数量/日期/类型」等字）自动跳过；
 * - 代码支持 6 位数字（自动补 `sh` / `sz` 前缀）、`sh600519` / `sz000001`、美股 `NVDA` / `BRK.B`；
 * - 解析不了的行不猜，原样进 `errors`，由界面在预检里列出来；
 * - 数量必须是正数，成本价 / 价格 / 金额不能为负，否则同样进 `errors`。
 */
object ImportParser {

    enum class Mode { HOLDINGS, TRANSACTIONS }

    data class HoldingRow(
        val line: Int,
        val symbolKey: String,
        val name: String?,
        val quantity: BigDecimal,
        val avgCost: BigDecimal,
        val market: String,
        val currency: String,
        /** 同一份文本里同一个标的出现多次：数量相加、成本按加权合并 */
        val mergedFrom: Int = 1,
    )

    data class TxRow(
        val line: Int,
        val symbolKey: String,
        val side: String,
        val tradeDate: String,
        val quantity: BigDecimal,
        val price: BigDecimal,
        val amount: BigDecimal,
        val fee: BigDecimal,
        val currency: String,
    )

    data class ParseError(val line: Int, val text: String, val reason: String)

    data class Result(
        val mode: Mode,
        val holdings: List<HoldingRow> = emptyList(),
        val txs: List<TxRow> = emptyList(),
        val errors: List<ParseError> = emptyList(),
        /** 有表头且被识别为流水表 */
        val headerChecked: Boolean = false,
    ) {
        val total: Int get() = holdings.size + txs.size
        val ok: Boolean get() = total > 0
    }

    // ---------------- 入口 ----------------

    fun parse(text: String, today: LocalDate = LocalDate.now(), forceMode: Mode? = null): Result {
        val lines = text.lines()
            .mapIndexed { index, raw -> (index + 1) to raw.trim() }
            .filter { (_, raw) -> raw.isNotEmpty() && !raw.startsWith("#") && !raw.startsWith("//") }
        if (lines.isEmpty()) return Result(mode = forceMode ?: Mode.HOLDINGS)

        val mode = forceMode ?: detectMode(lines.map { it.second })
        val errors = mutableListOf<ParseError>()
        return when (mode) {
            Mode.HOLDINGS -> parseHoldings(lines, errors)
            Mode.TRANSACTIONS -> parseTransactions(lines, today, errors)
        }
    }

    /** 有日期列 + 买卖类型 = 流水；否则按持仓解析。 */
    fun detectMode(lines: List<String>): Mode {
        val sample = lines.take(8)
        val txHits = sample.count { line ->
            val cells = split(line)
            isDateLike(cells.firstOrNull()) ||
                cells.any { it in SIDE_WORDS } ||
                (cells.firstOrNull()?.contains("日期") == true)
        }
        val holdingHits = sample.count { line ->
            val cells = split(line)
            cells.firstOrNull()?.let { isSymbolLike(it) } == true
        }
        return if (txHits > holdingHits) Mode.TRANSACTIONS else Mode.HOLDINGS
    }

    // ---------------- 持仓 ----------------

    private fun parseHoldings(
        lines: List<Pair<Int, String>>,
        errors: MutableList<ParseError>,
    ): Result {
        val acc = LinkedHashMap<String, HoldingRow>()
        lines.forEach { (lineNo, raw) ->
            val cells = split(raw)
            if (isHeader(cells)) return@forEach
            val symbolRaw = cells.firstOrNull()
            val symbol = normalizeSymbol(symbolRaw)
            if (symbol == null) {
                errors += ParseError(lineNo, raw, "第一列不是可识别的代码（6 位数字 / 美股字母代码）")
                return@forEach
            }
            // 名称列：不是数字的那一列
            val name = cells.drop(1).firstOrNull { it.isNotBlank() && !isNumberLike(it) }
            val numeric = cells.drop(1).filter { isNumberLike(it) }.map { it.replace(",", "").toBigDecimal() }
            if (numeric.size < 2) {
                errors += ParseError(lineNo, raw, "缺少数量 / 成本价（需要两个数字列）")
                return@forEach
            }
            val quantity = numeric[0]
            val avgCost = numeric[1]
            if (quantity.signum() <= 0) {
                errors += ParseError(lineNo, raw, "数量必须大于 0")
                return@forEach
            }
            if (avgCost.signum() < 0) {
                errors += ParseError(lineNo, raw, "成本价不能为负")
                return@forEach
            }
            val (market, currency) = marketOf(symbol)
            val prev = acc[symbol]
            acc[symbol] = if (prev == null) {
                HoldingRow(
                    line = lineNo,
                    symbolKey = symbol,
                    name = name,
                    quantity = quantity,
                    avgCost = avgCost,
                    market = market,
                    currency = currency,
                )
            } else {
                // 同一份文本里同一标的出现多次：数量相加，成本按加权平均
                val totalQty = prev.quantity.add(quantity)
                val weighted = prev.quantity.multiply(prev.avgCost)
                    .add(quantity.multiply(avgCost))
                    .divide(totalQty, 6, java.math.RoundingMode.HALF_UP)
                prev.copy(quantity = totalQty, avgCost = weighted, mergedFrom = prev.mergedFrom + 1)
            }
        }
        return Result(mode = Mode.HOLDINGS, holdings = acc.values.toList(), errors = errors)
    }

    // ---------------- 流水 ----------------

    private fun parseTransactions(
        lines: List<Pair<Int, String>>,
        today: LocalDate,
        errors: MutableList<ParseError>,
    ): Result {
        val out = mutableListOf<TxRow>()
        lines.forEach { (lineNo, raw) ->
            val cells = split(raw)
            if (isHeader(cells)) return@forEach
            val dateText = cells.firstOrNull()
            val date = parseDate(dateText, today)
            if (date == null) {
                errors += ParseError(lineNo, raw, "第一列不是可识别的日期（2026-12-01 / 2026/12/01 / 20261201）")
                return@forEach
            }
            val body = cells.drop(1)
            val sideIdx = body.indexOfFirst { SIDE_WORDS[it.uppercase()] != null }
            if (sideIdx < 0) {
                errors += ParseError(lineNo, raw, "找不到交易类型（买入 / 卖出 / 分红 / 费用 / 拆股）")
                return@forEach
            }
            val side = SIDE_WORDS.getValue(body[sideIdx].uppercase())
            val symbolIdx = body.withIndex()
                .firstOrNull { (i, cell) -> i != sideIdx && normalizeSymbol(cell) != null }
                ?.index ?: -1
            if (symbolIdx < 0) {
                errors += ParseError(lineNo, raw, "找不到股票代码")
                return@forEach
            }
            val symbol = normalizeSymbol(body[symbolIdx])!!
            val numeric = body.filterIndexed { i, cell -> i != sideIdx && i != symbolIdx && isNumberLike(cell) }
                .map { it.replace(",", "").toBigDecimal() }
            val (_, currency) = marketOf(symbol)
            // 数字的语义按类型定：买卖 = 数量 + 价格；分红/费用 = 金额；拆股 = 比例
            val qty: BigDecimal
            val price: BigDecimal
            val amount: BigDecimal
            when (side) {
                LedgerCalc.SIDE_BUY, LedgerCalc.SIDE_SELL -> {
                    if (numeric.size < 2) {
                        errors += ParseError(lineNo, raw, "买入/卖出需要「数量 + 价格」两列")
                        return@forEach
                    }
                    qty = numeric[0]
                    price = numeric[1]
                    amount = BigDecimal.ZERO
                    if (qty.signum() <= 0) {
                        errors += ParseError(lineNo, raw, "数量必须大于 0")
                        return@forEach
                    }
                    if (price.signum() < 0) {
                        errors += ParseError(lineNo, raw, "价格不能为负")
                        return@forEach
                    }
                }
                LedgerCalc.SIDE_SPLIT -> {
                    val ratio = numeric.firstOrNull()
                    if (ratio == null || !LedgerCalc.isValidSplitRatio(ratio)) {
                        errors += ParseError(lineNo, raw, "拆股需要一个大于 0 且不等于 1 的比例")
                        return@forEach
                    }
                    qty = ratio
                    price = BigDecimal.ZERO
                    amount = BigDecimal.ZERO
                }
                else -> {
                    // 券商导出的分红/费用行常把数量、价格写成 0，只把金额填在最后一列
                    val money = numeric.lastOrNull { it.signum() != 0 } ?: numeric.firstOrNull()
                    if (money == null) {
                        errors += ParseError(lineNo, raw, "分红/费用需要一个金额")
                        return@forEach
                    }
                    qty = BigDecimal.ZERO
                    price = BigDecimal.ZERO
                    amount = money
                }
            }
            // 最后一列若是费用的常见写法（如 5 / 5.00）不额外拆分，避免把价格段吃掉：
            // 只在数字列 ≥ 3 且类型是买卖时，把第 3 列当费用
            val fee = if ((side == LedgerCalc.SIDE_BUY || side == LedgerCalc.SIDE_SELL) && numeric.size >= 3) {
                numeric[2]
            } else {
                BigDecimal.ZERO
            }
            out += TxRow(
                line = lineNo,
                symbolKey = symbol,
                side = side,
                tradeDate = date.toString(),
                quantity = qty,
                price = price,
                amount = amount,
                fee = fee,
                currency = currency,
            )
        }
        return Result(mode = Mode.TRANSACTIONS, txs = out, errors = errors)
    }

    // ---------------- 工具 ----------------

    /** 类型别名（大小写不敏感） */
    private val SIDE_WORDS: Map<String, String> = mapOf(
        "买入" to LedgerCalc.SIDE_BUY,
        "买" to LedgerCalc.SIDE_BUY,
        "证券买入" to LedgerCalc.SIDE_BUY,
        "BUY" to LedgerCalc.SIDE_BUY,
        "卖出" to LedgerCalc.SIDE_SELL,
        "卖" to LedgerCalc.SIDE_SELL,
        "证券卖出" to LedgerCalc.SIDE_SELL,
        "SELL" to LedgerCalc.SIDE_SELL,
        "分红" to LedgerCalc.SIDE_DIVIDEND,
        "股息" to LedgerCalc.SIDE_DIVIDEND,
        "红利" to LedgerCalc.SIDE_DIVIDEND,
        "DIVIDEND" to LedgerCalc.SIDE_DIVIDEND,
        "费用" to LedgerCalc.SIDE_FEE,
        "手续费" to LedgerCalc.SIDE_FEE,
        "FEE" to LedgerCalc.SIDE_FEE,
        "拆股" to LedgerCalc.SIDE_SPLIT,
        "送转" to LedgerCalc.SIDE_SPLIT,
        "转增" to LedgerCalc.SIDE_SPLIT,
        "SPLIT" to LedgerCalc.SIDE_SPLIT,
    )

    private fun split(raw: String): List<String> = when {
        raw.contains('\t') -> raw.split('\t').map { it.trim() }
        raw.contains(',') || raw.contains('，') ->
            raw.replace('，', ',').split(',').map { it.trim() }
        else -> raw.split(Regex("\\s+")).map { it.trim() }
    }.filterNot { it.isEmpty() }

    private fun isHeader(cells: List<String>): Boolean {
        val joined = cells.joinToString(" ")
        return HEADER_WORDS.any { joined.contains(it) && cells.none { c -> isNumberLike(c) } }
    }

    private val HEADER_WORDS = listOf("代码", "名称", "数量", "成本", "日期", "类型", "证券", "市值", "现价")

    private fun isNumberLike(text: String): Boolean {
        val t = text.trim().replace(",", "").trimEnd('%')
        if (t.isEmpty()) return false
        return t.toBigDecimalOrNull() != null
    }

    private fun isDateLike(text: String?): Boolean = parseDate(text, LocalDate.now()) != null

    fun parseDate(text: String?, today: LocalDate): LocalDate? {
        val t = text?.trim()?.replace('/', '-')?.replace('.', '-') ?: return null
        if (t.isEmpty()) return null
        if (t.length == 8 && t.all { it.isDigit() }) {
            val y = t.substring(0, 4).toIntOrNull() ?: return null
            val m = t.substring(4, 6).toIntOrNull() ?: return null
            val d = t.substring(6, 8).toIntOrNull() ?: return null
            return runCatching { LocalDate.of(y, m, d) }.getOrNull()
        }
        val parts = t.split('-')
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        if (y < 1990 || y > today.year + 1) return null
        return runCatching { LocalDate.of(y, m, d) }.getOrNull()
    }

    fun isSymbolLike(text: String): Boolean = normalizeSymbol(text) != null

    /** 把各种写法的代码规整成 `CN:600519` / `US:NVDA`。 */
    fun normalizeSymbol(raw: String?): String? {
        var t = raw?.trim()?.uppercase() ?: return null
        if (t.isEmpty()) return null
        t = t.removePrefix("\"").removeSuffix("\"")
        // sh600519 / sz000001 / SH.600519
        if (t.length >= 8 && (t.startsWith("SH") || t.startsWith("SZ"))) {
            val digits = t.drop(2).trimStart('.', ':', '-')
            if (digits.length == 6 && digits.all { it.isDigit() }) {
                return "CN:" + digits
            }
        }
        if (t.length == 6 && t.all { it.isDigit() }) return "CN:" + t
        // 美股：字母（可含 . / -）
        if (t.length in 1..10 && t.matches(Regex("^[A-Z][A-Z.\\-]{0,9}$")) && !t.all { it.isDigit() }) {
            return "US:" + t
        }
        return null
    }

    /** 市场与默认币种：CN 走 A 股，美股走 USD（A 股代码前缀决定沪深，这里不用区分，行情按 6 位数字拉）。 */
    fun marketOf(symbolKey: String): Pair<String, String> = when {
        symbolKey.startsWith("CN:") -> "CN" to "CNY"
        symbolKey.startsWith("HK:") -> "HK" to "HKD"
        else -> "US" to "USD"
    }
}