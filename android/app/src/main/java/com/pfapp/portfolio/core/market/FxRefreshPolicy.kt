package com.pfapp.portfolio.core.market

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * USD/CNY 汇率的刷新策略：**每个自然日只刷一次**。
 *
 * 每天第一次打开 App（进首页 / 资产页）时，如果今天还没取过汇率就直连行情源取一次；
 * 取到后一整天都沿用这个值，不再反复请求行情源。跨天后第一次进页面才会再刷。
 * 用户手动点「立即刷新行情与汇率」属于显式操作，不受这条策略限制。
 */
object FxRefreshPolicy {

    /** [lastFetchedAtMillis] 为 0（从未取过）或与 [nowMillis] 不落在同一个自然日时，返回 true */
    fun shouldRefresh(
        lastFetchedAtMillis: Long,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (lastFetchedAtMillis <= 0L) return true
        return dayOf(lastFetchedAtMillis, zone) != dayOf(nowMillis, zone)
    }

    private fun dayOf(millis: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
}