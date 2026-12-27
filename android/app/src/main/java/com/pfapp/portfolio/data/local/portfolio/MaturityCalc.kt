package com.pfapp.portfolio.data.local.portfolio

import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 固收 / 定存的到期提醒口径（纯函数，不碰 Android，方便 JVM 单测）。
 *
 * - 只认 `category = "fixed"` 且填了 `maturityDate` 的条目；
 * - 剩余天数在 `0..windowDays` 内算「快到期」，负数算「已到期未处理」，两种情况都要提醒；
 * - 没有到期日的活期 / 灵活类永不提醒。
 */
object MaturityCalc {

    /** 默认提前 7 天提醒 */
    const val REMIND_DAYS = 7

    data class Due(
        val id: String,
        val name: String,
        val maturityDate: String,
        /** 剩余天数：0 = 今天到期，负数 = 已过期 */
        val daysLeft: Long,
        val amount: BigDecimal,
        val currency: String,
        val annualRate: BigDecimal?,
    ) {
        val overdue: Boolean get() = daysLeft < 0
        val label: String
            get() = when {
                daysLeft < 0 -> "已到期 ${-daysLeft} 天"
                daysLeft == 0L -> "今天到期"
                else -> "还有 $daysLeft 天到期"
            }
    }

    fun dueSoon(
        items: List<LocalFamilyAssetItemEntity>,
        today: LocalDate,
        windowDays: Long = REMIND_DAYS.toLong(),
    ): List<Due> = items
        .asSequence()
        .filter { it.category.equals("fixed", ignoreCase = true) }
        .mapNotNull { row ->
            val date = runCatching { LocalDate.parse(row.maturityDate) }.getOrNull() ?: return@mapNotNull null
            val daysLeft = ChronoUnit.DAYS.between(today, date)
            if (daysLeft > windowDays) return@mapNotNull null
            Due(
                id = row.id,
                name = row.name,
                maturityDate = row.maturityDate.orEmpty(),
                daysLeft = daysLeft,
                amount = row.amount.toBigDecimalOrNull() ?: BigDecimal.ZERO,
                currency = row.currency,
                annualRate = row.annualRate?.toBigDecimalOrNull(),
            )
        }
        .sortedBy { it.daysLeft }
        .toList()

    /** 真正值得推通知的节点：到期前 7 天 / 3 天 / 1 天、当天、过期第 1 天。其余天数只留在 App 内的提醒卡里，避免每天骚扰。 */
    private val NOTIFY_DAYS = setOf(7L, 3L, 1L, 0L, -1L)

    fun notifyDue(due: List<Due>): List<Due> = due.filter { it.daysLeft in NOTIFY_DAYS }
}