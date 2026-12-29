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
    /** 最近一次本机个人数据变更的时间戳（毫秒） */
    val lastDataModifiedAt: Long? = null,
    val appLockEnabled: Boolean = false,
    val appLockGraceSeconds: Int = 30,
    /** 极简记账模式：首页不展示持仓动态 / AI 入口，持仓详情不展示资讯洞察，底栏去掉 AI */
    val minimalMode: Boolean = false,
    /** 收支默认联动家庭现金：开=记一笔默认从选中的现金条目加减，关=只记账不动资产（面板里仍可单笔临时改） */
    val cashbookLinkCash: Boolean = true,
    /** 上次记账用过的现金条目 id：下次打开「记一笔」默认选中它（条目已被删就当没记过） */
    val cashbookLastCashId: String? = null,
    /** 诊断性能日志采集开关（默认关）：开启后记录切页/掉帧/初始化耗时，用于排查卡顿 */
    val perfLogEnabled: Boolean = false,
)

@Singleton
class SettingsStore @Inject constructor(@ApplicationContext private val context: Context) {

    private object Keys {
        val CURRENCY = stringPreferencesKey("display_currency")
        val RED_UP_GREEN_DOWN = booleanPreferencesKey("red_up_green_down")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SELECTED_PORTFOLIO_ID = stringPreferencesKey("selected_portfolio_id")
        val LAST_BACKUP_AT = longPreferencesKey("last_backup_at")
        val LAST_DATA_MODIFIED_AT = longPreferencesKey("last_data_modified_at")
        val APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        val APP_LOCK_GRACE_SECONDS = androidx.datastore.preferences.core.intPreferencesKey("app_lock_grace_seconds")
        /** 极简记账模式开关 */
        val MINIMAL_MODE = booleanPreferencesKey("minimal_mode")
    /** 最后一次已知的 USD/CNY：离线时本地库要按它把美元资产折成人民币 */
    val LAST_FX = stringPreferencesKey("last_fx_usd_cny")
    /** 最后一次已知的 HKD/CNY：港股按它折算（缺这条时港股不参与跨币种换算） */
    val LAST_FX_HKD = stringPreferencesKey("last_fx_hkd_cny")
    /** 上次成功取到汇率的时间戳（毫秒）：汇率每天只刷一次，靠它判断今天是否已经刷过 */
    val LAST_FX_AT = longPreferencesKey("last_fx_at")
    /** 本机是否已经是个人数据的唯一事实源（一旦写过/导入过本地数据就置 true，之后不再从服务端拉个人数据） */
    val LOCAL_OWNED = booleanPreferencesKey("local_data_owned")
    /** 收支默认是否联动家庭现金 */
    val CASHBOOK_LINK_CASH = booleanPreferencesKey("cashbook_link_cash")
    /** 上次记账用过的现金条目 id */
    val CASHBOOK_LAST_CASH_ID = stringPreferencesKey("cashbook_last_cash_id")
    /** 上次分红选的去向：CASH / REINVEST（记一笔面板默认记住） */
    val DIVIDEND_MODE = stringPreferencesKey("dividend_mode")
    /** 诊断性能日志采集开关 */
    val PERF_LOG_ENABLED = booleanPreferencesKey("perf_log_enabled")
    }

    val data: Flow<StoredSettings> = context.dataStore.data.map { p ->
        StoredSettings(
            currency = p[Keys.CURRENCY] ?: "USD",
            redUpGreenDown = p[Keys.RED_UP_GREEN_DOWN] ?: true,
            themeMode = p[Keys.THEME_MODE] ?: "system",
            selectedPortfolioId = p[Keys.SELECTED_PORTFOLIO_ID]?.ifBlank { null },
            lastBackupAt = p[Keys.LAST_BACKUP_AT],
            lastDataModifiedAt = p[Keys.LAST_DATA_MODIFIED_AT],
            appLockEnabled = p[Keys.APP_LOCK_ENABLED] ?: false,
            appLockGraceSeconds = p[Keys.APP_LOCK_GRACE_SECONDS] ?: 30,
            minimalMode = p[Keys.MINIMAL_MODE] ?: false,
            cashbookLinkCash = p[Keys.CASHBOOK_LINK_CASH] ?: true,
            cashbookLastCashId = p[Keys.CASHBOOK_LAST_CASH_ID]?.ifBlank { null },
            perfLogEnabled = p[Keys.PERF_LOG_ENABLED] ?: false,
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

    suspend fun lastBackupAt(): Long? = context.dataStore.data.map { it[Keys.LAST_BACKUP_AT] }.first()

    suspend fun setLastDataModifiedAt(value: Long = System.currentTimeMillis()) {
        context.dataStore.edit { it[Keys.LAST_DATA_MODIFIED_AT] = value }
    }

    suspend fun lastDataModifiedAt(): Long? = context.dataStore.data.map { it[Keys.LAST_DATA_MODIFIED_AT] }.first()

    suspend fun setAppLockEnabled(value: Boolean) {
        context.dataStore.edit { it[Keys.APP_LOCK_ENABLED] = value }
    }

    suspend fun setAppLockGraceSeconds(seconds: Int) {
        context.dataStore.edit { it[Keys.APP_LOCK_GRACE_SECONDS] = seconds }
    }

    suspend fun setMinimalMode(value: Boolean) {
        context.dataStore.edit { it[Keys.MINIMAL_MODE] = value }
    }

    suspend fun setCashbookLinkCash(value: Boolean) {
        context.dataStore.edit { it[Keys.CASHBOOK_LINK_CASH] = value }
    }

    suspend fun setPerfLogEnabled(value: Boolean) {
        context.dataStore.edit { it[Keys.PERF_LOG_ENABLED] = value }
    }

    /** 记住「上次记账用的现金条目」：下次记一笔默认选中它；传 null 清掉 */
    suspend fun setCashbookLastCashId(value: String?) {
        context.dataStore.edit {
            if (value.isNullOrBlank()) it.remove(Keys.CASHBOOK_LAST_CASH_ID) else it[Keys.CASHBOOK_LAST_CASH_ID] = value
        }
    }

    suspend fun lastDividendMode(): String =
        context.dataStore.data.map { it[Keys.DIVIDEND_MODE] ?: com.pfapp.portfolio.data.local.portfolio.PortfolioCashCalc.MODE_CASH }.first()

    suspend fun setDividendMode(value: String) {
        context.dataStore.edit { it[Keys.DIVIDEND_MODE] = value }
    }

    suspend fun lastFxUsdCny(): String? = context.dataStore.data.map { it[Keys.LAST_FX] }.first()

    suspend fun lastFxHkdCny(): String? = context.dataStore.data.map { it[Keys.LAST_FX_HKD] }.first()

    /** 上次成功取到汇率的时间（毫秒）；0 表示从未取过 */
    suspend fun lastFxAtMillis(): Long = context.dataStore.data.map { it[Keys.LAST_FX_AT] ?: 0L }.first()

    /** 记下汇率值，同时打上「什么时候取到的」时间戳（每天只刷一次靠它判断） */
    suspend fun setLastFx(value: String, fetchedAt: Long = System.currentTimeMillis()) {
        context.dataStore.edit {
            it[Keys.LAST_FX] = value
            it[Keys.LAST_FX_AT] = fetchedAt
        }
    }

    /** 记下 HKD/CNY（只写值，不碰时间戳：刷新节流看的是 USD/CNY 那次） */
    suspend fun setLastFxHkd(value: String) {
        context.dataStore.edit { it[Keys.LAST_FX_HKD] = value }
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