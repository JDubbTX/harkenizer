package com.harkenizer.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.harkenizer.app.HarkenizerApp
import com.harkenizer.app.audio.AvailableExternalMic
import com.harkenizer.app.audio.MicInputPreference
import com.harkenizer.app.audio.PlaybackState
import com.harkenizer.app.ble.BleConnectionState
import com.harkenizer.app.ble.OmiAudioCodec
import com.harkenizer.app.ble.OmiButtonEvent
import com.harkenizer.app.ble.PendantCaptureMode
import com.harkenizer.app.ble.PendantStorageOverview
import com.harkenizer.app.ble.PendantSyncSchedule
import com.harkenizer.app.ble.ScannedOmiDevice
import com.harkenizer.app.data.AppSettings
import com.harkenizer.app.data.AutoSummarySchedule
import com.harkenizer.app.data.ColorTheme
import com.harkenizer.app.data.DigestEntity
import com.harkenizer.app.data.DigestPeriodHelper
import com.harkenizer.app.data.DigestPeriodType
import com.harkenizer.app.data.GeminiUsageSnapshot
import com.harkenizer.app.data.HighAccuracySttModel
import com.harkenizer.app.data.LiveSttModel
import com.harkenizer.app.data.LiveVoiceMode
import com.harkenizer.app.data.ProcessingMode
import com.harkenizer.app.data.RecordingStorageItem
import com.harkenizer.app.data.RecordingStorageSummary
import com.harkenizer.app.data.SummaryStatus
import com.harkenizer.app.data.ThemeMode
import com.harkenizer.app.data.TimeWindow
import com.harkenizer.app.data.TodoGenerationLevel
import com.harkenizer.app.data.TodoItemEntity
import com.harkenizer.app.data.TodoSourceType
import com.harkenizer.app.data.TranscriptEntity
import com.harkenizer.app.data.TranscriptSource
import com.harkenizer.app.gemini.LiveChatTurn
import com.harkenizer.app.gemini.LiveSessionState
import com.harkenizer.app.gemini.LiveVoiceBackend
import com.harkenizer.app.gemini.NanoStatus
import com.harkenizer.app.gemini.VoicePreviewState
import com.harkenizer.app.integrations.DirectIntegrationsState
import com.harkenizer.app.mcp.McpAuthType
import com.harkenizer.app.mcp.McpServerConfig
import com.harkenizer.app.service.OmiForegroundService
import com.harkenizer.app.stt.GroqTranscriber
import com.harkenizer.app.stt.ModelStatus
import com.harkenizer.app.stt.OfflineModelStatus
import com.harkenizer.app.voice.SpeakerSegment
import com.harkenizer.app.voice.VoiceAudioUtils
import com.harkenizer.app.voice.VoiceProfile
import com.harkenizer.app.voice.VoiceRecorderState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray

sealed class ApiKeyTestState {
    data object Idle : ApiKeyTestState()
    data object Testing : ApiKeyTestState()
    data object Valid : ApiKeyTestState()
    data class Invalid(val message: String) : ApiKeyTestState()
}

sealed class AudioImportStatus {
    data object Idle : AudioImportStatus()
    data class Importing(val message: String) : AudioImportStatus()
    data class Success(val count: Int) : AudioImportStatus()
    data class Error(val message: String) : AudioImportStatus()
}

sealed class DigestGenerationState {
    data object Idle : DigestGenerationState()
    data class Generating(val label: String) : DigestGenerationState()
    data class Success(val message: String) : DigestGenerationState()
    data class Error(val message: String) : DigestGenerationState()
}

@OptIn(ExperimentalCoroutinesApi::class)
class OmiViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as HarkenizerApp

    val settings: StateFlow<AppSettings> = app.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val usage: StateFlow<GeminiUsageSnapshot> = app.usageTracker.usageFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GeminiUsageSnapshot())

    val digests: StateFlow<List<DigestEntity>> = app.database.digestDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val todoItems: StateFlow<List<TodoItemEntity>> = app.database.todoDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _digestGenerationState = MutableStateFlow<DigestGenerationState>(DigestGenerationState.Idle)
    val digestGenerationState: StateFlow<DigestGenerationState> = _digestGenerationState.asStateFlow()

    private val autoDigestCheckRunning = AtomicBoolean(false)

    val mcpServers: StateFlow<List<McpServerConfig>> = app.mcpRepository.serversFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val voiceProfiles: StateFlow<List<VoiceProfile>> = app.voiceProfileRepository.profilesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val voiceRecorderState: StateFlow<VoiceRecorderState> = app.voiceSampleRecorder.state

    private val _mcpBusyServerId = MutableStateFlow<String?>(null)
    val mcpBusyServerId: StateFlow<String?> = _mcpBusyServerId.asStateFlow()

    val directIntegrations: StateFlow<DirectIntegrationsState> = app.directIntegrationsRepository.stateFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DirectIntegrationsState())

    private val _directAuthBusy = MutableStateFlow<String?>(null)
    val directAuthBusy: StateFlow<String?> = _directAuthBusy.asStateFlow()

    val serviceRunning: StateFlow<Boolean> = OmiForegroundService.isRunning
    val isListeningPaused: StateFlow<Boolean> = OmiForegroundService.isListeningPaused

    val connectionState: StateFlow<BleConnectionState> = app.bleManager.connectionState
    val connectedDeviceName: StateFlow<String?> = app.bleManager.connectedDeviceName
    val connectedDeviceAddress: StateFlow<String?> = app.bleManager.connectedDeviceAddress
    val batteryLevel: StateFlow<Int?> = app.bleManager.batteryLevel
    val activeCodec: StateFlow<OmiAudioCodec> = app.bleManager.activeCodec
    val audioLevel: StateFlow<Float> = app.bleManager.audioLevel
    val scannedDevices: StateFlow<List<ScannedOmiDevice>> = app.bleManager.scannedDevices
    val bleError: StateFlow<String?> = app.bleManager.lastError
    val isSimulating: StateFlow<Boolean> = app.bleManager.isSimulating
    val isUsingPhoneMic: StateFlow<Boolean> = app.bleManager.isUsingPhoneMic
    val availableExternalMics: StateFlow<List<AvailableExternalMic>> = app.bleManager.availableExternalMics
    val micPreference: StateFlow<MicInputPreference> = app.bleManager.micPreference
    val hasStorageService: StateFlow<Boolean> = app.bleManager.hasStorageService
    val firmwareRevision: StateFlow<String?> = app.bleManager.firmwareRevision
    val pendantStorageOverview: StateFlow<PendantStorageOverview> = app.pendantStorageSyncManager.overview

    val modelStatus: StateFlow<ModelStatus> = app.modelDownloadManager.status
    val liveSttStatuses: StateFlow<Map<LiveSttModel, ModelStatus>> = app.modelDownloadManager.statuses
    val highAccuracySttStatuses: StateFlow<Map<HighAccuracySttModel, OfflineModelStatus>> =
        app.highAccuracyStt.statuses
    val sttReady: StateFlow<Boolean> = app.transcriber.isInitialized
    val liveTranscript: StateFlow<String> = app.transcriber.liveTranscript
    val nanoPromptStatus: StateFlow<NanoStatus> = app.nanoEngine.promptStatus
    val nanoSpeechStatus: StateFlow<NanoStatus> = app.nanoEngine.speechStatus
    val queuedSummaryCount: StateFlow<Int> = app.database.transcriptDao().observeQueuedCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    init {
        viewModelScope.launch {
            app.nanoEngine.refreshAvailability()
        }
        viewModelScope.launch {
            app.modelDownloadManager.setActiveModel(app.settingsRepository.getSettings().liveSttModel)
        }
    }

    val liveSessionState: StateFlow<LiveSessionState> = app.liveSession.state
    val liveTurns: StateFlow<List<LiveChatTurn>> = app.liveSession.turns
    val liveError: StateFlow<String?> = app.liveSession.errorMessage
    val liveVoiceBackend: StateFlow<LiveVoiceBackend> = app.liveSession.activeBackend
    val liveStatusDetail: StateFlow<String?> = app.liveSession.statusDetail
    val voicePreviewState: StateFlow<VoicePreviewState> = app.voicePreviewer.state
    val playbackState: StateFlow<PlaybackState> = app.audioPlayer.playbackState

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _sourceFilter = MutableStateFlow<String?>(null)
    val sourceFilter: StateFlow<String?> = _sourceFilter.asStateFlow()

    private val _starredOnlyFilter = MutableStateFlow(false)
    val starredOnlyFilter: StateFlow<Boolean> = _starredOnlyFilter.asStateFlow()

    private val _categoryFilter = MutableStateFlow<String?>(null)
    val categoryFilter: StateFlow<String?> = _categoryFilter.asStateFlow()

    private val _apiKeyTestState = MutableStateFlow<ApiKeyTestState>(ApiKeyTestState.Idle)
    val apiKeyTestState: StateFlow<ApiKeyTestState> = _apiKeyTestState.asStateFlow()

    private val _groqApiKeyTestState = MutableStateFlow<ApiKeyTestState>(ApiKeyTestState.Idle)
    val groqApiKeyTestState: StateFlow<ApiKeyTestState> = _groqApiKeyTestState.asStateFlow()

    private val _availableSummaryModels = MutableStateFlow(AppSettings.AVAILABLE_SUMMARY_MODELS)
    val availableSummaryModels: StateFlow<List<String>> = _availableSummaryModels.asStateFlow()

    private val _availableLiveModels = MutableStateFlow(AppSettings.AVAILABLE_LIVE_MODELS)
    val availableLiveModels: StateFlow<List<String>> = _availableLiveModels.asStateFlow()

    private val _isRefreshingModels = MutableStateFlow(false)
    val isRefreshingModels: StateFlow<Boolean> = _isRefreshingModels.asStateFlow()

    private val _modelsRefreshNote = MutableStateFlow<String?>(null)
    val modelsRefreshNote: StateFlow<String?> = _modelsRefreshNote.asStateFlow()

    private val _importStatus = MutableStateFlow<AudioImportStatus>(AudioImportStatus.Idle)
    val importStatus: StateFlow<AudioImportStatus> = _importStatus.asStateFlow()

    private val _openRecordingsTrigger = MutableStateFlow(0)
    val openRecordingsTrigger: StateFlow<Int> = _openRecordingsTrigger.asStateFlow()

    private val _focusedRecordingId = MutableStateFlow<Long?>(null)
    val focusedRecordingId: StateFlow<Long?> = _focusedRecordingId.asStateFlow()

    fun openRecordingById(transcriptId: Long) {
        _searchQuery.value = ""
        _sourceFilter.value = null
        _starredOnlyFilter.value = false
        _categoryFilter.value = null
        _focusedRecordingId.value = transcriptId
        _openRecordingsTrigger.value += 1
    }

    fun clearFocusedRecording() {
        _focusedRecordingId.value = null
    }

    private val _isRefreshingLive = MutableStateFlow(false)
    val isRefreshingLive: StateFlow<Boolean> = _isRefreshingLive.asStateFlow()

    val allTranscripts: StateFlow<List<TranscriptEntity>> = app.database.transcriptDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recordingStorageSummary: StateFlow<RecordingStorageSummary> = allTranscripts
        .mapLatest { entities ->
            withContext(Dispatchers.IO) {
                var totalBytes = 0L
                var totalDuration = 0
                val items = entities.map { entity ->
                    val bytes = entity.audioFilePath?.let { path ->
                        runCatching { File(path).takeIf { it.exists() && it.isFile }?.length() ?: 0L }
                            .getOrDefault(0L)
                    } ?: 0L
                    totalBytes += bytes
                    val dur = entity.durationSeconds.coerceAtLeast(0)
                    totalDuration += dur
                    val fallbackTitle = entity.transcript.trim()
                        .replace('\n', ' ')
                        .take(48)
                        .ifBlank { "Recording #${entity.id}" }
                    RecordingStorageItem(
                        id = entity.id,
                        title = entity.title?.takeIf { it.isNotBlank() } ?: fallbackTitle,
                        timestampMs = entity.timestampMs,
                        durationSeconds = dur,
                        fileSizeBytes = bytes,
                        isStarred = entity.isStarred,
                        isLowSubstance = entity.isLowSubstance,
                        source = entity.source
                    )
                }
                RecordingStorageSummary(
                    totalBytes = totalBytes,
                    totalRecordings = items.size,
                    totalDurationSeconds = totalDuration,
                    items = items
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecordingStorageSummary())

    val transcripts: StateFlow<List<TranscriptEntity>> = _searchQuery
        .flatMapLatest { q ->
            if (q.isBlank()) app.database.transcriptDao().observeAll()
            else app.database.transcriptDao().search(q.trim())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun ensureServiceStarted() {
        if (!OmiForegroundService.isRunning.value) {
            OmiForegroundService.start(app)
        }
    }

    fun stopService() {
        OmiForegroundService.stop(app)
    }

    fun startScan() {
        ensureServiceStarted()
        app.bleManager.startScan()
    }

    fun stopScan() {
        app.bleManager.stopScan()
    }

    fun connectToDevice(device: ScannedOmiDevice) {
        OmiForegroundService.connectDevice(app, device.address, device.name)
    }

    fun reconnectSavedDevice() {
        val s = settings.value
        if (s.savedDeviceAddress.isNotBlank()) {
            OmiForegroundService.connectDevice(
                app,
                s.savedDeviceAddress,
                s.savedDeviceName.ifBlank { "Omi Pendant" }
            )
        }
    }

    /**
     * Pull-to-refresh handler on the Live screen: ensures the foreground service and
     * local STT model are active, re-discovers BLE services / audio notifications if connected,
     * or reconnects to the saved pendant if offline.
     */
    fun refreshLiveState() {
        if (_isRefreshingLive.value) return
        viewModelScope.launch {
            _isRefreshingLive.value = true
            try {
                ensureServiceStarted()
                app.bleManager.refreshExternalMics()
                if (!app.transcriber.isInitialized.value) {
                    val paths = withContext(Dispatchers.IO) {
                        app.modelDownloadManager.getReadyPaths()
                    }
                    if (paths != null) {
                        app.transcriber.initialize(paths)
                    }
                }
                val bleState = app.bleManager.connectionState.value
                if (bleState == BleConnectionState.CONNECTED || bleState == BleConnectionState.STREAMING) {
                    app.bleManager.refreshConnection()
                    if (app.bleManager.hasStorageService.value) {
                        app.pendantStorageSyncManager.refreshInventory()
                    }
                } else if (settings.value.savedDeviceAddress.isNotBlank()) {
                    reconnectSavedDevice()
                }
                kotlinx.coroutines.delay(750L)
            } finally {
                _isRefreshingLive.value = false
            }
        }
    }

    fun setMicPreference(preference: MicInputPreference) {
        app.bleManager.setMicPreference(preference)
    }

    fun disconnectDevice() {
        app.bleManager.disconnect()
    }

    fun startPhoneMicRecording() {
        ensureServiceStarted()
        app.bleManager.startPhoneMic()
    }

    fun startSimulatedPendant() {
        startPhoneMicRecording()
    }

    fun simulatePendantButtonTap() {
        app.bleManager.triggerSimulatedButton(OmiButtonEvent.SINGLE_TAP)
    }

    fun forgetSavedDevice() {
        app.bleManager.disconnect()
        viewModelScope.launch {
            app.settingsRepository.clearSavedDevice()
        }
    }

    fun setLiveSttModel(model: LiveSttModel) {
        viewModelScope.launch {
            app.settingsRepository.setLiveSttModel(model)
            app.modelDownloadManager.setActiveModel(model)
            app.modelDownloadManager.getReadyPaths(model)?.let { paths ->
                app.transcriber.initialize(paths)
            }
        }
    }

    fun downloadSttModel(model: LiveSttModel? = null) {
        viewModelScope.launch {
            val target = model ?: settings.value.liveSttModel
            val paths = app.modelDownloadManager.downloadModelIfNeeded(target)
            if (paths != null && target == settings.value.liveSttModel) {
                app.transcriber.initialize(paths)
            }
        }
    }

    fun deleteSttModel(model: LiveSttModel? = null) {
        val target = model ?: settings.value.liveSttModel
        if (target == settings.value.liveSttModel) {
            app.transcriber.release()
        }
        app.modelDownloadManager.deleteModel(target)
    }

    fun setHighAccuracySttModel(model: HighAccuracySttModel) {
        viewModelScope.launch {
            app.settingsRepository.setHighAccuracySttModel(model)
        }
    }

    fun downloadHighAccuracySttModel(model: HighAccuracySttModel) {
        viewModelScope.launch {
            app.highAccuracyStt.downloadModel(model)
        }
    }

    fun deleteHighAccuracySttModel(model: HighAccuracySttModel) {
        app.highAccuracyStt.deleteModel(model)
    }

    fun toggleGeminiLive() {
        OmiForegroundService.toggleGeminiLive(app)
    }

    fun togglePauseListening() {
        OmiForegroundService.togglePauseListening(app)
    }

    fun finalizeTranscriptNow() {
        OmiForegroundService.finalizeNow(app)
    }

    fun retrySummary(transcriptId: Long) {
        OmiForegroundService.retrySummary(app, transcriptId)
    }

    fun runSummaryBatchNow() {
        OmiForegroundService.runSummaryBatchNow(app)
    }

    fun retranscribeWithCloudApi(transcriptId: Long) {
        OmiForegroundService.retranscribeWithCloudApi(app, transcriptId)
    }

    fun retranscribeWithNano(transcriptId: Long) {
        OmiForegroundService.retranscribeWithNano(app, transcriptId)
    }

    fun retranscribeWithLocalHighAccuracy(transcriptId: Long) {
        OmiForegroundService.retranscribeWithLocalHighAccuracy(app, transcriptId)
    }

    fun retranscribeWithGroq(transcriptId: Long) {
        OmiForegroundService.retranscribeWithGroq(app, transcriptId)
    }

    fun downloadGeminiNano() {
        viewModelScope.launch {
            app.nanoEngine.ensurePromptModelReady()
            app.nanoEngine.ensureSpeechModelReady()
        }
    }

    fun deleteTranscript(id: Long) {
        viewModelScope.launch {
            val entity = app.database.transcriptDao().getById(id)
            if (app.audioPlayer.playbackState.value.activeId == id) {
                app.audioPlayer.stop()
            }
            entity?.audioFilePath?.let { path ->
                try {
                    java.io.File(path).delete()
                } catch (_: Exception) {
                }
            }
            app.database.transcriptDao().deleteById(id)
        }
    }

    fun togglePlayRecording(id: Long, audioFilePath: String) {
        app.audioPlayer.togglePlayPause(id, audioFilePath)
    }

    fun seekRecording(id: Long, positionMs: Int) {
        app.audioPlayer.seekTo(id, positionMs)
    }

    fun stopPlayback() {
        app.audioPlayer.stop()
    }

    fun setSourceFilter(source: String?) {
        _sourceFilter.value = source
    }

    fun setStarredOnlyFilter(starredOnly: Boolean) {
        _starredOnlyFilter.value = starredOnly
    }

    fun setCategoryFilter(category: String?) {
        _categoryFilter.value = category
    }

    fun toggleStar(id: Long, currentlyStarred: Boolean) {
        viewModelScope.launch {
            app.database.transcriptDao().setStarred(id, !currentlyStarred)
        }
    }

    fun updateOrganization(
        id: Long,
        category: String,
        tags: List<String>,
        isLowSubstance: Boolean
    ) {
        viewModelScope.launch {
            val cleanCategory = category.trim().ifBlank { "Uncategorized" }
            val cleanTags = tags
                .map { it.trim().removePrefix("#").lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
            app.database.transcriptDao().updateOrganization(
                id = id,
                category = cleanCategory,
                tagsJson = JSONArray(cleanTags).toString(),
                isLowSubstance = isLowSubstance
            )
        }
    }

    fun runLowSubstanceCleanupNow(onComplete: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val deletedCount = OmiForegroundService.runExpiredLowSubstanceCleanup(app)
            onComplete(deletedCount)
        }
    }

    fun dismissImportStatus() {
        _importStatus.value = AudioImportStatus.Idle
    }

    /**
     * Imports one or more voice recordings (from Android's file picker or shared directly
     * from Pixel Recorder / Android Voice Recorder), transcribes offline with Sherpa-ONNX,
     * stores playable audio + transcript in Room, and triggers instant Gemini summarization.
     */
    fun importAudioUris(uris: List<Uri>, navigateToRecordings: Boolean = false) {
        if (uris.isEmpty()) return
        if (navigateToRecordings) {
            _openRecordingsTrigger.value += 1
        }
        viewModelScope.launch {
            val currentSettings = app.settingsRepository.getSettings()
            val useGroq = currentSettings.highAccuracySttModel == HighAccuracySttModel.GROQ_WHISPER_TURBO &&
                currentSettings.groqApiKey.isNotBlank()
            val hdModel = if (useGroq) {
                null
            } else {
                currentSettings.highAccuracySttModel
                    .takeIf { it != HighAccuracySttModel.NONE && !it.isCloud && app.highAccuracyStt.isInstalled(it) }
                    ?: app.highAccuracyStt.firstInstalledModel()
            }

            // Ensure local streaming STT model is initialized if already downloaded
            if (!useGroq && hdModel == null && !app.transcriber.isInitialized.value) {
                val paths = app.modelDownloadManager.getReadyPaths(currentSettings.liveSttModel)
                    ?: app.modelDownloadManager.firstInstalledPaths()
                if (paths != null) {
                    app.transcriber.initialize(paths)
                    kotlinx.coroutines.delay(500L)
                }
            }

            if (!useGroq && hdModel == null && !app.transcriber.isInitialized.value) {
                _importStatus.value = AudioImportStatus.Error(
                    "Please download a speech model or add a free Groq API key in Settings before importing recordings."
                )
                return@launch
            }

            var importedCount = 0
            var lastError: String? = null

            uris.forEachIndexed { idx, uri ->
                val prefix = if (uris.size > 1) "(${idx + 1}/${uris.size}) " else ""
                _importStatus.value = AudioImportStatus.Importing("${prefix}Decoding audio file...")

                val decodedRes = app.audioFileImporter.importAndDecode(uri)
                decodedRes.onFailure { err ->
                    lastError = err.message ?: "Failed to decode audio file"
                }.onSuccess { decoded ->
                    val engineLabel = when {
                        useGroq -> "Groq Whisper"
                        hdModel != null -> hdModel.shortLabel
                        else -> "on-device model"
                    }
                    _importStatus.value = AudioImportStatus.Importing(
                        "${prefix}Transcribing \"${decoded.displayName}\" with $engineLabel (${decoded.durationSeconds}s)..."
                    )
                    val sttRes = when {
                        useGroq -> app.groqTranscriber.transcribePcm16k(
                            decoded.pcm16kMono,
                            currentSettings.groqApiKey
                        )
                        hdModel != null -> app.highAccuracyStt.transcribePcm16k(
                            decoded.pcm16kMono,
                            hdModel
                        )
                        else -> app.transcriber.transcribeImportedPcm(decoded.pcm16kMono)
                    }
                    sttRes.onFailure { err ->
                        lastError = err.message ?: "Could not transcribe audio"
                        // Keep the recording saved even if no speech was recognized so user can still listen
                        app.database.transcriptDao().insert(
                            TranscriptEntity(
                                transcript = "(No speech detected in imported recording)",
                                title = decoded.displayName.substringBeforeLast('.'),
                                durationSeconds = decoded.durationSeconds,
                                summaryStatus = SummaryStatus.ERROR,
                                errorMessage = err.message,
                                source = TranscriptSource.IMPORTED,
                                audioFilePath = decoded.savedFilePath
                            )
                        )
                    }.onSuccess { transcriptText ->
                        val id = app.database.transcriptDao().insert(
                            TranscriptEntity(
                                transcript = transcriptText,
                                title = decoded.displayName.substringBeforeLast('.'),
                                durationSeconds = decoded.durationSeconds,
                                summaryStatus = SummaryStatus.QUEUED,
                                source = TranscriptSource.IMPORTED,
                                audioFilePath = decoded.savedFilePath
                            )
                        )
                        OmiForegroundService.retrySummary(app, id)
                        importedCount++
                    }
                }
            }

            _importStatus.value = when {
                importedCount > 0 -> AudioImportStatus.Success(importedCount)
                else -> AudioImportStatus.Error(lastError ?: "Import failed")
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setGeminiApiKey(key: String) = viewModelScope.launch {
        app.settingsRepository.setGeminiApiKey(key)
    }

    fun saveAndVerifyGeminiApiKey(key: String) = viewModelScope.launch {
        val trimmed = key.trim()
        app.settingsRepository.setGeminiApiKey(trimmed)
        if (trimmed.isBlank()) {
            _apiKeyTestState.value = ApiKeyTestState.Idle
            return@launch
        }
        _apiKeyTestState.value = ApiKeyTestState.Testing
        val res = app.summarizer.verifyApiKey(trimmed)
        _apiKeyTestState.value = res.fold(
            onSuccess = {
                refreshAvailableModels(trimmed)
                ApiKeyTestState.Valid
            },
            onFailure = { ApiKeyTestState.Invalid(it.message ?: "Could not verify key") }
        )
    }

    fun resetGroqApiKeyTestState() {
        _groqApiKeyTestState.value = ApiKeyTestState.Idle
    }

    fun saveAndVerifyGroqApiKey(key: String) = viewModelScope.launch {
        val cleaned = GroqTranscriber.sanitizeApiKey(key)
        app.settingsRepository.setGroqApiKey(cleaned)
        if (cleaned.isBlank()) {
            _groqApiKeyTestState.value = ApiKeyTestState.Idle
            return@launch
        }
        _groqApiKeyTestState.value = ApiKeyTestState.Testing
        val res = app.groqTranscriber.verifyApiKey(cleaned)
        _groqApiKeyTestState.value = res.fold(
            onSuccess = { ApiKeyTestState.Valid },
            onFailure = { ApiKeyTestState.Invalid(it.message ?: "Could not verify Groq key") }
        )
    }

    fun refreshAvailableModels(explicitApiKey: String? = null) {
        if (_isRefreshingModels.value) return
        viewModelScope.launch {
            val key = (explicitApiKey ?: app.settingsRepository.getSettings().geminiApiKey).trim()
            if (key.isBlank()) {
                _availableSummaryModels.value = AppSettings.AVAILABLE_SUMMARY_MODELS
                _availableLiveModels.value = AppSettings.AVAILABLE_LIVE_MODELS
                _modelsRefreshNote.value = null
                return@launch
            }
            _isRefreshingModels.value = true
            try {
                val res = app.summarizer.fetchAvailableModels(key)
                res.onSuccess { discovered ->
                    val summaryList = if (discovered.summaryModels.isNotEmpty()) {
                        discovered.summaryModels
                    } else {
                        AppSettings.AVAILABLE_SUMMARY_MODELS
                    }
                    val liveList = if (discovered.liveModels.isNotEmpty()) {
                        discovered.liveModels
                    } else {
                        AppSettings.AVAILABLE_LIVE_MODELS
                    }
                    _availableSummaryModels.value = summaryList
                    _availableLiveModels.value = liveList
                    _modelsRefreshNote.value =
                        "Showing ${summaryList.size} voice-ready summary & ${liveList.size} live models for your API key"
                }.onFailure { err ->
                    _modelsRefreshNote.value = err.message ?: "Could not load models from API"
                }
            } finally {
                _isRefreshingModels.value = false
            }
        }
    }

    fun resetApiKeyTestState() {
        _apiKeyTestState.value = ApiKeyTestState.Idle
    }

    fun setSummaryModel(model: String) = viewModelScope.launch {
        app.settingsRepository.setSummaryModel(model)
    }

    fun setLiveModel(model: String) = viewModelScope.launch {
        app.settingsRepository.setLiveModel(model)
    }

    fun setLiveVoice(voice: String) = viewModelScope.launch {
        app.settingsRepository.setLiveVoice(voice)
        val s = app.settingsRepository.getSettings()
        app.voicePreviewer.previewVoice(
            voiceName = voice,
            apiKey = s.geminiApiKey,
            liveModel = s.liveModel
        )
    }

    fun stopVoicePreview() {
        app.voicePreviewer.stop()
    }

    fun setSilenceTimeoutSeconds(seconds: Int) = viewModelScope.launch {
        app.settingsRepository.setSilenceTimeoutSeconds(seconds)
    }

    fun setUsePendantMicForLive(usePendant: Boolean) = viewModelScope.launch {
        app.settingsRepository.setUsePendantMicForLive(usePendant)
    }

    fun setAutoReconnect(enabled: Boolean) = viewModelScope.launch {
        app.settingsRepository.setAutoReconnect(enabled)
    }

    fun setAutoStartOnBoot(enabled: Boolean) = viewModelScope.launch {
        app.settingsRepository.setAutoStartOnBoot(enabled)
    }

    fun setSystemPrompt(prompt: String) = viewModelScope.launch {
        app.settingsRepository.setSystemPrompt(prompt)
    }

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch {
        app.settingsRepository.setThemeMode(mode)
    }

    fun setColorTheme(theme: ColorTheme) = viewModelScope.launch {
        app.settingsRepository.setColorTheme(theme)
    }

    fun setAutoDeleteLowSubstance(enabled: Boolean) = viewModelScope.launch {
        app.settingsRepository.setAutoDeleteLowSubstance(enabled)
    }

    fun setLowSubstanceRetentionDays(days: Int) = viewModelScope.launch {
        app.settingsRepository.setLowSubstanceRetentionDays(days)
    }

    // ---- Pendant Store & Sync Controls ----

    fun setPendantCaptureMode(mode: PendantCaptureMode) = viewModelScope.launch {
        app.settingsRepository.setPendantCaptureMode(mode)
        app.bleManager.setLiveAudioStreamingDesired(mode == PendantCaptureMode.LIVE_STREAM)
        if (mode == PendantCaptureMode.STORE_AND_SYNC && app.bleManager.hasStorageService.value) {
            app.pendantStorageSyncManager.refreshInventory()
        }
    }

    fun setPendantSyncSchedule(schedule: PendantSyncSchedule) = viewModelScope.launch {
        app.settingsRepository.setPendantSyncSchedule(schedule)
    }

    fun setPendantSyncOnlyWhileCharging(enabled: Boolean) = viewModelScope.launch {
        app.settingsRepository.setPendantSyncOnlyWhileCharging(enabled)
    }

    fun setAutoSyncPendantOnReconnect(enabled: Boolean) = viewModelScope.launch {
        app.settingsRepository.setAutoSyncPendantOnReconnect(enabled)
    }

    fun setAutoClearPendantAfterSync(enabled: Boolean) = viewModelScope.launch {
        app.settingsRepository.setAutoClearPendantAfterSync(enabled)
    }

    fun refreshPendantStorage() = viewModelScope.launch {
        app.pendantStorageSyncManager.refreshInventory()
    }

    fun syncAllPendantRecordings() = viewModelScope.launch {
        ensureServiceStarted()
        app.pendantStorageSyncManager.syncAllPending()
    }

    fun downloadPendantRecording(recordingId: String) = viewModelScope.launch {
        ensureServiceStarted()
        app.pendantStorageSyncManager.downloadAndTranscribeRecording(recordingId)
    }

    fun cancelPendantSync() {
        app.pendantStorageSyncManager.cancelSync()
    }

    fun deletePendantRecording(recordingId: String) = viewModelScope.launch {
        app.pendantStorageSyncManager.deleteRecordingFromPendant(recordingId)
    }

    fun clearAllPendantStorage() = viewModelScope.launch {
        app.pendantStorageSyncManager.clearAllPendantStorage()
    }

    fun setMonthlyBudgetUsd(usd: Double) = viewModelScope.launch {
        app.usageTracker.setMonthlyBudgetUsd(usd)
    }

    fun resetMonthlyUsage() = viewModelScope.launch {
        app.usageTracker.resetCurrentMonth()
    }

    // ---- MCP Server Management ----

    fun addMcpServer(
        name: String,
        url: String,
        authType: String,
        staticBearerToken: String,
        onOAuthUrlReady: (String) -> Unit,
        onMessage: (String) -> Unit
    ) = viewModelScope.launch {
        val cleanUrl = url.trim().let {
            if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
        }
        val server = McpServerConfig(
            name = name.trim().ifBlank { "MCP Server" },
            url = cleanUrl,
            authType = authType,
            staticBearerToken = staticBearerToken.trim(),
            lastStatus = if (authType == McpAuthType.OAUTH) "Needs sign-in" else "Connecting..."
        )
        app.mcpRepository.upsertServer(server)

        if (authType == McpAuthType.OAUTH) {
            startMcpOAuth(server.id, onOAuthUrlReady, onMessage)
        } else {
            refreshMcpTools(server.id, onMessage)
        }
    }

    fun startMcpOAuth(
        serverId: String,
        onOAuthUrlReady: (String) -> Unit,
        onMessage: (String) -> Unit
    ) = viewModelScope.launch {
        val server = app.mcpRepository.getServerById(serverId) ?: return@launch
        _mcpBusyServerId.value = serverId
        val res = app.mcpOAuthManager.beginOAuthFlow(server) { loopbackResult ->
            viewModelScope.launch {
                loopbackResult.onSuccess { authServerId ->
                    refreshMcpTools(authServerId, onMessage)
                }.onFailure { err ->
                    onMessage("Sign-in error: ${err.message}")
                }
            }
        }
        _mcpBusyServerId.value = null
        res.onSuccess { authUrl ->
            onOAuthUrlReady(authUrl)
        }.onFailure { err ->
            onMessage("OAuth error: ${err.message}")
        }
    }

    fun handleMcpOAuthCallback(uri: Uri) = viewModelScope.launch {
        val res = app.mcpOAuthManager.handleCallbackUri(uri)
        res.onSuccess { serverId ->
            refreshMcpTools(serverId) {}
        }
    }

    fun refreshMcpTools(serverId: String, onMessage: (String) -> Unit = {}) = viewModelScope.launch {
        _mcpBusyServerId.value = serverId
        val res = app.mcpClient.refreshTools(serverId)
        _mcpBusyServerId.value = null
        res.onSuccess { tools ->
            onMessage("Loaded ${tools.size} MCP tool(s)!")
        }.onFailure { err ->
            onMessage(err.message ?: "Failed to load MCP tools")
        }
    }

    fun toggleMcpServerEnabled(serverId: String, enabled: Boolean) = viewModelScope.launch {
        app.mcpRepository.updateServer(serverId) { it.copy(enabled = enabled) }
    }

    fun deleteMcpServer(serverId: String) = viewModelScope.launch {
        app.mcpRepository.deleteServer(serverId)
    }

    // ---- Voice Profiles (Speaker Recognition) ----

    fun startVoiceProfileRecording(usePendant: Boolean) {
        app.audioPlayer.stop()
        app.voiceSampleRecorder.startRecording(usePendant = usePendant)
    }

    fun stopVoiceProfileRecording() {
        app.voiceSampleRecorder.stopAndFinalize()
    }

    fun cancelVoiceProfileRecording() {
        app.audioPlayer.stop()
        app.voiceSampleRecorder.cancelRecording()
    }

    fun saveRecordedVoiceProfile(
        existingProfileId: String?,
        name: String,
        tempFilePath: String,
        durationSeconds: Int,
        onComplete: (Result<VoiceProfile>) -> Unit
    ) = viewModelScope.launch {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            onComplete(Result.failure(IllegalArgumentException("Please enter a name for this voice.")))
            return@launch
        }
        val res = withContext(Dispatchers.IO) {
            try {
                val src = File(tempFilePath)
                if (!src.exists()) {
                    throw IllegalStateException("Recorded sample file is missing. Please record again.")
                }
                val profileId = existingProfileId ?: UUID.randomUUID().toString()
                val dest = app.voiceProfileRepository.newSampleFileForProfile(profileId)
                src.copyTo(dest, overwrite = true)
                runCatching { src.delete() }

                val existing = existingProfileId?.let { app.voiceProfileRepository.getProfileById(it) }
                val profile = VoiceProfile(
                    id = profileId,
                    name = cleanName,
                    audioFilePath = dest.absolutePath,
                    durationSeconds = durationSeconds.coerceAtLeast(1),
                    createdAtMs = existing?.createdAtMs ?: System.currentTimeMillis(),
                    updatedAtMs = System.currentTimeMillis()
                )
                app.voiceProfileRepository.upsertProfile(profile)
                Result.success(profile)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        app.voiceSampleRecorder.resetToIdle(deleteTemp = false)
        onComplete(res)
    }

    fun renameVoiceProfile(profileId: String, newName: String) = viewModelScope.launch {
        app.voiceProfileRepository.renameProfile(profileId, newName)
    }

    fun deleteVoiceProfile(profileId: String) = viewModelScope.launch {
        app.audioPlayer.stop()
        app.voiceProfileRepository.deleteProfile(profileId)
    }

    fun togglePlayVoiceSample(playbackId: Long, filePath: String) {
        app.audioPlayer.togglePlayPause(playbackId, filePath)
    }

    fun playClipPreviewFromRecording(
        sourceFilePath: String,
        startSec: Double,
        endSec: Double,
        onError: (String) -> Unit
    ) = viewModelScope.launch {
        val previewRes = withContext(Dispatchers.IO) {
            val cacheDir = File(app.cacheDir, "voice_samples").apply { mkdirs() }
            val previewFile = File(cacheDir, "preview_${System.currentTimeMillis()}.wav")
            // Clean older preview clips
            cacheDir.listFiles()?.filter { it.name.startsWith("preview_") }?.forEach { it.delete() }
            VoiceAudioUtils.extractClipToWav(
                sourceFile = File(sourceFilePath),
                startSec = startSec,
                endSec = endSec,
                outFile = previewFile
            ).map { previewFile.absolutePath }
        }
        previewRes.onSuccess { path ->
            app.audioPlayer.stop()
            app.audioPlayer.togglePlayPause(CLIP_PREVIEW_PLAYBACK_ID, path)
        }.onFailure { err ->
            onError(err.message ?: "Could not preview audio clip")
        }
    }

    fun assignSpeakerFromRecording(
        transcriptId: Long,
        oldSpeakerLabel: String,
        newProfileName: String,
        existingProfileId: String?,
        updateExistingSample: Boolean,
        startSec: Double,
        endSec: Double,
        onComplete: (Result<String>) -> Unit
    ) = viewModelScope.launch {
        val res = withContext(Dispatchers.IO) {
            try {
                val entity = app.database.transcriptDao().getById(transcriptId)
                    ?: throw IllegalStateException("Recording not found")

                val targetName: String
                if (existingProfileId != null) {
                    val existing = app.voiceProfileRepository.getProfileById(existingProfileId)
                        ?: throw IllegalStateException("Selected voice profile no longer exists")
                    targetName = existing.name
                    if (updateExistingSample && !entity.audioFilePath.isNullOrBlank()) {
                        val dest = app.voiceProfileRepository.newSampleFileForProfile(existing.id)
                        val durSec = VoiceAudioUtils.extractClipToWav(
                            sourceFile = File(entity.audioFilePath),
                            startSec = startSec,
                            endSec = endSec,
                            outFile = dest
                        ).getOrThrow()
                        app.voiceProfileRepository.upsertProfile(
                            existing.copy(
                                audioFilePath = dest.absolutePath,
                                durationSeconds = durSec,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        )
                    }
                } else {
                    val cleanName = newProfileName.trim()
                    if (cleanName.isEmpty()) {
                        throw IllegalArgumentException("Please enter a name for this voice")
                    }
                    targetName = cleanName
                    val audioPath = entity.audioFilePath
                    if (!audioPath.isNullOrBlank() && File(audioPath).exists()) {
                        val profileId = UUID.randomUUID().toString()
                        val dest = app.voiceProfileRepository.newSampleFileForProfile(profileId)
                        val durSec = VoiceAudioUtils.extractClipToWav(
                            sourceFile = File(audioPath),
                            startSec = startSec,
                            endSec = endSec,
                            outFile = dest
                        ).getOrThrow()
                        app.voiceProfileRepository.upsertProfile(
                            VoiceProfile(
                                id = profileId,
                                name = cleanName,
                                audioFilePath = dest.absolutePath,
                                durationSeconds = durSec
                            )
                        )
                    }
                }

                // Immediately rename speaker across this recording's transcript and segment metadata
                val updatedTranscript = VoiceAudioUtils.renameSpeakerInTranscript(
                    transcript = entity.transcript,
                    oldLabel = oldSpeakerLabel,
                    newName = targetName
                )
                val updatedSegments = entity.speakerSegments().map { seg ->
                    if (seg.label.equals(oldSpeakerLabel, ignoreCase = true)) {
                        seg.copy(label = targetName)
                    } else {
                        seg
                    }
                }
                val updatedSegmentsJson = updatedSegments.takeIf { it.isNotEmpty() }
                    ?.let { SpeakerSegment.listToJson(it) }
                    ?: entity.speakerSegmentsJson

                app.database.transcriptDao().updateTranscriptAndSpeakers(
                    id = transcriptId,
                    transcript = updatedTranscript,
                    speakerSegmentsJson = updatedSegmentsJson
                )

                val actionMsg = if (existingProfileId != null) {
                    if (updateExistingSample) "Assigned to $targetName & updated voice sample!"
                    else "Assigned $oldSpeakerLabel to $targetName!"
                } else {
                    "Created voice profile \"$targetName\" & updated transcript!"
                }
                Result.success(actionMsg)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        onComplete(res)
    }

    fun setDailySummariesEnabled(enabled: Boolean) {
        viewModelScope.launch { app.settingsRepository.setDailySummariesEnabled(enabled) }
    }

    fun setWeeklySummariesEnabled(enabled: Boolean) {
        viewModelScope.launch { app.settingsRepository.setWeeklySummariesEnabled(enabled) }
    }

    fun setTodoGenerationLevel(level: TodoGenerationLevel) {
        viewModelScope.launch { app.settingsRepository.setTodoGenerationLevel(level) }
    }

    fun setProcessingMode(mode: ProcessingMode) {
        viewModelScope.launch { app.settingsRepository.setProcessingMode(mode) }
    }

    fun setLiveVoiceMode(mode: LiveVoiceMode) {
        viewModelScope.launch { app.settingsRepository.setLiveVoiceMode(mode) }
    }

    fun setAutoSummarySchedule(schedule: AutoSummarySchedule) {
        viewModelScope.launch { app.settingsRepository.setAutoSummarySchedule(schedule) }
    }

    fun setOnlyCaptureRealConversations(enabled: Boolean) {
        viewModelScope.launch { app.settingsRepository.setOnlyCaptureRealConversations(enabled) }
    }

    fun setMinConversationWords(words: Int) {
        viewModelScope.launch { app.settingsRepository.setMinConversationWords(words) }
    }

    fun setMinConversationSeconds(seconds: Int) {
        viewModelScope.launch { app.settingsRepository.setMinConversationSeconds(seconds) }
    }

    fun clearDigestStatus() {
        _digestGenerationState.value = DigestGenerationState.Idle
    }

    /**
     * Checks once per calendar day (if daily summaries are enabled) and once per calendar week
     * (if weekly summaries are enabled) whether the previous day / previous week needs an automatic briefing.
     */
    fun checkAndAutoGenerateDigests() {
        if (!autoDigestCheckRunning.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val s = app.settingsRepository.getSettings()
                if (app.nanoEngine.promptStatus.value is NanoStatus.Checking) {
                    app.nanoEngine.refreshAvailability()
                }
                val effectiveMode = ProcessingMode.resolveEffectiveMode(s.processingMode, app.nanoEngine.isNanoSupported)
                if (effectiveMode != ProcessingMode.ON_DEVICE_NANO && s.geminiApiKey.isBlank()) return@launch

                val nowMs = System.currentTimeMillis()
                val today = DigestPeriodHelper.todayWindow(nowMs)
                if (s.dailySummariesEnabled && s.lastDailySummaryCheckKey != today.key) {
                    val yesterday = DigestPeriodHelper.yesterdayWindow(nowMs)
                    val existingDaily = app.database.digestDao().getByPeriod(DigestPeriodType.DAILY, yesterday.key)
                    if (existingDaily != null) {
                        app.settingsRepository.setLastDailySummaryCheckKey(today.key)
                    } else {
                        val recs = withContext(Dispatchers.IO) {
                            app.database.transcriptDao().getInRange(yesterday.startMs, yesterday.endMs)
                        }
                        if (recs.isEmpty()) {
                            app.settingsRepository.setLastDailySummaryCheckKey(today.key)
                        } else {
                            val res = generateDigestForWindow(DigestPeriodType.DAILY, yesterday, recs, s)
                            if (res.isSuccess) {
                                app.settingsRepository.setLastDailySummaryCheckKey(today.key)
                            }
                        }
                    }
                }

                val currentWeek = DigestPeriodHelper.currentWeekWindow(nowMs)
                if (s.weeklySummariesEnabled && s.lastWeeklySummaryCheckKey != currentWeek.key) {
                    val prevWeek = DigestPeriodHelper.previousWeekWindow(nowMs)
                    val existingWeekly = app.database.digestDao().getByPeriod(DigestPeriodType.WEEKLY, prevWeek.key)
                    if (existingWeekly != null) {
                        app.settingsRepository.setLastWeeklySummaryCheckKey(currentWeek.key)
                    } else {
                        val recs = withContext(Dispatchers.IO) {
                            app.database.transcriptDao().getInRange(prevWeek.startMs, prevWeek.endMs)
                        }
                        if (recs.isEmpty()) {
                            app.settingsRepository.setLastWeeklySummaryCheckKey(currentWeek.key)
                        } else {
                            val res = generateDigestForWindow(DigestPeriodType.WEEKLY, prevWeek, recs, s)
                            if (res.isSuccess) {
                                app.settingsRepository.setLastWeeklySummaryCheckKey(currentWeek.key)
                            }
                        }
                    }
                }
            } finally {
                autoDigestCheckRunning.set(false)
            }
        }
    }

    fun generateCurrentDaySummary() {
        val window = DigestPeriodHelper.todayWindow()
        generateManualDigest(DigestPeriodType.DAILY, window, "Generating daily summary for ${window.label}...")
    }

    fun generateCurrentWeekSummary() {
        val window = DigestPeriodHelper.currentWeekWindow()
        generateManualDigest(DigestPeriodType.WEEKLY, window, "Generating weekly summary for ${window.label}...")
    }

    private fun generateManualDigest(periodType: String, window: TimeWindow, progressLabel: String) {
        if (_digestGenerationState.value is DigestGenerationState.Generating) return
        viewModelScope.launch {
            val s = app.settingsRepository.getSettings()
            if (app.nanoEngine.promptStatus.value is NanoStatus.Checking) {
                app.nanoEngine.refreshAvailability()
            }
            val effectiveMode = ProcessingMode.resolveEffectiveMode(s.processingMode, app.nanoEngine.isNanoSupported)
            if (effectiveMode != ProcessingMode.ON_DEVICE_NANO && s.geminiApiKey.isBlank()) {
                _digestGenerationState.value = DigestGenerationState.Error("Add your Gemini API key in Settings first.")
                return@launch
            }
            val recs = withContext(Dispatchers.IO) {
                app.database.transcriptDao().getInRange(window.startMs, window.endMs)
            }
            if (recs.isEmpty()) {
                val periodWord = if (periodType == DigestPeriodType.WEEKLY) "this week" else "today"
                _digestGenerationState.value = DigestGenerationState.Error("No recordings captured $periodWord (${window.label}) yet.")
                return@launch
            }

            _digestGenerationState.value = DigestGenerationState.Generating(progressLabel)
            val res = generateDigestForWindow(periodType, window, recs, s)
            _digestGenerationState.value = res.fold(
                onSuccess = { addedTodos ->
                    val todoSuffix = if (addedTodos > 0) " • +$addedTodos TODOs" else ""
                    DigestGenerationState.Success("Saved summary for ${window.label}$todoSuffix")
                },
                onFailure = { err ->
                    DigestGenerationState.Error(err.message ?: "Failed to generate summary")
                }
            )
        }
    }

    private suspend fun generateDigestForWindow(
        periodType: String,
        window: TimeWindow,
        recordings: List<TranscriptEntity>,
        s: AppSettings
    ): Result<Int> {
        val effectiveMode = ProcessingMode.resolveEffectiveMode(s.processingMode, app.nanoEngine.isNanoSupported)
        val digestRes = if (effectiveMode == ProcessingMode.ON_DEVICE_NANO) {
            val nanoRes = app.nanoEngine.generatePeriodDigest(
                periodType = periodType,
                periodLabel = window.label,
                transcripts = recordings,
                todoLevel = s.todoGenerationLevel
            )
            if (nanoRes.isFailure && s.processingMode == ProcessingMode.AUTO && s.geminiApiKey.isNotBlank()) {
                app.summarizer.generatePeriodDigest(
                    periodType = periodType,
                    periodLabel = window.label,
                    transcripts = recordings,
                    apiKey = s.geminiApiKey,
                    model = s.summaryModel,
                    todoLevel = s.todoGenerationLevel
                )
            } else {
                nanoRes
            }
        } else {
            app.summarizer.generatePeriodDigest(
                periodType = periodType,
                periodLabel = window.label,
                transcripts = recordings,
                apiKey = s.geminiApiKey,
                model = s.summaryModel,
                todoLevel = s.todoGenerationLevel
            )
        }
        return digestRes.map { result ->
            if (result.inputTokens > 0 || result.outputTokens > 0) {
                app.usageTracker.recordSummaryUsage(s.summaryModel, result.inputTokens, result.outputTokens)
            }
            val existing = app.database.digestDao().getByPeriod(periodType, window.key)
            app.database.digestDao().upsert(
                DigestEntity(
                    id = existing?.id ?: 0L,
                    periodType = periodType,
                    periodKey = window.key,
                    periodLabel = window.label,
                    title = result.title,
                    summary = result.summary,
                    highlightsJson = JSONArray(result.highlights).toString(),
                    todoItemsJson = JSONArray(result.todoItems).toString(),
                    recordingCount = recordings.size,
                    generatedAtMs = System.currentTimeMillis()
                )
            )

            var addedCount = 0
            if (s.todoGenerationLevel.isEnabled) {
                val existingTexts = app.database.todoDao().getAllNow()
                    .map { it.text }
                    .toMutableList()
                val recordingById = recordings.associateBy { it.id }
                val sourcePrefix = if (periodType == DigestPeriodType.WEEKLY) "Weekly" else "Daily"
                val maxDigestTodos = s.todoGenerationLevel.maxDigestTodos(periodType)
                for (entry in result.todoEntries.take(maxDigestTodos)) {
                    val clean = entry.text.trim()
                    if (clean.isBlank()) continue
                    if (!DigestPeriodHelper.isDuplicateTodo(clean, existingTexts)) {
                        val matchedId = entry.sourceTranscriptId?.takeIf { it in recordingById }
                            ?: recordings.singleOrNull()?.id
                        val matchedTitle = matchedId?.let { recId ->
                            recordingById[recId]?.let { rec ->
                                rec.title?.takeIf { it.isNotBlank() } ?: "Recording #$recId"
                            }
                        }
                        app.database.todoDao().insert(
                            TodoItemEntity(
                                text = clean,
                                sourceType = periodType,
                                sourceLabel = "$sourcePrefix • ${window.label}",
                                sourceTranscriptId = matchedId,
                                sourceTranscriptTitle = matchedTitle
                            )
                        )
                        existingTexts += clean
                        addedCount++
                    }
                }
            }
            addedCount
        }
    }

    fun addManualTodo(text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            val existingKeys = app.database.todoDao().getAllNow()
                .map { DigestPeriodHelper.normalizeTodoKey(it.text) }
                .toHashSet()
            if (DigestPeriodHelper.normalizeTodoKey(clean) !in existingKeys) {
                app.database.todoDao().insert(
                    TodoItemEntity(
                        text = clean,
                        sourceType = TodoSourceType.MANUAL,
                        sourceLabel = "Manual"
                    )
                )
            }
        }
    }

    fun toggleTodoDone(item: TodoItemEntity) {
        viewModelScope.launch {
            val nextDone = !item.isDone
            app.database.todoDao().setDone(
                id = item.id,
                isDone = nextDone,
                completedAtMs = if (nextDone) System.currentTimeMillis() else null
            )
        }
    }

    fun deleteTodo(id: Long) {
        viewModelScope.launch {
            app.database.todoDao().deleteById(id)
        }
    }

    fun clearCompletedTodos() {
        viewModelScope.launch {
            app.database.todoDao().deleteCompleted()
        }
    }

    fun deleteDigest(id: Long) {
        viewModelScope.launch {
            app.database.digestDao().deleteById(id)
        }
    }

    fun saveM365ClientId(clientId: String) {
        viewModelScope.launch {
            app.directIntegrationsRepository.saveM365Config(clientId)
        }
    }

    fun setM365Enabled(enabled: Boolean) {
        viewModelScope.launch {
            app.directIntegrationsRepository.setM365Enabled(enabled)
        }
    }

    fun startM365SignIn(
        clientId: String,
        onOAuthUrlReady: (String) -> Unit,
        onMessage: (String) -> Unit
    ) {
        viewModelScope.launch {
            _directAuthBusy.value = "m365"
            app.directIntegrationsRepository.saveM365Config(clientId)
            val res = app.directOAuthManager.beginM365SignIn { completeRes ->
                viewModelScope.launch {
                    _directAuthBusy.value = null
                    completeRes.onSuccess { onMessage(it) }
                        .onFailure { onMessage("M365 sign-in failed: ${it.message}") }
                }
            }
            res.onSuccess { authUrl ->
                onOAuthUrlReady(authUrl)
            }.onFailure { err ->
                _directAuthBusy.value = null
                onMessage(err.message ?: "Unable to start Microsoft 365 sign-in")
            }
        }
    }

    fun signOutM365() {
        viewModelScope.launch {
            app.directIntegrationsRepository.signOutM365()
        }
    }

    fun saveGoogleConfig(clientId: String, clientSecret: String) {
        viewModelScope.launch {
            app.directIntegrationsRepository.saveGoogleConfig(clientId, clientSecret)
        }
    }

    fun setGoogleEnabled(enabled: Boolean) {
        viewModelScope.launch {
            app.directIntegrationsRepository.setGoogleEnabled(enabled)
        }
    }

    fun startGoogleSignIn(
        clientId: String,
        clientSecret: String,
        onOAuthUrlReady: (String) -> Unit,
        onMessage: (String) -> Unit
    ) {
        viewModelScope.launch {
            _directAuthBusy.value = "google"
            app.directIntegrationsRepository.saveGoogleConfig(clientId, clientSecret)
            val res = app.directOAuthManager.beginGoogleSignIn { completeRes ->
                viewModelScope.launch {
                    _directAuthBusy.value = null
                    completeRes.onSuccess { onMessage(it) }
                        .onFailure { onMessage("Google sign-in failed: ${it.message}") }
                }
            }
            res.onSuccess { authUrl ->
                onOAuthUrlReady(authUrl)
            }.onFailure { err ->
                _directAuthBusy.value = null
                onMessage(err.message ?: "Unable to start Google sign-in")
            }
        }
    }

    fun signOutGoogle() {
        viewModelScope.launch {
            app.directIntegrationsRepository.signOutGoogle()
        }
    }

    fun syncTodoToCloud(item: TodoItemEntity, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val state = app.directIntegrationsRepository.getState()
            val results = mutableListOf<String>()
            val notes = "From Harkenizer (${item.sourceLabel})"
            if (state.m365.enabled && state.m365.isSignedIn) {
                app.directCloudTools.syncTodoToM365(item.text, notes)
                    .onSuccess { results.add("Microsoft To Do") }
                    .onFailure { results.add("M365 error: ${it.message}") }
            }
            if (state.google.enabled && state.google.isSignedIn) {
                app.directCloudTools.syncTodoToGoogleTasks(item.text, notes)
                    .onSuccess { results.add("Google Tasks") }
                    .onFailure { results.add("Google error: ${it.message}") }
            }
            onResult(
                if (results.isEmpty()) "Sign in to Microsoft 365 or Google in Settings first"
                else results.joinToString(" • ")
            )
        }
    }

    companion object {
        const val CLIP_PREVIEW_PLAYBACK_ID = -999_999L
        const val VOICE_SAMPLE_PREVIEW_PLAYBACK_ID = -777_777L
    }
}
