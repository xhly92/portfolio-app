package com.pfapp.portfolio.feature.familyasset

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 「当前对标的配置模板」是纯 UI 偏好（不参与计算入库、不影响接口），
 * 这里用 SharedPreferences 存一份，并额外暴露成 Compose 快照状态：
 * 在详情页切换模板后，返回家庭资产页的「配置方案对标」卡会立刻跟着刷新。
 */
object AllocationPreference {

    private const val FILE = "allocation_prefs"
    private const val KEY = "preset_id"

    private var loaded = false
    private var cached by mutableStateOf(AllocationPlans.default.id)

    fun presetId(context: Context): String {
        if (!loaded) {
            cached = context.applicationContext
                .getSharedPreferences(FILE, Context.MODE_PRIVATE)
                .getString(KEY, AllocationPlans.default.id)
                ?: AllocationPlans.default.id
            loaded = true
        }
        // 读一下快照状态，让调用方（Composable）订阅变化
        return AllocationPlans.byId(cached).id
    }

    fun set(context: Context, id: String) {
        cached = id
        loaded = true
        context.applicationContext
            .getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, id)
            .apply()
    }
}