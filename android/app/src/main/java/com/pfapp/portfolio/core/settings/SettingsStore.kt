package com.pfapp.portfolio.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class StoredSettings(
    val currency: String = "USD",
    val redUpGreenDown: Boolean = true,
    val themeMode: String = "system",
    val selectedPortfolioId: String? = null,
    /** 上次成功导出备份的时间戳（毫秒） */
    val lastBackupAt: Long? = null,
)

@Singleton
class SettingsStore @Inject constructor(@ApplicationContext private val context: Context) {

    private object Keys {
        val CURRENCY = stringPreferencesKey("display_currency")
        val RED_UP_GREEN_DOWN = booleanPreferencesKey("red_up_green_down")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SELECTED_PORTFOLIO_ID = stringPreferencesKey("selected_portfolio_id")
        val LAST_BACKUP_AT = longPreferencesKey("last_backup_at")
    /** 最后一次已知的 USD/CNY：离线时本地库要按它把美元资产折成人民币 */
    val LAST_FX = stringPreferencesKey("last_fx_usd_cny")
    /** 上次成功取到汇率的时间戳（毫秒）：汇率每天只刷一次，靠它判断今天是否已经刷过 */
    val LAST_FX_AT = longPreferencesKey("last_fx_at")
    /** 本机是否已经是个人数据的唯一事实源（一旦写过/导入过本地数据就置 true，之后不再从服务端拉个人数据） */
    val LOCAL_OWNED = booleanPreferencesKey("local_data_owned")
    }

    val data: Flow<StoredSettings> = context.dataStore.data.map { p ->
        StoredSettings(
            currency = p[Keys.CURRENCY] ?: "USD",
            redUpGreenDown = p[Keys.RED_UP_GREEN_DOWN] ?: true,
            themeMode = p[Keys.THEME_MODE] ?: "system",
            selectedPortfolioId = p[Keys.SELECTED_PORTFOLIO_ID]?.ifBlank { null },
            lastBackupAt = p[Keys.LAST_BACKUP_AT],
        )
    }

    suspend fun setCurrency(value: String) {
        context.dataStore.edit { it[Keys.CURRENCY] = value }
    }

    suspend fun setRedUpGreenDown(value: Boolean) {
        context.dataStore.edit { it[Keys.RED_UP_GREEN_DOWN] = value }
    }

    suspend fun setThemeMode(value: String) {
        context.dataStore.edit { it[Keys.THEME_MODE] = value }
    }

    suspend fun setLastBackupAt(value: Long) {
        context.dataStore.edit { it[Keys.LAST_BACKUP_AT] = value }
    }

    suspend fun lastFxUsdCny(): String? = context.dataStore.data.map { it[Keys.LAST_FX] }.first()

    /** 上次成功取到汇率的时间（毫秒）；0 表示从未取过 */
    suspend fun lastFxAtMillis(): Long = context.dataStore.data.map { it[Keys.LAST_FX_AT] ?: 0L }.first()

    /** 记下汇率值，同时打上「什么时候取到的」时间戳（每天只刷一次靠它判断） */
    suspend fun setLastFx(value: String, fetchedAt: Long = System.currentTimeMillis()) {
        context.dataStore.edit {
            it[Keys.LAST_FX] = value
            it[Keys.LAST_FX_AT] = fetchedAt
        }
    }

    /** 本机个人数据是否是唯一事实源：只从「不是」翻成「是」，不再回退 */
    suspend fun localDataOwned(): Boolean = context.dataStore.data.map { it[Keys.LOCAL_OWNED] ?: false }.first()

    suspend fun markLocalDataOwned() {
        if (localDataOwned()) return
        context.dataStore.edit { it[Keys.LOCAL_OWNED] = true }
    }

    suspend fun setSelectedPortfolioId(value: String?) {
        context.dataStore.edit {
            if (value == null) it.remove(Keys.SELECTED_PORTFOLIO_ID) else it[Keys.SELECTED_PORTFOLIO_ID] = value
        }
    }
}