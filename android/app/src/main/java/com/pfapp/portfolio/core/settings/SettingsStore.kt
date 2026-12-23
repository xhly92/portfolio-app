package com.pfapp.portfolio.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class StoredSettings(
    val baseUrl: String = "",
    val currency: String = "USD",
    val redUpGreenDown: Boolean = true,
    val themeMode: String = "system",
    val selectedPortfolioId: String? = null,
)

@Singleton
class SettingsStore @Inject constructor(@ApplicationContext private val context: Context) {

    private object Keys {
        val BASE_URL = stringPreferencesKey("base_url")
        val CURRENCY = stringPreferencesKey("display_currency")
        val RED_UP_GREEN_DOWN = booleanPreferencesKey("red_up_green_down")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SELECTED_PORTFOLIO_ID = stringPreferencesKey("selected_portfolio_id")
    }

    val data: Flow<StoredSettings> = context.dataStore.data.map { p ->
        StoredSettings(
            baseUrl = p[Keys.BASE_URL] ?: "",
            currency = p[Keys.CURRENCY] ?: "USD",
            redUpGreenDown = p[Keys.RED_UP_GREEN_DOWN] ?: true,
            themeMode = p[Keys.THEME_MODE] ?: "system",
            selectedPortfolioId = p[Keys.SELECTED_PORTFOLIO_ID]?.ifBlank { null },
        )
    }

    suspend fun setBaseUrl(value: String) {
        context.dataStore.edit { it[Keys.BASE_URL] = value }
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

    suspend fun setSelectedPortfolioId(value: String?) {
        context.dataStore.edit {
            if (value == null) it.remove(Keys.SELECTED_PORTFOLIO_ID) else it[Keys.SELECTED_PORTFOLIO_ID] = value
        }
    }
}