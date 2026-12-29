package com.pfapp.portfolio

import android.app.Application
import com.pfapp.portfolio.core.perf.PerfLogger
import com.pfapp.portfolio.data.backup.AutoBackupScheduler
import com.pfapp.portfolio.data.backup.DailyGuardWorker
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.components.SingletonComponent

@HiltAndroidApp
class PortfolioApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 诊断日志开关若上次是开着的，进程一启动就立刻恢复采集（覆盖冷启动最初几秒）
        runCatching {
            EntryPointAccessors.fromApplication(this, AppStartEntryPoint::class.java)
                .perfLogger()
                .also { it.startFromPrefs(); it.log("PROCESS onCreate") }
        }
        runCatching { DailyGuardWorker.schedule(this) }
        // 改动即备份兜底：启动时若还有改动晚于上次自动备份，立刻补一次（不做任何等待）
        runCatching {
            EntryPointAccessors.fromApplication(this, AppStartEntryPoint::class.java)
                .autoBackupScheduler()
                .onAppStart()
        }

    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppStartEntryPoint {
    fun autoBackupScheduler(): AutoBackupScheduler
    fun perfLogger(): PerfLogger
}