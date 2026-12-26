package com.pfapp.portfolio.data.local.portfolio

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * 个人业务库（唯一事实源），独立于缓存库 `CacheDatabase`。
 *
 * 升级纪律：改表结构必须 version+1 并提供 Migration（或用 AutoMigration），
 * 且同步更新 docs/15 §2.1 的字段表与备份 Schema（schema_version 是否需要 +1 由是否破坏旧备份解析决定）。
 */
@Database(
    entities = [
        LocalPortfolioEntity::class,
        LocalHoldingEntity::class,
        LocalAssetEntity::class,
        LocalDailySnapshotEntity::class,
        LocalFamilyAssetItemEntity::class,
        LocalFamilyMonthSnapshotEntity::class,
        LocalFamilyNetWorthDailyEntity::class,
        LocalAiReportEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class PortfolioDatabase : RoomDatabase() {
    abstract fun portfolioDao(): PortfolioDao
}