package com.pfapp.portfolio.data.local.portfolio

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** 个人业务库的读写入口。写侧统一用 REPLACE 语义（备份导入 = upsert）。 */
@Dao
interface PortfolioDao {

    // ---------------- 组合 ----------------
    @Query("SELECT * FROM local_portfolios ORDER BY createdAt, id")
    suspend fun portfolios(): List<LocalPortfolioEntity>

    @Query("SELECT * FROM local_portfolios WHERE id = :id")
    suspend fun portfolio(id: String): LocalPortfolioEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPortfolios(items: List<LocalPortfolioEntity>)

    @Query("DELETE FROM local_portfolios WHERE id = :id")
    suspend fun deletePortfolio(id: String)

    @Query("DELETE FROM local_portfolios")
    suspend fun clearPortfolios()

    // ---------------- 持仓 ----------------
    @Query("SELECT * FROM local_holdings ORDER BY createdAt, id")
    suspend fun holdings(): List<LocalHoldingEntity>

    @Query("SELECT * FROM local_holdings WHERE portfolioId = :portfolioId ORDER BY createdAt, id")
    suspend fun holdingsOf(portfolioId: String): List<LocalHoldingEntity>

    @Query("SELECT * FROM local_holdings WHERE portfolioId = :portfolioId AND symbolKey = :symbolKey LIMIT 1")
    suspend fun holding(portfolioId: String, symbolKey: String): LocalHoldingEntity?

    @Query("SELECT * FROM local_holdings WHERE id = :id")
    suspend fun holdingById(id: String): LocalHoldingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHoldings(items: List<LocalHoldingEntity>)

    @Query("DELETE FROM local_holdings WHERE portfolioId = :portfolioId AND symbolKey = :symbolKey")
    suspend fun deleteHolding(portfolioId: String, symbolKey: String)

    @Query("DELETE FROM local_holdings WHERE id = :id")
    suspend fun deleteHoldingById(id: String)

    @Query("DELETE FROM local_holdings")
    suspend fun clearHoldings()

    // ---------------- 标的 ----------------
    @Query("SELECT * FROM local_assets ORDER BY symbolKey")
    suspend fun assets(): List<LocalAssetEntity>

    @Query("SELECT * FROM local_assets WHERE symbolKey IN (:keys)")
    suspend fun assetsByKeys(keys: List<String>): List<LocalAssetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAssets(items: List<LocalAssetEntity>)

    @Query("DELETE FROM local_assets")
    suspend fun clearAssets()

    // ---------------- 组合日快照 ----------------
    @Query("SELECT * FROM local_daily_snapshots ORDER BY snapshotDate")
    suspend fun dailySnapshots(): List<LocalDailySnapshotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDailySnapshots(items: List<LocalDailySnapshotEntity>)

    @Query("DELETE FROM local_daily_snapshots")
    suspend fun clearDailySnapshots()

    // ---------------- 家庭资产 ----------------
    @Query("SELECT * FROM local_family_asset_items ORDER BY createdAt, id")
    suspend fun familyItems(): List<LocalFamilyAssetItemEntity>

    @Query("SELECT * FROM local_family_asset_items WHERE id = :id")
    suspend fun familyItem(id: String): LocalFamilyAssetItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFamilyItems(items: List<LocalFamilyAssetItemEntity>)

    @Query("DELETE FROM local_family_asset_items WHERE id = :id")
    suspend fun deleteFamilyItem(id: String)

    @Query("DELETE FROM local_family_asset_items")
    suspend fun clearFamilyItems()

    @Query("SELECT * FROM local_family_asset_snapshots ORDER BY month")
    suspend fun familyMonths(): List<LocalFamilyMonthSnapshotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFamilyMonths(items: List<LocalFamilyMonthSnapshotEntity>)

    @Query("DELETE FROM local_family_asset_snapshots")
    suspend fun clearFamilyMonths()

    @Query("SELECT * FROM local_family_net_worth_daily ORDER BY tradeDate")
    suspend fun familyDays(): List<LocalFamilyNetWorthDailyEntity>

    @Query("SELECT * FROM local_family_net_worth_daily WHERE tradeDate = :date LIMIT 1")
    suspend fun familyDay(date: String): LocalFamilyNetWorthDailyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFamilyDays(items: List<LocalFamilyNetWorthDailyEntity>)

    @Query("DELETE FROM local_family_net_worth_daily WHERE tradeDate = :date")
    suspend fun deleteFamilyDay(date: String)

    @Query("DELETE FROM local_family_net_worth_daily")
    suspend fun clearFamilyDays()

    // ---------------- AI 报告 ----------------
    @Query("SELECT * FROM local_ai_reports ORDER BY createdAt DESC")
    suspend fun aiReports(): List<LocalAiReportEntity>

    @Query("SELECT * FROM local_ai_reports ORDER BY createdAt DESC LIMIT 1")
    suspend fun latestAiReport(): LocalAiReportEntity?

    /** 某个范围（overview / portfolio:xxx）的最新一份报告 */
    @Query("SELECT * FROM local_ai_reports WHERE scopeKey = :scopeKey ORDER BY createdAt DESC LIMIT 1")
    suspend fun latestAiReportOfScope(scopeKey: String): LocalAiReportEntity?

    @Query("DELETE FROM local_ai_reports WHERE scopeKey = :scopeKey")
    suspend fun clearAiReportsOfScope(scopeKey: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAiReports(items: List<LocalAiReportEntity>)

    @Query("DELETE FROM local_ai_reports")
    suspend fun clearAiReports()
}