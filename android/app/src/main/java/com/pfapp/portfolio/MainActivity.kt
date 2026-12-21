package com.pfapp.portfolio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.core.ui.theme.PortfolioTheme
import com.pfapp.portfolio.navigation.PortfolioAppRoot
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            // 设置加载完成前先用默认值（红涨绿跌），加载后自动跟随用户设置
            val settings by settingsRepository.settings.collectAsStateWithLifecycle()
            PortfolioTheme(redUpGreenDown = settings.redUpGreenDown) {
                PortfolioAppRoot()
            }
        }
    }
}