package com.pfapp.portfolio.data.local.portfolio

import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.domain.model.Allocation
import com.pfapp.portfolio.domain.model.AllocationSlice
import com.pfapp.portfolio.domain.model.FamilyAssetCategory
import com.pfapp.portfolio.domain.model.FamilyAssetCategorySummary
import com.pfapp.portfolio.domain.model.FamilyAssetItem
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import com.pfapp.portfolio.domain.model.FixedKind
import com.pfapp.portfolio.domain.model.Fx
import com.pfapp.portfolio.domain.model.Health
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.model.MarketStatus
import com.pfapp.portfolio.domain.model.MetalForm
import com.pfapp.portfolio.domain.model.MetalKind
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.PortfolioInfo
import com.pfapp.portfolio.domain.model.PortfolioSummary
import com.pfapp.portfolio.domain.model.TodayPnl
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** 本地库里的一行组合（已从字符串解析成数值）。 */
data class CalcPortfolio(
    val id: String,
    val name: String,
    val baseCurrency: String,
    val realizedPnl: BigDecimal,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

data class CalcHolding(
    val portfolioId: String,
    val symbolKey: String,
    val quantity: BigDecimal,
    val avgCost: BigDecimal,
)

data class CalcAsset(
    val symbolKey: String,
    val market: String,
    val assetType: String,
    val name: String,
    val currency: String,
    val sector: String?,
    /** 上次成功同步到的价格；离线时就是「最后已知价」 */
    val lastPrice: BigDecimal?,
    val prevClose: BigDecimal?,
    val priceTs: String?,
)

data class CalcFamilyItem(
    val id: String,
    val category: String,
    val name: String,
    val amount: BigDecimal,
    val currency: String,
    val note: String? = null,
    val subType: String? = null,
    val annualRate: BigDecimal? = null,
    val startDate: String? = null,
    val maturityDate: String? = null,
    val metalKind: String? = null,
    val metalForm: String? = null,
    val grams: BigDecimal? = null,
    val unitPrice: BigDecimal? = null,
    val isKinship: Boolean = false,
    val cardNo: String? = null,
    val updatedAt: String? = null,
)

data class LocalCalcInput(
    val portfolios: List<CalcPortfolio>,
    val holdings: List<CalcHolding>,
    val assets: List<CalcAsset>,
    val familyItems: List<CalcFamilyItem> = emptyList(),
    val displayCurrency: String = "USD",
    /** 最后一次已知的汇率组（USD/CNY、HKD/CNY）；缺哪条该币种就不做跨币种换算 */
    val fx: FxRates = FxRates.NONE,
    val today: LocalDate = LocalDate.now(),
    /** 上个月最后一天的净资产（CNY），用于「较上月」环比；没有历史快照时为 null */
    val prevMonthNetWorthCny: BigDecimal? = null,
    /** 各组合现金余额（组合基准币种，按现金流水实时汇总）；key = portfolioId */
    val portfolioCash: Map<String, BigDecimal> = emptyMap(),
)

/**
 * 本地只读计算：只用手机里已有的数据（组合 / 持仓 / 上次同步的价格与汇率）还原首页与资产页要展示的数字。
 *
 * 设计约束：
 * 1. 纯函数，不依赖 Room / Android，方便用 JVM 单测锁定口径；
 * 2. 口径对齐后端 `compute_summary` / `family_asset_service.compute`：金额 2 位小数、百分比 2 位；
 * 3. 拿不到价格时用成本价兜底并把 `stale` 标成 true，绝不编造行情。
 */
object LocalCalc {

    /**
     * 「全部组合」聚合视角的虚拟组合 id（不落库）：
     * 首页组合切换条选它时，[summary] 会把所有组合的持仓按标的合并成一份汇总。
     */
    const val ALL_PORTFOLIO_ID = "__all__"
    const val ALL_PORTFOLIO_NAME = "全部组合"

    val isAllPortfolio: (String?) -> Boolean = { it == ALL_PORTFOLIO_ID }

    private val MC = MathContext(34, RoundingMode.HALF_UP)

    private val MARKET_LABELS = mapOf("US" to "美股", "CN" to "A股", "HK" to "港股")
    private val ASSET_TYPE_LABELS = mapOf(
        "stock" to "股票", "etf" to "ETF", "fund" to "基金", "bond" to "债券",
        "cash" to "现金", "crypto" to "加密货币", "metal" to "贵金属",
    )

    private fun q2(v: BigDecimal): BigDecimal = v.setScale(2, RoundingMode.HALF_UP)

    private fun BigDecimal.divideSafe(other: BigDecimal): BigDecimal =
        if (other.signum() == 0) BigDecimal.ZERO else this.divide(other, MC)

    private fun BigDecimal.pctOf(base: BigDecimal): BigDecimal =
        if (base.signum() == 0) BigDecimal.ZERO else q2(this.multiply(BigDecimal(100)).divideSafe(base))

    /**
     * 加仓后的加权平均成本（与后端 holdings 唯一约束同义）：
     * `(旧数量×旧成本 + 新数量×新成本) / 合计数`，6 位小数四舍五入；合计为 0 时取新成本。
     */
    /** 展示层持仓 id 是 `symbolKey@portfolioId`，这里把它拆回来；不是这种形状（或拆不开）返回 null。 */
    fun splitHoldingDisplayId(displayId: String): Pair<String, String>? {
        val at = displayId.lastIndexOf('@')
        if (at <= 0 || at == displayId.lastIndex) return null
        val symbolKey = displayId.substring(0, at)
        val portfolioId = displayId.substring(at + 1)
        if (symbolKey.isBlank() || portfolioId.isBlank()) return null
        return symbolKey to portfolioId
    }

    fun mergeAvgCost(
        oldQuantity: BigDecimal,
        oldAvgCost: BigDecimal,
        addQuantity: BigDecimal,
        addAvgCost: BigDecimal,
    ): BigDecimal {
        val total = oldQuantity.add(addQuantity)
        if (total.signum() == 0) return addAvgCost.setScale(6, RoundingMode.HALF_UP)
        val weighted = oldQuantity.multiply(oldAvgCost, MC).add(addQuantity.multiply(addAvgCost, MC), MC)
        return weighted.divide(total, 6, RoundingMode.HALF_UP)
    }

    /**
     * 币种换算（委托 [FxRates]）：CNY 恒为 1，USD / HKD 各自按已知汇率经 CNY 中转；
     * 缺哪条汇率就原样返回，不做猜测。
     */
    fun convert(amount: BigDecimal, from: String, to: String, fx: FxRates): BigDecimal =
        fx.convert(amount, from, to)

    fun currencyOf(symbolKey: String, asset: CalcAsset?): String {
        asset?.currency?.takeIf { it.isNotBlank() }?.let { return it.uppercase() }
        return when (symbolKey.substringBefore(':').uppercase()) {
            "US" -> "USD"
            "CN" -> "CNY"
            "HK" -> "HKD"
            else -> "USD"
        }
    }

    /** 一个持仓在本地数据下的完整计算（价格优先用最后已知价，没有就用成本价）。 */
    private data class Row(
        val symbolKey: String,
        val symbol: String,
        val market: String,
        val assetType: String,
        val name: String,
        val currency: String,
        val sector: String?,
        val quantity: BigDecimal,
        val avgCost: BigDecimal,
        val price: BigDecimal,
        val prevClose: BigDecimal?,
        val priceTs: String?,
        val stale: Boolean,
        val marketValueNative: BigDecimal,
        val valueDisplay: BigDecimal,
        val costDisplay: BigDecimal,
        /** 昨收市值（展示币种）：`数量 × 昨收`；没有昨收时为 0（与后端 prev_close=0 同义） */
        val prevValueDisplay: BigDecimal,
    ) {
        val pnlNative: BigDecimal get() = marketValueNative.subtract(quantity.multiply(avgCost, MC), MC)
        val pnlDisplay: BigDecimal get() = valueDisplay.subtract(costDisplay, MC)
        val todayNative: BigDecimal?
            get() = prevClose?.let { marketValueNative.subtract(quantity.multiply(it, MC), MC) }
        val prevValueNative: BigDecimal get() = quantity.multiply(prevClose ?: BigDecimal.ZERO, MC)
    }

    private fun rowsOf(
        holdings: List<CalcHolding>,
        assetMap: Map<String, CalcAsset>,
        display: String,
        fx: FxRates,
    ): List<Row> = holdings.map { h ->
        val asset = assetMap[h.symbolKey.uppercase()]
        val currency = currencyOf(h.symbolKey, asset)
        // 没拿到最新价时先用昨收顶（比按成本价计市值合理得多，不会凭空造出大坑/大尖）；昨收也没有才退回成本价
        val price = asset?.lastPrice ?: asset?.prevClose ?: h.avgCost
        val valueNative = h.quantity.multiply(price, MC)
        val prevClose = asset?.prevClose?.takeIf { it.signum() > 0 }
        val market = asset?.market?.takeIf { it.isNotBlank() } ?: h.symbolKey.substringBefore(':')
        Row(
            symbolKey = h.symbolKey,
            symbol = h.symbolKey.substringAfter(':'),
            market = market.uppercase(),
            assetType = asset?.assetType?.ifBlank { null } ?: "stock",
            name = asset?.name?.takeIf { it.isNotBlank() } ?: h.symbolKey.substringAfter(':'),
            currency = currency,
            sector = asset?.sector?.takeIf { it.isNotBlank() },
            quantity = h.quantity,
            avgCost = h.avgCost,
            price = price,
            prevClose = prevClose,
            priceTs = asset?.priceTs,
            stale = asset?.lastPrice == null,
            marketValueNative = valueNative,
            valueDisplay = convert(valueNative, currency, display, fx),
            costDisplay = convert(h.quantity.multiply(h.avgCost, MC), currency, display, fx),
            // 没有昨收（首次同步 / 停牌）时按 0 计，与后端 prev_close 默认 0 的口径一致
            prevValueDisplay = convert(h.quantity.multiply(prevClose ?: BigDecimal.ZERO, MC), currency, display, fx),
        )
    }

    private fun allocationOf(rows: List<Row>, total: BigDecimal, keyOf: (Row) -> String?, labelOf: (String) -> String): List<AllocationSlice> {
        val grouped = rows.groupBy { keyOf(it) ?: "other" }
        return grouped.map { (key, group) ->
            val value = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.valueDisplay, MC) }
            AllocationSlice(
                key = key,
                label = labelOf(key),
                weight = q2(value).pctOf(q2(total)),
                value = q2(value),
            )
        }.sortedByDescending { it.value }
    }

    // ---------------- 交易时段（本地推断） ----------------

    /**
     * 本地没有服务端的交易时段接口，按北京时间粗略推断，只用来决定「要不要 30s 轮询」和标题栏的休市提示。
     * 美股按冬令时 22:30–05:00 计（夏令时会早一小时，影响仅是休市提示与轮询时段）。
     */
    fun marketStatus(markets: Set<String>, now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(CST)): List<MarketStatus> {
        if (markets.isEmpty()) return emptyList()
        val minute = now.hour * 60 + now.minute
        val weekday = now.dayOfWeek.value <= 5
        return markets.map { market ->
            val open = weekday && when (market.uppercase()) {
                "US" -> minute >= 22 * 60 + 30 || minute < 5 * 60
                "CN" -> (minute in 9 * 60 + 30..11 * 60 + 30) || (minute in 13 * 60..15 * 60)
                "HK" -> (minute in 9 * 60 + 30..12 * 60) || (minute in 13 * 60..16 * 60)
                else -> false
            }
            MarketStatus(market = market.uppercase(), label = MARKET_LABELS[market.uppercase()] ?: market, isOpen = open)
        }
    }

    private val CST: java.time.ZoneId = java.time.ZoneId.of("Asia/Shanghai")

    // ---------------- 组合概览（筛选条 / 列表） ----------------

    fun briefs(input: LocalCalcInput): List<PortfolioBrief> {
        val assetMap = input.assets.associateBy { it.symbolKey.uppercase() }
        val display = input.displayCurrency
        return input.portfolios.map { pf ->
            val rows = rowsOf(input.holdings.filter { it.portfolioId == pf.id }, assetMap, display, input.fx)
            val value = q2(rows.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.valueDisplay, MC) })
            val cost = q2(rows.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.costDisplay, MC) })
            val realized = convert(pf.realizedPnl, pf.baseCurrency, display, input.fx)
            // 口径与后端一致：(市值 + 已实现盈亏) - 持仓成本
            val pnl = value.add(realized, MC).subtract(cost, MC)
            PortfolioBrief(
                id = pf.id,
                name = pf.name,
                baseCurrency = pf.baseCurrency,
                holdingsCount = rows.size,
                totalValue = value,
                totalCost = cost,
                totalPnl = q2(pnl),
                totalPnlPct = q2(pnl).pctOf(cost),
                todayPnl = emptyList(),
                healthScore = null,
                healthGrade = null,
                realizedPnl = q2(realized),
                realizedPnlBase = q2(pf.realizedPnl),
            )
        }
    }

    // ---------------- 单组合汇总（首页主体） ----------------

    fun summary(input: LocalCalcInput, portfolioId: String): PortfolioSummary? {
        if (portfolioId == ALL_PORTFOLIO_ID) return summaryAll(input)
        val pf = input.portfolios.firstOrNull { it.id == portfolioId } ?: return null
        val assetMap = input.assets.associateBy { it.symbolKey.uppercase() }
        val display = input.displayCurrency
        val fx = input.fx
        val rows = rowsOf(input.holdings.filter { it.portfolioId == portfolioId }, assetMap, display, fx)
        val realized = convert(pf.realizedPnl, pf.baseCurrency, display, fx)
        val cash = convert(input.portfolioCash[pf.id] ?: BigDecimal.ZERO, pf.baseCurrency, display, fx)

        return buildSummary(
            portfolio = PortfolioInfo(
                id = pf.id,
                name = pf.name,
                baseCurrency = pf.baseCurrency,
                createdAt = runCatching { pf.createdAt?.let { Instant.parse(it.replace("+00:00", "Z")) } }.getOrNull(),
                realizedPnl = q2(realized),
            ),
            rows = rows,
            realized = realized,
            cash = cash,
            display = display,
            fx = fx,
            holdingIdOf = { symbolKey -> "$symbolKey@${pf.id}" },
        )
    }

    /**
     * 「全部组合」聚合：把各组合的持仓按标的合并成一行（数量相加、成本加权），
     * 已实现盈亏按各组合基准币种折算后相加。
     *
     * 合并行的 `id` 为 null —— 它不属于任何单个组合，首页点进去只能看标的详情，不能改持仓
     * （与「全部资产」只读视图的口径一致）。
     */
    fun summaryAll(input: LocalCalcInput): PortfolioSummary? {
        if (input.portfolios.isEmpty()) return null
        val assetMap = input.assets.associateBy { it.symbolKey.uppercase() }
        val display = input.displayCurrency
        val fx = input.fx
        val rows = mergeRows(
            input.portfolios.flatMap { pf ->
                rowsOf(input.holdings.filter { it.portfolioId == pf.id }, assetMap, display, fx)
            },
        )
        val realized = input.portfolios.fold(BigDecimal.ZERO) { acc, pf ->
            acc.add(convert(pf.realizedPnl, pf.baseCurrency, display, fx), MC)
        }
        val cash = input.portfolios.fold(BigDecimal.ZERO) { acc, pf ->
            acc.add(convert(input.portfolioCash[pf.id] ?: BigDecimal.ZERO, pf.baseCurrency, display, fx), MC)
        }
        return buildSummary(
            portfolio = PortfolioInfo(
                id = ALL_PORTFOLIO_ID,
                name = ALL_PORTFOLIO_NAME,
                baseCurrency = display,
                createdAt = null,
                realizedPnl = q2(realized),
            ),
            rows = rows,
            realized = realized,
            cash = cash,
            display = display,
            fx = fx,
            holdingIdOf = { null },
        )
    }

    /** 跨组合重复持仓合并：数量相加、成本按数量加权；报价取市值最大的那条（同一标的价格来源相同） */
    private fun mergeRows(rows: List<Row>): List<Row> = rows.groupBy { it.symbolKey }.values.map { group ->
        if (group.size == 1) return@map group.first()
        val quantity = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.quantity, MC) }
        val costNative = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.quantity.multiply(r.avgCost, MC), MC) }
        val avgCost = if (quantity.signum() == 0) BigDecimal.ZERO
        else costNative.divide(quantity, 6, RoundingMode.HALF_UP)
        val lead = group.maxByOrNull { it.marketValueNative } ?: group.first()
        lead.copy(
            quantity = quantity,
            avgCost = avgCost,
            stale = group.all { it.stale },
            marketValueNative = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.marketValueNative, MC) },
            valueDisplay = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.valueDisplay, MC) },
            costDisplay = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.costDisplay, MC) },
            prevValueDisplay = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.prevValueDisplay, MC) },
        )
    }

    /** 单组合 / 全部组合共用的汇总拼装（口径只在这里维护一份） */
    private fun buildSummary(
        portfolio: PortfolioInfo,
        rows: List<Row>,
        realized: BigDecimal,
        cash: BigDecimal = BigDecimal.ZERO,
        display: String,
        fx: FxRates,
        holdingIdOf: (String) -> String?,
    ): PortfolioSummary {
        val totalValue = q2(rows.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.valueDisplay, MC) })
        val totalCost = q2(rows.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.costDisplay, MC) })
        // 口径与后端一致：(市值 + 已实现盈亏) - 持仓成本
        val totalPnl = q2(totalValue.add(realized, MC).subtract(totalCost, MC))
        // 组合昨收总市值：今日盈亏 / 单只贡献率的分母（与后端 prev_value_display 同口径）
        val prevValueDisplay = q2(rows.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.prevValueDisplay, MC) })

        val holdings = rows.map { r ->
            HoldingBasic(
                id = holdingIdOf(r.symbolKey),
                symbolKey = r.symbolKey,
                symbol = r.symbol,
                market = r.market,
                assetType = r.assetType,
                name = r.name,
                currency = r.currency,
                sector = r.sector,
                quantity = r.quantity,
                avgCost = r.avgCost,
                lastPrice = r.price,
                prevClose = r.prevClose,
                priceTs = runCatching { r.priceTs?.let { Instant.parse(it.replace("+00:00", "Z")) } }.getOrNull(),
                priceSource = if (r.stale) "local" else "cache",
                stale = r.stale,
                marketValue = q2(r.marketValueNative),
                marketValueDisplay = q2(r.valueDisplay),
                weight = q2(r.valueDisplay).pctOf(totalValue),
                pnl = q2(r.pnlNative),
                pnlDisplay = q2(r.pnlDisplay),
                pnlPct = q2(r.pnlNative).pctOf(r.quantity.multiply(r.avgCost, MC)),
                todayPnl = r.todayNative?.let { q2(it) },
                todayPnlPct = r.prevClose?.takeIf { it.signum() > 0 }?.let {
                    q2(r.price.subtract(it, MC).multiply(BigDecimal(100)).divideSafe(it))
                },
                todayChange = r.prevClose?.let { q2(r.price.subtract(it, MC)) },
                todayPnlDisplay = r.todayNative?.let { q2(convert(it, r.currency, display, fx)) },
                // 单只贡献率（百分点）= 该持仓今日盈亏展示值 ÷ 组合昨收总市值 × 100
                todayContributionPct = r.todayNative?.let {
                    q2(convert(it, r.currency, display, fx)).pctOf(prevValueDisplay)
                },
            )
        }.sortedByDescending { it.marketValueDisplay }

        // 今日盈亏按市场聚合（币种用该市场本币，展示金额换算成展示币种）
        // 涨跌幅分母是「该市场昨收市值」，不是持仓成本：盈利翻倍后当日涨 1% 仍是 1%。
        val todayPnl = rows.filter { it.todayNative != null }
            .groupBy { it.market }
            .map { (market, group) ->
                val amount = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.todayNative ?: BigDecimal.ZERO, MC) }
                val amountDisplay = group.fold(BigDecimal.ZERO) { acc, r ->
                    acc.add(convert(r.todayNative ?: BigDecimal.ZERO, r.currency, display, fx), MC)
                }
                val marketPrevValue = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.prevValueDisplay, MC) }
                TodayPnl(
                    market = market,
                    label = MARKET_LABELS[market] ?: market,
                    currency = group.first().currency,
                    amount = q2(amount),
                    amountDisplay = q2(amountDisplay),
                    pct = q2(amountDisplay).pctOf(marketPrevValue),
                )
            }

        val allocation = Allocation(
            byAssetType = allocationOf(rows, totalValue, { it.assetType }) { ASSET_TYPE_LABELS[it] ?: it },
            byMarket = allocationOf(rows, totalValue, { it.market }) { MARKET_LABELS[it] ?: it },
            byCurrency = allocationOf(rows, totalValue, { it.currency }) { it },
            bySector = allocationOf(rows, totalValue, { it.sector }) { it },
        )

        return PortfolioSummary(
            portfolio = portfolio,
            displayCurrency = display,
            fx = Fx(usdCny = fx.usdCny, date = "", source = "local", hkdCny = fx.hkdCny),
            marketStatus = marketStatus(holdings.map { it.market }.toSet()),
            totalValue = totalValue,
            totalCost = totalCost,
            totalPnl = totalPnl,
            totalPnlPct = totalPnl.pctOf(totalCost),
            todayPnl = todayPnl,
            health = Health(score = null, grade = null, gradeLabel = null, warnings = emptyList()),
            allocation = allocation,
            holdings = holdings,
            generatedAt = null,
            // 组合昨收总市值：与「今日盈亏 ÷ 昨收市值」同分母，界面不再用「当前市值 − 今日盈亏」倒推
            prevValueDisplay = prevValueDisplay,
            realizedPnl = q2(realized),
            // 组合现金（展示币种）：只参与「总资产净值（主数字）」，不进任何收益公式
            cashBalance = q2(cash),
        )
    }

    // ---------------- 家庭资产（资产页） ----------------

    fun familySummary(input: LocalCalcInput): FamilyAssetSummary {
        val display = input.displayCurrency
        val fx = input.fx
        val cny = "CNY"

        val assetMap = input.assets.associateBy { it.symbolKey.uppercase() }
        // 投资分类 = 全部组合的当前市值（离线用最后已知价）+ 各组合自带现金账户余额，按人民币计。
        // 组合现金并入投资组合资产里，不在家庭资产「现金」分类下另立条目（不重复计算）。
        val investmentRows = rowsOf(input.holdings, assetMap, cny, fx)
        val holdingsValueCny = investmentRows.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.valueDisplay, MC) }
        val portfolioCashCny = input.portfolios.fold(BigDecimal.ZERO) { acc, pf ->
            val bal = input.portfolioCash[pf.id] ?: BigDecimal.ZERO
            if (bal.signum() == 0) acc else acc.add(convert(bal, pf.baseCurrency, cny, fx), MC)
        }
        val investmentValue = q2(holdingsValueCny.add(portfolioCashCny, MC))

        val values = linkedMapOf(
            FamilyAssetCategory.CASH.key to BigDecimal.ZERO,
            FamilyAssetCategory.FIXED.key to BigDecimal.ZERO,
            FamilyAssetCategory.METAL.key to BigDecimal.ZERO,
        )
        val counts = values.keys.associateWith { 0 }.toMutableMap()
        val items = input.familyItems.mapNotNull { raw ->
            val category = FamilyAssetCategory.entries.firstOrNull { it.key == raw.category } ?: return@mapNotNull null
            if (category == FamilyAssetCategory.INVESTMENT) return@mapNotNull null // 投资自动同步，不落条目
            val amountCny = q2(convert(raw.amount, raw.currency, cny, fx))
            if (category.isLiability || category.key in values) {
                values[category.key] = (values[category.key] ?: BigDecimal.ZERO).add(amountCny, MC)
                counts[category.key] = (counts[category.key] ?: 0) + 1
            }
            val rate = raw.annualRate
            val start = parseDate(raw.startDate)
            val maturity = parseDate(raw.maturityDate)
            val termDays = if (start != null && maturity != null) ChronoUnit.DAYS.between(start, maturity).toInt() else null
            val matureInterest = if ((termDays ?: 0) > 0 && rate != null) {
                q2(amountCny.multiply(rate, MC).divide(BigDecimal(100), MC).multiply(BigDecimal(termDays!!), MC).divide(BigDecimal(365), MC))
            } else null
            // 同一口径的原币种利息：「到期转入现金」要拿它和原币种本金相加，不能把人民币利息当成美元
            val matureInterestNative = if ((termDays ?: 0) > 0 && rate != null) {
                q2(raw.amount.multiply(rate, MC).divide(BigDecimal(100), MC).multiply(BigDecimal(termDays!!), MC).divide(BigDecimal(365), MC))
            } else null
            FamilyAssetItem(
                id = raw.id,
                category = category,
                name = raw.name,
                amount = q2(raw.amount),
                currency = raw.currency,
                amountCny = amountCny,
                note = raw.note,
                updatedAt = parseInstant(raw.updatedAt),
                fixedKind = raw.subType?.let { FixedKind.fromKey(it) },
                annualRate = rate,
                annualInterest = rate?.let { q2(amountCny.multiply(it, MC).divide(BigDecimal(100), MC)) },
                startDate = start,
                maturityDate = maturity,
                daysToMaturity = maturity?.let { ChronoUnit.DAYS.between(input.today, it).toInt() },
                termDays = termDays,
                matureInterest = matureInterest,
                matureInterestNative = matureInterestNative,
                metalKind = raw.metalKind?.let { MetalKind.fromKey(it) },
                metalForm = raw.metalForm?.let { MetalForm.fromKey(it) },
                grams = raw.grams,
                unitPrice = raw.unitPrice,
                isKinship = raw.isKinship,
                cardNo = raw.cardNo,
            )
        }

        // 组合现金已并入「投资」分类的自动同步值，家庭资产里不再生成单独的现金镜像条目。
        // 手动录入的条目照常保留。
        val allItems = items

        val manualAssets = listOf(
            FamilyAssetCategory.CASH.key,
            FamilyAssetCategory.FIXED.key,
            FamilyAssetCategory.METAL.key,
        ).fold(BigDecimal.ZERO) { acc, key -> acc.add(values[key] ?: BigDecimal.ZERO, MC) }
        // 注意：负债只进 totalLiabilities，绝不能再加进总资产
        val totalAssets = q2(manualAssets.add(investmentValue, MC))
        val totalLiabilities = q2(values[FamilyAssetCategory.LIABILITY.key] ?: BigDecimal.ZERO)
        val netWorth = q2(totalAssets.subtract(totalLiabilities, MC))
        val debtRatio = totalLiabilities.pctOf(totalAssets)

        val categories = FamilyAssetCategory.entries.map { category ->
            val isAuto = category == FamilyAssetCategory.INVESTMENT
            val value = if (isAuto) investmentValue else q2(values[category.key] ?: BigDecimal.ZERO)
            val weight = if (category.isLiability) debtRatio else value.pctOf(totalAssets)
            FamilyAssetCategorySummary(
                key = category.key,
                label = category.label,
                value = value,
                weight = weight,
                count = if (isAuto) input.portfolios.size else (counts[category.key] ?: 0),
                isAuto = isAuto,
                isLiability = category.isLiability,
            )
        }

        val fixedItems = items.filter { it.category == FamilyAssetCategory.FIXED }
        val rated = fixedItems.filter { it.annualRate != null && it.amountCny.signum() > 0 }
        val ratedSum = rated.fold(BigDecimal.ZERO) { acc, it -> acc.add(it.amountCny, MC) }
        val weightedRate = if (ratedSum.signum() > 0) {
            q2(rated.fold(BigDecimal.ZERO) { acc, it -> acc.add(it.amountCny.multiply(it.annualRate ?: BigDecimal.ZERO, MC), MC) }.divideSafe(ratedSum))
        } else null
        val annualInterest = q2(fixedItems.fold(BigDecimal.ZERO) { acc, it -> acc.add(it.annualInterest ?: BigDecimal.ZERO, MC) })
        val interestItems = fixedItems.filter { it.matureInterest != null }
        val totalInterest = q2(interestItems.fold(BigDecimal.ZERO) { acc, it -> acc.add(it.matureInterest ?: BigDecimal.ZERO, MC) })
        val due90 = q2(
            fixedItems.filter { it.daysToMaturity != null && it.daysToMaturity in 0..90 }
                .fold(BigDecimal.ZERO) { acc, it -> acc.add(it.amountCny, MC) }
        )
        val nextMaturity = fixedItems.mapNotNull { it.maturityDate }
            .filter { it >= input.today }
            .minOrNull()

        // 较上月：与后端 build_summary 同口径——本月净资产 − 上月最后一天的净资产快照
        val prevNet = input.prevMonthNetWorthCny
        val monthDelta = prevNet?.let { q2(netWorth.subtract(it, MC)) }
        val monthDeltaPct = if (monthDelta != null && prevNet.signum() > 0) monthDelta.pctOf(prevNet) else null

        return FamilyAssetSummary(
            currency = cny,
            totalAssets = totalAssets,
            totalLiabilities = totalLiabilities,
            netWorth = netWorth,
            debtRatio = debtRatio,
            monthDelta = monthDelta,
            monthDeltaPct = monthDeltaPct,
            monthLabel = YearMonth.from(input.today).toString(),
            updatedAt = items.mapNotNull { it.updatedAt }.maxOrNull(),
            investmentValue = investmentValue,
            investmentPortfoliosCount = input.portfolios.size,
            categories = categories,
            items = allItems,
            hintBigAssetWithoutLiability = false,
            fixedWeightedRate = weightedRate,
            fixedAnnualInterest = annualInterest,
            fixedDueIn90d = due90,
            fixedNextMaturity = nextMaturity,
            fixedRatedAmount = q2(ratedSum),
            fixedTotalInterest = totalInterest,
            fixedInterestCount = interestItems.size,
        )
    }

    private fun parseDate(text: String?): LocalDate? =
        text?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    private fun parseInstant(text: String?): Instant? =
        text?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Instant.parse(it.replace("+00:00", "Z")) }.getOrNull() }

    /** 文件里存的时间是 `yyyy-MM-dd'T'HH:mm:ss'Z'`，展示层只关心毫秒时间戳。 */
    fun toMillis(text: String?): Long = parseInstant(text)?.toEpochMilli() ?: 0L

}