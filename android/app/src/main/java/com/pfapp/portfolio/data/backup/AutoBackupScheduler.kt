package com.pfapp.portfolio.data.backup

import com.pfapp.portfolio.core.settings.SettingsStore
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.data.local.portfolio.PortfolioDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 「改动即备份」调度器（无固定等待时间）：
 * - [onDataChanged] 由 `LocalStore.touchModified()`（每次用户写操作落库后）、导入恢复完成、
 *   App 启动兜底调用；本身只置一个 pending 标记并确保后台循环在跑，零耗时、绝不阻塞写库；
 * - 循环逻辑：**最后一笔改动落库后立刻**备份一次；备份期间又有新改动就再补一轮，直到 pending 清空。
 *   不是「等 30 秒再备份」——没有定时器，备份时机完全由「最后一次修改」决定；
 * - 同一时刻只有一轮在跑（[running] CAS 保证），多笔快速连写只会合并成一次或少数几次备份；
 * - 备份失败不在这里重试：下一次任何改动会再次触发，每日 `DailyGuardWorker` 也会兜底。
 *
 * 注意：这里**不能**依赖 [com.pfapp.portfolio.data.local.portfolio.LocalStore]
 * （LocalStore → 本类 → LocalStore 会构成 Hilt 构造器循环），判空直接走 DAO。
 */
@Singleton
class AutoBackupScheduler @Inject constructor(
    private val configStore: AutoBackupConfigStore,
    private val autoBackupManager: AutoBackupManager,
    private val settingsStore: SettingsStore,
    private val db: PortfolioDatabase,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val dao get() = db.portfolioDao()
    private val scope = CoroutineScope(SupervisorJob() + io)

    /** 同一时刻只允许一轮备份循环在跑 */
    private val running = AtomicBoolean(false)

    /** 循环里发现又有新改动时置位，每轮开始前清零 */
    @Volatile
    private var pending = false

    /** 本地个人数据每次写完（LocalStore.touchModified / 导入完成）都会调到这里。 */
    fun onDataChanged() {
        pending = true
        if (!running.compareAndSet(false, true)) {
            // 已有一轮在跑：这轮结束后检查 pending 会自然补跑
            return
        }
        scope.launch { pumpLoop() }
    }

    /** App 启动兜底：上次改动晚于上次自动备份（或从未备份过）就补一次，防止漏网的最后几笔。 */
    fun onAppStart() {
        scope.launch {
            runCatching {
                val config = configStore.current()
                // 改动即备份常开：只要配了备份目标（本机目录或 WebDAV）就生效，不需要设置页开关
                if (!config.hasAnyTarget || !config.secureStorageAvailable) return@launch
                val modifiedAt = settingsStore.lastDataModifiedAt() ?: return@launch
                val lastBackupAt = config.lastAutoBackupAt
                if (lastBackupAt != null && lastBackupAt >= modifiedAt) return@launch
                onDataChanged()
            }
        }
    }

    private suspend fun pumpLoop() {
        try {
            while (pending) {
                pending = false
                val config = configStore.current()
                if (!config.hasAnyTarget || !config.secureStorageAvailable) continue
                val hasData = runCatching {
                    dao.portfolios().isNotEmpty() || dao.familyItems().isNotEmpty()
                }.getOrDefault(false)
                if (!hasData) continue
                // 备份过程中又有改动 → pending 会被置位，while 会再跑一轮
                runCatching { autoBackupManager.runAutoBackupForChange() }
            }
        } finally {
            running.set(false)
            // 收尾竞态：置回 false 前后若有新改动进来，补启动一轮
            if (pending && running.compareAndSet(false, true)) {
                scope.launch { pumpLoop() }
            }
        }
    }
}
