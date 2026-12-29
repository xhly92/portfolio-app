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
 *
 * v4（2026-12-27）：新增日常收支流水 `local_cash_tx`（现金记账一期）。只加一张新表，不动任何老表，
 * 升级后投资台账、家庭资产与看板数字完全不变；收支与投资流水互不进对方的统计。
 *
 * v5（2026-12-28）：日常收支加支出归属 `tag`（SELF/FAMILY，老记录默认 SELF）；家庭资产条目加
 * `isKinship` 与 `cardNo`（亲情卡 + 绑定卡号，老条目默认非亲情卡）。都是不带外键的 ADD COLUMN，
 * 不改任何已有数值。
 *
 * v6（2026-12-29）：投资组合自带现金。新增现金流水表 `local_portfolio_cash_tx`（组合级联删除），
 * `local_transactions` 补 `dividendMode`（CASH/REINVEST）与 `linkId`（再投资配对）；
 * 老分红流水按「现金到账」回填一条现金流水（净额 = 金额 − 费用，原币种），其余数字口径不变。
 *
 * v7（2026-12-29）：收益走势口径修复。`local_daily_snapshots` 补两列可空 ADD COLUMN
 * `netFlowCny` / `netFlowUsd`（采样同一时刻的台账累计净现金流）；旧口径快照（按北京时间记账日归属、
 * 缺累计净现金流，无法回算）在迁移时清空，曲线从下一个采样点重新攒。
 *
 * v8（2026-12-29）：通知栏自动记账（已下线）。新增待确认候选表 `local_pending_capture`。
 *
 * v9（2026-12-29）：移除亲情卡。`local_family_asset_items` 去掉 v5 加的 `isKinship` / `cardNo` 两列
 * （SQLite 低版本不支持 DROP COLUMN，用建新表 → 搬数据 → 换名的重建方式，其余字段与数据原样保留）；
 * 支出归属只看 `local_cash_tx.tag`（自己 / 家庭），不再有亲情卡小计。
 *
 * v10（2026-12-29）：下线通知栏自动记账，删掉 v8 的待确认候选表 `local_pending_capture`；
 * 老表与数据不动。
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
        LocalCashTxEntity::class,
        LocalPortfolioCashTxEntity::class,
    ],
    version = 10,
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

        /** v3 → v4：只加一张日常收支流水表（含按日期索引），老表一个字段都不动。 */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_cash_tx` (
                        `id` TEXT NOT NULL,
                        `direction` TEXT NOT NULL,
                        `amount` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `txDate` TEXT NOT NULL,
                        `note` TEXT,
                        `cashItemId` TEXT,
                        `createdAt` TEXT,
                        `updatedAt` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_cash_tx_txDate` ON `local_cash_tx` (`txDate`)",
                )
            }
        }

        /** v4 → v5：纯 ADD COLUMN（都有默认值），老收支归属默认「自己」，老资产条目默认非亲情卡。 */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `local_cash_tx` ADD COLUMN `tag` TEXT NOT NULL DEFAULT 'SELF'")
                db.execSQL("ALTER TABLE `local_family_asset_items` ADD COLUMN `isKinship` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `local_family_asset_items` ADD COLUMN `cardNo` TEXT")
            }
        }

        /**
         * v5 → v6：组合现金。
         *
         * - `local_transactions` 加两列可空 ADD COLUMN：`dividendMode` / `linkId`；
         * - 新建 `local_portfolio_cash_tx`（带 portfolioId 外键 CASCADE）；
         * - **老分红流水按「现金到账」回填现金流水**（净额 = 金额 − 费用，保留原币种；余额在读取时按当天汇率折到组合基准币种），
         *   这样已经记过的分红升级后就能在现金里看到；若其实当时是再投资的，在流水里编辑那笔分红改成「再投资」即可。
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `local_transactions` ADD COLUMN `dividendMode` TEXT")
                db.execSQL("ALTER TABLE `local_transactions` ADD COLUMN `linkId` TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_portfolio_cash_tx` (
                        `id` TEXT NOT NULL,
                        `portfolioId` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `amount` TEXT NOT NULL,
                        `currency` TEXT NOT NULL,
                        `tradeDate` TEXT NOT NULL,
                        `note` TEXT,
                        `txId` TEXT,
                        `createdAt` TEXT,
                        `updatedAt` TEXT,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`portfolioId`) REFERENCES `local_portfolios`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_portfolio_cash_tx_portfolioId` " +
                        "ON `local_portfolio_cash_tx` (`portfolioId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_portfolio_cash_tx_txId` " +
                        "ON `local_portfolio_cash_tx` (`txId`)",
                )
                db.execSQL("UPDATE `local_transactions` SET `dividendMode` = 'CASH' WHERE `side` = 'DIVIDEND'")
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `local_portfolio_cash_tx`
                        (`id`, `portfolioId`, `kind`, `amount`, `currency`, `tradeDate`, `note`, `txId`, `createdAt`, `updatedAt`)
                    SELECT 'mig-' || `id`, `portfolioId`, 'DIVIDEND',
                           printf('%.6f', CAST(`amount` AS REAL) - CAST(`fee` AS REAL)),
                           `currency`, `tradeDate`, `symbolKey`, `id`, `createdAt`, `updatedAt`
                    FROM `local_transactions`
                    WHERE `side` = 'DIVIDEND' AND `archived` = 0
                      AND (CAST(`amount` AS REAL) - CAST(`fee` AS REAL)) > 0
                      AND `portfolioId` IN (SELECT `id` FROM `local_portfolios`)
                    """.trimIndent(),
                )
            }
        }

        /**
         * v6 → v7：收益走势快照加「采样时刻累计净现金流」两列（可空 ADD COLUMN）。
         *
         * 旧快照（v6 及更早）按北京时间归属、且没有记下当时的累计净现金流，无法回算新口径；
         * 迁移时清空快照表，等下一次采样（打开首页 / 改动即刷新 / 每日 Worker）按新口径重新攒，
         * 不会把新旧两套口径混在一条曲线里。
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `local_daily_snapshots` ADD COLUMN `netFlowCny` TEXT")
                db.execSQL("ALTER TABLE `local_daily_snapshots` ADD COLUMN `netFlowUsd` TEXT")
                db.execSQL("DELETE FROM `local_daily_snapshots`")
            }
        }

        /** v7 → v8：只加一张通知待确认候选表（含 notificationKey 唯一索引），老表一个字段都不动。 */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_pending_capture` (
                        `id` TEXT NOT NULL,
                        `batchId` TEXT NOT NULL,
                        `notificationKey` TEXT NOT NULL,
                        `sourceKey` TEXT NOT NULL,
                        `sourceLabel` TEXT NOT NULL,
                        `title` TEXT,
                        `rawText` TEXT,
                        `amount` TEXT NOT NULL,
                        `direction` TEXT NOT NULL,
                        `merchant` TEXT,
                        `category` TEXT NOT NULL,
                        `postedAt` INTEGER NOT NULL,
                        `txDate` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `mergedIntoId` TEXT,
                        `mergedNote` TEXT,
                        `duplicateHint` INTEGER NOT NULL,
                        `cashTxId` TEXT,
                        `createdAt` TEXT,
                        `updatedAt` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_local_pending_capture_notificationKey` " +
                        "ON `local_pending_capture` (`notificationKey`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_pending_capture_status` " +
                        "ON `local_pending_capture` (`status`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_pending_capture_batchId` " +
                        "ON `local_pending_capture` (`batchId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_pending_capture_postedAt` " +
                        "ON `local_pending_capture` (`postedAt`)",
                )
            }
        }

        /** v8 → v9：重建 `local_family_asset_items` 去掉亲情卡两列（`isKinship` / `cardNo`），其余字段与数据原样保留。 */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_family_asset_items_new` (
                        `id` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `amount` TEXT NOT NULL,
                        `currency` TEXT NOT NULL,
                        `note` TEXT,
                        `subType` TEXT,
                        `annualRate` TEXT,
                        `startDate` TEXT,
                        `maturityDate` TEXT,
                        `metalKind` TEXT,
                        `metalForm` TEXT,
                        `grams` TEXT,
                        `unitPrice` TEXT,
                        `createdAt` TEXT,
                        `updatedAt` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `local_family_asset_items_new`
                        (`id`, `category`, `name`, `amount`, `currency`, `note`, `subType`, `annualRate`,
                         `startDate`, `maturityDate`, `metalKind`, `metalForm`, `grams`, `unitPrice`,
                         `createdAt`, `updatedAt`)
                    SELECT `id`, `category`, `name`, `amount`, `currency`, `note`, `subType`, `annualRate`,
                           `startDate`, `maturityDate`, `metalKind`, `metalForm`, `grams`, `unitPrice`,
                           `createdAt`, `updatedAt`
                    FROM `local_family_asset_items`
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `local_family_asset_items`")
                db.execSQL("ALTER TABLE `local_family_asset_items_new` RENAME TO `local_family_asset_items`")
            }
        }

        /** v9 → v10：下线通知栏自动记账，删除待确认候选表（其余老表与数据一个字段都不动）。 */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `local_pending_capture`")
            }
        }
    }
}