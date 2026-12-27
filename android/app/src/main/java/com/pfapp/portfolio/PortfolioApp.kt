package com.pfapp.portfolio

import android.app.Application
import com.pfapp.portfolio.data.backup.DailyGuardWorker
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class PortfolioApp : Application() {
    override fun onCreate() {
        super.onCreate()
        runCatching { DailyGuardWorker.schedule(this) }
    }
}