package com.pfapp.portfolio.core.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockPolicyTest {

    private val now = 1_766_700_000_000L

    @Test
    fun `未开启应用锁时永不锁定`() {
        assertFalse(
            AppLockPolicy.shouldLockOnResume(
                enabled = false,
                currentlyLocked = false,
                backgroundedAtMs = now - 600_000L,
                graceSeconds = 0,
                nowMs = now,
            ),
        )
    }

    @Test
    fun `已经是锁定态时回到前台继续保持锁定`() {
        assertTrue(
            AppLockPolicy.shouldLockOnResume(
                enabled = true,
                currentlyLocked = true,
                backgroundedAtMs = now - 1_000L,
                graceSeconds = 300,
                nowMs = now,
            ),
        )
    }

    @Test
    fun `宽限时间为0时退到后台立即锁定`() {
        assertTrue(
            AppLockPolicy.shouldLockOnResume(
                enabled = true,
                currentlyLocked = false,
                backgroundedAtMs = now - 1L,
                graceSeconds = AppLockPolicy.GRACE_IMMEDIATE,
                nowMs = now,
            ),
        )
    }

    @Test
    fun `宽限时间边界判定准确`() {
        assertFalse(
            AppLockPolicy.shouldLockOnResume(
                enabled = true,
                currentlyLocked = false,
                backgroundedAtMs = now - 29_999L,
                graceSeconds = AppLockPolicy.GRACE_30_SECONDS,
                nowMs = now,
            ),
        )
        assertTrue(
            AppLockPolicy.shouldLockOnResume(
                enabled = true,
                currentlyLocked = false,
                backgroundedAtMs = now - 30_000L,
                graceSeconds = AppLockPolicy.GRACE_30_SECONDS,
                nowMs = now,
            ),
        )
    }

    @Test
    fun `系统时间被往回拨时保守上锁`() {
        assertTrue(
            AppLockPolicy.shouldLockOnResume(
                enabled = true,
                currentlyLocked = false,
                backgroundedAtMs = now + 5_000L,
                graceSeconds = AppLockPolicy.GRACE_5_MINUTES,
                nowMs = now,
            ),
        )
    }

    @Test
    fun `宽限选项文案与索引对齐`() {
        assertEquals("立即", AppLockPolicy.graceLabel(AppLockPolicy.GRACE_IMMEDIATE))
        assertEquals("30 秒", AppLockPolicy.graceLabel(AppLockPolicy.GRACE_30_SECONDS))
        assertEquals("5 分钟", AppLockPolicy.graceLabel(AppLockPolicy.GRACE_5_MINUTES))
        assertEquals(0, AppLockPolicy.graceIndex(0))
        assertEquals(1, AppLockPolicy.graceIndex(30))
        assertEquals(2, AppLockPolicy.graceIndex(300))
    }
}
