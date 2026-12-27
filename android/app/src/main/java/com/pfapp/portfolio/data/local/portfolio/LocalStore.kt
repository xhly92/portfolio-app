package com.pfapp.portfolio.data.local.portfolio

import androidx.room.withTransaction
import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.api.FamilyAssetSummaryOutDto
import com.pfapp.portfolio.data.api.HoldingViewDto
import com.pfapp.portfolio.data.api.OverviewOutDto
import com.pfapp.portfolio.data.api.PortfolioSummaryOutDto
import com.pfapp.portfolio.domain.model.ClosedPosition
import com.pfapp.portfolio.domain.model.TxPeriodStat
import com.pfapp.portfolio.domain.model.LedgerBook
import com.pfapp.portfolio.domain.model.LedgerHolding
import com.pfapp.portfolio.domain.model.TransactionRecord
import com.pfapp.portfolio.domain.model.TransactionsPage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import com.pfapp.portfolio.data.local.IoDispatcher

private const val MC_SCALE = 34
private val MC = java.math.MathContext(MC_SCALE, RoundingMode.HALF_UP)

/** 本机个人数据的条数快照（设置页展示 / 空状态判断）。 */
data class LocalDataCounts(
    val portfolios: Int = 0,
    val holdings: Int = 0,
    val assets: Int = 0,
    val dailySnapshots: Int = 0,
    val familyItems: Int = 0,
    val familyMonths: Int = 0,
    val familyDays: Int = 0,
    val aiReports: Int = 0,
) {
    val isEmpty: Boolean get() = portfolios == 0 && familyItems == 0 && aiReports == 0
}

/** 统一数值/时间格式：写入本地库和备份文件永远是 6 位小数字符串 + ISO8601 UTC。 */
object LocalFormat {
    private const val SIX = 6
    private val iso = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(java.time.ZoneOffset.UTC)

    fun money(value: String?): String {
        if (value.isNullOrBlank()) return "0.000000"
        return try {
            BigDecimal(value.trim()).setScale(SIX, RoundingMode.HALF_UP).toPlainString()
        } catch (e: NumberFormatException) {
            "0.000000"
        }
    }

    fun moneyOpt(value: String?): String? = value?.takeIf { it.isNotBlank() }?.let { money(it) }

    fun nowIso(): String = iso.format(Instant.now())
}

/** 直连行情结果 → 本地写入结构（价格/昨收/名称/币种/时间）。 */
fun com.pfapp.portfolio.core.market.DirectQuoteClient.Quote.toQuoteUpdate(): QuoteUpdate = QuoteUpdate(
    symbolKey = symbolKey,
    name = name,
    price = price,
    prevClose = prevClose,
    currency = currency,
    ts = ts?.toString(),
)

/** 手机直连行情源取回来的一条价格（与网络实现解耦，LocalStore 只认这份结构）。 */
data class QuoteUpdate(
    val symbolKey: String,
    val name: String?,
    val price: BigDecimal,
    val prevClose: BigDecimal?,
    val currency: String,
    val ts: String?,
)

/** 本机标的元数据的「读出来」结构（资产详情页 / 行业手改用，不依赖 Room 实体）。 */
data class LocalAssetInfo(
    val symbolKey: String,
    val market: String,
    val assetType: String,
    val name: String,
    val nameEn: String?,
    val pinyin: String?,
    val currency: String,
    val sector: String?,
    val sectorSource: String,
    val lastPrice: BigDecimal?,
    val prevClose: BigDecimal?,
    val priceTs: String?,
    val priceSource: String?,
)

/**
 * 本地个人数据仓库：服务端每次返回概览 / 组合详情 / 家庭资产后，把「用户自己录进去的东西」
 * 落一份到手机本地库，保证导出备份里有真数据；同时提供条数统计与整库清空。
 */
@Singleton
class LocalStore @Inject constructor(
    private val db: PortfolioDatabase,
    private val settingsRepository: SettingsRepository,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val dao get() = db.portfolioDao()

    private suspend fun touchModified() {
        runCatching { settingsRepository.markDataModified() }
    }

    /**
     * 落一份 AI 诊断报告（本地化后服务端不落库，报告只存在手机上）。
     * 同一 scope 只保留最新一条，旧的一并清掉，避免越攒越多。
     */
    suspend fun saveAiReport(row: LocalAiReportEntity) = withContext(io) {
        dao.clearAiReportsOfScope(row.scopeKey)
        dao.upsertAiReports(listOf(row))
        touchModified()
    }

    /** 当前 scope 的最新一份本地报告（没有就返回 null）。 */
    suspend fun latestAiReport(scopeKey: String): LocalAiReportEntity? = withContext(io) {
        dao.latestAiReportOfScope(scopeKey)
    }

    suspend fun counts(): LocalDataCounts = withContext(io) {
        LocalDataCounts(
            portfolios = dao.portfolios().size,
            holdings = dao.holdings().size,
            assets = dao.assets().size,
            dailySnapshots = dao.dailySnapshots().size,
            familyItems = dao.familyItems().size,
            familyMonths = dao.familyMonths().size,
            familyDays = dao.familyDays().size,
            aiReports = dao.aiReports().size,
        )
    }

    /** 首页概览：组合清单（不含持仓，持仓按组合从 summary 落库）+ 标的元数据。 */
    suspend fun mirrorOverview(dto: OverviewOutDto) = withContext(io) {
        val now = LocalFormat.nowIso()
        db.withTransaction {
            val existing = dao.portfolios().associateBy { it.id }
            val incoming = dto.portfolios.mapNotNull { brief ->
                if (brief.id.isBlank()) null else LocalPortfolioEntity(
                    id = brief.id,
                    name = brief.name,
                    baseCurrency = brief.baseCurrency,
                    realizedPnl = LocalFormat.money(brief.realizedPnlBase),
                    createdAt = existing[brief.id]?.createdAt,
                    updatedAt = now,
                )
            }
            if (incoming.isNotEmpty()) {
                dao.upsertPortfolios(incoming)
                // 服务端已删除的组合，本机同步删掉（持仓/快照随外键级联）
                val keep = incoming.map { it.id }.toSet()
                existing.keys.filterNot { it in keep }.forEach { dao.deletePortfolio(it) }
            }
            val assets = dto.holdings.mapNotNull { it.toLocalAsset(now) }
            if (assets.isNotEmpty()) dao.upsertAssets(assets)
        }
    }

    /** 单组合详情：组合本身（含 createdAt）+ 该组合的持仓（按组合整组替换）。 */
    suspend fun mirrorSummary(dto: PortfolioSummaryOutDto) = withContext(io) {
        val portfolioId = dto.portfolio.id
        if (portfolioId.isBlank()) return@withContext
        val now = LocalFormat.nowIso()
        db.withTransaction {
            val existing = dao.portfolio(portfolioId)
            dao.upsertPortfolios(
                listOf(
                    LocalPortfolioEntity(
                        id = portfolioId,
                        name = dto.portfolio.name,
                        baseCurrency = dto.portfolio.baseCurrency,
                        realizedPnl = LocalFormat.money(dto.portfolio.realizedPnl),
                        createdAt = existing?.createdAt ?: dto.portfolio.createdAt,
                        updatedAt = now,
                    ),
                ),
            )
            val incoming = dto.holdings.mapNotNull { it.toLocalHolding(portfolioId, now) }
            val keep = incoming.map { it.symbolKey }.toSet()
            dao.holdingsOf(portfolioId).filterNot { it.symbolKey in keep }.forEach {
                dao.deleteHolding(portfolioId, it.symbolKey)
            }
            if (incoming.isNotEmpty()) dao.upsertHoldings(incoming)
            val assets = dto.holdings.mapNotNull { it.toLocalAsset(now) }
            if (assets.isNotEmpty()) dao.upsertAssets(assets)
        }
    }

    /** 家庭资产：条目整表替换（投资项不落库，实时取组合市值）。 */
    suspend fun mirrorFamilySummary(dto: FamilyAssetSummaryOutDto) = withContext(io) {
        val now = LocalFormat.nowIso()
        db.withTransaction {
            val existing = dao.familyItems().associateBy { it.id }
            val incoming = dto.items.filter { it.id.isNotBlank() }.map { item ->
                LocalFamilyAssetItemEntity(
                    id = item.id,
                    category = item.category,
                    name = item.name,
                    amount = LocalFormat.money(item.amount),
                    currency = item.currency,
                    note = item.note,
                    subType = item.subType,
                    annualRate = LocalFormat.moneyOpt(item.annualRate),
                    startDate = item.startDate,
                    maturityDate = item.maturityDate,
                    metalKind = item.metalKind,
                    metalForm = item.metalForm,
                    grams = LocalFormat.moneyOpt(item.grams),
                    unitPrice = LocalFormat.moneyOpt(item.unitPrice),
                    createdAt = existing[item.id]?.createdAt,
                    updatedAt = item.updatedAt ?: now,
                )
            }
            val keep = incoming.map { it.id }.toSet()
            existing.keys.filterNot { it in keep }.forEach { dao.deleteFamilyItem(it) }
            if (incoming.isNotEmpty()) dao.upsertFamilyItems(incoming)
        }
    }

    /**
     * 把手机直连行情源取到的最新价写进本地标的表（用户自己的成本/数量完全不动）。
     * 返回成功写入的条数；空输入直接跳过。
     */
    suspend fun applyQuotes(quotes: Collection<QuoteUpdate>): Int = withContext(io) {
        if (quotes.isEmpty()) return@withContext 0
        val now = LocalFormat.nowIso()
        var written = 0
        db.withTransaction {
            val existing = dao.assets().associateBy { it.symbolKey }
            val rows = quotes.mapNotNull { q ->
                if (q.symbolKey.isBlank() || q.price.signum() <= 0) return@mapNotNull null
                val old = existing[q.symbolKey]
                LocalAssetEntity(
                    symbolKey = q.symbolKey,
                    market = old?.market?.ifBlank { null } ?: q.symbolKey.substringBefore(":").uppercase(),
                    assetType = old?.assetType ?: "STOCK",
                    name = q.name?.takeIf { it.isNotBlank() } ?: old?.name.orEmpty(),
                    nameEn = old?.nameEn,
                    pinyin = old?.pinyin,
                    currency = q.currency.takeIf { it.isNotBlank() } ?: old?.currency ?: "USD",
                    sector = old?.sector,
                    sectorSource = old?.sectorSource ?: "auto",
                    lastPrice = LocalFormat.money(q.price.toPlainString()),
                    prevClose = q.prevClose?.let { LocalFormat.money(it.toPlainString()) } ?: old?.prevClose,
                    priceTs = q.ts ?: old?.priceTs,
                    priceSource = "direct",
                    updatedAt = now,
                ).also { written++ }
            }
            if (rows.isNotEmpty()) dao.upsertAssets(rows)
        }
        written
    }

    suspend fun clearAll() = withContext(io) {
        db.withTransaction {
            dao.clearTransactions()
            dao.clearOpenings()
            dao.clearHoldings()
            dao.clearDailySnapshots()
            dao.clearPortfolios()
            dao.clearAssets()
            dao.clearFamilyItems()
            dao.clearFamilyMonths()
            dao.clearFamilyDays()
            dao.clearAiReports()
        }
    }

    // ---------------- 本机写路径（阶段 5）：增删改直接落本地库，不再经过服务端 ----------------

    /** 新建组合：本地生成 id，返回给调用方做选中态 */
    suspend fun createPortfolio(name: String, baseCurrency: String, realizedPnl: BigDecimal?): String =
        withContext(io) {
            val id = java.util.UUID.randomUUID().toString()
            val now = LocalFormat.nowIso()
            dao.upsertPortfolios(
                listOf(
                    LocalPortfolioEntity(
                        id = id,
                        name = name.trim(),
                        baseCurrency = baseCurrency,
                        realizedPnl = LocalFormat.money(realizedPnl?.toPlainString()),
                        createdAt = now,
                        updatedAt = now,
                    ),
                ),
            )
            touchModified()
            id
        }

    /**
     * 改组合（名称 / 基准币种 / 手填已实现盈亏），并保证台账联动不被旧期初覆盖：
     *
     * 1. **改基准币种**：`realized_pnl` 与 `__portfolio__` 期初按当前汇率换算（¥7000 → $1000，而不是 $7000）；
     * 2. **手改已实现盈亏**：反过来算期初（`期初 = 用户填的数 − 各标的流水已实现`），
     *    这样下一次 `settlePortfolio()` 算出来的合计仍然是用户填的那个数，不会被旧期初静默盖掉；
     * 3. 改完立刻重算一次，界面看到的数字与「期初 + 流水」口径一致。
     */
    suspend fun updatePortfolio(
        id: String,
        name: String?,
        baseCurrency: String?,
        realizedPnl: BigDecimal?,
        fx: FxRates = FxRates.NONE,
    ) = withContext(io) {
        db.withTransaction {
            val cur = dao.portfolio(id) ?: return@withTransaction
            val now = LocalFormat.nowIso()
            val oldBase = cur.baseCurrency.ifBlank { "CNY" }
            val newBase = baseCurrency?.trim()?.takeIf { it.isNotBlank() } ?: oldBase
            val baseChanged = !oldBase.equals(newBase, ignoreCase = true)
            var realized = realizedPnl ?: cur.realizedPnl.toBigDecimalOrNull() ?: BigDecimal.ZERO
            if (baseChanged) realized = fx.convert(realized, oldBase, newBase)
            realized = realized.setScale(6, RoundingMode.HALF_UP)

            val opening = dao.opening(id, LedgerCalc.PORTFOLIO_OPENING)
            if (opening != null) {
                var openRealized = opening.openRealized.toBigDecimalOrNull() ?: BigDecimal.ZERO
                if (baseChanged) openRealized = fx.convert(openRealized, oldBase, newBase)
                if (realizedPnl != null) {
                    // 反算期初：合计（期初 + 流水）= 用户这次填的数
                    openRealized = realized.subtract(ledgerRealizedSum(id, newBase, fx), MC)
                }
                dao.upsertOpenings(
                    listOf(
                        opening.copy(
                            openRealized = LocalFormat.money(openRealized.toPlainString()),
                            updatedAt = now,
                        ),
                    ),
                )
            }

            dao.upsertPortfolios(
                listOf(
                    cur.copy(
                        name = name?.trim()?.takeIf { it.isNotEmpty() } ?: cur.name,
                        baseCurrency = newBase,
                        realizedPnl = LocalFormat.money(realized.toPlainString()),
                        updatedAt = now,
                    ),
                ),
            )
            // 只有动了币种或已实现盈亏才需要重算；纯改名不碰任何持仓 / 流水
            if (realizedPnl != null || baseChanged) settleLocked(id, fx)
        }
        touchModified()
    }

    /** 删除组合：显式清流水与期初，再删组合（外键 CASCADE 同时生效，旧库也不会留孤儿行） */
    suspend fun deletePortfolio(id: String) = withContext(io) {
        db.withTransaction {
            dao.deleteTransactionsOf(id)
            dao.deleteOpeningsOf(id)
            dao.deletePortfolio(id)
        }
        touchModified()
    }

    /**
     * 加仓 / 新建持仓：同一标的存在时按「加权平均成本」合并（与后端 holding 唯一约束同义）。
     * 同时保证 `local_assets` 里有这条标的的元数据，离线也能把持仓显示完整。
     */
    suspend fun addHolding(
        portfolioId: String,
        symbolKey: String,
        market: String,
        assetType: String,
        name: String,
        currency: String,
        lastPrice: BigDecimal?,
        prevClose: BigDecimal?,
        quantity: BigDecimal,
        avgCost: BigDecimal,
        fx: FxRates = FxRates.NONE,
    ) = withContext(io) {
        val now = LocalFormat.nowIso()
        db.withTransaction {
            val old = dao.holding(portfolioId, symbolKey)
            val newQty = (old?.quantity?.toBigDecimalOrNull() ?: BigDecimal.ZERO).add(quantity)
            val newCost = if (old != null) {
                LocalCalc.mergeAvgCost(
                    oldQuantity = old.quantity.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                    oldAvgCost = old.avgCost.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                    addQuantity = quantity,
                    addAvgCost = avgCost,
                )
            } else {
                avgCost
            }
            dao.upsertHoldings(
                listOf(
                    LocalHoldingEntity(
                        id = old?.id ?: java.util.UUID.randomUUID().toString(),
                        portfolioId = portfolioId,
                        symbolKey = symbolKey,
                        quantity = LocalFormat.money(newQty.toPlainString()),
                        avgCost = LocalFormat.money(newCost.toPlainString()),
                        createdAt = old?.createdAt ?: now,
                        updatedAt = now,
                    ),
                ),
            )
            val asset = dao.assetsByKeys(listOf(symbolKey)).firstOrNull()
            dao.upsertAssets(
                listOf(
                    LocalAssetEntity(
                        symbolKey = symbolKey,
                        market = asset?.market?.ifBlank { null } ?: market,
                        assetType = asset?.assetType ?: assetType,
                        name = asset?.name?.takeIf { it.isNotBlank() } ?: name,
                        nameEn = asset?.nameEn,
                        pinyin = asset?.pinyin,
                        currency = asset?.currency?.ifBlank { null } ?: currency,
                        sector = asset?.sector,
                        sectorSource = asset?.sectorSource ?: "auto",
                        lastPrice = lastPrice?.let { LocalFormat.money(it.toPlainString()) } ?: asset?.lastPrice,
                        prevClose = prevClose?.let { LocalFormat.money(it.toPlainString()) } ?: asset?.prevClose,
                        priceTs = asset?.priceTs,
                        priceSource = asset?.priceSource,
                        updatedAt = now,
                    ),
                ),
            )
            // 台账联动：这个标的已经有流水时，本次「加仓」记成一笔买入（价格即用户填的成本价），
            // 由结算统一重算数量与成本；还没有流水时，把合并后的持仓直接当作期初。
            val hasLiveLedger = dao.transactionsOfSymbol(portfolioId, symbolKey).any { it.archived == 0 }
            if (hasLiveLedger) {
                ensurePortfolioOpening(portfolioId)
                ensureSymbolOpening(portfolioId, symbolKey)
                dao.upsertTransactions(
                    listOf(
                        LocalTransactionEntity(
                            id = java.util.UUID.randomUUID().toString(),
                            portfolioId = portfolioId,
                            symbolKey = symbolKey,
                            side = LedgerCalc.SIDE_BUY,
                            tradeDate = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString(),
                            quantity = LocalFormat.money(quantity.toPlainString()),
                            price = LocalFormat.money(avgCost.toPlainString()),
                            currency = asset?.currency?.takeIf { it.isNotBlank() } ?: currency,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    ),
                )
                settlePortfolio(portfolioId, fx)
            } else {
                dao.upsertOpenings(
                    listOf(
                        LocalLedgerOpeningEntity(
                            portfolioId = portfolioId,
                            symbolKey = symbolKey,
                            openQuantity = LocalFormat.money(newQty.toPlainString()),
                            openAvgCost = LocalFormat.money(newCost.toPlainString()),
                            updatedAt = now,
                        ),
                    ),
                )
            }
        }
        touchModified()
    }

    /**
     * 持仓行在展示层用的 id 是 `symbolKey@portfolioId`（见 `LocalCalc` 的 HoldingBasic），
     * 而 Room 主键是它自己生成的 uuid。这里把两种 id 都解析成真正的主键，解析不到返回 null。
     */
    private suspend fun resolvedHoldingId(holdingId: String): String? {
        dao.holdingById(holdingId)?.let { return it.id }
        val (symbolKey, portfolioId) = LocalCalc.splitHoldingDisplayId(holdingId) ?: return null
        return dao.holding(portfolioId, symbolKey)?.id
    }

    /** 改持仓：只动数量与成本（不动标的元数据）；找不到这一行返回 false，让上层给出提示而不是假装成功 */
    suspend fun updateHolding(
        holdingId: String,
        quantity: BigDecimal,
        avgCost: BigDecimal,
        fx: FxRates = FxRates.NONE,
    ): Boolean = withContext(io) {
        val id = resolvedHoldingId(holdingId) ?: return@withContext false
        val cur = dao.holdingById(id) ?: return@withContext false
        db.withTransaction {
            dao.upsertHoldings(
                listOf(
                    cur.copy(
                        quantity = LocalFormat.money(quantity.toPlainString()),
                        avgCost = LocalFormat.money(avgCost.toPlainString()),
                        updatedAt = LocalFormat.nowIso(),
                    ),
                ),
            )
            // 手改持仓 = 把该标的历史流水折进期初（归档），再以手改值作为新期初
            foldSymbolIntoOpening(cur.portfolioId, cur.symbolKey, quantity, avgCost, fx)
            settlePortfolio(cur.portfolioId, fx)
        }
        touchModified()
        true
    }

    /** 删持仓：支持 `symbolKey@portfolioId` 与 Room 主键两种 id；找不到返回 false */
    suspend fun deleteHoldingById(holdingId: String, fx: FxRates = FxRates.NONE): Boolean = withContext(io) {
        val id = resolvedHoldingId(holdingId) ?: return@withContext false
        val cur = dao.holdingById(id) ?: return@withContext false
        db.withTransaction {
            // 删持仓 = 期初归零，并把累计已实现并入组合期初，保证已实现盈亏不断档
            foldSymbolIntoOpening(cur.portfolioId, cur.symbolKey, BigDecimal.ZERO, BigDecimal.ZERO, fx)
            dao.deleteHoldingById(id)
            settlePortfolio(cur.portfolioId, fx)
        }
        touchModified()
        true
    }

    /** 家庭资产条目：新建（本地生成 id）/ 修改（按 id 覆盖，保留 createdAt） */
    suspend fun upsertFamilyItem(
        id: String?,
        category: String,
        name: String,
        amount: BigDecimal,
        currency: String,
        note: String?,
        subType: String?,
        annualRate: BigDecimal?,
        startDate: String?,
        maturityDate: String?,
        metalKind: String?,
        metalForm: String?,
        grams: BigDecimal?,
        unitPrice: BigDecimal?,
    ): String = withContext(io) {
        val now = LocalFormat.nowIso()
        val targetId = id ?: java.util.UUID.randomUUID().toString()
        val old = dao.familyItem(targetId)
        dao.upsertFamilyItems(
            listOf(
                LocalFamilyAssetItemEntity(
                    id = targetId,
                    category = category,
                    name = name.trim(),
                    amount = LocalFormat.money(amount.toPlainString()),
                    currency = currency,
                    note = note?.trim()?.takeIf { it.isNotEmpty() },
                    subType = subType,
                    annualRate = annualRate?.let { LocalFormat.money(it.toPlainString()) },
                    startDate = startDate,
                    maturityDate = maturityDate,
                    metalKind = metalKind,
                    metalForm = metalForm,
                    grams = grams?.let { LocalFormat.money(it.toPlainString()) },
                    unitPrice = unitPrice?.let { LocalFormat.money(it.toPlainString()) },
                    createdAt = old?.createdAt ?: now,
                    updatedAt = now,
                ),
            ),
        )
        touchModified()
        targetId
    }

    suspend fun deleteFamilyItem(id: String) = withContext(io) {
        dao.deleteFamilyItem(id)
        touchModified()
    }

    // ---------------- 交易流水台账（记账与收益） ----------------

    private fun LocalTransactionEntity.toTx(): LedgerCalc.Tx = LedgerCalc.Tx(
        side = side,
        quantity = quantity.toBigDecimalOrNull() ?: BigDecimal.ZERO,
        price = price.toBigDecimalOrNull() ?: BigDecimal.ZERO,
        amount = amount.toBigDecimalOrNull() ?: BigDecimal.ZERO,
        fee = fee.toBigDecimalOrNull() ?: BigDecimal.ZERO,
    )

    private fun symbolCurrency(symbolKey: String, assetMap: Map<String, LocalAssetEntity>): String =
        assetMap[symbolKey.uppercase()]?.currency?.takeIf { it.isNotBlank() }
            ?: when (symbolKey.substringBefore(':').uppercase()) {
                "US" -> "USD"
                "CN" -> "CNY"
                "HK" -> "HKD"
                else -> "CNY"
            }

    /** 某个标的按「期初 + 未归档流水」重放后的状态。 */
    private data class SymbolSettle(
        val symbolKey: String,
        val state: LedgerCalc.State,
    )

    /**
     * 结算范围 = 「有未归档流水的标的」∪「有期初的标的」（不含 `__portfolio__`）。
     *
     * 为什么要带期初那一半：删掉某标的**最后一笔**未归档流水后，`live` 里已经没有这个标的了，
     * 只遍历 `live` 会让 `local_holdings` 永远停在删除前的数量 / 成本上（既不会回滚，也不会被清掉）。
     * 带上期初后，没有流水时重放结果就等于期初，期初为 0 就把这条持仓删掉 —— 与手算一致。
     */
    private suspend fun replaySymbols(portfolioId: String): List<SymbolSettle> {
        val liveBySymbol = dao.transactionsOf(portfolioId)
            .filter { it.archived == 0 }
            .groupBy { it.symbolKey }
        val openingSymbols = dao.openings()
            .filter { it.portfolioId == portfolioId && it.symbolKey != LedgerCalc.PORTFOLIO_OPENING }
            .map { it.symbolKey }
        val symbols = LinkedHashSet<String>()
        symbols.addAll(liveBySymbol.keys)
        symbols.addAll(openingSymbols)
        return symbols.mapNotNull { symbolKey ->
            ensureSymbolOpening(portfolioId, symbolKey)
            val open = dao.opening(portfolioId, symbolKey) ?: return@mapNotNull null
            val state = LedgerCalc.replay(
                openQuantity = open.openQuantity.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                openAvgCost = open.openAvgCost.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                openRealized = BigDecimal.ZERO,
                txs = liveBySymbol[symbolKey].orEmpty().map { it.toTx() },
            )
            SymbolSettle(symbolKey, state)
        }
    }

    /** 各标的流水已实现（不含组合期初）折算到 [base] 的合计；手改已实现盈亏时靠它反算期初。 */
    private suspend fun ledgerRealizedSum(portfolioId: String, base: String, fx: FxRates): BigDecimal {
        val assetMap = dao.assets().associateBy { it.symbolKey.uppercase() }
        return replaySymbols(portfolioId).fold(BigDecimal.ZERO) { acc, s ->
            acc.add(fx.convert(s.state.realized, symbolCurrency(s.symbolKey, assetMap), base), MC)
        }
    }

    /** 组合级期初已实现盈亏：第一次记账时把用户手填的那个数固化成期初，之后只改期初不再改结果。 */
    private suspend fun ensurePortfolioOpening(portfolioId: String) {
        if (dao.opening(portfolioId, LedgerCalc.PORTFOLIO_OPENING) != null) return
        val cur = dao.portfolio(portfolioId) ?: return
        dao.upsertOpenings(
            listOf(
                LocalLedgerOpeningEntity(
                    portfolioId = portfolioId,
                    symbolKey = LedgerCalc.PORTFOLIO_OPENING,
                    openRealized = LocalFormat.money(cur.realizedPnl),
                    updatedAt = LocalFormat.nowIso(),
                ),
            ),
        )
    }

    /** 标的期初持仓：第一次给这个标的记账时，把当时的持仓数量 / 成本当作期初。 */
    private suspend fun ensureSymbolOpening(portfolioId: String, symbolKey: String) {
        if (dao.opening(portfolioId, symbolKey) != null) return
        val h = dao.holding(portfolioId, symbolKey)
        dao.upsertOpenings(
            listOf(
                LocalLedgerOpeningEntity(
                    portfolioId = portfolioId,
                    symbolKey = symbolKey,
                    openQuantity = LocalFormat.money(h?.quantity ?: "0"),
                    openAvgCost = LocalFormat.money(h?.avgCost ?: "0"),
                    updatedAt = LocalFormat.nowIso(),
                ),
            ),
        )
    }

    /**
     * 结算一个组合：从期初 + 该组合全部未归档流水重放出每个标的的数量 / 成本，
     * 物化回 `local_holdings`，并把「期初已实现 + 各标的流水已实现」写进 `local_portfolios.realized_pnl`。
     * 幂等：没有流水时结果等于期初，不会改动任何现有数字。
     */
    suspend fun settlePortfolio(portfolioId: String, fx: FxRates = FxRates.NONE) = withContext(io) {
        db.withTransaction { settleLocked(portfolioId, fx) }
    }

    /** [settlePortfolio] 的事务内版本（调用方已经在事务里时用，避免嵌套事务）。 */
    private suspend fun settleLocked(portfolioId: String, fx: FxRates) {
        ensurePortfolioOpening(portfolioId)
        val portfolio = dao.portfolio(portfolioId) ?: return
        val base = portfolio.baseCurrency.ifBlank { "CNY" }
        val assetMap = dao.assets().associateBy { it.symbolKey.uppercase() }
        val now = LocalFormat.nowIso()
        var realizedBase = dao.opening(portfolioId, LedgerCalc.PORTFOLIO_OPENING)
            ?.openRealized?.toBigDecimalOrNull() ?: BigDecimal.ZERO

        replaySymbols(portfolioId).forEach { (symbolKey, state) ->
            val existing = dao.holding(portfolioId, symbolKey)
            if (state.quantity.signum() > 0) {
                dao.upsertHoldings(
                    listOf(
                        LocalHoldingEntity(
                            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                            portfolioId = portfolioId,
                            symbolKey = symbolKey,
                            quantity = LocalFormat.money(state.quantity.toPlainString()),
                            avgCost = LocalFormat.money(state.avgCost.toPlainString()),
                            createdAt = existing?.createdAt ?: now,
                            updatedAt = now,
                        ),
                    ),
                )
            } else if (existing != null) {
                // 清仓（含「删掉最后一笔流水后回滚到期初 0」）：删掉物料化的持仓行，流水与期初都保留
                dao.deleteHolding(portfolioId, symbolKey)
            }
            realizedBase = realizedBase.add(
                fx.convert(
                    state.realized,
                    symbolCurrency(symbolKey, assetMap),
                    base,
                ),
                MC,
            )
        }

        if (realizedBase.compareTo(portfolio.realizedPnl.toBigDecimalOrNull() ?: BigDecimal.ZERO) != 0) {
            dao.upsertPortfolios(
                listOf(
                    portfolio.copy(
                        realizedPnl = LocalFormat.money(realizedBase.toPlainString()),
                        updatedAt = now,
                    ),
                ),
            )
        }
    }

    /** 组合基准币种（已实现盈亏的累计口径）；找不到组合时按 CNY。 */
    suspend fun baseCurrency(portfolioId: String): String = withContext(io) {
        dao.portfolio(portfolioId)?.baseCurrency?.takeIf { it.isNotBlank() } ?: "CNY"
    }

    /** 流水页所需全部数据（汇总 + 明细 + 可记标的）。fx 用于把各标的已实现折算到组合基准币种。 */
    suspend fun transactionsPage(portfolioId: String, fx: FxRates): TransactionsPage = withContext(io) {
        settlePortfolio(portfolioId, fx)
        db.withTransaction {
            val portfolio = dao.portfolio(portfolioId)
                ?: return@withTransaction TransactionsPage(portfolioId = portfolioId, portfolioName = "", baseCurrency = "CNY")
            val base = portfolio.baseCurrency.ifBlank { "CNY" }
            val assetMap = dao.assets().associateBy { it.symbolKey.uppercase() }
            val openings = dao.openings().filter { it.portfolioId == portfolioId }
                .associateBy { it.symbolKey }
            val opening = openings[LedgerCalc.PORTFOLIO_OPENING]
                ?.openRealized?.toBigDecimalOrNull() ?: BigDecimal.ZERO

            var sum = BigDecimal.ZERO
            val rows = mutableListOf<TransactionRecord>()
            // 「记一笔」面板校验用的台账上下文：期初 + 未归档流水（升序，与结算顺序一致）
            val books = LinkedHashMap<String, LedgerBook>()
            // 已清仓标的：有流水、有期初，重放后数量归零（持仓行已被结算删掉）
            val closed = mutableListOf<ClosedPosition>()
            dao.transactionsOf(portfolioId).groupBy { it.symbolKey }.forEach { (symbolKey, list) ->
                val symbol = symbolKey.substringAfter(':')
                val asset = assetMap[symbolKey.uppercase()]
                val currency = symbolCurrency(symbolKey, assetMap)
                val open = openings[symbolKey]
                val live = list.filter { it.archived == 0 }
                val (state, steps) = LedgerCalc.replaySteps(
                    openQuantity = open?.openQuantity?.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                    openAvgCost = open?.openAvgCost?.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                    openRealized = BigDecimal.ZERO,
                    txs = live.map { it.toTx() },
                )
                if (live.isNotEmpty() && open != null) {
                    sum = sum.add(fx.convert(state.realized, currency, base), MC)
                }
                if (live.isNotEmpty() && open != null && state.quantity.signum() == 0) {
                    closed += ClosedPosition(
                        symbolKey = symbolKey,
                        symbol = symbol,
                        name = asset?.name?.takeIf { it.isNotBlank() } ?: symbol,
                        currency = currency,
                        realizedBase = LocalCalc.convert(state.realized, currency, base, fx)
                            .setScale(2, RoundingMode.HALF_UP),
                        realizedNative = state.realized.setScale(2, RoundingMode.HALF_UP),
                        tradeCount = live.size,
                        firstDate = live.minOfOrNull { it.tradeDate },
                        lastDate = live.maxOfOrNull { it.tradeDate },
                    )
                }
                val liveRecords = live.mapIndexed { index, tx ->
                    val step = steps.getOrNull(index)
                    TransactionRecord(
                        id = tx.id,
                        symbolKey = symbolKey,
                        symbol = symbol,
                        name = asset?.name?.takeIf { it.isNotBlank() } ?: symbol,
                        side = tx.side,
                        tradeDate = tx.tradeDate,
                        quantity = tx.quantity.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                        price = tx.price.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                        amount = tx.amount.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                        fee = tx.fee.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                        currency = tx.currency.ifBlank { currency },
                        note = tx.note,
                        archived = false,
                        realizedDelta = step?.realizedDelta ?: BigDecimal.ZERO,
                        cashFlow = step?.cashFlow ?: BigDecimal.ZERO,
                    )
                }
                rows += liveRecords
                if (open != null) {
                    books[symbolKey] = LedgerBook(
                        symbolKey = symbolKey,
                        openQuantity = open.openQuantity.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                        openAvgCost = open.openAvgCost.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                        txs = liveRecords,
                    )
                }
                list.filter { it.archived == 1 }.forEach { tx ->
                    rows += TransactionRecord(
                        id = tx.id,
                        symbolKey = symbolKey,
                        symbol = symbol,
                        name = asset?.name?.takeIf { it.isNotBlank() } ?: symbol,
                        side = tx.side,
                        tradeDate = tx.tradeDate,
                        quantity = tx.quantity.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                        price = tx.price.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                        amount = tx.amount.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                        fee = tx.fee.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                        currency = tx.currency.ifBlank { currency },
                        note = tx.note,
                        archived = true,
                    )
                }
            }

            val holdings = dao.holdingsOf(portfolioId).map { h ->
                val asset = assetMap[h.symbolKey.uppercase()]
                LedgerHolding(
                    symbolKey = h.symbolKey,
                    symbol = h.symbolKey.substringAfter(':'),
                    name = asset?.name?.takeIf { it.isNotBlank() } ?: h.symbolKey.substringAfter(':'),
                    quantity = h.quantity.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                    avgCost = h.avgCost.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                    currency = symbolCurrency(h.symbolKey, assetMap),
                    lastPrice = asset?.lastPrice?.toBigDecimalOrNull(),
                )
            }

            // 区间统计（本月 / 今年 / 全部）：只统计未归档流水，金额逐行折到组合基准币种
            val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
            val monthFrom = "%04d-%02d-01".format(today.year, today.monthValue)
            val yearFrom = "%04d-01-01".format(today.year)
            val statRows = rows.filter { !it.archived }.map { r ->
                LedgerCalc.StatRow(
                    tradeDate = r.tradeDate,
                    side = r.side,
                    realizedDelta = fx.convert(r.realizedDelta, r.currency, base),
                    amount = fx.convert(r.amount, r.currency, base),
                    fee = fx.convert(r.fee, r.currency, base),
                    cashFlow = fx.convert(r.cashFlow, r.currency, base),
                )
            }
            val stats = listOf("本月" to monthFrom, "今年" to yearFrom, "全部" to "").map { (label, from) ->
                val s = LedgerCalc.periodStat(label, statRows, from)
                TxPeriodStat(
                    label = s.label,
                    realized = s.realized,
                    dividend = s.dividend,
                    fee = s.fee,
                    netCashFlow = s.netCashFlow,
                    count = s.count,
                )
            }

            TransactionsPage(
                portfolioId = portfolioId,
                portfolioName = portfolio.name,
                baseCurrency = base,
                opening = opening,
                ledgerSum = sum,
                total = opening.add(sum),
                rows = rows.sortedWith(
                    compareByDescending<TransactionRecord> { it.tradeDate }.thenByDescending { it.id },
                ),
                holdings = holdings,
                books = books,
                stats = stats,
                archivedCount = rows.count { it.archived },
                // 补记历史：已清仓标的也能选；它们的数量是 0，只能记「买入（补建仓）」或分红 / 费用
                candidates = holdings + closed.map { c ->
                    LedgerHolding(
                        symbolKey = c.symbolKey,
                        symbol = c.symbol,
                        name = c.name,
                        quantity = BigDecimal.ZERO,
                        avgCost = BigDecimal.ZERO,
                        currency = c.currency,
                        lastPrice = assetMap[c.symbolKey.uppercase()]?.lastPrice?.toBigDecimalOrNull(),
                        closed = true,
                    )
                },
                closed = closed.sortedByDescending { it.lastDate ?: "" },
            )
        }
    }

    /** 改「期初已实现盈亏」（启用流水之前的那种历史盈亏）。 */
    suspend fun setPortfolioOpeningRealized(portfolioId: String, realized: BigDecimal, fx: FxRates) =
        withContext(io) {
            db.withTransaction {
                ensurePortfolioOpening(portfolioId)
                val open = dao.opening(portfolioId, LedgerCalc.PORTFOLIO_OPENING) ?: return@withTransaction
                dao.upsertOpenings(
                    listOf(
                        open.copy(
                            openRealized = LocalFormat.money(realized.toPlainString()),
                            updatedAt = LocalFormat.nowIso(),
                        ),
                    ),
                )
                settleLocked(portfolioId, fx)
            }
            touchModified()
        }

    /** 记一笔（新建）。返回流水 id。
     *
     * [assetName] / [assetType] / [assetPrice] 用于「这支标的还没入过库」的场景（在记一笔面板里搜出来直接买）：
     * 顺手把名称、类型、参考价写进 `local_assets`，否则回首页在下次刷新行情前只会显示代码，ETF 还会落成默认 stock。
     */
    suspend fun addTransaction(
        portfolioId: String,
        symbolKey: String,
        side: String,
        tradeDate: String,
        quantity: BigDecimal,
        price: BigDecimal,
        amount: BigDecimal,
        fee: BigDecimal,
        note: String?,
        fx: FxRates,
        assetName: String? = null,
        assetType: String? = null,
        assetPrice: BigDecimal? = null,
    ): String = withContext(io) {
        val id = java.util.UUID.randomUUID().toString()
        db.withTransaction {
            val now = LocalFormat.nowIso()
            ensurePortfolioOpening(portfolioId)
            ensureSymbolOpening(portfolioId, symbolKey)
            val asset = mergeAssetMeta(symbolKey, assetName, assetType, assetPrice, now)
            dao.upsertTransactions(
                listOf(
                    LocalTransactionEntity(
                        id = id,
                        portfolioId = portfolioId,
                        symbolKey = symbolKey,
                        side = side,
                        tradeDate = tradeDate,
                        quantity = LocalFormat.money(quantity.toPlainString()),
                        price = LocalFormat.money(price.toPlainString()),
                        amount = LocalFormat.money(amount.toPlainString()),
                        fee = LocalFormat.money(fee.toPlainString()),
                        currency = asset?.currency?.takeIf { it.isNotBlank() }
                            ?: symbolCurrency(symbolKey, emptyMap()),
                        note = note?.trim()?.takeIf { it.isNotEmpty() },
                        createdAt = now,
                        updatedAt = now,
                    ),
                ),
            )
            settlePortfolio(portfolioId, fx)
        }
        touchModified()
        id
    }

    /**
     * 记流水时顺带补/并标的元数据。
     *
     * - 库里没有：按传入的名称、类型、参考价新建一条（名称缺失就不建，交给行情刷新去补）；
     * - 库里已有：只补**空字段**（名称为空或就是代码、类型为空、参考价为空），绝不覆盖已经有正式名称/行情价的记录。
     */
    private suspend fun mergeAssetMeta(
        symbolKey: String,
        assetName: String?,
        assetType: String?,
        assetPrice: BigDecimal?,
        now: String,
    ): LocalAssetEntity? {
        val key = symbolKey.uppercase()
        val old = dao.assetsByKeys(listOf(key)).firstOrNull()
        val name = assetName?.trim()?.takeIf { it.isNotEmpty() }
        val code = key.substringAfter(':')
        if (old == null) {
            if (name == null) return null
            val row = LocalAssetEntity(
                symbolKey = key,
                market = key.substringBefore(':').uppercase(),
                assetType = assetType?.takeIf { it.isNotBlank() } ?: "STOCK",
                name = name,
                currency = symbolCurrency(key, emptyMap()),
                lastPrice = assetPrice?.let { LocalFormat.money(it.toPlainString()) },
                priceTs = if (assetPrice != null) now else null,
                priceSource = if (assetPrice != null) "manual" else null,
                updatedAt = now,
            )
            dao.upsertAssets(listOf(row))
            return row
        }
        val placeholderName = old.name.isBlank() || old.name.equals(code, ignoreCase = true)
        val merged = old.copy(
            name = if (name != null && placeholderName) name else old.name,
            assetType = if (!assetType.isNullOrBlank() && old.assetType.isBlank()) assetType else old.assetType,
            lastPrice = old.lastPrice ?: assetPrice?.let { LocalFormat.money(it.toPlainString()) },
            priceTs = old.priceTs ?: if (old.lastPrice == null && assetPrice != null) now else null,
            priceSource = old.priceSource ?: if (old.lastPrice == null && assetPrice != null) "manual" else null,
            updatedAt = now,
        )
        if (merged != old) dao.upsertAssets(listOf(merged))
        return merged
    }

    /** 改一笔：整份字段覆盖后重新结算该组合（改三个月前的错账也能精确回滚）。 */
    suspend fun updateTransaction(
        id: String,
        side: String,
        tradeDate: String,
        quantity: BigDecimal,
        price: BigDecimal,
        amount: BigDecimal,
        fee: BigDecimal,
        note: String?,
        fx: FxRates,
    ): Boolean = withContext(io) {
        val cur = dao.transaction(id) ?: return@withContext false
        if (cur.archived == 1) return@withContext false
        db.withTransaction {
            dao.upsertTransactions(
                listOf(
                    cur.copy(
                        side = side,
                        tradeDate = tradeDate,
                        quantity = LocalFormat.money(quantity.toPlainString()),
                        price = LocalFormat.money(price.toPlainString()),
                        amount = LocalFormat.money(amount.toPlainString()),
                        fee = LocalFormat.money(fee.toPlainString()),
                        note = note?.trim()?.takeIf { it.isNotEmpty() },
                        updatedAt = LocalFormat.nowIso(),
                    ),
                ),
            )
            settlePortfolio(cur.portfolioId, fx)
        }
        touchModified()
        true
    }

    /** 删一笔：同样从期初重放，保证删完的状态与手算一致。 */
    suspend fun deleteTransaction(id: String, fx: FxRates): Boolean = withContext(io) {
        val cur = dao.transaction(id) ?: return@withContext false
        db.withTransaction {
            dao.deleteTransaction(id)
            settlePortfolio(cur.portfolioId, fx)
        }
        touchModified()
        true
    }

    /**
     * 手动改 / 删持仓时，把该标的已有流水折进期初（归档，不再参与结算），
     * 并把累计已实现并入组合期初，保证「手改之后数字不断档」。
     */
    private suspend fun foldSymbolIntoOpening(
        portfolioId: String,
        symbolKey: String,
        newQuantity: BigDecimal,
        newAvgCost: BigDecimal,
        fx: FxRates,
    ) {
        ensurePortfolioOpening(portfolioId)
        ensureSymbolOpening(portfolioId, symbolKey)
        val open = dao.opening(portfolioId, symbolKey) ?: return
        val live = dao.transactionsOfSymbol(portfolioId, symbolKey).filter { it.archived == 0 }
        if (live.isNotEmpty()) {
            val state = LedgerCalc.replay(
                openQuantity = open.openQuantity.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                openAvgCost = open.openAvgCost.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                openRealized = BigDecimal.ZERO,
                txs = live.map { it.toTx() },
            )
            val portfolio = dao.portfolio(portfolioId)
            val base = portfolio?.baseCurrency?.ifBlank { "CNY" } ?: "CNY"
            val assetMap = dao.assets().associateBy { it.symbolKey.uppercase() }
            val po = dao.opening(portfolioId, LedgerCalc.PORTFOLIO_OPENING)
            if (po != null) {
                val add = fx.convert(state.realized, symbolCurrency(symbolKey, assetMap), base)
                dao.upsertOpenings(
                    listOf(
                        po.copy(
                            openRealized = LocalFormat.money(
                                (po.openRealized.toBigDecimalOrNull() ?: BigDecimal.ZERO).add(add).toPlainString(),
                            ),
                            updatedAt = LocalFormat.nowIso(),
                        ),
                    ),
                )
            }
            dao.archiveTransactionsOfSymbol(portfolioId, symbolKey)
        }
        dao.upsertOpenings(
            listOf(
                open.copy(
                    openQuantity = LocalFormat.money(newQuantity.toPlainString()),
                    openAvgCost = LocalFormat.money(newAvgCost.toPlainString()),
                    updatedAt = LocalFormat.nowIso(),
                ),
            ),
        )
    }

    /** 本机有没有任何个人数据（用于判断是否已经接管事实源） */
    suspend fun hasLocalData(): Boolean = withContext(io) {
        dao.portfolios().isNotEmpty() || dao.familyItems().isNotEmpty()
    }

    // ---------------- 标的元数据（本机读写：搜索 / 详情 / 手改行业） ----------------

    suspend fun assets(): List<LocalAssetInfo> = withContext(io) {
        dao.assets().map { it.toInfo() }
    }

    suspend fun assetInfo(symbolKey: String): LocalAssetInfo? = withContext(io) {
        dao.assetsByKeys(listOf(symbolKey.uppercase())).firstOrNull()?.toInfo()
    }

    /**
     * 本机标的目录里按代码 / 名称 / 拼音搜（与后端 `_local_search` 同义，大小写不敏感）。
     * 本机目录不大（几百条），直接读全表过滤，避免为 Room 写一堆 LIKE 变体。
     */
    suspend fun searchLocalAssets(query: String, limit: Int = 20): List<LocalAssetInfo> = withContext(io) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return@withContext emptyList()
        dao.assets().asSequence()
            .filter { a ->
                a.symbolKey.lowercase().substringAfter(':').contains(q) ||
                    a.name.lowercase().contains(q) ||
                    a.nameEn?.lowercase()?.contains(q) == true ||
                    a.pinyin?.lowercase()?.contains(q) == true
            }
            .take(limit)
            .map { it.toInfo() }
            .toList()
    }

    /**
     * 写一条标的元数据（新建持仓时初始化 / 手改行业）。
     * [sectorSource] 传 `manual` 表示用户手改，之后随备份导出导入一起持久化。
     */
    suspend fun upsertAssetMeta(
        symbolKey: String,
        market: String,
        assetType: String,
        name: String,
        pinyin: String? = null,
        currency: String,
        sector: String? = null,
        sectorSource: String = "auto",
        lastPrice: BigDecimal? = null,
        prevClose: BigDecimal? = null,
        priceTs: String? = null,
        priceSource: String? = null,
    ): LocalAssetInfo = withContext(io) {
        val key = symbolKey.uppercase()
        val old = dao.assetsByKeys(listOf(key)).firstOrNull()
        val now = LocalFormat.nowIso()
        val row = LocalAssetEntity(
            symbolKey = key,
            market = market.ifBlank { key.substringBefore(':') },
            assetType = old?.assetType ?: assetType,
            name = name.takeIf { it.isNotBlank() } ?: old?.name.orEmpty(),
            nameEn = old?.nameEn,
            pinyin = pinyin ?: old?.pinyin,
            currency = currency.ifBlank { old?.currency ?: "CNY" },
            sector = sector ?: old?.sector,
            sectorSource = sectorSource,
            lastPrice = lastPrice?.let { LocalFormat.money(it.toPlainString()) } ?: old?.lastPrice,
            prevClose = prevClose?.let { LocalFormat.money(it.toPlainString()) } ?: old?.prevClose,
            priceTs = priceTs ?: old?.priceTs,
            priceSource = priceSource ?: old?.priceSource,
            updatedAt = now,
        )
        dao.upsertAssets(listOf(row))
        touchModified()
        row.toInfo()
    }

    /** 手改行业：只动 `sector` / `sectorSource`，断了网也能改，改完随备份一起走。 */
    suspend fun patchAssetSector(symbolKey: String, sector: String): LocalAssetInfo? = withContext(io) {
        val key = symbolKey.uppercase()
        val old = dao.assetsByKeys(listOf(key)).firstOrNull() ?: return@withContext null
        val row = old.copy(sector = sector, sectorSource = "manual", updatedAt = LocalFormat.nowIso())
        dao.upsertAssets(listOf(row))
        touchModified()
        row.toInfo()
    }

    private fun LocalAssetEntity.toInfo(): LocalAssetInfo = LocalAssetInfo(
        symbolKey = symbolKey,
        market = market,
        assetType = assetType,
        name = name,
        nameEn = nameEn,
        pinyin = pinyin,
        currency = currency,
        sector = sector,
        sectorSource = sectorSource,
        lastPrice = lastPrice?.toBigDecimalOrNull(),
        prevClose = prevClose?.toBigDecimalOrNull(),
        priceTs = priceTs,
        priceSource = priceSource,
    )

    private fun HoldingViewDto.toLocalHolding(portfolioId: String, now: String): LocalHoldingEntity? {
        if (symbolKey.isBlank()) return null
        return LocalHoldingEntity(
            id = id ?: "$portfolioId:$symbolKey",
            portfolioId = portfolioId,
            symbolKey = symbolKey,
            quantity = LocalFormat.money(quantity),
            avgCost = LocalFormat.money(avgCost),
            updatedAt = now,
        )
    }

    private fun HoldingViewDto.toLocalAsset(now: String): LocalAssetEntity? {
        if (symbolKey.isBlank()) return null
        return LocalAssetEntity(
            symbolKey = symbolKey,
            market = market.ifBlank { symbolKey.substringBefore(":") },
            assetType = assetType,
            name = name,
            currency = currency,
            sector = sector,
            sectorSource = "auto",
            lastPrice = lastPrice.takeIf { it.isNotBlank() }?.let(LocalFormat::money),
            prevClose = prevClose?.takeIf { it.isNotBlank() }?.let(LocalFormat::money),
            priceTs = priceTs,
            priceSource = priceSource,
            updatedAt = now,
        )
    }
}