package com.pfapp.portfolio.domain.repository

import com.pfapp.portfolio.domain.model.AssetDetail
import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.Cached
import com.pfapp.portfolio.domain.model.MarketRefreshResult
import com.pfapp.portfolio.domain.model.MarketStatusSnapshot
import com.pfapp.portfolio.domain.model.Overview
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.PortfolioSummary
import com.pfapp.portfolio.domain.model.SnapshotPoint
import java.math.BigDecimal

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

    suspend fun createPortfolio(name: String, baseCurrency: String): Unit

    suspend fun updatePortfolio(id: String, name: String?, baseCurrency: String?): Unit

    suspend fun deletePortfolio(id: String): Unit

    /** 新增持仓；返回 true 表示已合并到现有持仓（merged） */
    suspend fun addHolding(portfolioId: String, symbolKey: String, quantity: BigDecimal, avgCost: BigDecimal): Boolean

    suspend fun updateHolding(portfolioId: String, holdingId: String, quantity: BigDecimal?, avgCost: BigDecimal?)

    suspend fun deleteHolding(portfolioId: String, holdingId: String)

    /** 同步读本地缓存（不发起网络），用于详情页/添加页秒显 */
    suspend fun cachedSummary(portfolioId: String, currency: String): PortfolioSummary?

    /** 最近一次缓存的组合简要列表（筛选条 chips） */
    suspend fun portfolios(currency: String): List<PortfolioBrief>?

    /** 清空全部缓存（切换服务器 / 设置页清除缓存） */
    suspend fun invalidateAll()
}

interface AssetRepository {
    suspend fun search(q: String, limit: Int = 20): List<AssetOption>

    suspend fun detail(symbolKey: String): AssetDetail

    suspend fun patchSector(symbolKey: String, sector: String): AssetDetail
}

interface MarketRepository {
    /** GET /healthz，免鉴权；网络失败抛 AppError.Network */
    suspend fun healthz()

    suspend fun status(): MarketStatusSnapshot

    suspend fun refreshAll(portfolioId: String? = null): MarketRefreshResult
}