package com.pfapp.portfolio.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.pfapp.portfolio.BuildConfig
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.core.network.PortfolioApi
import com.pfapp.portfolio.core.settings.SettingsStore
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.data.local.PayloadCache
import com.pfapp.portfolio.data.local.portfolio.LocalDataCounts
import com.pfapp.portfolio.data.local.portfolio.LocalFormat
import com.pfapp.portfolio.data.local.portfolio.LocalAiReportEntity
import com.pfapp.portfolio.data.local.portfolio.LocalAssetEntity
import com.pfapp.portfolio.data.local.portfolio.LocalCashTxEntity
import com.pfapp.portfolio.data.local.portfolio.LocalDailySnapshotEntity
import com.pfapp.portfolio.data.local.portfolio.LocalFamilyAssetItemEntity
import com.pfapp.portfolio.data.local.portfolio.LocalFamilyMonthSnapshotEntity
import com.pfapp.portfolio.data.local.portfolio.LocalFamilyNetWorthDailyEntity
import com.pfapp.portfolio.data.local.portfolio.LocalHoldingEntity
import com.pfapp.portfolio.data.local.portfolio.LocalLedgerOpeningEntity
import com.pfapp.portfolio.data.local.portfolio.LocalPortfolioCashTxEntity
import com.pfapp.portfolio.data.local.portfolio.LocalPortfolioEntity
import com.pfapp.portfolio.data.local.portfolio.LocalSnapshots
import com.pfapp.portfolio.data.local.portfolio.LocalTransactionEntity
import com.pfapp.portfolio.data.local.portfolio.PortfolioDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.HttpException
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

enum class ImportMode { OVERWRITE, MERGE }

/** 导入前预检结果：把「备份里有什么、从哪来、什么时候导的」摆给用户确认。 */
data class BackupPreview(
    val text: String,
    val file: BackupFile,
    val encrypted: Boolean,
    val source: String,
    val exportedAt: String,
    val counts: LocalDataCounts,
)

data class ExportResult(val encrypted: Boolean, val bytes: Int, val counts: LocalDataCounts)

@Singleton
class BackupRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: PortfolioDatabase,
    private val api: PortfolioApi,
    private val payloadCache: PayloadCache,
    private val localSnapshots: LocalSnapshots,
    private val dataChangeBus: DataChangeBus,
    private val settingsStore: SettingsStore,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val dao get() = db.portfolioDao()

    private val timeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

    suspend fun localCounts(): LocalDataCounts = withContext(io) {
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

    // ------------------------------------------------------------------ 导出

    fun suggestedFileName(encrypted: Boolean, now: Instant = Instant.now()): String {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(ZoneId.systemDefault()).format(now)
        val ext = if (encrypted) "pfbackup" else "json"
        return "portfolio-backup-$stamp.$ext"
    }

    fun autoBackupFileName(encrypted: Boolean, now: Instant = Instant.now()): String {
        // 精确到秒：改动即备份开启后一分钟内可能出多份，避免重名互相顶掉
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault()).format(now)
        val ext = if (encrypted) "pfbackup" else "json"
        return "portfolio-auto-$stamp.$ext"
    }

    /** 生成备份字节流（不直接写文件），供手动 SAF 导出、自动目录备份、WebDAV 上传复用。 */
    suspend fun buildBackupBytes(password: String?): Pair<ByteArray, LocalDataCounts> = withContext(io) {
        val data = readLocalData()
        val exportedAt = LocalFormat.nowIso()
        val file = BackupSerializer.withChecksum(
            BackupFile(
                exportedAt = exportedAt,
                appVersion = BuildConfig.VERSION_NAME,
                source = "android",
                data = data,
            ),
        )
        val plain = BackupSerializer.encodeCompact(file)
        val text = if (password.isNullOrEmpty()) {
            BackupSerializer.encode(file)
        } else {
            BackupCrypto.encrypt(plain, password.toCharArray(), exportedAt)
        }
        text.toByteArray(Charsets.UTF_8) to data.toCounts()
    }

    /** 导出到用户选定的位置（SAF）。password 为空 = 明文 JSON；非空 = AES-GCM 加密 .pfbackup。 */
    suspend fun exportTo(uri: Uri, password: String?): ExportResult = withContext(io) {
        val (bytes, counts) = buildBackupBytes(password)
        val stream = context.contentResolver.openOutputStream(uri)
            ?: throw BackupException("无法写入所选位置，请换一个目录重试", BackupException.Code.IO)
        stream.use { it.write(bytes) }
        settingsStore.setLastBackupAt(System.currentTimeMillis())
        ExportResult(
            encrypted = !password.isNullOrEmpty(),
            bytes = bytes.size,
            counts = counts,
        )
    }

    // ------------------------------------------------------------------ 读取 / 预检

    suspend fun readFromUri(uri: Uri, password: String?): BackupPreview = withContext(io) {
        val text = context.contentResolver.openInputStream(uri)?.use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        } ?: throw BackupException("无法读取所选文件", BackupException.Code.IO)
        parse(text, password)
    }

    /** 从现网服务器一次性导出旧数据（后端 v2.8.0+ 的 GET /api/v1/backup/export）。 */
    suspend fun readFromServer(): BackupPreview = withContext(io) {
        val body = try {
            api.exportBackup().string()
        } catch (e: HttpException) {
            val hint = if (e.code() == 404) {
                "服务器还没有备份导出接口，请先把后端升级到 v2.8.0+"
            } else {
                "服务器导出失败（HTTP ${e.code()}）"
            }
            throw BackupException(hint, BackupException.Code.IO)
        } catch (e: Exception) {
            throw BackupException("连接服务器失败：${e.message ?: "网络异常"}", BackupException.Code.IO)
        }
        parse(body, password = null)
    }

    fun parse(text: String, password: String?): BackupPreview {
        val root = try {
            BackupSerializer.json.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw BackupException("不是有效的备份文件", BackupException.Code.BAD_FORMAT)

        val format = (root["format"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (format == BackupSchema.ENCRYPTED_FORMAT) {
            if (password.isNullOrEmpty()) {
                throw BackupException("这是加密备份，请输入导出时设置的密码", BackupException.Code.PASSWORD_REQUIRED)
            }
            val plain = BackupCrypto.decrypt(text, password.toCharArray())
            return parsePlain(plain, encrypted = true)
        }
        return parsePlain(text, encrypted = false)
    }

    private fun parsePlain(text: String, encrypted: Boolean): BackupPreview {
        if (BackupSerializer.verifyChecksum(text) == false) {
            throw BackupException(
                "文件校验失败：备份内容被修改或不完整，已中止导入",
                BackupException.Code.CHECKSUM_MISMATCH,
            )
        }
        val file = BackupSerializer.parse(text)
        if (file.data.isEmpty()) {
            throw BackupException("备份文件里没有任何数据", BackupException.Code.EMPTY)
        }
        return BackupPreview(
            text = text,
            file = file,
            encrypted = encrypted,
            source = file.source,
            exportedAt = formatTimestamp(file.exportedAt),
            counts = file.data.toCounts(),
        )
    }

    // ------------------------------------------------------------------ 导入

    /**
     * 写入本地库。两种模式都在**单个 SQLite 事务**里完成，任一条失败整事务回滚，原数据不受影响。
     * - 覆盖恢复：先清空全部业务表再写入（重装/换机场景）；
     * - 合并导入：按主键/唯一键 upsert，冲突时保留 `updated_at` 较新的一方。
     */
    suspend fun import(preview: BackupPreview, mode: ImportMode): LocalDataCounts = withContext(io) {
        val data = preview.file.data
        db.withTransaction {
            if (mode == ImportMode.OVERWRITE) {
                dao.clearHoldings()
                dao.clearTransactions()
                dao.clearOpenings()
                dao.clearPortfolioCashTxs()
                dao.clearDailySnapshots()
                dao.clearPortfolios()
                dao.clearAssets()
                dao.clearFamilyItems()
                dao.clearFamilyMonths()
                dao.clearFamilyDays()
                dao.clearAiReports()
            }
            writeAll(data, merge = mode == ImportMode.MERGE)
        }
        payloadCache.clear()
        // 导入完成即表示本机数据就是全部事实源，之后不再从服务端拉个人数据
        runCatching { settingsStore.markLocalDataOwned() }
        // 导入（覆盖 / 合并）都是当天的一次改动：把今天这条净资产、组合净值点位刷成导入后的最新值
        runCatching {
            val fx = FxRates(
                usdCny = settingsStore.lastFxUsdCny()?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
                    ?: BigDecimal.ZERO,
                hkdCny = settingsStore.lastFxHkdCny()?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
                    ?: BigDecimal.ZERO,
            )
            localSnapshots.refreshToday(fx)
        }
        dataChangeBus.notifyChanged()
        localCounts()
    }

    private suspend fun writeAll(data: BackupData, merge: Boolean) {
        // 1) 标的（持仓的外键依赖）
        val assetsExisting = if (merge) dao.assets().associateBy { it.symbolKey } else emptyMap()
        val assets = data.assets.map { a ->
            val old = assetsExisting[a.symbolKey]
            if (old != null && old.sectorSource == "manual" && a.sectorSource != "manual") {
                old.copy(lastPrice = old.lastPrice, name = a.name, nameEn = a.nameEn ?: old.nameEn)
            } else {
                LocalAssetEntity(
                    symbolKey = a.symbolKey,
                    market = a.market,
                    assetType = a.assetType,
                    name = a.name,
                    nameEn = a.nameEn,
                    pinyin = a.pinyin,
                    currency = a.currency,
                    sector = a.sector,
                    sectorSource = a.sectorSource,
                )
            }
        }
        if (assets.isNotEmpty()) dao.upsertAssets(assets)

        // 2) 组合（保留已存在行的 createdAt）
        val portfoliosExisting = if (merge) dao.portfolios().associateBy { it.id } else emptyMap()
        val portfolios = data.portfolios.mapNotNull { p ->
            val old = portfoliosExisting[p.id]
            if (merge && old != null && isNewer(old.updatedAt, p.updatedAt)) return@mapNotNull null
            LocalPortfolioEntity(
                id = p.id,
                name = p.name,
                baseCurrency = p.baseCurrency,
                realizedPnl = LocalFormat.money(p.realizedPnl),
                createdAt = old?.createdAt ?: p.createdAt,
                updatedAt = p.updatedAt,
            )
        }
        if (portfolios.isNotEmpty()) dao.upsertPortfolios(portfolios)

        // 3) 持仓（按 (portfolio_id, symbol_key) 唯一；组合不存在则跳过，避免外键失败）
        val portfolioIds = dao.portfolios().map { it.id }.toSet()
        val holdings = data.holdings.mapNotNull { h ->
            if (h.portfolioId !in portfolioIds) return@mapNotNull null
            val old = dao.holding(h.portfolioId, h.symbolKey)
            if (merge && old != null && isNewer(old.updatedAt, h.updatedAt)) return@mapNotNull null
            LocalHoldingEntity(
                id = h.id,
                portfolioId = h.portfolioId,
                symbolKey = h.symbolKey,
                quantity = LocalFormat.money(h.quantity),
                avgCost = LocalFormat.money(h.avgCost),
                createdAt = old?.createdAt ?: h.createdAt,
                updatedAt = h.updatedAt,
            )
        }
        if (holdings.isNotEmpty()) dao.upsertHoldings(holdings)

        // 3.5) 交易流水台账 + 期初（schema v2；v1 备份里没有，按空处理）
        val transactions = data.transactions
            .filter { it.portfolioId in portfolioIds }
            .map {
                LocalTransactionEntity(
                    id = it.id,
                    portfolioId = it.portfolioId,
                    symbolKey = it.symbolKey,
                    side = it.side,
                    tradeDate = it.tradeDate,
                    quantity = LocalFormat.money(it.quantity),
                    price = LocalFormat.money(it.price),
                    amount = LocalFormat.money(it.amount),
                    fee = LocalFormat.money(it.fee),
                    currency = it.currency,
                    note = it.note,
                    archived = it.archived,
                    dividendMode = it.dividendMode,
                    linkId = it.linkId,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                )
            }
        if (transactions.isNotEmpty()) dao.upsertTransactions(transactions)

        // 3.5.1) 组合现金流水（老备份没有按空处理；只恢复属于本次组合列表里的行）
        val portfolioCash = data.portfolioCashTx
            .filter { it.portfolioId in portfolioIds }
            .map {
                LocalPortfolioCashTxEntity(
                    id = it.id,
                    portfolioId = it.portfolioId,
                    kind = it.kind,
                    amount = LocalFormat.money(it.amount),
                    currency = it.currency.ifBlank { "USD" },
                    tradeDate = it.tradeDate,
                    note = it.note,
                    txId = it.txId,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                )
            }
        if (portfolioCash.isNotEmpty()) dao.upsertPortfolioCashTxs(portfolioCash)

        val openings = data.ledgerOpenings
            .filter { it.portfolioId in portfolioIds }
            .map {
                LocalLedgerOpeningEntity(
                    portfolioId = it.portfolioId,
                    symbolKey = it.symbolKey,
                    openQuantity = LocalFormat.money(it.openQuantity),
                    openAvgCost = LocalFormat.money(it.openAvgCost),
                    openRealized = LocalFormat.money(it.openRealized),
                    updatedAt = it.updatedAt,
                )
            }
        if (openings.isNotEmpty()) dao.upsertOpenings(openings)

        // 3.6) 日常收支流水（老备份没有这一段，按空处理；条目里的现金联动 id 不校验，条目没了就只记账）
        val cashTxs = data.cashbookTx.map {
            LocalCashTxEntity(
                id = it.id,
                direction = it.direction,
                amount = LocalFormat.money(it.amount),
                category = it.category,
                txDate = it.txDate,
                note = it.note,
                cashItemId = it.cashItemId,
                tag = com.pfapp.portfolio.data.local.portfolio.CashbookCalc.canonicalTag(it.tag),
                createdAt = it.createdAt,
                updatedAt = it.updatedAt,
            )
        }
        if (cashTxs.isNotEmpty()) dao.upsertCashTx(cashTxs)

        // 4) 组合日快照
        // 只导入带累计净现金流的新口径快照；老备份里的旧口径快照（缺 netFlow 列）不混进新曲线
        val snapshots = data.dailySnapshots
            .filter { it.portfolioId in portfolioIds }
            .filter { !it.netFlowCny.isNullOrBlank() && !it.netFlowUsd.isNullOrBlank() }
            .map {
                LocalDailySnapshotEntity(
                    portfolioId = it.portfolioId,
                    snapshotDate = it.snapshotDate,
                    totalValueCny = LocalFormat.money(it.totalValueCny),
                    totalValueUsd = LocalFormat.money(it.totalValueUsd),
                    totalCostCny = LocalFormat.money(it.totalCostCny),
                    totalCostUsd = LocalFormat.money(it.totalCostUsd),
                    fxRateUsdCny = LocalFormat.money(it.fxRateUsdCny),
                    createdAt = it.createdAt,
                    netFlowCny = LocalFormat.money(it.netFlowCny),
                    netFlowUsd = LocalFormat.money(it.netFlowUsd),
                )
            }
        if (snapshots.isNotEmpty()) dao.upsertDailySnapshots(snapshots)

        // 5) 家庭资产条目
        val familyItems = data.familyAssetItems.mapNotNull { item ->
            val old = if (merge) dao.familyItem(item.id) else null
            if (merge && old != null && isNewer(old.updatedAt, item.updatedAt)) return@mapNotNull null
            item.toLocal(old)
        }
        if (familyItems.isNotEmpty()) dao.upsertFamilyItems(familyItems)

        val months = data.familyAssetSnapshots.map {
            LocalFamilyMonthSnapshotEntity(
                month = it.month,
                totalAssets = LocalFormat.money(it.totalAssets),
                totalLiabilities = LocalFormat.money(it.totalLiabilities),
                netWorth = LocalFormat.money(it.netWorth),
                createdAt = it.createdAt,
                updatedAt = it.updatedAt,
            )
        }
        if (months.isNotEmpty()) dao.upsertFamilyMonths(months)

        val days = data.familyNetWorthDaily.map {
            LocalFamilyNetWorthDailyEntity(
                tradeDate = it.tradeDate,
                totalAssets = LocalFormat.money(it.totalAssets),
                totalLiabilities = LocalFormat.money(it.totalLiabilities),
                netWorth = LocalFormat.money(it.netWorth),
                cashValue = LocalFormat.moneyOpt(it.cashValue),
                fixedValue = LocalFormat.moneyOpt(it.fixedValue),
                metalValue = LocalFormat.moneyOpt(it.metalValue),
                investValue = LocalFormat.moneyOpt(it.investValue),
                source = it.source,
                createdAt = it.createdAt,
                updatedAt = it.updatedAt,
            )
        }
        if (days.isNotEmpty()) dao.upsertFamilyDays(days)

        val reports = data.aiReports.mapNotNull { r ->
            val portfolioId = r.portfolioId?.takeIf { it in portfolioIds }
            LocalAiReportEntity(
                id = r.id,
                scopeKey = r.scopeKey,
                portfolioId = portfolioId,
                inputHash = r.inputHash,
                inputJson = r.inputJsonRaw,
                reportJson = r.reportJsonRaw,
                healthScore = r.healthScore,
                model = r.model,
                promptVersion = r.promptVersion,
                tokensIn = r.tokensIn,
                tokensOut = r.tokensOut,
                createdAt = r.createdAt,
            )
        }
        if (reports.isNotEmpty()) dao.upsertAiReports(reports)
    }

    // ------------------------------------------------------------------ 本地 → 备份

    private suspend fun readLocalData(): BackupData = db.withTransaction {
        BackupData(
            portfolios = dao.portfolios().map {
                BackupPortfolio(
                    id = it.id,
                    name = it.name,
                    baseCurrency = it.baseCurrency,
                    realizedPnl = LocalFormat.money(it.realizedPnl),
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                )
            },
            holdings = dao.holdings().map {
                BackupHolding(
                    id = it.id,
                    portfolioId = it.portfolioId,
                    symbolKey = it.symbolKey,
                    quantity = LocalFormat.money(it.quantity),
                    avgCost = LocalFormat.money(it.avgCost),
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                )
            },
            assets = dao.assets().map {
                BackupAsset(
                    symbolKey = it.symbolKey,
                    market = it.market,
                    assetType = it.assetType,
                    name = it.name,
                    nameEn = it.nameEn,
                    pinyin = it.pinyin,
                    currency = it.currency,
                    sector = it.sector,
                    sectorSource = it.sectorSource,
                )
            },
            dailySnapshots = dao.dailySnapshots().map {
                BackupDailySnapshot(
                    portfolioId = it.portfolioId,
                    snapshotDate = it.snapshotDate,
                    totalValueCny = LocalFormat.money(it.totalValueCny),
                    totalValueUsd = LocalFormat.money(it.totalValueUsd),
                    totalCostCny = LocalFormat.money(it.totalCostCny),
                    totalCostUsd = LocalFormat.money(it.totalCostUsd),
                    fxRateUsdCny = LocalFormat.money(it.fxRateUsdCny),
                    createdAt = it.createdAt,
                    netFlowCny = it.netFlowCny?.let { v -> LocalFormat.money(v) },
                    netFlowUsd = it.netFlowUsd?.let { v -> LocalFormat.money(v) },
                )
            },
            familyAssetItems = dao.familyItems().map {
                BackupFamilyItem(
                    id = it.id,
                    category = it.category,
                    name = it.name,
                    amount = LocalFormat.money(it.amount),
                    currency = it.currency,
                    note = it.note,
                    subType = it.subType,
                    annualRate = it.annualRate,
                    startDate = it.startDate,
                    maturityDate = it.maturityDate,
                    metalKind = it.metalKind,
                    metalForm = it.metalForm,
                    grams = it.grams,
                    unitPrice = it.unitPrice,
                    isKinship = it.isKinship,
                    cardNo = it.cardNo,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                )
            },
            familyAssetSnapshots = dao.familyMonths().map {
                BackupFamilyMonth(
                    month = it.month,
                    totalAssets = LocalFormat.money(it.totalAssets),
                    totalLiabilities = LocalFormat.money(it.totalLiabilities),
                    netWorth = LocalFormat.money(it.netWorth),
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                )
            },
            familyNetWorthDaily = dao.familyDays().map {
                BackupFamilyDay(
                    tradeDate = it.tradeDate,
                    totalAssets = LocalFormat.money(it.totalAssets),
                    totalLiabilities = LocalFormat.money(it.totalLiabilities),
                    netWorth = LocalFormat.money(it.netWorth),
                    cashValue = it.cashValue,
                    fixedValue = it.fixedValue,
                    metalValue = it.metalValue,
                    investValue = it.investValue,
                    source = it.source,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                )
            },
            aiReports = dao.aiReports().map {
                BackupAiReport(
                    id = it.id,
                    scopeKey = it.scopeKey,
                    portfolioId = it.portfolioId,
                    inputHash = it.inputHash,
                    inputJsonRaw = it.inputJson,
                    reportJsonRaw = it.reportJson,
                    healthScore = it.healthScore,
                    model = it.model,
                    promptVersion = it.promptVersion,
                    tokensIn = it.tokensIn,
                    tokensOut = it.tokensOut,
                    createdAt = it.createdAt,
                )
            },
            transactions = dao.transactions().map {
                BackupTransaction(
                    id = it.id,
                    portfolioId = it.portfolioId,
                    symbolKey = it.symbolKey,
                    side = it.side,
                    tradeDate = it.tradeDate,
                    quantity = LocalFormat.money(it.quantity),
                    price = LocalFormat.money(it.price),
                    amount = LocalFormat.money(it.amount),
                    fee = LocalFormat.money(it.fee),
                    currency = it.currency,
                    note = it.note,
                    archived = it.archived,
                    dividendMode = it.dividendMode,
                    linkId = it.linkId,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                )
            },
            portfolioCashTx = dao.portfolioCashTxs().map {
                BackupPortfolioCashTx(
                    id = it.id,
                    portfolioId = it.portfolioId,
                    kind = it.kind,
                    amount = LocalFormat.money(it.amount),
                    currency = it.currency,
                    tradeDate = it.tradeDate,
                    note = it.note,
                    txId = it.txId,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                )
            },
            ledgerOpenings = dao.openings().map {
                BackupLedgerOpening(
                    portfolioId = it.portfolioId,
                    symbolKey = it.symbolKey,
                    openQuantity = LocalFormat.money(it.openQuantity),
                    openAvgCost = LocalFormat.money(it.openAvgCost),
                    openRealized = LocalFormat.money(it.openRealized),
                    updatedAt = it.updatedAt,
                )
            },
            cashbookTx = dao.cashTx().map {
                BackupCashTx(
                    id = it.id,
                    direction = it.direction,
                    amount = LocalFormat.money(it.amount),
                    category = it.category,
                    txDate = it.txDate,
                    note = it.note,
                    cashItemId = it.cashItemId,
                    tag = it.tag,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                )
            },
        )
    }

    private fun formatTimestamp(iso: String?): String {
        if (iso.isNullOrBlank()) return "未知时间"
        return try {
            timeFmt.format(Instant.parse(iso))
        } catch (e: Exception) {
            iso
        }
    }

    /** ISO8601 UTC 字符串可直接按字典序比较；缺失视为最旧。 */
    private fun isNewer(existing: String?, incoming: String?): Boolean =
        !existing.isNullOrBlank() && (incoming.isNullOrBlank() || existing > incoming)

    private fun BackupFamilyItem.toLocal(old: LocalFamilyAssetItemEntity?) = LocalFamilyAssetItemEntity(
        id = id,
        category = category,
        name = name,
        amount = LocalFormat.money(amount),
        currency = currency,
        note = note,
        subType = subType,
        annualRate = LocalFormat.moneyOpt(annualRate),
        startDate = startDate,
        maturityDate = maturityDate,
        metalKind = metalKind,
        metalForm = metalForm,
        grams = LocalFormat.moneyOpt(grams),
        unitPrice = LocalFormat.moneyOpt(unitPrice),
        isKinship = isKinship,
        cardNo = cardNo,
        createdAt = old?.createdAt ?: createdAt,
        updatedAt = updatedAt,
    )

    private fun BackupData.toCounts() = LocalDataCounts(
        portfolios = portfolios.size,
        holdings = holdings.size,
        assets = assets.size,
        dailySnapshots = dailySnapshots.size,
        familyItems = familyAssetItems.size,
        familyMonths = familyAssetSnapshots.size,
        familyDays = familyNetWorthDaily.size,
        aiReports = aiReports.size,
    )
}