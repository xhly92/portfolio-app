package com.pfapp.portfolio.data.local.portfolio

import androidx.room.withTransaction
import com.pfapp.portfolio.data.api.FamilyAssetSummaryOutDto
import com.pfapp.portfolio.data.api.HoldingViewDto
import com.pfapp.portfolio.data.api.OverviewOutDto
import com.pfapp.portfolio.data.api.PortfolioSummaryOutDto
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

/**
 * 本地个人数据仓库：服务端每次返回概览 / 组合详情 / 家庭资产后，把「用户自己录进去的东西」
 * 落一份到手机本地库，保证导出备份里有真数据；同时提供条数统计与整库清空。
 */
@Singleton
class LocalStore @Inject constructor(
    private val db: PortfolioDatabase,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val dao get() = db.portfolioDao()

    /**
     * 落一份 AI 诊断报告（本地化后服务端不落库，报告只存在手机上）。
     * 同一 scope 只保留最新一条，旧的一并清掉，避免越攒越多。
     */
    suspend fun saveAiReport(row: LocalAiReportEntity) = withContext(io) {
        dao.clearAiReportsOfScope(row.scopeKey)
        dao.upsertAiReports(listOf(row))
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
            id
        }

    suspend fun updatePortfolio(
        id: String,
        name: String?,
        baseCurrency: String?,
        realizedPnl: BigDecimal?,
    ) = withContext(io) {
        val cur = dao.portfolio(id) ?: return@withContext
        dao.upsertPortfolios(
            listOf(
                cur.copy(
                    name = name?.trim()?.takeIf { it.isNotEmpty() } ?: cur.name,
                    baseCurrency = baseCurrency ?: cur.baseCurrency,
                    realizedPnl = realizedPnl?.let { LocalFormat.money(it.toPlainString()) } ?: cur.realizedPnl,
                    updatedAt = LocalFormat.nowIso(),
                ),
            ),
        )
    }

    /** 删除组合：外键 CASCADE 会带走它的持仓与快照 */
    suspend fun deletePortfolio(id: String) = withContext(io) { dao.deletePortfolio(id) }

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
        }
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
    suspend fun updateHolding(holdingId: String, quantity: BigDecimal, avgCost: BigDecimal): Boolean = withContext(io) {
        val id = resolvedHoldingId(holdingId) ?: return@withContext false
        val cur = dao.holdingById(id) ?: return@withContext false
        dao.upsertHoldings(
            listOf(
                cur.copy(
                    quantity = LocalFormat.money(quantity.toPlainString()),
                    avgCost = LocalFormat.money(avgCost.toPlainString()),
                    updatedAt = LocalFormat.nowIso(),
                ),
            ),
        )
        true
    }

    /** 删持仓：支持 `symbolKey@portfolioId` 与 Room 主键两种 id；找不到返回 false */
    suspend fun deleteHoldingById(holdingId: String): Boolean = withContext(io) {
        val id = resolvedHoldingId(holdingId) ?: return@withContext false
        dao.deleteHoldingById(id)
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
        targetId
    }

    suspend fun deleteFamilyItem(id: String) = withContext(io) { dao.deleteFamilyItem(id) }

    /** 本机有没有任何个人数据（用于判断是否已经接管事实源） */
    suspend fun hasLocalData(): Boolean = withContext(io) {
        dao.portfolios().isNotEmpty() || dao.familyItems().isNotEmpty()
    }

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