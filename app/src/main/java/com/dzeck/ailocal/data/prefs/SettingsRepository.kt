package com.dzeck.ailocal.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.dzeck.ailocal.agent.AppMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.settingsDataStore by preferencesDataStore(name = "dzeck_settings")

enum class ThemePref { SYSTEM, LIGHT, DARK }

/** Effective application settings with spec-mandated defaults. */
data class SettingsData(
    val mode: AppMode = AppMode.CHAT,
    val searchProvider: String = "tavily",
    val maxIterations: Int = 8,
    val theme: ThemePref = ThemePref.SYSTEM,
    /** Explicit per-tool overrides; absent means "enabled". */
    val toolToggles: Map<String, Boolean> = emptyMap()
) {
    fun isToolEnabled(toolName: String): Boolean = toolToggles[toolName] ?: true
}

/**
 * DataStore-backed preferences repository. Defaults: mode CHAT, provider
 * "tavily", max iterations 8.
 */
class SettingsRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val MODE = stringPreferencesKey("mode")
        val SEARCH_PROVIDER = stringPreferencesKey("search_provider")
        val MAX_ITERATIONS = intPreferencesKey("max_iterations")
        val THEME = stringPreferencesKey("theme")
        val TOOL_TOGGLES_JSON = stringPreferencesKey("tool_toggles_json")
    }

    val settings: Flow<SettingsData> = context.settingsDataStore.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { preferences ->
            SettingsData(
                mode = AppMode.fromName(preferences[Keys.MODE]),
                searchProvider = preferences[Keys.SEARCH_PROVIDER] ?: "tavily",
                maxIterations = (preferences[Keys.MAX_ITERATIONS] ?: 8).coerceIn(2, 16),
                theme = preferences[Keys.THEME]?.let { raw ->
                    ThemePref.entries.firstOrNull { it.name == raw }
                } ?: ThemePref.SYSTEM,
                toolToggles = preferences[Keys.TOOL_TOGGLES_JSON]?.let { raw ->
                    runCatching {
                        json.decodeFromString<Map<String, Boolean>>(raw)
                    }.getOrDefault(emptyMap())
                } ?: emptyMap()
            )
        }

    val theme: Flow<ThemePref> = settings.map { it.theme }

    suspend fun setMode(mode: AppMode) {
        context.settingsDataStore.edit { it[Keys.MODE] = mode.name }
    }

    suspend fun setSearchProvider(providerId: String) {
        context.settingsDataStore.edit { it[Keys.SEARCH_PROVIDER] = providerId }
    }

    suspend fun setMaxIterations(value: Int) {
        context.settingsDataStore.edit { it[Keys.MAX_ITERATIONS] = value.coerceIn(2, 16) }
    }

    suspend fun setTheme(theme: ThemePref) {
        context.settingsDataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun setToolEnabled(toolName: String, enabled: Boolean) {
        context.settingsDataStore.edit { preferences ->
            val current = preferences[Keys.TOOL_TOGGLES_JSON]?.let { raw ->
                runCatching { json.decodeFromString<Map<String, Boolean>>(raw) }
                    .getOrDefault(emptyMap())
            } ?: emptyMap()
            preferences[Keys.TOOL_TOGGLES_JSON] =
                json.encodeToString(current + (toolName to enabled))
        }
    }

    suspend fun resetToolToggles() {
        context.settingsDataStore.edit { it.remove(Keys.TOOL_TOGGLES_JSON) }
    }
}
