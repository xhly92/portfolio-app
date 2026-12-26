package com.pfapp.portfolio.data.local.portfolio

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
    val updatedAt: String? = null,
)

data class LocalCalcInput(
    val portfolios: List<CalcPortfolio>,
    val holdings: List<CalcHolding>,
    val assets: List<CalcAsset>,
    val familyItems: List<CalcFamilyItem> = emptyList(),
    val displayCurrency: String = "USD",
    /** 最后一次已知的 USD/CNY；<=0 表示没有，此时不做跨币种换算 */
    val fxUsdCny: BigDecimal = BigDecimal.ZERO,
    val today: LocalDate = LocalDate.now(),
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

    /** 币种换算：只支持 USD ↔ CNY（与后端 `to_cny` 一致）；没有汇率时原样返回，不做猜测。 */
    fun convert(amount: BigDecimal, from: String, to: String, fxUsdCny: BigDecimal): BigDecimal {
        val f = from.uppercase()
        val t = to.uppercase()
        if (f == t || amount.signum() == 0) return amount
        if (fxUsdCny.signum() <= 0) return amount
        return when {
            f == "USD" && t == "CNY" -> amount.multiply(fxUsdCny, MC)
            f == "CNY" && t == "USD" -> amount.divideSafe(fxUsdCny)
            else -> amount
        }
    }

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
    ) {
        val pnlNative: BigDecimal get() = marketValueNative.subtract(quantity.multiply(avgCost, MC), MC)
        val pnlDisplay: BigDecimal get() = valueDisplay.subtract(costDisplay, MC)
        val todayNative: BigDecimal?
            get() = prevClose?.let { marketValueNative.subtract(quantity.multiply(it, MC), MC) }
    }

    private fun rowsOf(
        holdings: List<CalcHolding>,
        assetMap: Map<String, CalcAsset>,
        display: String,
        fx: BigDecimal,
    ): List<Row> = holdings.map { h ->
        val asset = assetMap[h.symbolKey.uppercase()]
        val currency = currencyOf(h.symbolKey, asset)
        val price = asset?.lastPrice ?: h.avgCost
        val valueNative = h.quantity.multiply(price, MC)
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
            prevClose = asset?.prevClose,
            priceTs = asset?.priceTs,
            stale = asset?.lastPrice == null,
            marketValueNative = valueNative,
            valueDisplay = convert(valueNative, currency, display, fx),
            costDisplay = convert(h.quantity.multiply(h.avgCost, MC), currency, display, fx),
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
            val rows = rowsOf(input.holdings.filter { it.portfolioId == pf.id }, assetMap, display, input.fxUsdCny)
            val value = q2(rows.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.valueDisplay, MC) })
            val cost = q2(rows.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.costDisplay, MC) })
            val realized = convert(pf.realizedPnl, pf.baseCurrency, display, input.fxUsdCny)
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
        val pf = input.portfolios.firstOrNull { it.id == portfolioId } ?: return null
        val assetMap = input.assets.associateBy { it.symbolKey.uppercase() }
        val display = input.displayCurrency
        val fx = input.fxUsdCny
        val rows = rowsOf(input.holdings.filter { it.portfolioId == portfolioId }, assetMap, display, fx)

        val totalValue = q2(rows.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.valueDisplay, MC) })
        val totalCost = q2(rows.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.costDisplay, MC) })
        val realized = convert(pf.realizedPnl, pf.baseCurrency, display, fx)
        // 口径与后端一致：(市值 + 已实现盈亏) - 持仓成本
        val totalPnl = q2(totalValue.add(realized, MC).subtract(totalCost, MC))

        val holdings = rows.map { r ->
            HoldingBasic(
                id = "${r.symbolKey}@${pf.id}",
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
                todayContributionPct = null,
            )
        }.sortedByDescending { it.marketValueDisplay }

        // 今日盈亏按市场聚合（币种用该市场本币，展示金额换算成展示币种）
        val todayPnl = rows.filter { it.todayNative != null }
            .groupBy { it.market }
            .map { (market, group) ->
                val amount = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.todayNative ?: BigDecimal.ZERO, MC) }
                val amountDisplay = group.fold(BigDecimal.ZERO) { acc, r ->
                    acc.add(convert(r.todayNative ?: BigDecimal.ZERO, r.currency, display, fx), MC)
                }
                val costDisplay = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.costDisplay, MC) }
                TodayPnl(
                    market = market,
                    label = MARKET_LABELS[market] ?: market,
                    currency = group.first().currency,
                    amount = q2(amount),
                    amountDisplay = q2(amountDisplay),
                    pct = q2(amountDisplay).pctOf(costDisplay),
                )
            }

        val allocation = Allocation(
            byAssetType = allocationOf(rows, totalValue, { it.assetType }) { ASSET_TYPE_LABELS[it] ?: it },
            byMarket = allocationOf(rows, totalValue, { it.market }) { MARKET_LABELS[it] ?: it },
            byCurrency = allocationOf(rows, totalValue, { it.currency }) { it },
            bySector = allocationOf(rows, totalValue, { it.sector }) { it },
        )

        return PortfolioSummary(
            portfolio = PortfolioInfo(
                id = pf.id,
                name = pf.name,
                baseCurrency = pf.baseCurrency,
                createdAt = runCatching { pf.createdAt?.let { Instant.parse(it.replace("+00:00", "Z")) } }.getOrNull(),
                realizedPnl = q2(realized),
            ),
            displayCurrency = display,
            fx = Fx(usdCny = fx, date = "", source = "local"),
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
            prevValueDisplay = totalValue.subtract(
                todayPnl.fold(BigDecimal.ZERO) { acc, t -> acc.add(t.amountDisplay, MC) },
                MC,
            ).let { q2(it) },
            realizedPnl = q2(realized),
        )
    }

    // ---------------- 家庭资产（资产页） ----------------

    fun familySummary(input: LocalCalcInput): FamilyAssetSummary {
        val display = input.displayCurrency
        val fx = input.fxUsdCny
        val cny = "CNY"

        val assetMap = input.assets.associateBy { it.symbolKey.uppercase() }
        // 投资分类 = 全部组合的当前市值（离线用最后已知价），按人民币计
        val investmentRows = rowsOf(input.holdings, assetMap, cny, fx)
        val investmentValue = q2(investmentRows.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.valueDisplay, MC) })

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
                metalKind = raw.metalKind?.let { MetalKind.fromKey(it) },
                metalForm = raw.metalForm?.let { MetalForm.fromKey(it) },
                grams = raw.grams,
                unitPrice = raw.unitPrice,
            )
        }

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

        return FamilyAssetSummary(
            currency = cny,
            totalAssets = totalAssets,
            totalLiabilities = totalLiabilities,
            netWorth = netWorth,
            debtRatio = debtRatio,
            monthDelta = null,
            monthDeltaPct = null,
            monthLabel = YearMonth.from(input.today).toString(),
            updatedAt = items.mapNotNull { it.updatedAt }.maxOrNull(),
            investmentValue = investmentValue,
            investmentPortfoliosCount = input.portfolios.size,
            categories = categories,
            items = items,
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