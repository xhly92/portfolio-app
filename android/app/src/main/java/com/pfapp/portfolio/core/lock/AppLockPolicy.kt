package com.pfapp.portfolio.core.lock

/**
 * 应用锁状态判定（纯函数，无 Android 依赖，便于 JVM 单测）。
 */
object AppLockPolicy {
    const val GRACE_IMMEDIATE = 0
    const val GRACE_30_SECONDS = 30
    const val GRACE_5_MINUTES = 300

    val GRACE_OPTIONS = listOf(GRACE_IMMEDIATE, GRACE_30_SECONDS, GRACE_5_MINUTES)

    fun graceLabel(seconds: Int): String = when (seconds) {
        GRACE_IMMEDIATE -> "立即"
        GRACE_5_MINUTES -> "5 分钟"
        else -> "30 秒"
    }

    fun graceIndex(seconds: Int): Int = when (seconds) {
        GRACE_IMMEDIATE -> 0
        GRACE_5_MINUTES -> 2
        else -> 1
    }

    /**
     * 回到前台时判断是否需要重新上锁：
     * - 未开启应用锁 → 不锁；
     * - 当前已经是锁定态 → 继续保持锁定；
     * - 冷启动（从未解锁过 / `backgroundedAtMs == null`）→ 不在此处改状态（由初始值 `locked=true` 决定）；
     * - 离开前台时长 ≥ 宽限时间（`graceSeconds`）→ 上锁；
     * - 时钟被往回拨（`elapsed < 0`）→ 出于安全保守起见，上锁。
     */
    fun shouldLockOnResume(
        enabled: Boolean,
        currentlyLocked: Boolean,
        backgroundedAtMs: Long?,
        graceSeconds: Int,
        nowMs: Long,
    ): Boolean {
        if (!enabled) return false
        if (currentlyLocked) return true
        val bgAt = backgroundedAtMs ?: return false
        val elapsed = nowMs - bgAt
        if (elapsed < 0L) return true
        if (graceSeconds <= 0) return true
        return elapsed >= graceSeconds.toLong() * 1000L
    }
}
