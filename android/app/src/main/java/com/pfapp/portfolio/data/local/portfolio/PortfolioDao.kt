package com.pfapp.portfolio.data.local.portfolio

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** 个人业务库的读写入口。写侧统一用 REPLACE 语义（备份导入 = upsert）。 */
@Dao
interface PortfolioDao {

    // ---------------- 组合 ----------------
    @Query("SELECT * FROM local_portfolios ORDER BY createdAt, id")
    suspend fun portfolios(): List<LocalPortfolioEntity>

    @Query("SELECT * FROM local_portfolios WHERE id = :id")
    suspend fun portfolio(id: String): LocalPortfolioEntity?

    /**
     * 组合写回：**必须用 @Upsert（INSERT→冲突则 UPDATE），不能用 @Insert(onConflict = REPLACE)**。
     *
     * 原因：local_holdings / local_transactions / local_ledger_openings 都带
     * `FOREIGN KEY(portfolioId) REFERENCES local_portfolios(id) ON DELETE CASCADE`。
     * SQLite 的 INSERT OR REPLACE 遇到主键冲突会先 DELETE 旧行再 INSERT，级联把该组合的
     * 持仓、流水、期初全部删光（记一笔分红/卖出改了已实现盈亏、改组合名/币种/已实现盈亏都会触发）。
     */
    @Upsert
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

    // ---------------- 交易流水 ----------------
    @Query("SELECT * FROM local_transactions ORDER BY tradeDate, createdAt, id")
    suspend fun transactions(): List<LocalTransactionEntity>

    @Query("SELECT * FROM local_transactions WHERE portfolioId = :portfolioId ORDER BY tradeDate, createdAt, id")
    suspend fun transactionsOf(portfolioId: String): List<LocalTransactionEntity>

    @Query("SELECT * FROM local_transactions WHERE id = :id")
    suspend fun transaction(id: String): LocalTransactionEntity?

    @Query("SELECT * FROM local_transactions WHERE portfolioId = :portfolioId AND symbolKey = :symbolKey ORDER BY tradeDate, createdAt, id")
    suspend fun transactionsOfSymbol(portfolioId: String, symbolKey: String): List<LocalTransactionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransactions(items: List<LocalTransactionEntity>)

    @Query("DELETE FROM local_transactions WHERE id = :id")
    suspend fun deleteTransaction(id: String)

    @Query("UPDATE local_transactions SET archived = 1 WHERE portfolioId = :portfolioId AND symbolKey = :symbolKey")
    suspend fun archiveTransactionsOfSymbol(portfolioId: String, symbolKey: String)

    @Query("DELETE FROM local_transactions")
    suspend fun clearTransactions()

    /** 删组合时显式清理（外键 CASCADE 是第一道保险，这里再兜一层，防止旧库没迁上来时留孤儿行） */
    @Query("DELETE FROM local_transactions WHERE portfolioId = :portfolioId")
    suspend fun deleteTransactionsOf(portfolioId: String)

    // ---------------- 台账期初 ----------------
    @Query("SELECT * FROM local_ledger_openings")
    suspend fun openings(): List<LocalLedgerOpeningEntity>

    @Query("SELECT * FROM local_ledger_openings WHERE portfolioId = :portfolioId AND symbolKey = :symbolKey LIMIT 1")
    suspend fun opening(portfolioId: String, symbolKey: String): LocalLedgerOpeningEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOpenings(items: List<LocalLedgerOpeningEntity>)

    @Query("DELETE FROM local_ledger_openings WHERE portfolioId = :portfolioId AND symbolKey = :symbolKey")
    suspend fun deleteOpening(portfolioId: String, symbolKey: String)

    @Query("DELETE FROM local_ledger_openings")
    suspend fun clearOpenings()

    /** 删组合时显式清理期初（与外键 CASCADE 同义，兜底旧库） */
    @Query("DELETE FROM local_ledger_openings WHERE portfolioId = :portfolioId")
    suspend fun deleteOpeningsOf(portfolioId: String)

    // ---------------- 日常收支（现金流水） ----------------
    @Query("SELECT * FROM local_cash_tx ORDER BY txDate DESC, createdAt DESC, id")
    suspend fun cashTx(): List<LocalCashTxEntity>

    @Query("SELECT * FROM local_cash_tx WHERE id = :id")
    suspend fun cashTxById(id: String): LocalCashTxEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCashTx(items: List<LocalCashTxEntity>)

    @Query("DELETE FROM local_cash_tx WHERE id = :id")
    suspend fun deleteCashTx(id: String)

    @Query("DELETE FROM local_cash_tx")
    suspend fun clearCashTx()

    // ---------------- 组合现金流水 ----------------
    @Query("SELECT * FROM local_portfolio_cash_tx ORDER BY tradeDate, createdAt, id")
    suspend fun portfolioCashTxs(): List<LocalPortfolioCashTxEntity>

    @Query("SELECT * FROM local_portfolio_cash_tx WHERE portfolioId = :portfolioId ORDER BY tradeDate DESC, createdAt DESC, id DESC")
    suspend fun portfolioCashTxsOf(portfolioId: String): List<LocalPortfolioCashTxEntity>

    @Query("SELECT * FROM local_portfolio_cash_tx WHERE id = :id")
    suspend fun portfolioCashTx(id: String): LocalPortfolioCashTxEntity?

    @Query("SELECT * FROM local_portfolio_cash_tx WHERE txId = :txId LIMIT 1")
    suspend fun portfolioCashTxByTxId(txId: String): LocalPortfolioCashTxEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPortfolioCashTxs(items: List<LocalPortfolioCashTxEntity>)

    @Query("DELETE FROM local_portfolio_cash_tx WHERE id = :id")
    suspend fun deletePortfolioCashTx(id: String)

    @Query("DELETE FROM local_portfolio_cash_tx WHERE txId = :txId")
    suspend fun deletePortfolioCashTxByTxId(txId: String)

    @Query("DELETE FROM local_portfolio_cash_tx WHERE portfolioId = :portfolioId")
    suspend fun deletePortfolioCashTxsOf(portfolioId: String)

    @Query("DELETE FROM local_portfolio_cash_tx")
    suspend fun clearPortfolioCashTxs()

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