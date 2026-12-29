package com.pfapp.portfolio.core.app

import android.os.SystemClock
import com.pfapp.portfolio.core.perf.PerfLogger
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.data.backup.BackupRepository
import com.pfapp.portfolio.domain.repository.CashbookRepository
import com.pfapp.portfolio.domain.repository.FamilyAssetRepository
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 冷启动后台预热：利用应用锁（锁屏覆盖层）显示的这段时间、页面还没组合时，
 * 先在 IO 线程把本地库打开、把各 Tab 首屏依赖的本地数据读出来算好
 * （组合缓存 / 收益走势 / 收支流水与月报 / 家庭资产 / 本地计数）。
 *
 * 解锁后切 Tab 时数据库、缓存已就绪，业务读取不再挤在首帧的主线程链路里。
 * 只在进程内跑一次，全程后台线程，任何一步失败都静默忽略，不影响正常加载。
 */
@Singleton
class AppWarmup @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val portfolioRepository: PortfolioRepository,
    private val familyAssetRepository: FamilyAssetRepository,
    private val cashbookRepository: CashbookRepository,
    private val backupRepository: BackupRepository,
    private val perfLogger: PerfLogger,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)

    /** 可重复调用，只会真正执行一次 */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            perfLogger.log("WARMUP start")
            // 等设置（DataStore）加载完再拿展示币种和上次选中的组合
            val s = runCatching { settingsRepository.settings.first { it.loaded } }.getOrNull()
            if (s == null) {
                perfLogger.log("WARMUP abort: settings not loaded")
                return@launch
            }
            perfLogger.log("WARMUP settingsReady inMs=${SystemClock.elapsedRealtime() - t0}")

            // 1. 首页：组合列表 + 选中组合的本地汇总 + 收益走势曲线（月）+ 动态缓存 + 汇率缓存
            var pid: String? = null
            step("portfolios") {
                val chips = portfolioRepository.portfolios(s.currency)
                pid = s.selectedPortfolioId ?: chips?.firstOrNull()?.id
            }
            step("cachedFx") { portfolioRepository.cachedFx(s.currency) }
            val targetPid = pid
            if (targetPid != null) {
                step("cachedSummary") { portfolioRepository.cachedSummary(targetPid, s.currency) }
                step("curve") { portfolioRepository.performanceCurve(targetPid, "month", s.currency) }
                step("cachedFeed") { portfolioRepository.cachedFeed(targetPid, 20) }
            }

            // 2. 资产页：家庭资产缓存 + 近半年快照
            step("familyCached") { familyAssetRepository.cachedSummary() }
            step("familySnapshots") { familyAssetRepository.snapshots(6) }

            // 3. 收支页：全部流水 + 现金条目 + 本月月报
            step("cashTxs") { cashbookRepository.transactions() }
            step("cashItems") { cashbookRepository.cashItems() }
            val now = LocalDate.now()
            step("cashReport") { cashbookRepository.report(now.year, now.monthValue) }

            // 4. 设置页：本地数据条数（备份提醒判断）
            step("localCounts") { backupRepository.localCounts() }

            perfLogger.log("WARMUP done totalMs=${SystemClock.elapsedRealtime() - t0}")
        }
    }

    private suspend fun step(name: String, block: suspend () -> Unit) {
        val t = SystemClock.elapsedRealtime()
        val err = runCatching { block() }.exceptionOrNull()
        perfLogger.log(
            "WARMUP step=$name ok=${err == null} costMs=${SystemClock.elapsedRealtime() - t}" +
                if (err != null) " err=${err.javaClass.simpleName}" else "",
        )
    }
}