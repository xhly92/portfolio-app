package com.pfapp.portfolio.domain.repository

import com.pfapp.portfolio.domain.model.AssetDetail
import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.Cached
import com.pfapp.portfolio.domain.model.FamilyAssetCategory
import com.pfapp.portfolio.domain.model.FamilyAssetDraft
import com.pfapp.portfolio.domain.model.FamilyAssetSnapshot
import com.pfapp.portfolio.domain.model.MonthlyChange
import com.pfapp.portfolio.domain.model.NetWorthSeries
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import com.pfapp.portfolio.domain.model.Feed
import com.pfapp.portfolio.domain.model.Fx
import com.pfapp.portfolio.domain.model.Insights
import com.pfapp.portfolio.domain.model.MarketRefreshResult
import com.pfapp.portfolio.domain.model.MarketStatusSnapshot
import com.pfapp.portfolio.domain.model.Overview
import com.pfapp.portfolio.domain.model.PerformanceCurve
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.PortfolioSummary
import com.pfapp.portfolio.domain.model.SnapshotPoint
import com.pfapp.portfolio.domain.model.TransactionDraft
import com.pfapp.portfolio.domain.model.TransactionsPage
import com.pfapp.portfolio.data.local.portfolio.CashbookCalc
import java.math.BigDecimal
import java.time.LocalDate

interface PortfolioRepository {
    /** 全部资产视图；网络失败回退缓存，无缓存抛 AppError */
    suspend fun overview(currency: String): Cached<Overview>

    /** 单组合视图；网络失败回退缓存，无缓存抛 AppError */
    suspend fun summary(portfolioId: String, currency: String): Cached<PortfolioSummary>

    /** 下拉刷新「全部资产」：POST /market/refresh → GET overview；返回最新的 overview 与刷新结果 */
    suspend fun refreshOverview(currency: String): Pair<Cached<Overview>, MarketRefreshResult>

    /** 下拉刷新单组合：POST /portfolios/{id}/refresh 直接返回最新 summary */
    suspend fun refreshSummary(portfolioId: String, currency: String): PortfolioSummary

    suspend fun snapshots(portfolioId: String, days: Int, currency: String): List<SnapshotPoint>

    suspend fun createSnapshot(portfolioId: String): SnapshotPoint

    /** 收益走势曲线（日/周/月/年）；portfolioId=null 表示全部资产；失败抛 AppError */
    suspend fun performanceCurve(portfolioId: String?, range: String, currency: String): PerformanceCurve

    suspend fun createPortfolio(name: String, baseCurrency: String, realizedPnl: BigDecimal? = null): Unit

    suspend fun updatePortfolio(id: String, name: String?, baseCurrency: String?, realizedPnl: BigDecimal? = null): Unit

    suspend fun deletePortfolio(id: String): Unit

    /**
     * 新增持仓（乐观更新）：立即把持仓写入内存 overlay 并广播 UI 刷新，
     * 后端请求在后台 IO 线程执行；失败会回滚 overlay 并通过 DataChangeBus.messages 提示。
     * asset 用于本地重算展示数据（名称、币种、最新价等）。
     */
    fun addHolding(portfolioId: String, asset: AssetOption, quantity: BigDecimal, avgCost: BigDecimal)

    /**
     * 修改持仓（乐观更新）：立即本地生效，后台异步提交后端。
     * oldQuantity/oldAvgCost 为该持仓修改前的值（用于「全部资产」聚合视图的合并重算）。
     */
    fun updateHolding(
        portfolioId: String,
        holdingId: String,
        symbolKey: String,
        oldQuantity: BigDecimal,
        oldAvgCost: BigDecimal,
        newQuantity: BigDecimal,
        newAvgCost: BigDecimal,
    )

    suspend fun deleteHolding(portfolioId: String, holdingId: String)

    /** 同步读本地缓存（不发起网络），用于详情页/添加页秒显 */
    suspend fun cachedSummary(portfolioId: String, currency: String): PortfolioSummary?

    /** 最近一次缓存的组合简要列表（筛选条 chips） */
    suspend fun portfolios(currency: String): List<PortfolioBrief>?

    /**
     * 同步读本地缓存里的汇率（来自最近一次 overview，不发起网络）。
     * 资产页只在卡片里显示一行「USD/CNY x.xxxx」，没必要为此多打一次接口。
     */
    suspend fun cachedFx(currency: String): Fx?

    /** 清空全部缓存（切换服务器 / 设置页清除缓存） */
    suspend fun invalidateAll()

    /** 动态流：portfolioId=null 表示「全部资产」聚合视图；kind 由后端合并并按 warning 置顶排序 */
    suspend fun feed(portfolioId: String?, currency: String, limit: Int = 20, offset: Int = 0): Feed

    /**
     * 动态流本地缓存（上次成功拉取的整份列表，落 Room）。
     * 首页进页面先拿它秒出内容，再按需静默刷新；没有缓存返回 null。
     */
    suspend fun cachedFeed(portfolioId: String?, limit: Int = 20): Cached<Feed>?
}

/** 记账与收益：交易流水台账（买入 / 卖出 / 分红 / 费用）与流水页数据 */
@Suppress("unused")
interface LedgerRepository {
    /** 流水页一次性数据：汇总（期初 / 流水 / 合计）、明细、「记一笔」可选的标的 */
    suspend fun transactionsPage(portfolioId: String): TransactionsPage

    /** 记一笔（自动结算持仓数量 / 成本与已实现盈亏） */
    /** [assetName] / [assetType] / [assetPrice]：搜出来的新标的顺手把名称、类型、参考价一起落库（已有记录不会被覆盖） */
    suspend fun recordTransaction(
        portfolioId: String,
        symbolKey: String,
        draft: TransactionDraft,
        assetName: String? = null,
        assetType: String? = null,
        assetPrice: BigDecimal? = null,
    )

    suspend fun updateTransaction(id: String, draft: TransactionDraft)

    suspend fun deleteTransaction(id: String)

    /** 撤销最近一次删除（原样插回并重算）；期间数据已变动时返回 false，界面提示手动补记 */
    suspend fun undoDeleteTransaction(id: String): Boolean

    /** 改「期初已实现盈亏」（启用流水之前手填的历史盈亏） */
    suspend fun setLedgerOpening(portfolioId: String, realized: BigDecimal)

    // ---- 组合现金（每个组合自带一笔现金，余额按现金流水实时汇总） ----

    /** 现金明细页数据：余额 / 已实现 / 已再投资 / 流水列表 */
    suspend fun cashPage(portfolioId: String): com.pfapp.portfolio.data.local.portfolio.LocalStore.PortfolioCashPage

    /** 手动存入（kind=DEPOSIT）/ 取出（kind=WITHDRAW），金额为组合基准币种；取出不能超过余额 */
    suspend fun addCashEntry(portfolioId: String, kind: String, amount: BigDecimal, tradeDate: String, note: String?): String

    suspend fun updateCashEntry(id: String, kind: String, amount: BigDecimal, tradeDate: String, note: String?): Boolean

    suspend fun deleteCashEntry(id: String): Boolean
}

/**
 * 日常收支（现金流水）：一本收支账，可选联动家庭资产里的现金条目。
 *
 * 与 [LedgerRepository] 彻底分开：买卖 / 分红 / 手续费不进这里，收支也不进投资台账的统计。
 */
interface CashbookRepository {
    /** 全部收支流水（日期倒序），第一次进入页面时读一次即可 */
    suspend fun transactions(): List<CashbookCalc.Tx>

    /** 可联动的现金条目（资产页「现金」分类下的条目） */
    suspend fun cashItems(): List<CashAccount>

    /** 记一笔；返回新记录 id。[cashItemId] 非空时同步加减该现金条目余额 */
    suspend fun add(
        direction: String,
        amount: BigDecimal,
        category: String,
        date: LocalDate,
        note: String?,
        cashItemId: String?,
        tag: String = CashbookCalc.TAG_SELF,
    ): String

    suspend fun update(
        id: String,
        direction: String,
        amount: BigDecimal,
        category: String,
        date: LocalDate,
        note: String?,
        cashItemId: String?,
        tag: String = CashbookCalc.TAG_SELF,
    ): Boolean

    /** 删一笔（现金条目同步还原）；成功后可用 [undoDelete] 撤销最近一笔 */
    suspend fun delete(id: String): Boolean

    suspend fun undoDelete(id: String): Boolean

    /** 某个月的月报（本月 + 上月 + 分类排行） */
    suspend fun report(year: Int, month: Int): CashbookCalc.MonthReport
}

/** 一条可被收支联动的现金条目 */
data class CashAccount(
    val id: String,
    val name: String,
    val balance: BigDecimal,
    val currency: String = "CNY",
    /** 是否亲情卡条目：记账联动它时这笔支出算自己的、并在月报单列「其中亲情卡」小计 */
    val isKinship: Boolean = false,
)

interface AssetRepository {
    suspend fun search(q: String, limit: Int = 20): List<AssetOption>

    suspend fun detail(symbolKey: String): AssetDetail

    suspend fun patchSector(symbolKey: String, sector: String): AssetDetail

    /** 标的洞察：新闻 / 评级趋势 / 分红 / 风险提示（各块可独立不可用） */
    suspend fun insights(symbolKey: String): Insights
}

interface MarketRepository {
    /** GET /healthz，免鉴权；网络失败抛 AppError.Network */
    suspend fun healthz()

    suspend fun status(): MarketStatusSnapshot

    suspend fun refreshAll(portfolioId: String? = null): MarketRefreshResult
}

/** 家庭资产（资产负债表）：汇总 + 条目 CRUD + 月度快照 */
interface FamilyAssetRepository {
    /** GET summary；网络失败回退缓存，无缓存抛 AppError（401 不回退）。[force] = 跳过行情 1 分钟节流（下拉刷新），且刷新成功后广播行情更新 */
    suspend fun summary(force: Boolean = false): Cached<FamilyAssetSummary>

    /** 同步读本地缓存（不发起网络），用于切回页面秒显 */
    suspend fun cachedSummary(): FamilyAssetSummary?

    suspend fun createItem(draft: FamilyAssetDraft)

    suspend fun updateItem(id: String, draft: FamilyAssetDraft)

    suspend fun deleteItem(id: String)

    /** 月度快照（升序，含较上一期变动） */
    suspend fun snapshots(limit: Int = 24): List<FamilyAssetSnapshot>

    /** 补写「今天」的点位（幂等）；失败不影响页面，调用方应 try/catch */
    suspend fun ensureTodayNetWorthPoint()

    /** 净资产时间轴：range = 1M / 3M / 6M / 1Y / ALL（≤3 个月给日粒度，更长按月） */
    suspend fun netWorthSeries(range: String = "6M"): NetWorthSeries

    /** 近 N 个月的月末净值与环比（升序） */
    suspend fun monthlyChanges(months: Int = 12): List<MonthlyChange>

    /** 补录某个历史月份（写月末点，source=manual，幂等） */
    suspend fun backfillNetWorth(
        month: String,
        netWorth: BigDecimal?,
        totalAssets: BigDecimal?,
        totalLiabilities: BigDecimal?,
    )

    /** 删除某个人工补录点（只能删 manual） */
    suspend fun deleteNetWorthPoint(date: String)
}