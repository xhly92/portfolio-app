package com.pfapp.portfolio.data.local.portfolio

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 个人业务库（唯一事实源），独立于缓存库 `CacheDatabase`。
 *
 * 升级纪律：改表结构必须 version+1 并提供 Migration（或用 AutoMigration），
 * 且同步更新 docs/15 §2.1 的字段表与备份 Schema（schema_version 是否需要 +1 由是否破坏旧备份解析决定）。
 *
 * v2（2026-12-26）：新增交易流水 `local_transactions` 与台账期初 `local_ledger_openings`；
 * 老持仓与手填已实现盈亏在首次记账时自动变成「期初」，升级后展示数字不变。
 *
 * v3（2026-12-27）：给上面两张表补 `portfolioId → local_portfolios.id` 的外键（ON DELETE CASCADE），
 * 删组合时由数据库带走流水与期初，不再留孤儿行被备份一直带下去（表结构只能重建，见 MIGRATION_2_3）。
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
        LocalTransactionEntity::class,
        LocalLedgerOpeningEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class PortfolioDatabase : RoomDatabase() {
    abstract fun portfolioDao(): PortfolioDao

    companion object {
        /** v1 → v2：只加两张新表，不动任何老表，保证升级后数字与升级前一致。 */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_transactions` (
                        `id` TEXT NOT NULL,
                        `portfolioId` TEXT NOT NULL,
                        `symbolKey` TEXT NOT NULL,
                        `side` TEXT NOT NULL,
                        `tradeDate` TEXT NOT NULL,
                        `quantity` TEXT NOT NULL,
                        `price` TEXT NOT NULL,
                        `amount` TEXT NOT NULL,
                        `fee` TEXT NOT NULL,
                        `currency` TEXT NOT NULL,
                        `note` TEXT,
                        `archived` INTEGER NOT NULL,
                        `createdAt` TEXT,
                        `updatedAt` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_ledger_openings` (
                        `portfolioId` TEXT NOT NULL,
                        `symbolKey` TEXT NOT NULL,
                        `openQuantity` TEXT NOT NULL,
                        `openAvgCost` TEXT NOT NULL,
                        `openRealized` TEXT NOT NULL,
                        `updatedAt` TEXT,
                        PRIMARY KEY(`portfolioId`, `symbolKey`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /**
         * v2 → v3：给流水与期初补外键级联。SQLite 不能 ALTER 加外键，只能建新表 → 搬数据 → 换名；
         * 搬的时候顺手过滤掉「组合已经被删掉」的孤儿行（外键建好后就再也塞不进去了）。
         * 数据本身一个字段都不改，升级后账目与看板数字与升级前完全一致。
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_transactions_new` (
                        `id` TEXT NOT NULL,
                        `portfolioId` TEXT NOT NULL,
                        `symbolKey` TEXT NOT NULL,
                        `side` TEXT NOT NULL,
                        `tradeDate` TEXT NOT NULL,
                        `quantity` TEXT NOT NULL,
                        `price` TEXT NOT NULL,
                        `amount` TEXT NOT NULL,
                        `fee` TEXT NOT NULL,
                        `currency` TEXT NOT NULL,
                        `note` TEXT,
                        `archived` INTEGER NOT NULL,
                        `createdAt` TEXT,
                        `updatedAt` TEXT,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`portfolioId`) REFERENCES `local_portfolios`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `local_transactions_new`
                        (`id`, `portfolioId`, `symbolKey`, `side`, `tradeDate`, `quantity`, `price`,
                         `amount`, `fee`, `currency`, `note`, `archived`, `createdAt`, `updatedAt`)
                    SELECT `id`, `portfolioId`, `symbolKey`, `side`, `tradeDate`, `quantity`, `price`,
                           `amount`, `fee`, `currency`, `note`, `archived`, `createdAt`, `updatedAt`
                    FROM `local_transactions`
                    WHERE `portfolioId` IN (SELECT `id` FROM `local_portfolios`)
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `local_transactions`")
                db.execSQL("ALTER TABLE `local_transactions_new` RENAME TO `local_transactions`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_transactions_portfolioId` ON `local_transactions` (`portfolioId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_ledger_openings_new` (
                        `portfolioId` TEXT NOT NULL,
                        `symbolKey` TEXT NOT NULL,
                        `openQuantity` TEXT NOT NULL,
                        `openAvgCost` TEXT NOT NULL,
                        `openRealized` TEXT NOT NULL,
                        `updatedAt` TEXT,
                        PRIMARY KEY(`portfolioId`, `symbolKey`),
                        FOREIGN KEY(`portfolioId`) REFERENCES `local_portfolios`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `local_ledger_openings_new`
                        (`portfolioId`, `symbolKey`, `openQuantity`, `openAvgCost`, `openRealized`, `updatedAt`)
                    SELECT `portfolioId`, `symbolKey`, `openQuantity`, `openAvgCost`, `openRealized`, `updatedAt`
                    FROM `local_ledger_openings`
                    WHERE `portfolioId` IN (SELECT `id` FROM `local_portfolios`)
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `local_ledger_openings`")
                db.execSQL("ALTER TABLE `local_ledger_openings_new` RENAME TO `local_ledger_openings`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_ledger_openings_portfolioId` " +
                        "ON `local_ledger_openings` (`portfolioId`)",
                )
            }
        }
    }
}