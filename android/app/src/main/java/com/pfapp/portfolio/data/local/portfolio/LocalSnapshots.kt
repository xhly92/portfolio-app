package com.pfapp.portfolio.data.local.portfolio

import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.domain.model.FamilyAssetCategory
import com.pfapp.portfolio.domain.model.FamilyAssetSnapshot
import com.pfapp.portfolio.domain.model.MonthlyChange
import com.pfapp.portfolio.domain.model.NetWorthPoint
import com.pfapp.portfolio.domain.model.NetWorthSeries
import com.pfapp.portfolio.domain.model.NetWorthSummary
import com.pfapp.portfolio.domain.model.PerformanceCurve
import com.pfapp.portfolio.domain.model.PerformancePoint
import com.pfapp.portfolio.domain.model.SnapshotPoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 本地快照与趋势（阶段 5 收尾）：服务端定时任务下线后，净值/净资产的时间轴全部由手机自己采样。
 *
 * 采样口径：
 * - 每个组合每天一行 `local_daily_snapshots`（CNY / USD 两套计价一起存，切基准币种不用反算）；
 * - 家庭每天一行 `local_family_net_worth_daily`（含现金/固收/贵金属/投资四类的当日金额，供月度分类贡献）；
 * - 同一天重复采样会覆盖（盘中刷新价格后当日点位跟着最新价走），历史日期不会被动到；
 * - 采样由「打开 App 读一次首页/资产页」触发（见各 Repository 的 summary()），不需要 WorkManager 也能补齐当天。
 */
@Singleton
class LocalSnapshots @Inject constructor(
    private val db: PortfolioDatabase,
    private val readModel: LocalReadModel,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val dao get() = db.portfolioDao()
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    /** 采样节流：同一个进程里同一天最多每 5 分钟写一次，避免 30s 轮询把快照表写爆 */
    @Volatile private var lastPortfolioSampleAt = 0L
    @Volatile private var lastFamilySampleAt = 0L
    private val SAMPLE_INTERVAL_MS = 5 * 60_000L

    fun today(): String = LocalDate.now(zone).toString()

    // ---------------- 采样 ----------------

    /** 所有组合写一条当日净值快照（幂等：同日覆盖）。返回写入条数。 */
    suspend fun samplePortfolios(fx: FxRates, date: String = today()): Int = withContext(io) {
        val nowMs = System.currentTimeMillis()
        if (date == today() && nowMs - lastPortfolioSampleAt < SAMPLE_INTERVAL_MS) return@withContext 0
        val portfolios = dao.portfolios()
        if (portfolios.isEmpty()) return@withContext 0
        val cny = readModel.briefs("CNY", fx).associateBy { it.id }
        val usd = readModel.briefs("USD", fx).associateBy { it.id }
        val now = LocalFormat.nowIso()
        val rows = portfolios.mapNotNull { p ->
            val c = cny[p.id] ?: return@mapNotNull null
            val u = usd[p.id] ?: c
            LocalDailySnapshotEntity(
                portfolioId = p.id,
                snapshotDate = date,
                totalValueCny = money(c.totalValue),
                totalValueUsd = money(u.totalValue),
                totalCostCny = money(c.totalCost),
                totalCostUsd = money(u.totalCost),
                fxRateUsdCny = money(fx.usdCny),
                createdAt = now,
            )
        }
        if (rows.isNotEmpty()) {
            dao.upsertDailySnapshots(rows)
            lastPortfolioSampleAt = nowMs
        }
        rows.size
    }

    /** 家庭净资产写一条当日点位 + 更新当月月度快照（幂等）。 */
    suspend fun sampleFamily(fx: FxRates, date: String = today()): Boolean = withContext(io) {
        val nowMs = System.currentTimeMillis()
        if (date == today() && nowMs - lastFamilySampleAt < SAMPLE_INTERVAL_MS) return@withContext false
        val summary = readModel.familySummary(fx, allowEmpty = true) ?: return@withContext false
        val now = LocalFormat.nowIso()
        fun category(key: String): String? =
            summary.categories.firstOrNull { it.key == key }?.value?.let { money(it) }

        dao.upsertFamilyDays(
            listOf(
                LocalFamilyNetWorthDailyEntity(
                    tradeDate = date,
                    totalAssets = money(summary.totalAssets),
                    totalLiabilities = money(summary.totalLiabilities),
                    netWorth = money(summary.netWorth),
                    cashValue = category(FamilyAssetCategory.CASH.key),
                    fixedValue = category(FamilyAssetCategory.FIXED.key),
                    metalValue = category(FamilyAssetCategory.METAL.key),
                    investValue = category(FamilyAssetCategory.INVESTMENT.key),
                    source = "actual",
                    createdAt = now,
                    updatedAt = now,
                ),
            ),
        )
        val month = date.take(7)
        dao.upsertFamilyMonths(
            listOf(
                LocalFamilyMonthSnapshotEntity(
                    month = month,
                    totalAssets = money(summary.totalAssets),
                    totalLiabilities = money(summary.totalLiabilities),
                    netWorth = money(summary.netWorth),
                    createdAt = now,
                    updatedAt = now,
                ),
            ),
        )
        lastFamilySampleAt = nowMs
        true
    }

    // ---------------- 组合：快照 / 收益曲线 ----------------

    /** 组合净值快照（最近 [days] 天，按日期升序；币种按展示币种取对应列）。 */
    suspend fun portfolioSnapshots(portfolioId: String, days: Int, currency: String): List<SnapshotPoint> =
        withContext(io) {
            val from = LocalDate.now(zone).minusDays(days.toLong().coerceAtLeast(1) - 1)
            dao.dailySnapshots()
                .filter { it.portfolioId == portfolioId && it.snapshotDate >= from.toString() }
                .sortedBy { it.snapshotDate }
                .map { row ->
                    val value = dec(if (currency.uppercase() == "USD") row.totalValueUsd else row.totalValueCny)
                    val cost = dec(if (currency.uppercase() == "USD") row.totalCostUsd else row.totalCostCny)
                    val pnl = value.subtract(cost)
                    SnapshotPoint(
                        date = row.snapshotDate,
                        totalValue = q2(value),
                        totalCost = q2(cost),
                        pnl = q2(pnl),
                        pnlPct = pct(pnl, cost),
                    )
                }
        }

    /**
     * 组合收益曲线：本机采样到的每天市值 + 本机流水现金流，算出**剔除加减仓失真**的累计收益曲线
     * （口径见 [LedgerCalc.adjustedCurve]：累计收益 ÷ 累计投入本金，中途加仓不会虚高）。
     * `portfolioId == null` 时把全部组合按日期加总（首页「全部资产」视角）。
     * 区间：week=7 天、month=30 天、quarter=90 天、year=365 天（本机只有日频快照，没有分时，故不提供「日」档）。
     */
    suspend fun portfolioCurve(
        portfolioId: String?,
        range: String,
        currency: String,
        fx: FxRates,
    ): PerformanceCurve =
        withContext(io) {
            val days = when (range) {
                "week" -> 7
                "quarter" -> 90
                "year" -> 365
                else -> 30
            }
            val from = LocalDate.now(zone).minusDays(days.toLong() - 1).toString()
            val usd = currency.uppercase() == "USD"
            val rows = dao.dailySnapshots()
                .filter { it.snapshotDate >= from && (portfolioId == null || it.portfolioId == portfolioId) }
                .groupBy { it.snapshotDate }
                .toSortedMap()
            val values = rows.map { (date, items) ->
                date to items.fold(BigDecimal.ZERO) { acc, row ->
                    acc.add(dec(if (usd) row.totalValueUsd else row.totalValueCny))
                }
            }
            if (values.isEmpty()) return@withContext emptyCurve(range, currency)

            // 流水现金流（折到展示币种）：已归档的并入期初、期初快照哨兵行、拆股都不算资金进出
            val flows = dao.transactions()
                .filter { it.archived == 0 && it.symbolKey != LedgerCalc.PORTFOLIO_OPENING }
                .filter { portfolioId == null || it.portfolioId == portfolioId }
                .mapNotNull { row ->
                    val cash = LedgerCalc.cashFlowOf(
                        LedgerCalc.Tx(
                            side = row.side,
                            quantity = dec(row.quantity),
                            price = dec(row.price),
                            amount = dec(row.amount),
                            fee = dec(row.fee),
                        ),
                    )
                    if (cash.signum() == 0) return@mapNotNull null
                    LedgerCalc.FlowRow(
                        tradeDate = row.tradeDate,
                        cashFlow = LedgerCalc.convert(cash, row.currency, currency, fx),
                    )
                }

            val adjusted = LedgerCalc.adjustedCurve(values, flows)
            val points = values.mapIndexed { index, (date, value) ->
                PerformancePoint(
                    label = date,
                    value = q2(value),
                    returnPct = adjusted[index].returnPct,
                )
            }
            val last = adjusted.last()
            PerformanceCurve(
                range = range,
                currency = currency.uppercase(),
                points = points,
                baseValue = q2(values.first().second),
                rangeReturn = q2(last.profit),
                rangeReturnPct = last.returnPct,
                startDate = values.first().first,
                endDate = values.last().first,
                estimated = false,
            )
        }

    /** 没攒到点位时给一条空曲线，界面据此提示「还没有足够的历史点位」。 */
    private fun emptyCurve(range: String, currency: String): PerformanceCurve =
        PerformanceCurve(
            range = range,
            currency = currency.uppercase(),
            points = emptyList(),
            baseValue = BigDecimal.ZERO,
            rangeReturn = BigDecimal.ZERO,
            rangeReturnPct = BigDecimal.ZERO,
            startDate = "",
            endDate = "",
            estimated = false,
        )

    // ---------------- 家庭资产：月度快照 / 净资产时间轴 ----------------

    /** 家庭资产月度快照（最近 [limit] 个月，旧→新）。 */
    suspend fun familySnapshots(limit: Int): List<FamilyAssetSnapshot> = withContext(io) {
        val rows = dao.familyMonths().sortedBy { it.month }.takeLast(limit.coerceAtLeast(1))
        rows.mapIndexed { index, row ->
            val netWorth = dec(row.netWorth)
            val prev = rows.getOrNull(index - 1)?.let { dec(it.netWorth) }
            FamilyAssetSnapshot(
                month = row.month,
                totalAssets = q2(dec(row.totalAssets)),
                totalLiabilities = q2(dec(row.totalLiabilities)),
                netWorth = q2(netWorth),
                delta = prev?.let { q2(netWorth.subtract(it)) },
                createdAt = LocalCalc.toMillis(row.createdAt).takeIf { it > 0 }
                    ?.let { java.time.Instant.ofEpochMilli(it) },
            )
        }
    }

    /** 净资产时间轴：1M/3M 按日、6M/1Y/ALL 按月（同月取最后一天的采样子）。 */
    suspend fun netWorthSeries(range: String): NetWorthSeries = withContext(io) {
        val all = dao.familyDays().sortedBy { it.tradeDate }
        val today = LocalDate.now(zone)
        val days = when (range) {
            "1M" -> 31L
            "3M" -> 92L
            "6M" -> 183L
            "1Y" -> 366L
            else -> null
        }
        val windowed = if (days == null) all else all.filter {
            runCatching { LocalDate.parse(it.tradeDate) }.getOrNull()?.let { d ->
                !d.isBefore(today.minusDays(days - 1))
            } ?: false
        }
        val granularity = if (range == "1M" || range == "3M") "day" else "month"
        val picked = if (granularity == "day") windowed else windowed
            .groupBy { it.tradeDate.take(7) }
            .toSortedMap()
            .map { (_, rows) -> rows.last() }

        var prevNet: BigDecimal? = null
        val points = picked.map { row ->
            val net = dec(row.netWorth)
            val delta = prevNet?.let { net.subtract(it) }
            val point = NetWorthPoint(
                date = row.tradeDate,
                month = row.tradeDate.take(7),
                totalAssets = q2(dec(row.totalAssets)),
                totalLiabilities = q2(dec(row.totalLiabilities)),
                netWorth = q2(net),
                delta = delta?.let { q2(it) },
                deltaPct = delta?.let { pct(it, prevNet ?: BigDecimal.ZERO) },
                source = row.source,
            )
            prevNet = net
            point
        }

        val first = points.firstOrNull()
        val last = points.lastOrNull()
        val change = if (first != null && last != null) last.netWorth.subtract(first.netWorth) else null
        val maxDrawdown = drawdown(points.map { it.netWorth })
        NetWorthSeries(
            range = range,
            granularity = granularity,
            points = points,
            summary = NetWorthSummary(
                firstDate = first?.date,
                lastDate = last?.date,
                first = first?.netWorth,
                last = last?.netWorth,
                change = change?.let { q2(it) },
                changePct = change?.let { pct(it, first?.netWorth ?: BigDecimal.ZERO) },
                max = points.maxOfOrNull { it.netWorth },
                min = points.minOfOrNull { it.netWorth },
                maxDrawdown = maxDrawdown,
                avgMonthlyChange = monthlyAverage(points),
                months = points.map { it.month }.distinct().size,
            ),
        )
    }

    /** 每月一行：月末净值 + 环比 + 四类资产贡献（来自每日采样里存下的分类金额）。 */
    suspend fun monthlyChanges(months: Int): List<MonthlyChange> = withContext(io) {
        val rows = dao.familyDays().sortedBy { it.tradeDate }
        val byMonth = rows.groupBy { it.tradeDate.take(7) }.toSortedMap()
            .mapValues { (_, list) -> list.last() }
            .toSortedMap()
        val keys = byMonth.keys.toList().takeLast(months.coerceAtLeast(1))
        keys.mapIndexed { index, month ->
            val row = byMonth.getValue(month)
            val prevKey = keys.getOrNull(index - 1) ?: byMonth.keys.toList()
                .takeWhile { it < month }.lastOrNull()
            val prev = prevKey?.let { byMonth[it] }
            val net = dec(row.netWorth)
            val delta = prev?.let { net.subtract(dec(it.netWorth)) }
            MonthlyChange(
                month = month,
                date = row.tradeDate,
                netWorth = q2(net),
                totalAssets = q2(dec(row.totalAssets)),
                totalLiabilities = q2(dec(row.totalLiabilities)),
                delta = delta?.let { q2(it) },
                deltaPct = delta?.let { pct(it, prev?.let { p -> dec(p.netWorth) } ?: BigDecimal.ZERO) },
                changeBy = prev?.let { p ->
                    linkedMapOf(
                        FamilyAssetCategory.CASH.key to diff(row.cashValue, p.cashValue),
                        FamilyAssetCategory.FIXED.key to diff(row.fixedValue, p.fixedValue),
                        FamilyAssetCategory.METAL.key to diff(row.metalValue, p.metalValue),
                        FamilyAssetCategory.INVESTMENT.key to diff(row.investValue, p.investValue),
                    )
                },
                source = row.source,
            )
        }
    }

    /** 补录某个历史月的净资产（按当月最后一天落一条 manual 点位，同时更新月度快照）。 */
    suspend fun backfillMonth(
        month: String,
        netWorth: BigDecimal?,
        totalAssets: BigDecimal?,
        totalLiabilities: BigDecimal?,
    ): Boolean = withContext(io) {
        val first = runCatching { java.time.YearMonth.parse(month) }.getOrNull() ?: return@withContext false
        val date = first.atEndOfMonth()
        val assets = totalAssets ?: netWorth?.add(totalLiabilities ?: BigDecimal.ZERO)
        val liabilities = totalLiabilities ?: BigDecimal.ZERO
        val net = netWorth ?: assets?.subtract(liabilities)
        if (assets == null || net == null) return@withContext false
        val now = LocalFormat.nowIso()
        dao.upsertFamilyDays(
            listOf(
                LocalFamilyNetWorthDailyEntity(
                    tradeDate = date.toString(),
                    totalAssets = money(assets),
                    totalLiabilities = money(liabilities),
                    netWorth = money(net),
                    source = "manual",
                    createdAt = now,
                    updatedAt = now,
                ),
            ),
        )
        dao.upsertFamilyMonths(
            listOf(
                LocalFamilyMonthSnapshotEntity(
                    month = month,
                    totalAssets = money(assets),
                    totalLiabilities = money(liabilities),
                    netWorth = money(net),
                    createdAt = now,
                    updatedAt = now,
                ),
            ),
        )
        true
    }

    /** 删除一条手工补录的点位（实际采样点不允许删）。 */
    suspend fun deleteManualPoint(date: String): Boolean = withContext(io) {
        val row = dao.familyDay(date) ?: return@withContext false
        if (row.source != "manual") return@withContext false
        dao.deleteFamilyDay(date)
        true
    }

    // ---------------- 小工具 ----------------

    private fun money(value: BigDecimal): String =
        value.setScale(6, RoundingMode.HALF_UP).toPlainString()

    private fun dec(text: String?): BigDecimal =
        text?.takeIf { it.isNotBlank() }?.toBigDecimalOrNull() ?: BigDecimal.ZERO

    private fun q2(value: BigDecimal): BigDecimal = value.setScale(2, RoundingMode.HALF_UP)

    private fun pct(part: BigDecimal, base: BigDecimal): BigDecimal =
        if (base.signum() == 0) BigDecimal.ZERO
        else part.multiply(BigDecimal(100)).divide(base, 2, RoundingMode.HALF_UP)

    private fun diff(current: String?, previous: String?): BigDecimal? {
        if (current == null && previous == null) return null
        return q2(dec(current).subtract(dec(previous)))
    }

    /** 最大回撤（正数表示跌幅，%）。 */
    private fun drawdown(values: List<BigDecimal>): BigDecimal? {
        if (values.size < 2) return null
        var peak = values.first()
        var worst = BigDecimal.ZERO
        values.forEach { v ->
            if (v > peak) peak = v
            if (peak.signum() > 0) {
                val dd = peak.subtract(v).multiply(BigDecimal(100)).divide(peak, 2, RoundingMode.HALF_UP)
                if (dd > worst) worst = dd
            }
        }
        return worst
    }

    /** 月度平均变化：按「每月最后一天」的净值差求平均。 */
    private fun monthlyAverage(points: List<NetWorthPoint>): BigDecimal? {
        val monthly = points.groupBy { it.month }.toSortedMap().map { (_, list) -> list.last().netWorth }
        if (monthly.size < 2) return null
        val total = monthly.last().subtract(monthly.first())
        return total.divide(BigDecimal(monthly.size - 1), 2, RoundingMode.HALF_UP)
    }
}