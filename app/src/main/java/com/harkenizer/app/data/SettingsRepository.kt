package com.harkenizer.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.harkenizer.app.ble.PendantCaptureMode
import com.harkenizer.app.ble.PendantSyncSchedule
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

enum class TodoGenerationLevel(
    val key: String,
    val label: String,
    val sliderIndex: Int,
    val description: String,
    val maxRecordingTodos: Int,
    val maxDailyDigestTodos: Int,
    val maxWeeklyDigestTodos: Int
) {
    OFF(
        key = "off",
        label = "Off",
        sliderIndex = 0,
        description = "Disabled — hides the TODOs tab and skips extracting TODOs from summaries",
        maxRecordingTodos = 0,
        maxDailyDigestTodos = 0,
        maxWeeklyDigestTodos = 0
    ),
    LOW(
        key = "low",
        label = "Low",
        sliderIndex = 1,
        description = "Only critical commitments & explicit deadlines (up to 2 per recording, 3–5 per digest)",
        maxRecordingTodos = 2,
        maxDailyDigestTodos = 3,
        maxWeeklyDigestTodos = 5
    ),
    MEDIUM(
        key = "medium",
        label = "Medium",
        sliderIndex = 2,
        description = "Balanced extraction of concrete tasks & follow-ups (up to 4 per recording, 6–8 per digest)",
        maxRecordingTodos = 4,
        maxDailyDigestTodos = 6,
        maxWeeklyDigestTodos = 8
    ),
    HIGH(
        key = "high",
        label = "High",
        sliderIndex = 3,
        description = "Thorough capture of tasks, reminders & follow-up ideas (up to 8 per recording, 12–15 per digest)",
        maxRecordingTodos = 8,
        maxDailyDigestTodos = 12,
        maxWeeklyDigestTodos = 15
    );

    val isEnabled: Boolean
        get() = this != OFF

    fun maxDigestTodos(periodType: String): Int =
        if (periodType == DigestPeriodType.WEEKLY) maxWeeklyDigestTodos else maxDailyDigestTodos

    companion object {
        fun fromKey(key: String?): TodoGenerationLevel =
            entries.firstOrNull { it.key == key } ?: MEDIUM

        fun fromSliderIndex(index: Int): TodoGenerationLevel {
            val clamped = index.coerceIn(0, entries.lastIndex)
            return entries.firstOrNull { it.sliderIndex == clamped } ?: MEDIUM
        }
    }
}

enum class ProcessingMode(
    val key: String,
    val label: String,
    val shortLabel: String,
    val description: String
) {
    AUTO(
        key = "auto",
        label = "Auto (Recommended)",
        shortLabel = "Auto",
        description = "Uses free on-device Gemini Nano on supported phones (e.g. Pixel 10), otherwise Low-Cost Cloud."
    ),
    ON_DEVICE_NANO(
        key = "on_device_nano",
        label = "On-Device Free (Gemini Nano)",
        shortLabel = "Gemini Nano",
        description = "100% free & offline via AICore. Never sends audio or transcripts to the cloud automatically."
    ),
    LOW_COST_CLOUD(
        key = "low_cost_cloud",
        label = "Low-Cost Cloud (Text-Only)",
        shortLabel = "Low-Cost Cloud",
        description = "Batches real-conversation transcripts as text only (no WAV or voice profile uploads)."
    ),
    FULL_AUDIO_CLOUD(
        key = "full_audio_cloud",
        label = "Full Audio Cloud",
        shortLabel = "Full Audio",
        description = "Uploads WAV audio + enrolled voice profiles to Gemini API for highest accuracy & speaker ID."
    );

    companion object {
        fun fromKey(key: String?): ProcessingMode =
            entries.firstOrNull { it.key == key } ?: AUTO

        fun resolveEffectiveMode(selected: ProcessingMode, isNanoSupported: Boolean): ProcessingMode {
            return when (selected) {
                AUTO -> if (isNanoSupported) ON_DEVICE_NANO else LOW_COST_CLOUD
                else -> selected
            }
        }
    }
}

enum class LiveVoiceMode(
    val key: String,
    val label: String,
    val shortLabel: String,
    val description: String
) {
    AUTO(
        key = "auto",
        label = "Auto (Recommended)",
        shortLabel = "Auto",
        description = "Uses free on-device Gemini Nano voice on supported phones (e.g. Pixel 10), otherwise Gemini Live Cloud API."
    ),
    ON_DEVICE_NANO(
        key = "on_device_nano",
        label = "On-Device Free (Gemini Nano)",
        shortLabel = "Nano Free",
        description = "100% free & offline via Pixel built-in Gemini Nano AI, local speech recognition, and device voice ($0 API cost)."
    ),
    CLOUD_API(
        key = "cloud_api",
        label = "Gemini Live Cloud API",
        shortLabel = "Cloud API",
        description = "Native audio streaming via Gemini Live API with custom voices & live tool calling (uses API credits)."
    );

    companion object {
        fun fromKey(key: String?): LiveVoiceMode =
            entries.firstOrNull { it.key == key } ?: AUTO

        fun resolveEffectiveMode(
            selected: LiveVoiceMode,
            isNanoSupported: Boolean,
            hasApiKey: Boolean
        ): LiveVoiceMode {
            return when (selected) {
                AUTO -> when {
                    isNanoSupported -> ON_DEVICE_NANO
                    hasApiKey -> CLOUD_API
                    else -> ON_DEVICE_NANO
                }
                else -> selected
            }
        }
    }
}

enum class AutoSummarySchedule(
    val key: String,
    val label: String,
    val shortLabel: String,
    val intervalMs: Long
) {
    HOURLY("1h", "Every 1 hour", "1h", 1L * 60L * 60L * 1000L),
    EVERY_3_HOURS("3h", "Every 3 hours", "3h", 3L * 60L * 60L * 1000L),
    EVERY_6_HOURS("6h", "Every 6 hours", "6h", 6L * 60L * 60L * 1000L),
    EVERY_12_HOURS("12h", "Every 12 hours", "12h", 12L * 60L * 60L * 1000L),
    DAILY("24h", "Once per day", "Daily", 24L * 60L * 60L * 1000L),
    MANUAL_ONLY("manual", "Manual only", "Manual", 0L);

    companion object {
        fun fromKey(key: String?): AutoSummarySchedule =
            entries.firstOrNull { it.key == key } ?: EVERY_3_HOURS
    }
}

enum class LiveSttModel(
    val key: String,
    val label: String,
    val shortLabel: String,
    val sizeLabel: String,
    val estimatedMb: Float,
    val description: String,
    val dirName: String,
    val downloadUrl: String,
    val modelType: String,
    val recommendedThreads: Int
) {
    ZIPFORMER_20M(
        key = "zipformer_20m",
        label = "Zipformer EN 20M (Ultra-Light)",
        shortLabel = "Zipformer 20M",
        sizeLabel = "~103 MB",
        estimatedMb = 103f,
        description = "Smallest & lightest battery footprint for all-day pendant listening. Pair with Stage-2 refinement for best accuracy.",
        dirName = "sherpa-onnx-streaming-zipformer-en-20M-2023-02-17-mobile",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17-mobile.tar.bz2",
        modelType = "zipformer",
        recommendedThreads = 2
    ),
    FAST_CONFORMER_EN(
        key = "fast_conformer_en",
        label = "NVIDIA FastConformer EN (480ms INT8)",
        shortLabel = "FastConformer",
        sizeLabel = "~101 MB",
        estimatedMb = 101f,
        description = "Best all-day balance: same ~100 MB footprint as Zipformer 20M, with NVIDIA's 114M FastConformer accuracy & low battery use.",
        dirName = "sherpa-onnx-nemo-streaming-fast-conformer-transducer-en-480ms-int8",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-streaming-fast-conformer-transducer-en-480ms-int8.tar.bz2",
        modelType = "",
        recommendedThreads = 2
    ),
    NEMOTRON_0_6B_EN(
        key = "nemotron_0_6b_en",
        label = "NVIDIA Nemotron 0.6B Streaming (560ms INT8)",
        shortLabel = "Nemotron 0.6B",
        sizeLabel = "~443 MB",
        estimatedMb = 443f,
        description = "Flagship live accuracy (~6.9% WER) with live punctuation & capitalization. Best on Pixel 10 Pro XL; uses more RAM & battery.",
        dirName = "sherpa-onnx-nemotron-speech-streaming-en-0.6b-560ms-int8-2026-04-25",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemotron-speech-streaming-en-0.6b-560ms-int8-2026-04-25.tar.bz2",
        modelType = "",
        recommendedThreads = 4
    ),
    PARAKEET_UNIFIED_0_6B(
        key = "parakeet_unified_0_6b",
        label = "NVIDIA Parakeet Unified 0.6B Streaming (560ms)",
        shortLabel = "Parakeet Live",
        sizeLabel = "~478 MB",
        estimatedMb = 478f,
        description = "Near-offline Parakeet 0.6B accuracy live word-by-word with punctuation & caps. Uses more RAM & battery than ~100 MB models.",
        dirName = "sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-streaming-560ms",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-streaming-560ms.tar.bz2",
        modelType = "",
        recommendedThreads = 4
    );

    companion object {
        fun fromKey(key: String?): LiveSttModel =
            entries.firstOrNull { it.key == key } ?: ZIPFORMER_20M
    }
}

enum class HighAccuracySttModel(
    val key: String,
    val label: String,
    val shortLabel: String,
    val sizeLabel: String,
    val estimatedMb: Float,
    val description: String,
    val dirName: String,
    val downloadUrl: String,
    val maxChunkSeconds: Int,
    val isWhisper: Boolean,
    val isCloud: Boolean = false
) {
    NONE(
        key = "none",
        label = "Off (Live Zipformer Only)",
        shortLabel = "Off",
        sizeLabel = "0 MB",
        estimatedMb = 0f,
        description = "Keep only the fast live streaming transcript with no post-recording refinement.",
        dirName = "",
        downloadUrl = "",
        maxChunkSeconds = 0,
        isWhisper = false
    ),
    PARAKEET_TDT_V2(
        key = "parakeet_tdt_v2",
        label = "NVIDIA Parakeet-TDT 0.6B v2 (INT8)",
        shortLabel = "Parakeet 0.6B",
        sizeLabel = "~460 MB",
        estimatedMb = 460f,
        description = "Best accuracy & speed on Pixel. Auto-punctuated English transcription after each recording.",
        dirName = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8.tar.bz2",
        maxChunkSeconds = 90,
        isWhisper = false
    ),
    WHISPER_SMALL_EN(
        key = "whisper_small_en",
        label = "OpenAI Whisper Small EN (INT8)",
        shortLabel = "Whisper Small",
        sizeLabel = "~606 MB dl",
        estimatedMb = 606f,
        description = "Strong English accuracy in background noise. Downloads ~606 MB and prunes duplicates to INT8.",
        dirName = "sherpa-onnx-whisper-small.en",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-small.en.tar.bz2",
        maxChunkSeconds = 28,
        isWhisper = true
    ),
    WHISPER_BASE_EN(
        key = "whisper_base_en",
        label = "OpenAI Whisper Base EN (INT8)",
        shortLabel = "Whisper Base",
        sizeLabel = "~199 MB dl",
        estimatedMb = 199f,
        description = "Lighter Whisper option that saves storage and runs faster with better accuracy than Zipformer.",
        dirName = "sherpa-onnx-whisper-base.en",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.en.tar.bz2",
        maxChunkSeconds = 28,
        isWhisper = true
    ),
    GROQ_WHISPER_TURBO(
        key = "groq_whisper_turbo",
        label = "Groq Whisper Large-v3 Turbo (Free Cloud)",
        shortLabel = "Groq Free",
        sizeLabel = "0 MB (Cloud)",
        estimatedMb = 0f,
        description = "Blazing-fast Whisper Large-v3 Turbo on Groq's free tier (~8 hrs/day free, 99+ languages). Sends audio to Groq; requires a free API key from console.groq.com.",
        dirName = "",
        downloadUrl = "",
        maxChunkSeconds = 600,
        isWhisper = true,
        isCloud = true
    );

    companion object {
        fun fromKey(key: String?): HighAccuracySttModel =
            entries.firstOrNull { it.key == key } ?: PARAKEET_TDT_V2
    }
}

data class AppSettings(
    val geminiApiKey: String = "",
    val summaryModel: String = DEFAULT_SUMMARY_MODEL,
    val liveModel: String = DEFAULT_LIVE_MODEL,
    val liveVoice: String = DEFAULT_LIVE_VOICE,
    val savedDeviceAddress: String = "",
    val savedDeviceName: String = "",
    val silenceTimeoutSeconds: Int = 25,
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
    val lastWeeklySummaryCheckKey: String = "",
    val todoGenerationLevel: TodoGenerationLevel = TodoGenerationLevel.MEDIUM,
    val processingMode: ProcessingMode = ProcessingMode.AUTO,
    val liveVoiceMode: LiveVoiceMode = LiveVoiceMode.AUTO,
    val autoSummarySchedule: AutoSummarySchedule = AutoSummarySchedule.EVERY_3_HOURS,
    val lastBatchSummaryRunMs: Long = 0L,
    val onlyCaptureRealConversations: Boolean = true,
    val minConversationWords: Int = 20,
    val minConversationSeconds: Int = 10,
    val liveSttModel: LiveSttModel = LiveSttModel.ZIPFORMER_20M,
    val highAccuracySttModel: HighAccuracySttModel = HighAccuracySttModel.PARAKEET_TDT_V2,
    val groqApiKey: String = "",
    val pendantCaptureMode: PendantCaptureMode = PendantCaptureMode.LIVE_STREAM,
    val pendantSyncSchedule: PendantSyncSchedule = PendantSyncSchedule.ON_CHARGING,
    val pendantSyncOnlyWhileCharging: Boolean = false,
    val autoSyncPendantOnReconnect: Boolean = true,
    val autoClearPendantAfterSync: Boolean = true,
    val lastPendantSyncMs: Long = 0L
) {
    companion object {
        const val DEFAULT_SUMMARY_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_LIVE_MODEL = "gemini-3.8-live"
        const val DEFAULT_LIVE_VOICE = "Aoede"
        val AVAILABLE_VOICES = listOf("Aoede", "Puck", "Kore", "Charon", "Fenrir")
        val AVAILABLE_SUMMARY_MODELS = listOf(
            "gemini-3.5-flash-lite",
            "gemini-3.8-flash",
            "gemini-4-hydrogen",
            "gemini-4-carbon"
        )
        val AVAILABLE_LIVE_MODELS = listOf(
            "gemini-3.8-live",
            "gemini-live-1",
            "gemini-4-live",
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
        val TODO_GENERATION_LEVEL = stringPreferencesKey("todo_generation_level")
        val PROCESSING_MODE = stringPreferencesKey("processing_mode")
        val LIVE_VOICE_MODE = stringPreferencesKey("live_voice_mode")
        val AUTO_SUMMARY_SCHEDULE = stringPreferencesKey("auto_summary_schedule")
        val LAST_BATCH_SUMMARY_RUN_MS = longPreferencesKey("last_batch_summary_run_ms")
        val ONLY_CAPTURE_REAL_CONVERSATIONS = booleanPreferencesKey("only_capture_real_conversations")
        val MIN_CONVERSATION_WORDS = intPreferencesKey("min_conversation_words")
        val MIN_CONVERSATION_SECONDS = intPreferencesKey("min_conversation_seconds")
        val LIVE_STT_MODEL = stringPreferencesKey("live_stt_model")
        val HIGH_ACCURACY_STT_MODEL = stringPreferencesKey("high_accuracy_stt_model")
        val GROQ_API_KEY = stringPreferencesKey("groq_api_key")
        val PENDANT_CAPTURE_MODE = stringPreferencesKey("pendant_capture_mode")
        val PENDANT_SYNC_SCHEDULE = stringPreferencesKey("pendant_sync_schedule")
        val PENDANT_SYNC_ONLY_WHILE_CHARGING = booleanPreferencesKey("pendant_sync_only_while_charging")
        val AUTO_SYNC_PENDANT_ON_RECONNECT = booleanPreferencesKey("auto_sync_pendant_on_reconnect")
        val AUTO_CLEAR_PENDANT_AFTER_SYNC = booleanPreferencesKey("auto_clear_pendant_after_sync")
        val LAST_PENDANT_SYNC_MS = longPreferencesKey("last_pendant_sync_ms")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val rawSummary = prefs[Keys.SUMMARY_MODEL]
        val summaryModel = when (rawSummary) {
            null, "", "gemini-2.5-flash", "gemini-2.0-flash", "gemini-3.8-pro" -> AppSettings.DEFAULT_SUMMARY_MODEL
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
            silenceTimeoutSeconds = prefs[Keys.SILENCE_TIMEOUT_SEC] ?: 25,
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
            lastWeeklySummaryCheckKey = prefs[Keys.LAST_WEEKLY_SUMMARY_CHECK_KEY] ?: "",
            todoGenerationLevel = TodoGenerationLevel.fromKey(prefs[Keys.TODO_GENERATION_LEVEL]),
            processingMode = ProcessingMode.fromKey(prefs[Keys.PROCESSING_MODE]),
            liveVoiceMode = LiveVoiceMode.fromKey(prefs[Keys.LIVE_VOICE_MODE]),
            autoSummarySchedule = AutoSummarySchedule.fromKey(prefs[Keys.AUTO_SUMMARY_SCHEDULE]),
            lastBatchSummaryRunMs = prefs[Keys.LAST_BATCH_SUMMARY_RUN_MS] ?: 0L,
            onlyCaptureRealConversations = prefs[Keys.ONLY_CAPTURE_REAL_CONVERSATIONS] ?: true,
            minConversationWords = prefs[Keys.MIN_CONVERSATION_WORDS] ?: 20,
            minConversationSeconds = prefs[Keys.MIN_CONVERSATION_SECONDS] ?: 10,
            liveSttModel = LiveSttModel.fromKey(prefs[Keys.LIVE_STT_MODEL]),
            highAccuracySttModel = HighAccuracySttModel.fromKey(prefs[Keys.HIGH_ACCURACY_STT_MODEL]),
            groqApiKey = prefs[Keys.GROQ_API_KEY] ?: "",
            pendantCaptureMode = PendantCaptureMode.fromKey(prefs[Keys.PENDANT_CAPTURE_MODE]),
            pendantSyncSchedule = PendantSyncSchedule.fromKey(prefs[Keys.PENDANT_SYNC_SCHEDULE]),
            pendantSyncOnlyWhileCharging = prefs[Keys.PENDANT_SYNC_ONLY_WHILE_CHARGING] ?: false,
            autoSyncPendantOnReconnect = prefs[Keys.AUTO_SYNC_PENDANT_ON_RECONNECT] ?: true,
            autoClearPendantAfterSync = prefs[Keys.AUTO_CLEAR_PENDANT_AFTER_SYNC] ?: true,
            lastPendantSyncMs = prefs[Keys.LAST_PENDANT_SYNC_MS] ?: 0L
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

    suspend fun setTodoGenerationLevel(level: TodoGenerationLevel) {
        context.dataStore.edit { it[Keys.TODO_GENERATION_LEVEL] = level.key }
    }

    suspend fun setProcessingMode(mode: ProcessingMode) {
        context.dataStore.edit { it[Keys.PROCESSING_MODE] = mode.key }
    }

    suspend fun setLiveVoiceMode(mode: LiveVoiceMode) {
        context.dataStore.edit { it[Keys.LIVE_VOICE_MODE] = mode.key }
    }

    suspend fun setAutoSummarySchedule(schedule: AutoSummarySchedule) {
        context.dataStore.edit { it[Keys.AUTO_SUMMARY_SCHEDULE] = schedule.key }
    }

    suspend fun setLastBatchSummaryRunMs(timestampMs: Long) {
        context.dataStore.edit { it[Keys.LAST_BATCH_SUMMARY_RUN_MS] = timestampMs.coerceAtLeast(0L) }
    }

    suspend fun setOnlyCaptureRealConversations(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ONLY_CAPTURE_REAL_CONVERSATIONS] = enabled }
    }

    suspend fun setMinConversationWords(words: Int) {
        context.dataStore.edit { it[Keys.MIN_CONVERSATION_WORDS] = words.coerceIn(5, 100) }
    }

    suspend fun setMinConversationSeconds(seconds: Int) {
        context.dataStore.edit { it[Keys.MIN_CONVERSATION_SECONDS] = seconds.coerceIn(3, 60) }
    }

    suspend fun setLiveSttModel(model: LiveSttModel) {
        context.dataStore.edit { it[Keys.LIVE_STT_MODEL] = model.key }
    }

    suspend fun setHighAccuracySttModel(model: HighAccuracySttModel) {
        context.dataStore.edit { it[Keys.HIGH_ACCURACY_STT_MODEL] = model.key }
    }

    suspend fun setGroqApiKey(key: String) {
        context.dataStore.edit { it[Keys.GROQ_API_KEY] = key.trim() }
    }

    suspend fun setPendantCaptureMode(mode: PendantCaptureMode) {
        context.dataStore.edit { it[Keys.PENDANT_CAPTURE_MODE] = mode.key }
    }

    suspend fun setPendantSyncSchedule(schedule: PendantSyncSchedule) {
        context.dataStore.edit { it[Keys.PENDANT_SYNC_SCHEDULE] = schedule.key }
    }

    suspend fun setPendantSyncOnlyWhileCharging(enabled: Boolean) {
        context.dataStore.edit { it[Keys.PENDANT_SYNC_ONLY_WHILE_CHARGING] = enabled }
    }

    suspend fun setAutoSyncPendantOnReconnect(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SYNC_PENDANT_ON_RECONNECT] = enabled }
    }

    suspend fun setAutoClearPendantAfterSync(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CLEAR_PENDANT_AFTER_SYNC] = enabled }
    }

    suspend fun setLastPendantSyncMs(timestampMs: Long) {
        context.dataStore.edit { it[Keys.LAST_PENDANT_SYNC_MS] = timestampMs.coerceAtLeast(0L) }
    }
}
