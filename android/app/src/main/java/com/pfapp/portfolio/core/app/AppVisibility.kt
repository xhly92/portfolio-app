package com.pfapp.portfolio.core.app

import javax.inject.Inject
import javax.inject.Singleton

/**
 * 应用当前是否可见。AI 诊断在前台服务里跑，完成时用它判断：
 * 用户已经切到别的 App 才补发结果通知，人还在应用里就不打扰。
 */
@Singleton
class AppVisibility @Inject constructor() {
    @Volatile
    var foreground: Boolean = false
}