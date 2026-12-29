package com.pfapp.portfolio.data.local.portfolio

import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.PortfolioSummary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 本地只读入口：把 Room 里的行读出来 → 交给 [LocalCalc] 算成界面要的模型。
 * 断网时 Repository 用它兜底，保证「导入/同步过的数据」在离线也看得见。
 */
@Singleton
class LocalReadModel @Inject constructor(
    private val db: PortfolioDatabase,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val dao get() = db.portfolioDao()

    private fun BigDecimal?.orZero(): BigDecimal = this ?: BigDecimal.ZERO

    private fun dec(text: String?): BigDecimal? =
        text?.takeIf { it.isNotBlank() }?.let { runCatching { BigDecimal(it.trim()) }.getOrNull() }

    suspend fun briefs(displayCurrency: String, fx: FxRates): List<PortfolioBrief> =
        withContext(io) {
            val input = snapshot(displayCurrency, fx)
            if (input.portfolios.isEmpty()) emptyList() else LocalCalc.briefs(input)
        }

    suspend fun summary(portfolioId: String, displayCurrency: String, fx: FxRates): PortfolioSummary? =
        withContext(io) {
            val input = snapshot(displayCurrency, fx)
            LocalCalc.summary(input, portfolioId)
        }

    /**
     * 家庭资产：没有任何条目和持仓时默认返回 null（让调用方走首次安装的服务端兜底）；
     * 本机已接管个人数据后传 `allowEmpty = true`，条目被删空也照样返回空资产页，不会把服务端旧数据拉回来。
     */
    suspend fun familySummary(fx: FxRates, allowEmpty: Boolean = false): FamilyAssetSummary? = withContext(io) {
        val input = snapshot("CNY", fx)
        if (!allowEmpty && input.familyItems.isEmpty() && input.holdings.isEmpty()) return@withContext null
        LocalCalc.familySummary(input)
    }

    /** 某个组合（不传则全部）持有的标的代码，供手机直连行情源批量取价。 */
    suspend fun symbolKeys(portfolioId: String? = null): List<String> = withContext(io) {
        val all = dao.holdings()
        val list = if (portfolioId == null) all else all.filter { it.portfolioId == portfolioId }
        list.map { it.symbolKey }.filter { it.isNotBlank() }.distinct()
    }

    /**
     * 本机持仓按市值降序的标的代码（默认前 12 个）。
     * 动态流只上传这串代码，服务端据此抓新闻/帖子，不接触任何持仓数量或金额。
     */
    suspend fun topSymbols(limit: Int = 12): List<String> = withContext(io) {
        val assetMap = dao.assets().associateBy { it.symbolKey.uppercase() }
        val values = linkedMapOf<String, BigDecimal>()
        dao.holdings().forEach { h ->
            if (h.symbolKey.isBlank()) return@forEach
            val asset = assetMap[h.symbolKey.uppercase()]
            val price = dec(asset?.lastPrice) ?: dec(h.avgCost)
            val qty = dec(h.quantity).orZero()
            val value = (price ?: BigDecimal.ZERO).multiply(qty)
            values[h.symbolKey] = (values[h.symbolKey] ?: BigDecimal.ZERO).add(value)
        }
        values.entries
            .sortedWith(compareByDescending<Map.Entry<String, BigDecimal>> { it.value }.thenBy { it.key })
            .map { it.key }
            .take(limit)
    }

    /** 原始计算输入：AI 脱敏 payload 需要全量结构（组合/持仓/资产元信息/家庭条目）。 */
    suspend fun calcInput(displayCurrency: String, fx: FxRates): LocalCalcInput =
        withContext(io) { snapshot(displayCurrency, fx) }

    /** 组合名（组装概览用）；传 null 表示「全部资产」，[LocalCalc.ALL_PORTFOLIO_ID] 表示「全部组合」。 */
    suspend fun portfolioName(portfolioId: String?): String = withContext(io) {
        if (portfolioId == null) "全部资产"
        else if (portfolioId == LocalCalc.ALL_PORTFOLIO_ID) LocalCalc.ALL_PORTFOLIO_NAME
        else dao.portfolios().firstOrNull { it.id == portfolioId }?.name ?: "全部资产"
    }

    /** 本机数据最近一次被服务端更新/导入的时间（毫秒），离线横幅上显示「数据截至 HH:mm」。 */
    suspend fun latestSyncMillis(): Long = withContext(io) {
        val stamps = buildList {
            addAll(dao.portfolios().mapNotNull { it.updatedAt })
            addAll(dao.assets().mapNotNull { it.updatedAt })
            addAll(dao.familyItems().mapNotNull { it.updatedAt })
        }
        stamps.maxOfOrNull { LocalCalc.toMillis(it) } ?: 0L
    }

    private suspend fun snapshot(displayCurrency: String, fx: FxRates): LocalCalcInput {
        val portfolios = dao.portfolios().map {
            CalcPortfolio(
                id = it.id,
                name = it.name,
                baseCurrency = it.baseCurrency.ifBlank { "USD" },
                realizedPnl = dec(it.realizedPnl).orZero(),
                createdAt = it.createdAt,
                updatedAt = it.updatedAt,
            )
        }
        val holdings = dao.holdings().map {
            CalcHolding(
                portfolioId = it.portfolioId,
                symbolKey = it.symbolKey,
                quantity = dec(it.quantity).orZero(),
                avgCost = dec(it.avgCost).orZero(),
            )
        }
        val assets = dao.assets().map {
            CalcAsset(
                symbolKey = it.symbolKey,
                market = it.market,
                assetType = it.assetType,
                name = it.name,
                currency = it.currency,
                sector = it.sector,
                lastPrice = dec(it.lastPrice),
                prevClose = dec(it.prevClose),
                priceTs = it.priceTs,
            )
        }
        val familyItems = dao.familyItems().map {
            CalcFamilyItem(
                id = it.id,
                category = it.category,
                name = it.name,
                amount = dec(it.amount).orZero(),
                currency = it.currency.ifBlank { "CNY" },
                note = it.note,
                subType = it.subType,
                annualRate = dec(it.annualRate),
                startDate = it.startDate,
                maturityDate = it.maturityDate,
                metalKind = it.metalKind,
                metalForm = it.metalForm,
                grams = dec(it.grams),
                unitPrice = dec(it.unitPrice),
                isKinship = it.isKinship,
                cardNo = it.cardNo,
                updatedAt = it.updatedAt,
            )
        }
        // 组合现金：每行现金流水按原币种折到所属组合的基准币种后汇总（余额实时算，不存字段）
        val pfBase = portfolios.associate { it.id to it.baseCurrency }
        val portfolioCash = dao.portfolioCashTxs()
            .groupBy { it.portfolioId }
            .mapValues { (pid, rows) ->
                val base = pfBase[pid] ?: "USD"
                PortfolioCashCalc.balance(
                    rows.map { e ->
                        val cur = e.currency.ifBlank { base }
                        PortfolioCashCalc.CashTx(
                            kind = e.kind,
                            amount = fx.convert(dec(e.amount).orZero(), cur, base),
                        )
                    },
                )
            }
            .filterKeys { it in pfBase }

        return LocalCalcInput(
            portfolios = portfolios,
            holdings = holdings,
            assets = assets,
            familyItems = familyItems,
            displayCurrency = displayCurrency,
            fx = fx,
            prevMonthNetWorthCny = previousMonthNetWorth(),
            portfolioCash = portfolioCash,
        )
    }

    /**
     * 上一个月的净资产（CNY）：优先取「刚刚过去的那个月」的快照；
     * 那个月没采到点（新装 / 中途才开始用）就退到更早的最近一个月，都没有返回 null（界面不显示环比）。
     */
    private suspend fun previousMonthNetWorth(): BigDecimal? {
        val current = YearMonth.from(LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))).toString()
        return dao.familyMonths()
            .filter { it.month < current }
            .maxByOrNull { it.month }
            ?.netWorth
            ?.toBigDecimalOrNull()
    }
}