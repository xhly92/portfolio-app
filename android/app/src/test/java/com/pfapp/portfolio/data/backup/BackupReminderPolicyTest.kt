package com.pfapp.portfolio.data.backup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupReminderPolicyTest {

    private val day = 24L * 60L * 60L * 1000L
    private val now = 1_766_700_000_000L

    @Test
    fun `空库不提醒也不触发自动备份`() {
        assertFalse(BackupReminderPolicy.evaluate(hasData = false, lastBackupAt = null, lastDataModifiedAt = now, nowMs = now).shouldRemind)
        assertFalse(BackupReminderPolicy.shouldRunAutoBackup(hasData = false, lastAutoBackupAt = null, lastDataModifiedAt = now, nowMs = now))
    }

    @Test
    fun `有数据从未备份必须提醒`() {
        val status = BackupReminderPolicy.evaluate(hasData = true, lastBackupAt = null, lastDataModifiedAt = null, nowMs = now)
        assertTrue(status.shouldRemind)
    }

    @Test
    fun `有新改动且满7天触发提醒_未满7天不提醒`() {
        assertFalse(
            BackupReminderPolicy.evaluate(
                hasData = true,
                lastBackupAt = now - 6 * day,
                lastDataModifiedAt = now - 2 * day,
                nowMs = now,
            ).shouldRemind,
        )
        assertTrue(
            BackupReminderPolicy.evaluate(
                hasData = true,
                lastBackupAt = now - 7 * day,
                lastDataModifiedAt = now - 2 * day,
                nowMs = now,
            ).shouldRemind,
        )
    }

    @Test
    fun `无新改动满14天仍温和提醒`() {
        assertFalse(
            BackupReminderPolicy.evaluate(
                hasData = true,
                lastBackupAt = now - 10 * day,
                lastDataModifiedAt = now - 20 * day,
                nowMs = now,
            ).shouldRemind,
        )
        assertTrue(
            BackupReminderPolicy.evaluate(
                hasData = true,
                lastBackupAt = now - 14 * day,
                lastDataModifiedAt = now - 20 * day,
                nowMs = now,
            ).shouldRemind,
        )
    }

    @Test
    fun `后台自动备份判定遵循24小时与改动节流`() {
        assertTrue(BackupReminderPolicy.shouldRunAutoBackup(hasData = true, lastAutoBackupAt = null, lastDataModifiedAt = null, nowMs = now))
        assertTrue(BackupReminderPolicy.shouldRunAutoBackup(hasData = true, lastAutoBackupAt = now - day, lastDataModifiedAt = null, nowMs = now))
        assertFalse(BackupReminderPolicy.shouldRunAutoBackup(hasData = true, lastAutoBackupAt = now - 30 * 60_000L, lastDataModifiedAt = now - 5 * 60_000L, nowMs = now))
        assertTrue(BackupReminderPolicy.shouldRunAutoBackup(hasData = true, lastAutoBackupAt = now - 2 * 60 * 60_000L, lastDataModifiedAt = now - 30 * 60_000L, nowMs = now))
    }
}
