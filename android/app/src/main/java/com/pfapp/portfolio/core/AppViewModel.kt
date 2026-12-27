package com.pfapp.portfolio.core

import androidx.lifecycle.ViewModel
import com.pfapp.portfolio.core.event.AuthEventBus
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.domain.model.AppSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** 应用级 ViewModel：把 401 事件总线与全局设置（币种 / 外观 / 极简模式）暴露给根 Composable */
@HiltViewModel
class AppViewModel @Inject constructor(
    val authEventBus: AuthEventBus,
    settingsRepository: SettingsRepository,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = settingsRepository.settings
}