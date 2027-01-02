package com.harkenizer.app

import android.app.Application
import com.harkenizer.app.audio.AudioFileImporter
import com.harkenizer.app.audio.AudioPlayerManager
import com.harkenizer.app.audio.WavRecorder
import com.harkenizer.app.ble.OmiBleManager
import com.harkenizer.app.ble.OmiStorageSyncManager
import com.harkenizer.app.data.OmiDatabase
import com.harkenizer.app.data.SettingsRepository
import com.harkenizer.app.data.UsageTracker
import com.harkenizer.app.gemini.GeminiLiveSession
import com.harkenizer.app.gemini.GeminiNanoEngine
import com.harkenizer.app.gemini.GeminiSummarizer
import com.harkenizer.app.gemini.GeminiVoicePreviewer
import com.harkenizer.app.gemini.LiveVoiceController
import com.harkenizer.app.gemini.NanoLiveVoiceSession
import com.harkenizer.app.integrations.DirectCloudTools
import com.harkenizer.app.integrations.DirectIntegrationsRepository
import com.harkenizer.app.integrations.DirectOAuthManager
import com.harkenizer.app.mcp.McpClient
import com.harkenizer.app.mcp.McpOAuthManager
import com.harkenizer.app.mcp.McpRepository
import com.harkenizer.app.stt.AlwaysOnTranscriber
import com.harkenizer.app.stt.GroqTranscriber
import com.harkenizer.app.stt.HighAccuracySttManager
import com.harkenizer.app.stt.ModelDownloadManager
import com.harkenizer.app.voice.VoiceProfileRepository
import com.harkenizer.app.voice.VoiceSampleRecorder

class HarkenizerApp : Application() {
    lateinit var database: OmiDatabase
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var usageTracker: UsageTracker
        private set
    lateinit var bleManager: OmiBleManager
        private set
    lateinit var pendantStorageSyncManager: OmiStorageSyncManager
        private set
    lateinit var modelDownloadManager: ModelDownloadManager
        private set
    lateinit var highAccuracyStt: HighAccuracySttManager
        private set
    lateinit var groqTranscriber: GroqTranscriber
        private set
    lateinit var wavRecorder: WavRecorder
        private set
    lateinit var audioPlayer: AudioPlayerManager
        private set
    lateinit var audioFileImporter: AudioFileImporter
        private set
    lateinit var transcriber: AlwaysOnTranscriber
        private set
    lateinit var summarizer: GeminiSummarizer
        private set
    lateinit var nanoEngine: GeminiNanoEngine
        private set
    lateinit var liveSession: LiveVoiceController
        private set
    lateinit var voicePreviewer: GeminiVoicePreviewer
        private set
    lateinit var mcpRepository: McpRepository
        private set
    lateinit var mcpOAuthManager: McpOAuthManager
        private set
    lateinit var mcpClient: McpClient
        private set
    lateinit var directIntegrationsRepository: DirectIntegrationsRepository
        private set
    lateinit var directOAuthManager: DirectOAuthManager
        private set
    lateinit var directCloudTools: DirectCloudTools
        private set
    lateinit var voiceProfileRepository: VoiceProfileRepository
        private set
    lateinit var voiceSampleRecorder: VoiceSampleRecorder
        private set

    override fun onCreate() {
        super.onCreate()
        database = OmiDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        usageTracker = UsageTracker(this)
        bleManager = OmiBleManager(this)
        modelDownloadManager = ModelDownloadManager(this)
        highAccuracyStt = HighAccuracySttManager(this)
        groqTranscriber = GroqTranscriber()
        wavRecorder = WavRecorder(this)
        audioPlayer = AudioPlayerManager(this)
        audioFileImporter = AudioFileImporter(this)
        transcriber = AlwaysOnTranscriber(wavRecorder)
        summarizer = GeminiSummarizer()
        nanoEngine = GeminiNanoEngine(this, summarizer)
        liveSession = LiveVoiceController(
            cloudSession = GeminiLiveSession(this),
            nanoSession = NanoLiveVoiceSession(this, nanoEngine, transcriber)
        )
        voicePreviewer = GeminiVoicePreviewer(this)
        mcpRepository = McpRepository(this)
        mcpOAuthManager = McpOAuthManager(mcpRepository)
        mcpClient = McpClient(mcpRepository, mcpOAuthManager)
        directIntegrationsRepository = DirectIntegrationsRepository(this)
        directOAuthManager = DirectOAuthManager(directIntegrationsRepository)
        directCloudTools = DirectCloudTools(directIntegrationsRepository, directOAuthManager)
        voiceProfileRepository = VoiceProfileRepository(this)
        voiceSampleRecorder = VoiceSampleRecorder(this, bleManager)
        pendantStorageSyncManager = OmiStorageSyncManager(
            context = this,
            bleManager = bleManager,
            settingsRepository = settingsRepository,
            database = database,
            highAccuracyStt = highAccuracyStt,
            transcriber = transcriber
        )
    }
}
