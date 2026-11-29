package com.harkenizer.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "harkenizer_settings")

enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class ColorTheme(val key: String, val label: String) {
    COSMIC_CYAN("cosmic_cyan", "Cosmic Cyan"),
    FOREST_EMERALD("forest_emerald", "Forest Emerald"),
    SUNSET_AMBER("sunset_amber", "Sunset Amber"),
    ROYAL_AMETHYST("royal_amethyst", "Royal Amethyst"),
    CRIMSON_ROSE("crimson_rose", "Crimson Rose");

    companion object {
        fun fromKey(key: String?): ColorTheme =
            entries.firstOrNull { it.key == key } ?: COSMIC_CYAN
    }
}

data class AppSettings(
    val geminiApiKey: String = "",
    val summaryModel: String = DEFAULT_SUMMARY_MODEL,
    val liveModel: String = DEFAULT_LIVE_MODEL,
    val liveVoice: String = DEFAULT_LIVE_VOICE,
    val savedDeviceAddress: String = "",
    val savedDeviceName: String = "",
    val silenceTimeoutSeconds: Int = 12,
    val usePendantMicForLive: Boolean = true,
    val autoReconnect: Boolean = true,
    val autoStartOnBoot: Boolean = false,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val colorTheme: ColorTheme = ColorTheme.COSMIC_CYAN,
    val autoDeleteLowSubstance: Boolean = true,
    val lowSubstanceRetentionDays: Int = 7,
    val dailySummariesEnabled: Boolean = true,
    val weeklySummariesEnabled: Boolean = true,
    val lastDailySummaryCheckKey: String = "",
    val lastWeeklySummaryCheckKey: String = ""
) {
    companion object {
        const val DEFAULT_SUMMARY_MODEL = "gemini-3.8-flash"
        const val DEFAULT_LIVE_MODEL = "gemini-3.8-live"
        const val DEFAULT_LIVE_VOICE = "Aoede"
        val AVAILABLE_VOICES = listOf("Aoede", "Puck", "Kore", "Charon", "Fenrir")
        val AVAILABLE_SUMMARY_MODELS = listOf(
            "gemini-3.8-flash",
            "gemini-3.8-pro"
        )
        val AVAILABLE_LIVE_MODELS = listOf(
            "gemini-3.8-live",
            "gemini-2.5-flash-native-audio-preview-12-2025"
        )
        const val DEFAULT_SYSTEM_PROMPT =
            "You are Harkenizer, a concise, sharp, conversational AI assistant connected to the user's Omi wearable pendant. " +
                "Keep spoken answers natural, helpful, and brief unless the user asks for detail. " +
                "Use the recent ambient transcript context if relevant to what the user asks."
    }
}

class SettingsRepository(private val context: Context) {
    private object Keys {
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        val SUMMARY_MODEL = stringPreferencesKey("summary_model")
        val LIVE_MODEL = stringPreferencesKey("live_model")
        val LIVE_VOICE = stringPreferencesKey("live_voice")
        val SAVED_DEVICE_ADDRESS = stringPreferencesKey("saved_device_address")
        val SAVED_DEVICE_NAME = stringPreferencesKey("saved_device_name")
        val SILENCE_TIMEOUT_SEC = intPreferencesKey("silence_timeout_seconds")
        val USE_PENDANT_MIC_FOR_LIVE = booleanPreferencesKey("use_pendant_mic_for_live")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val AUTO_START_ON_BOOT = booleanPreferencesKey("auto_start_on_boot")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val COLOR_THEME = stringPreferencesKey("color_theme")
        val AUTO_DELETE_LOW_SUBSTANCE = booleanPreferencesKey("auto_delete_low_substance")
        val LOW_SUBSTANCE_RETENTION_DAYS = intPreferencesKey("low_substance_retention_days")
        val DAILY_SUMMARIES_ENABLED = booleanPreferencesKey("daily_summaries_enabled")
        val WEEKLY_SUMMARIES_ENABLED = booleanPreferencesKey("weekly_summaries_enabled")
        val LAST_DAILY_SUMMARY_CHECK_KEY = stringPreferencesKey("last_daily_summary_check_key")
        val LAST_WEEKLY_SUMMARY_CHECK_KEY = stringPreferencesKey("last_weekly_summary_check_key")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val rawSummary = prefs[Keys.SUMMARY_MODEL]
        val summaryModel = when (rawSummary) {
            null, "", "gemini-2.5-flash", "gemini-2.0-flash" -> AppSettings.DEFAULT_SUMMARY_MODEL
            else -> rawSummary
        }
        val rawLive = prefs[Keys.LIVE_MODEL]
        val liveModel = when (rawLive) {
            null, "", "gemini-2.0-flash-live-001", "gemini-2.5-flash-native-audio-preview-09-2025" -> AppSettings.DEFAULT_LIVE_MODEL
            else -> rawLive
        }
        AppSettings(
            geminiApiKey = prefs[Keys.GEMINI_API_KEY] ?: "",
            summaryModel = summaryModel,
            liveModel = liveModel,
            liveVoice = prefs[Keys.LIVE_VOICE] ?: AppSettings.DEFAULT_LIVE_VOICE,
            savedDeviceAddress = prefs[Keys.SAVED_DEVICE_ADDRESS] ?: "",
            savedDeviceName = prefs[Keys.SAVED_DEVICE_NAME] ?: "",
            silenceTimeoutSeconds = prefs[Keys.SILENCE_TIMEOUT_SEC] ?: 12,
            usePendantMicForLive = prefs[Keys.USE_PENDANT_MIC_FOR_LIVE] ?: true,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            autoStartOnBoot = prefs[Keys.AUTO_START_ON_BOOT] ?: false,
            systemPrompt = prefs[Keys.SYSTEM_PROMPT] ?: AppSettings.DEFAULT_SYSTEM_PROMPT,
            themeMode = ThemeMode.fromKey(prefs[Keys.THEME_MODE]),
            colorTheme = ColorTheme.fromKey(prefs[Keys.COLOR_THEME]),
            autoDeleteLowSubstance = prefs[Keys.AUTO_DELETE_LOW_SUBSTANCE] ?: true,
            lowSubstanceRetentionDays = prefs[Keys.LOW_SUBSTANCE_RETENTION_DAYS] ?: 7,
            dailySummariesEnabled = prefs[Keys.DAILY_SUMMARIES_ENABLED] ?: true,
            weeklySummariesEnabled = prefs[Keys.WEEKLY_SUMMARIES_ENABLED] ?: true,
            lastDailySummaryCheckKey = prefs[Keys.LAST_DAILY_SUMMARY_CHECK_KEY] ?: "",
            lastWeeklySummaryCheckKey = prefs[Keys.LAST_WEEKLY_SUMMARY_CHECK_KEY] ?: ""
        )
    }

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun setGeminiApiKey(key: String) {
        context.dataStore.edit { it[Keys.GEMINI_API_KEY] = key.trim() }
    }

    suspend fun setSummaryModel(model: String) {
        context.dataStore.edit { it[Keys.SUMMARY_MODEL] = model.trim() }
    }

    suspend fun setLiveModel(model: String) {
        context.dataStore.edit { it[Keys.LIVE_MODEL] = model.trim() }
    }

    suspend fun setLiveVoice(voice: String) {
        context.dataStore.edit { it[Keys.LIVE_VOICE] = voice.trim() }
    }

    suspend fun setSavedDevice(address: String, name: String) {
        context.dataStore.edit {
            it[Keys.SAVED_DEVICE_ADDRESS] = address
            it[Keys.SAVED_DEVICE_NAME] = name
        }
    }

    suspend fun clearSavedDevice() {
        context.dataStore.edit {
            it.remove(Keys.SAVED_DEVICE_ADDRESS)
            it.remove(Keys.SAVED_DEVICE_NAME)
        }
    }

    suspend fun setSilenceTimeoutSeconds(seconds: Int) {
        context.dataStore.edit { it[Keys.SILENCE_TIMEOUT_SEC] = seconds.coerceIn(4, 120) }
    }

    suspend fun setUsePendantMicForLive(usePendant: Boolean) {
        context.dataStore.edit { it[Keys.USE_PENDANT_MIC_FOR_LIVE] = usePendant }
    }

    suspend fun setAutoReconnect(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_RECONNECT] = enabled }
    }

    suspend fun setAutoStartOnBoot(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_START_ON_BOOT] = enabled }
    }

    suspend fun setSystemPrompt(prompt: String) {
        context.dataStore.edit { it[Keys.SYSTEM_PROMPT] = prompt }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.key }
    }

    suspend fun setColorTheme(theme: ColorTheme) {
        context.dataStore.edit { it[Keys.COLOR_THEME] = theme.key }
    }

    suspend fun setAutoDeleteLowSubstance(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_DELETE_LOW_SUBSTANCE] = enabled }
    }

    suspend fun setLowSubstanceRetentionDays(days: Int) {
        context.dataStore.edit { it[Keys.LOW_SUBSTANCE_RETENTION_DAYS] = days.coerceIn(1, 90) }
    }

    suspend fun setDailySummariesEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DAILY_SUMMARIES_ENABLED] = enabled }
    }

    suspend fun setWeeklySummariesEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.WEEKLY_SUMMARIES_ENABLED] = enabled }
    }

    suspend fun setLastDailySummaryCheckKey(key: String) {
        context.dataStore.edit { it[Keys.LAST_DAILY_SUMMARY_CHECK_KEY] = key }
    }

    suspend fun setLastWeeklySummaryCheckKey(key: String) {
        context.dataStore.edit { it[Keys.LAST_WEEKLY_SUMMARY_CHECK_KEY] = key }
    }
}
