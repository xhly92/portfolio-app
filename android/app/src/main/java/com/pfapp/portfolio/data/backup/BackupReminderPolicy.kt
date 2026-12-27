package com.pfapp.portfolio.data.backup

/**
 * 备份提醒策略（纯函数，无 Android 依赖，便于 JVM 单测）。
 *
 * 规则：
 * - 本机没有任何个人数据（空库）→ 不提醒；
 * - 有数据但从未备份 → 提醒；
 * - 上次备份后有新改动，且距离上次备份 ≥ 7 天 → 提醒；
 * - 即使没有记录到新改动，距离上次备份 ≥ 14 天 → 也温和提醒一次（防止快照累积长期未备份）。
 */
object BackupReminderPolicy {
    const val MODIFIED_REMIND_DAYS: Long = 7L
    const val PERIODIC_REMIND_DAYS: Long = 14L
    private const val DAY_MS: Long = 24L * 60L * 60L * 1000L

    data class Status(
        val shouldRemind: Boolean,
        val reason: String? = null,
    )

    fun evaluate(
        hasData: Boolean,
        lastBackupAt: Long?,
        lastDataModifiedAt: Long?,
        nowMs: Long,
    ): Status {
        if (!hasData) return Status(shouldRemind = false)
        if (lastBackupAt == null || lastBackupAt <= 0L) {
            return Status(shouldRemind = true, reason = "尚未备份，建议导出或开启自动备份")
        }
        val elapsedMs = (nowMs - lastBackupAt).coerceAtLeast(0L)
        val elapsedDays = elapsedMs / DAY_MS
        val hasChanges = lastDataModifiedAt != null && lastDataModifiedAt > lastBackupAt
        if (hasChanges && elapsedMs >= MODIFIED_REMIND_DAYS * DAY_MS) {
            return Status(shouldRemind = true, reason = "有新改动且已 $elapsedDays 天未备份")
        }
        if (elapsedMs >= PERIODIC_REMIND_DAYS * DAY_MS) {
            return Status(shouldRemind = true, reason = "已 $elapsedDays 天未备份")
        }
        return Status(shouldRemind = false)
    }

    /** 后台自动备份判定：启用后，若距离上次自动备份 ≥ 24 小时，或有新改动且距上次自动备份 ≥ 1 小时则执行。 */
    fun shouldRunAutoBackup(
        hasData: Boolean,
        lastAutoBackupAt: Long?,
        lastDataModifiedAt: Long?,
        nowMs: Long,
    ): Boolean {
        if (!hasData) return false
        if (lastAutoBackupAt == null || lastAutoBackupAt <= 0L) return true
        val elapsedMs = (nowMs - lastAutoBackupAt).coerceAtLeast(0L)
        if (elapsedMs >= DAY_MS) return true
        val hasChanges = lastDataModifiedAt != null && lastDataModifiedAt > lastAutoBackupAt
        return hasChanges && elapsedMs >= 60L * 60L * 1000L
    }
}
