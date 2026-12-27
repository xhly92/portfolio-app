package com.pfapp.portfolio.data.backup

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.core.market.DirectQuoteClient
import com.pfapp.portfolio.core.settings.SettingsStore
import com.pfapp.portfolio.data.local.portfolio.LocalSnapshots
import com.pfapp.portfolio.data.local.portfolio.LocalStore
import com.pfapp.portfolio.data.local.portfolio.MaturityCalc
import com.pfapp.portfolio.data.local.portfolio.PortfolioDatabase
import com.pfapp.portfolio.data.local.portfolio.toQuoteUpdate
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.math.BigDecimal
import java.util.concurrent.TimeUnit

/**
 * 每日后台数据守护任务（WorkManager）：
 * 1) 补采当日「组合净值快照」与「家庭净资产点位」，避免几天不打开 App 导致曲线断档；
 * 2) 若开启了自动备份（本地目录 / WebDAV），且有新改动或超过 24 小时未自动备份，则执行一次加密/明文自动备份。
 *
 * 使用 Hilt `@EntryPoint` 拿依赖，无需引入 `hilt-work` 额外编译依赖。
 */
class DailyGuardWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface GuardEntryPoint {
        fun db(): PortfolioDatabase
        fun localStore(): LocalStore
        fun localSnapshots(): LocalSnapshots
        fun directQuoteClient(): DirectQuoteClient
        fun settingsStore(): SettingsStore
        fun autoBackupConfigStore(): AutoBackupConfigStore
        fun autoBackupManager(): AutoBackupManager
    }

    override suspend fun doWork(): Result {
        val ep = EntryPointAccessors.fromApplication(applicationContext, GuardEntryPoint::class.java)
        val hasData = runCatching { ep.localStore().hasLocalData() }.getOrDefault(false)
        if (!hasData) return Result.success()

        // 1) 后台补采行情与当日快照（尽力而为，失败不阻断本地目录自动备份）
        runCatching { catchUpDailySnapshots(ep) }

        // 1.5) 固收 / 定存到期提醒（本地通知，7 天内 / 已到期）
        runCatching { remindMaturities(ep) }

        // 2) 自动备份（SAF 持久目录 / WebDAV）
        val config = ep.autoBackupConfigStore().current()
        if (!config.enabled || !config.hasAnyTarget) return Result.success()

        val shouldRun = BackupReminderPolicy.shouldRunAutoBackup(
            hasData = true,
            lastAutoBackupAt = config.lastAutoBackupAt,
            lastDataModifiedAt = ep.settingsStore().lastDataModifiedAt(),
            nowMs = System.currentTimeMillis(),
        )
        if (!shouldRun) return Result.success()

        val backupResult = ep.autoBackupManager().runAutoBackup()
        return if (backupResult.hadError && !backupResult.ok && config.hasWebDavTarget && runAttemptCount < 2) {
            Result.retry()
        } else {
            Result.success()
        }
    }

    private suspend fun catchUpDailySnapshots(ep: GuardEntryPoint) {
        val dao = ep.db().portfolioDao()
        val symbolKeys = dao.holdings().map { it.symbolKey }.distinct()
        // 汇率每天只刷一次：能直连就直连，取不到就沿用上次记住的值（USD 与 HKD 各一条）
        val liveFx = runCatching { ep.directQuoteClient().fxRates() }.getOrNull()
        if (liveFx != null && liveFx.hasUsd) {
            ep.settingsStore().setLastFx(liveFx.usdCny.toPlainString())
        }
        if (liveFx != null && liveFx.hasHkd) {
            ep.settingsStore().setLastFxHkd(liveFx.hkdCny.toPlainString())
        }
        val usd = liveFx?.usdCny?.takeIf { it.signum() > 0 }
            ?: ep.settingsStore().lastFxUsdCny()?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
            ?: BigDecimal.ZERO
        val hkd = liveFx?.hkdCny?.takeIf { it.signum() > 0 }
            ?: ep.settingsStore().lastFxHkdCny()?.toBigDecimalOrNull()
            ?: BigDecimal.ZERO
        val fx = FxRates(usdCny = usd, hkdCny = hkd)

        if (symbolKeys.isNotEmpty()) {
            val quotes = runCatching { ep.directQuoteClient().quotes(symbolKeys) }.getOrNull().orEmpty()
            if (quotes.isNotEmpty()) {
                ep.localStore().applyQuotes(quotes.values.map { it.toQuoteUpdate() })
            }
        }
        if (usd.signum() > 0) {
            ep.localSnapshots().samplePortfolios(fx)
            ep.localSnapshots().sampleFamily(fx)
        }
    }

    /** 固收 / 定存到期提醒：只在到期前 7 / 3 / 1 天、当天与过期第 1 天推通知（其余天数只在 App 内提醒卡展示）。 */
    private suspend fun remindMaturities(ep: GuardEntryPoint) {
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
        val items = ep.db().portfolioDao().familyItems()
        val due = MaturityCalc.notifyDue(MaturityCalc.dueSoon(items, today))
        if (due.isEmpty()) return
        MaturityNotifier.notify(applicationContext, due)
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "daily_data_guard"

        /** 注册每日周期任务（KEEP：已存在时不重置计时）。不强制联网，保证离线也能跑本地目录自动备份。 */
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<DailyGuardWorker>(
                repeatInterval = 24,
                repeatIntervalTimeUnit = TimeUnit.HOURS,
                flexTimeInterval = 2,
                flexTimeIntervalUnit = TimeUnit.HOURS,
            )
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
