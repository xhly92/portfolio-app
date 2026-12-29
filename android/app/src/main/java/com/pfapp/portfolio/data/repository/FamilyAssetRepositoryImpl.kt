package com.pfapp.portfolio.data.repository

import com.pfapp.portfolio.core.event.AuthEventBus
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.ErrorMapper
import com.pfapp.portfolio.core.network.PortfolioApi
import com.pfapp.portfolio.data.api.FamilyAssetItemDto
import com.pfapp.portfolio.data.api.FamilyAssetSummaryOutDto
import com.pfapp.portfolio.data.api.NetWorthBackfillRequestDto
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.data.local.PayloadCache
import com.pfapp.portfolio.core.settings.SettingsStore
import com.pfapp.portfolio.core.market.DirectQuoteClient
import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.core.market.FxRefreshPolicy
import com.pfapp.portfolio.data.local.portfolio.LocalReadModel
import com.pfapp.portfolio.data.local.portfolio.LocalSnapshots
import com.pfapp.portfolio.data.local.portfolio.LocalStore
import com.pfapp.portfolio.data.local.portfolio.toQuoteUpdate
import com.pfapp.portfolio.data.mapper.toDomain
import com.pfapp.portfolio.domain.model.Cached
import com.pfapp.portfolio.domain.model.FamilyAssetDraft
import com.pfapp.portfolio.domain.model.FamilyAssetSnapshot
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import com.pfapp.portfolio.domain.model.MonthlyChange
import com.pfapp.portfolio.domain.model.NetWorthSeries
import com.pfapp.portfolio.domain.repository.FamilyAssetRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import javax.inject.Inject
import java.math.BigDecimal
import javax.inject.Singleton

@Singleton
class FamilyAssetRepositoryImpl @Inject constructor(
    private val api: PortfolioApi,
    private val cache: PayloadCache,
    private val localStore: LocalStore,
    private val localReadModel: LocalReadModel,
    private val localSnapshots: LocalSnapshots,
    private val directQuoteClient: DirectQuoteClient,
    private val settingsStore: SettingsStore,
    private val json: Json,
    private val authEventBus: AuthEventBus,
    private val dataChangeBus: DataChangeBus,
    @IoDispatcher private val io: CoroutineDispatcher,
) : FamilyAssetRepository {

    private companion object {
        const val SUMMARY_KEY = "familyAssets:summary"
        const val PREFIX = "familyAssets:"
        const val SYNC_TTL_MS = 60_000L
    }

    @Volatile private var lastQuoteAt = 0L
    @Volatile private var lastQuoteOk = false

    private suspend fun <T> call(block: suspend () -> T): T =
        try {
            block()
        } catch (t: Throwable) {
            val e = ErrorMapper.from(t, json)
            if (e is AppError.Unauthorized) authEventBus.notifyUnauthorized()
            throw e
        }

    override suspend fun summary(force: Boolean): Cached<FamilyAssetSummary> = withContext(io) {
        // 阶段 5：资产页条目本机说了算，只直连刷行情/汇率，不再从服务端镜像个人条目
        // 「投资」分类金额来自组合实时市值，总资产 / 净资产里的投资跟着同一份行情走：
        // 这里让手机直连行情源刷一次价（1 分钟节流；下拉刷新传 force 跳过节流），与组合页保持同步
        val quotesOk = refreshQuotes(forceQuotes = force)
        // 阶段 6：服务端已不再提供个人数据（/family-assets 404），本机一条都没有就是「空资产页」，
        // 由界面显示「开始盘点 / 添加条目」，不再向服务端要一次再报错。
        // allowEmpty = true：本机一条都没有也返回「空资产页」，不会回落服务端（阶段 6 后服务端已无个人数据）
        val local = localReadModel.familySummary(localFxRates(), allowEmpty = true)!!
        // 本机日采样：每天第一次读到资产页时补当天的家庭净资产点位（同日幂等覆盖）
        runCatching { localSnapshots.sampleFamily(localFxRates()) }
        Cached(local, fromCache = !quotesOk, savedAt = localReadModel.latestSyncMillis())
    }

    /** 上次已知的汇率组（USD/CNY + HKD/CNY）：本地库条目里美元 / 港币项目要折算成人民币才能进总资产 */
    private suspend fun localFxRates(): FxRates = FxRates(
        usdCny = runCatching { settingsStore.lastFxUsdCny()?.toBigDecimalOrNull() }.getOrNull()
            ?: BigDecimal.ZERO,
        hkdCny = runCatching { settingsStore.lastFxHkdCny()?.toBigDecimalOrNull() }.getOrNull()
            ?: BigDecimal.ZERO,
    )

    /** 手机直连行情源刷新本地价格 + 汇率（投资分类市值要用）；失败不影响条目展示 */
    private suspend fun refreshQuotes(forceQuotes: Boolean): Boolean {
        val now = System.currentTimeMillis()
        if (!forceQuotes && now - lastQuoteAt < SYNC_TTL_MS) return lastQuoteOk
        lastQuoteAt = now
        var ok = false
        var quotesApplied = false
        runCatching {
            val keys = localReadModel.symbolKeys()
            if (keys.isNotEmpty()) {
                val quotes = directQuoteClient.quotes(keys)
                if (quotes.isNotEmpty()) {
                    localStore.applyQuotes(quotes.values.map { it.toQuoteUpdate() })
                    quotesApplied = true
                    ok = true
                }
            }
            // 汇率每天只刷一次：今天已经取过就沿用本机缓存（下拉刷新也不额外强刷汇率）
            val fxDue = runCatching {
                FxRefreshPolicy.shouldRefresh(settingsStore.lastFxAtMillis(), now)
            }.getOrDefault(true)
            if (fxDue) {
                val rates = runCatching { directQuoteClient.fxRates() }.getOrNull()
                if (rates != null && rates.hasUsd) {
                    settingsStore.setLastFx(rates.usdCny.stripTrailingZeros().toPlainString())
                    ok = true
                }
                if (rates != null && rates.hasHkd) {
                    settingsStore.setLastFxHkd(rates.hkdCny.stripTrailingZeros().toPlainString())
                }
            }
        }
        lastQuoteOk = ok
        // 行情真的变了才广播：首页 / 资产页收到后各自静默重算，「投资」与「总资产」同时翻新
        if (quotesApplied) dataChangeBus.notifyQuotesUpdated()
        return ok
    }

    override suspend fun cachedSummary(): FamilyAssetSummary? = withContext(io) {
        // 与 summary() 同口径：投资按实时市值，不再用历史快照替换
        localReadModel.familySummary(localFxRates())
            ?: cache.get(SUMMARY_KEY, FamilyAssetSummaryOutDto.serializer())?.first?.toDomain()
    }

    private suspend fun afterMutation() {
        cache.deleteByPrefix(PREFIX)
        // 当天有改动：不等 5 分钟节流，立刻把今天这条净资产点位刷成最新（走势图里的「今天」= 改完后的数）
        runCatching { localSnapshots.sampleFamily(localFxRates(), force = true) }
        dataChangeBus.notifyChanged()
    }

    override suspend fun createItem(draft: FamilyAssetDraft) = withContext(io) {
        // 阶段 5：家庭资产条目只写本机 Room
        localStore.upsertFamilyItem(
            id = null,
            category = draft.category.key,
            name = draft.name,
            amount = draft.amount,
            currency = draft.currency,
            note = draft.note,
            subType = draft.fixedKind?.key,
            annualRate = draft.annualRate,
            startDate = draft.startDate?.toString(),
            maturityDate = draft.maturityDate?.toString(),
            metalKind = draft.metalKind?.key,
            metalForm = draft.metalForm?.key,
            grams = draft.grams,
            unitPrice = draft.unitPrice,
            isKinship = draft.isKinship,
            cardNo = draft.cardNo,
        )
        runCatching { settingsStore.markLocalDataOwned() }
        afterMutation()
        Unit
    }

    override suspend fun updateItem(id: String, draft: FamilyAssetDraft) = withContext(io) {
        localStore.upsertFamilyItem(
            id = id,
            category = draft.category.key,
            name = draft.name,
            amount = draft.amount,
            currency = draft.currency,
            note = draft.note,
            subType = draft.fixedKind?.key,
            annualRate = draft.annualRate,
            startDate = draft.startDate?.toString(),
            maturityDate = draft.maturityDate?.toString(),
            metalKind = draft.metalKind?.key,
            metalForm = draft.metalForm?.key,
            grams = draft.grams,
            unitPrice = draft.unitPrice,
            isKinship = draft.isKinship,
            cardNo = draft.cardNo,
        )
        afterMutation()
        Unit
    }

    override suspend fun deleteItem(id: String) = withContext(io) {
        localStore.deleteFamilyItem(id)
        afterMutation()
        Unit
    }

    override suspend fun snapshots(limit: Int): List<FamilyAssetSnapshot> = withContext(io) {
        // 阶段 6：月度快照只取本机，服务端个人表删除后不再兜底
        localSnapshots.familySnapshots(limit)
    }

    override suspend fun ensureTodayNetWorthPoint() = withContext(io) {
        // 进走势页时强制重采今天的点位：当天改过任何数据，图上「今天」都是最新值
        localSnapshots.sampleFamily(localFxRates(), force = true)
        Unit
    }

    override suspend fun netWorthSeries(range: String): NetWorthSeries = withContext(io) {
        // 读之前先把今天刷成最新（覆盖持仓 / 流水 / 收支联动现金等其它页面改完没采样的情况）
        runCatching { localSnapshots.sampleFamily(localFxRates(), force = true) }
        // 纯本机：点位不够时返回空序列，界面显示「还没有足够的历史点位」，不再卡在网络请求上
        localSnapshots.netWorthSeries(range)
    }

    override suspend fun monthlyChanges(months: Int): List<MonthlyChange> = withContext(io) {
        localSnapshots.monthlyChanges(months, localFxRates())
    }

    override suspend fun backfillNetWorth(
        month: String,
        netWorth: BigDecimal?,
        totalAssets: BigDecimal?,
        totalLiabilities: BigDecimal?,
    ) = withContext(io) {
        val ok = localSnapshots.backfillMonth(month, netWorth, totalAssets, totalLiabilities)
        if (!ok) throw AppError.Validation("补录需要填写净资产或总资产金额")
        afterMutation()
        Unit
    }

    override suspend fun deleteNetWorthPoint(date: String) = withContext(io) {
        val ok = localSnapshots.deleteManualPoint(date)
        if (!ok) throw AppError.Validation("只有手工补录的点位可以删除")
        afterMutation()
        Unit
    }
}