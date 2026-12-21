package com.pfapp.portfolio.core

import androidx.lifecycle.ViewModel
import com.pfapp.portfolio.core.event.AuthEventBus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** 应用级 ViewModel：把 401 事件总线暴露给根 Composable */
@HiltViewModel
class AppViewModel @Inject constructor(
    val authEventBus: AuthEventBus,
) : ViewModel()