package com.harkenizer.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.harkenizer.app.MainActivity
import com.harkenizer.app.HarkenizerApp
import com.harkenizer.app.R
import com.harkenizer.app.auto.HarkenizerAutoService
import com.harkenizer.app.ble.BleConnectionState
import com.harkenizer.app.ble.OmiButtonEvent
import com.harkenizer.app.ble.PendantCaptureMode
import com.harkenizer.app.ble.PendantSyncSchedule
import com.harkenizer.app.data.DigestPeriodHelper
import com.harkenizer.app.data.AutoSummarySchedule
import com.harkenizer.app.data.HighAccuracySttModel
import com.harkenizer.app.data.LiveVoiceMode
import com.harkenizer.app.data.ProcessingMode
import com.harkenizer.app.data.SummaryStatus
import com.harkenizer.app.data.TodoItemEntity
import com.harkenizer.app.data.TodoSourceType
import com.harkenizer.app.data.TranscriptEntity
import com.harkenizer.app.data.TranscriptSource
import com.harkenizer.app.gemini.LiveSessionState
import com.harkenizer.app.gemini.LiveVoiceBackend
import com.harkenizer.app.gemini.NanoStatus
import com.harkenizer.app.gemini.QuotaExceededGeminiException
import com.harkenizer.app.gemini.RecordingMemoryTools
import com.harkenizer.app.gemini.RetryableGeminiException
import com.harkenizer.app.gemini.SummaryResult
import com.harkenizer.app.stt.ConversationFilterConfig
import com.harkenizer.app.integrations.DeviceIntegrationTools
import com.harkenizer.app.integrations.DirectCloudTools
import com.harkenizer.app.mcp.McpGeminiBridge
import com.harkenizer.app.mcp.McpTimeZoneLocalizer
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Always-on foreground service that keeps the Omi BLE connection alive,
 * feeds decoded audio continuously into Sherpa-ONNX on-device STT,
 * automatically triggers Gemini summarization on every completed transcript,
 * and launches/toggles a 2-way Gemini Live voice conversation when the pendant button is pushed.
 */
class OmiForegroundService : Service() {

    private val app: HarkenizerApp get() = application as HarkenizerApp
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var wakeLock: PowerManager.WakeLock? = null
    private var lastButtonTriggerMs: Long = 0L
    @Volatile
    private var resumePhoneMicAfterLive: Boolean = false
    @Volatile
    private var tempLiveAudioOverrideActive: Boolean = false
    private var lastPowerReceiverRegistered: Boolean = false
    private val inFlightSummaryIds = java.util.Collections.synchronizedSet(mutableSetOf<Long>())
    private val batchRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    private val powerConnectedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_POWER_CONNECTED) return
            serviceScope.launch {
                val settings = app.settingsRepository.getSettings()
                if (!app.bleManager.hasStorageService.value || app.bleManager.isUsingPhoneMic.value) return@launch
                val schedule = settings.pendantSyncSchedule
                val shouldSync = when {
                    schedule == PendantSyncSchedule.ON_CHARGING -> true
                    schedule.intervalMs > 0L && settings.pendantSyncOnlyWhileCharging ->
                        (System.currentTimeMillis() - settings.lastPendantSyncMs) >= schedule.intervalMs
                    else -> false
                }
                if (shouldSync) {
                    Log.i(TAG, "Power connected -> refreshing & auto-syncing pendant storage")
                    val overview = app.pendantStorageSyncManager.refreshInventory()
                    if (overview.recordings.isNotEmpty() && !overview.isSyncing) {
                        app.pendantStorageSyncManager.syncAllPending()
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForegroundSafely(buildNotification("Starting Harkenizer...", isLiveActive = false))
        _isRunning.value = true

        runCatching {
            registerReceiver(powerConnectedReceiver, IntentFilter(Intent.ACTION_POWER_CONNECTED))
            lastPowerReceiverRegistered = true
        }
        wirePipelines()
        autoInitializeComponents()
        startPeriodicCleanupLoop()
        startBatchSummarySchedulerLoop()
        startPendantSyncSchedulerLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_LIVE -> {
                serviceScope.launch { toggleGeminiLiveSession() }
            }
            ACTION_TOGGLE_PAUSE_LISTENING -> {
                togglePauseListeningInternal()
            }
            ACTION_FINALIZE_NOW -> {
                app.transcriber.finalizeNow(forceSave = true)
            }
            ACTION_RETRY_SUMMARY -> {
                val id = intent.getLongExtra(EXTRA_TRANSCRIPT_ID, -1L)
                if (id > 0L) {
                    serviceScope.launch { summarizeTranscriptById(id, forceCloudAudio = false) }
                }
            }
            ACTION_RUN_SUMMARY_BATCH -> {
                serviceScope.launch { runQueuedSummaryBatch(force = true) }
            }
            ACTION_RETRANSCRIBE_CLOUD -> {
                val id = intent.getLongExtra(EXTRA_TRANSCRIPT_ID, -1L)
                if (id > 0L) {
                    serviceScope.launch { summarizeTranscriptById(id, forceCloudAudio = true) }
                }
            }
            ACTION_RETRANSCRIBE_NANO -> {
                val id = intent.getLongExtra(EXTRA_TRANSCRIPT_ID, -1L)
                if (id > 0L) {
                    serviceScope.launch { retranscribeAndSummarizeWithNano(id) }
                }
            }
            ACTION_RETRANSCRIBE_LOCAL_HD -> {
                val id = intent.getLongExtra(EXTRA_TRANSCRIPT_ID, -1L)
                if (id > 0L) {
                    serviceScope.launch { retranscribeAndSummarizeWithLocalHd(id) }
                }
            }
            ACTION_RETRANSCRIBE_GROQ -> {
                val id = intent.getLongExtra(EXTRA_TRANSCRIPT_ID, -1L)
                if (id > 0L) {
                    serviceScope.launch { retranscribeAndSummarizeWithGroq(id) }
                }
            }
            ACTION_CONNECT_DEVICE -> {
                val address = intent.getStringExtra(EXTRA_DEVICE_ADDRESS)
                val name = intent.getStringExtra(EXTRA_DEVICE_NAME)
                if (!address.isNullOrBlank()) {
                    serviceScope.launch {
                        val settings = app.settingsRepository.getSettings()
                        app.bleManager.setLiveAudioStreamingDesired(
                            settings.pendantCaptureMode == PendantCaptureMode.LIVE_STREAM
                        )
                        app.settingsRepository.setSavedDevice(address, name ?: "Omi Pendant")
                        app.bleManager.connect(address, name, autoReconnect = settings.autoReconnect)
                    }
                }
            }
            ACTION_SYNC_PENDANT_STORAGE -> {
                serviceScope.launch {
                    val overview = app.pendantStorageSyncManager.refreshInventory()
                    if (overview.recordings.isNotEmpty()) {
                        app.pendantStorageSyncManager.syncAllPending()
                    }
                }
            }
            ACTION_REFRESH_PENDANT_STORAGE -> {
                serviceScope.launch {
                    app.pendantStorageSyncManager.refreshInventory()
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        _isRunning.value = false
        _isListeningPaused.value = false
        if (lastPowerReceiverRegistered) {
            runCatching { unregisterReceiver(powerConnectedReceiver) }
            lastPowerReceiverRegistered = false
        }
        if (app.liveSession.isActive()) {
            app.liveSession.stop(playEndTone = false)
        }
        if (tempLiveAudioOverrideActive) {
            tempLiveAudioOverrideActive = false
            app.bleManager.setTemporaryLiveAudioOverride(false)
        }
        app.transcriber.setPaused(false)
        app.highAccuracyStt.release()
        app.bleManager.disconnect()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun autoInitializeComponents() {
        serviceScope.launch {
            app.nanoEngine.refreshAvailability()
        }
        serviceScope.launch {
            val settings = app.settingsRepository.getSettings()
            app.transcriber.setSilenceTimeoutSeconds(settings.silenceTimeoutSeconds)
            app.transcriber.setConversationFilterConfig(
                ConversationFilterConfig(
                    enabled = settings.onlyCaptureRealConversations,
                    minWords = settings.minConversationWords,
                    minActiveSpeechSeconds = settings.minConversationSeconds
                )
            )
            app.bleManager.setAutoReconnect(settings.autoReconnect)
            app.bleManager.setLiveAudioStreamingDesired(
                settings.pendantCaptureMode == PendantCaptureMode.LIVE_STREAM
            )

            // Initialize Sherpa-ONNX immediately if selected (or any) live model is already downloaded
            app.modelDownloadManager.setActiveModel(settings.liveSttModel)
            (app.modelDownloadManager.getReadyPaths(settings.liveSttModel)
                ?: app.modelDownloadManager.firstInstalledPaths())?.let { paths ->
                if (!app.transcriber.isInitialized.value) {
                    app.transcriber.initialize(paths)
                }
            }

            // Auto-connect to previously paired Omi pendant
            if (settings.savedDeviceAddress.isNotBlank() &&
                app.bleManager.connectionState.value == BleConnectionState.DISCONNECTED
            ) {
                app.bleManager.connect(
                    address = settings.savedDeviceAddress,
                    name = settings.savedDeviceName.ifBlank { "Omi Pendant" },
                    autoReconnect = settings.autoReconnect
                )
            }
        }
    }

    private fun wirePipelines() {
        // 1. Keep transcriber & BLE settings synced dynamically
        serviceScope.launch {
            app.settingsRepository.settingsFlow.collect { settings ->
                app.transcriber.setSilenceTimeoutSeconds(settings.silenceTimeoutSeconds)
                app.transcriber.setConversationFilterConfig(
                    ConversationFilterConfig(
                        enabled = settings.onlyCaptureRealConversations,
                        minWords = settings.minConversationWords,
                        minActiveSpeechSeconds = settings.minConversationSeconds
                    )
                )
                app.bleManager.setAutoReconnect(settings.autoReconnect)
                app.bleManager.setLiveAudioStreamingDesired(
                    settings.pendantCaptureMode == PendantCaptureMode.LIVE_STREAM
                )
            }
        }

        // 1b. Smart WakeLock management: release CPU wake lock while connected in Store & Sync idle
        serviceScope.launch {
            combine(
                app.settingsRepository.settingsFlow,
                app.bleManager.connectionState,
                app.bleManager.isUsingPhoneMic,
                app.liveSession.state,
                app.pendantStorageSyncManager.overview
            ) { settings, bleState, isPhoneMic, liveState, storageOverview ->
                val isLive = liveState == LiveSessionState.CONNECTING ||
                    liveState == LiveSessionState.LISTENING ||
                    liveState == LiveSessionState.SPEAKING
                isPhoneMic ||
                    isLive ||
                    storageOverview.isSyncing ||
                    (settings.pendantCaptureMode == PendantCaptureMode.LIVE_STREAM &&
                        bleState == BleConnectionState.STREAMING)
            }.collect { needWakeLock ->
                if (needWakeLock) {
                    acquireWakeLock()
                } else {
                    releaseWakeLock()
                }
            }
        }

        // 1c. Auto-refresh pendant storage inventory and recover out-of-range recordings on connect
        serviceScope.launch {
            var previousHasStorage = false
            app.bleManager.hasStorageService.collect { hasStorage ->
                if (hasStorage && !previousHasStorage) {
                    delay(1_500L) // Let GATT setup & RTC time sync finish
                    if (!app.bleManager.hasStorageService.value) {
                        previousHasStorage = false
                        return@collect
                    }
                    val overview = app.pendantStorageSyncManager.refreshInventory()
                    val settings = app.settingsRepository.getSettings()
                    if (overview.recordings.isNotEmpty() && !overview.isSyncing) {
                        val recoverInLive = settings.pendantCaptureMode == PendantCaptureMode.LIVE_STREAM &&
                            settings.autoSyncPendantOnReconnect
                        val syncOnConnectCharging = settings.pendantCaptureMode == PendantCaptureMode.STORE_AND_SYNC &&
                            settings.pendantSyncSchedule == PendantSyncSchedule.ON_CHARGING &&
                            isDeviceCharging()
                        if (recoverInLive || syncOnConnectCharging) {
                            Log.i(TAG, "Auto-syncing ${overview.recordings.size} pendant recording(s) on connect")
                            app.pendantStorageSyncManager.syncAllPending()
                        }
                    }
                } else if (!hasStorage && previousHasStorage) {
                    app.pendantStorageSyncManager.resetOnDisconnect()
                }
                previousHasStorage = hasStorage
            }
        }

        // 2. Route decoded 16kHz PCM from Omi pendant -> either Gemini Live OR Always-On Transcriber
        serviceScope.launch {
            app.bleManager.pcmAudioFlow.collect { pcm ->
                if (app.liveSession.isActive()) {
                    app.liveSession.feedPendantPcm(pcm)
                } else if (!_isListeningPaused.value) {
                    app.transcriber.acceptPcm(pcm)
                }
            }
        }

        // 3. Save every real-conversation transcript locally as QUEUED for the batch summary schedule,
        //    then optionally refine it offline with the selected high-accuracy model (Parakeet/Whisper).
        serviceScope.launch {
            app.transcriber.completedTranscripts.collect { completed ->
                val insertedId = app.database.transcriptDao().insert(
                    TranscriptEntity(
                        transcript = completed.text,
                        durationSeconds = completed.durationSeconds,
                        summaryStatus = SummaryStatus.QUEUED,
                        source = if (app.bleManager.isUsingPhoneMic.value) {
                            TranscriptSource.PHONE_MIC
                        } else {
                            TranscriptSource.PENDANT
                        },
                        audioFilePath = completed.audioFilePath
                    )
                )

                val audioPath = completed.audioFilePath
                if (!audioPath.isNullOrBlank()) {
                    val settings = app.settingsRepository.getSettings()
                    val hdModel = settings.highAccuracySttModel
                    if (hdModel == HighAccuracySttModel.GROQ_WHISPER_TURBO && settings.groqApiKey.isNotBlank()) {
                        serviceScope.launch {
                            val wavFile = File(audioPath)
                            if (wavFile.exists()) {
                                val refinedRes = app.groqTranscriber.transcribeWavFile(wavFile, settings.groqApiKey)
                                val refinedText = refinedRes.getOrNull()
                                if (!refinedText.isNullOrBlank()) {
                                    app.database.transcriptDao()
                                        .updateTranscriptAndSpeakers(insertedId, refinedText, null)
                                    Log.i(TAG, "Auto-refined transcript #$insertedId with ${hdModel.key}")
                                } else {
                                    Log.w(
                                        TAG,
                                        "Auto-refine skipped for #$insertedId (${hdModel.key}): ${refinedRes.exceptionOrNull()?.message}"
                                    )
                                }
                            }
                        }
                    } else if (!hdModel.isCloud &&
                        hdModel != HighAccuracySttModel.NONE &&
                        app.highAccuracyStt.isInstalled(hdModel)
                    ) {
                        serviceScope.launch {
                            val wavFile = File(audioPath)
                            if (wavFile.exists()) {
                                val refinedRes = app.highAccuracyStt.transcribeWavFile(wavFile, hdModel)
                                val refinedText = refinedRes.getOrNull()
                                if (!refinedText.isNullOrBlank()) {
                                    app.database.transcriptDao()
                                        .updateTranscriptAndSpeakers(insertedId, refinedText, null)
                                    Log.i(TAG, "Auto-refined transcript #$insertedId with ${hdModel.key}")
                                } else {
                                    Log.w(
                                        TAG,
                                        "Auto-refine skipped for #$insertedId (${hdModel.key}): ${refinedRes.exceptionOrNull()?.message}"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Handle physical button presses on the Omi pendant
        serviceScope.launch {
            app.bleManager.buttonEventFlow.collect { event ->
                // Ignore raw BUTTON_DOWN / UNKNOWN packets so they never trigger Gemini Live
                // prematurely or block a DOUBLE_TAP behind the debounce window.
                if (event == OmiButtonEvent.BUTTON_DOWN || event == OmiButtonEvent.UNKNOWN) {
                    Log.d(TAG, "Ignoring raw button event: $event")
                    return@collect
                }

                val now = System.currentTimeMillis()
                if (now - lastButtonTriggerMs < 600L) return@collect
                lastButtonTriggerMs = now

                when (event) {
                    OmiButtonEvent.SINGLE_TAP -> {
                        Log.i(TAG, "Pendant single-tap -> toggling Gemini Live 2-way voice")
                        toggleGeminiLiveSession()
                    }
                    OmiButtonEvent.DOUBLE_TAP -> {
                        Log.i(TAG, "Pendant double-tap -> toggling pause/resume listening")
                        togglePauseListeningInternal()
                        playPauseToggleTone(paused = _isListeningPaused.value)
                    }
                    else -> {
                        Log.d(TAG, "Unhandled button event: $event")
                    }
                }
            }
        }

        // 5. Keep persistent notification live-updated with connection, battery, pause, storage sync, and Gemini Live state
        serviceScope.launch {
            val baseStateFlow = combine(
                app.bleManager.connectionState,
                app.bleManager.connectedDeviceName,
                app.bleManager.batteryLevel,
                app.liveSession.state,
                combine(app.transcriber.isInitialized, _isListeningPaused) { ready, paused -> ready to paused }
            ) { bleState, devName, battery, liveState, (sttReady, isPaused) ->
                Pair(Triple(bleState, devName, battery), Triple(liveState, sttReady, isPaused))
            }

            combine(
                baseStateFlow,
                app.pendantStorageSyncManager.overview,
                app.settingsRepository.settingsFlow
            ) { (bleTriple, liveTriple), storageOverview, settings ->
                val (bleState, devName, battery) = bleTriple
                val (liveState, sttReady, isPaused) = liveTriple
                val isLive = liveState == LiveSessionState.CONNECTING ||
                    liveState == LiveSessionState.LISTENING ||
                    liveState == LiveSessionState.SPEAKING
                val livePrefix = if (app.liveSession.activeBackend.value == LiveVoiceBackend.ON_DEVICE_NANO) {
                    "Gemini Nano Live (Free)"
                } else {
                    "Gemini Live"
                }

                val text = when {
                    liveState == LiveSessionState.SPEAKING -> "$livePrefix: Speaking..."
                    liveState == LiveSessionState.LISTENING -> "$livePrefix: Listening (tap button to end)"
                    liveState == LiveSessionState.CONNECTING -> "Connecting to $livePrefix..."
                    storageOverview.isSyncing -> {
                        val pct = (storageOverview.overallProgress * 100).toInt()
                        "Syncing pendant ($pct%) • ${storageOverview.activeSyncStage ?: "Downloading..."}"
                    }
                    bleState == BleConnectionState.STREAMING -> {
                        val sttStr = when {
                            isPaused -> "Listening Paused"
                            sttReady -> "Transcribing"
                            else -> "Download STT model"
                        }
                        if (app.bleManager.isUsingPhoneMic.value) {
                            "Phone mic • $sttStr"
                        } else {
                            val battStr = battery?.let { " • $it%" }.orEmpty()
                            "${devName ?: "Omi"} connected$battStr • $sttStr"
                        }
                    }
                    bleState == BleConnectionState.CONNECTED -> {
                        val battStr = battery?.let { " • $it%" }.orEmpty()
                        if (settings.pendantCaptureMode == PendantCaptureMode.STORE_AND_SYNC) {
                            val pendingCount = storageOverview.recordings.size
                            val pendingStr = if (pendingCount > 0) " • $pendingCount pending" else ""
                            "${devName ?: "Omi"} connected$battStr • Store & Sync$pendingStr"
                        } else {
                            "${devName ?: "Omi"} connected$battStr"
                        }
                    }
                    bleState == BleConnectionState.CONNECTING -> "Connecting to ${devName ?: "Omi"}..."
                    bleState == BleConnectionState.SCANNING -> "Scanning for Omi pendant..."
                    else -> if (isPaused) "Listening Paused" else "Ready — tap Record or connect a pendant"
                }
                Triple(text, isLive, isPaused)
            }.collect { (statusText, isLive, isPaused) ->
                updateNotification(statusText, isLive, isPaused)
            }
        }
    }

    private fun togglePauseListeningInternal() {
        val nextPaused = !_isListeningPaused.value
        _isListeningPaused.value = nextPaused
        if (nextPaused) {
            // Finalize any speech captured before pausing so nothing is lost
            app.transcriber.finalizeNow()
            app.transcriber.setPaused(true)
            app.bleManager.setHardwarePaused(true)
            Log.i(TAG, "Always-on listening PAUSED by user")
        } else {
            if (!app.liveSession.isActive()) {
                app.transcriber.setPaused(false)
            }
            app.bleManager.setHardwarePaused(false)
            Log.i(TAG, "Always-on listening RESUMED by user")
        }
    }

    private fun playPauseToggleTone(paused: Boolean) {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55)
            tone.startTone(
                if (paused) ToneGenerator.TONE_PROP_NACK else ToneGenerator.TONE_PROP_ACK,
                160
            )
            serviceScope.launch {
                delay(250L)
                runCatching { tone.release() }
            }
        }
    }

    private suspend fun toggleGeminiLiveSession() {
        if (app.liveSession.isActive()) {
            val stopResult = app.liveSession.stop(playEndTone = true)
            // Respect user's pause setting when returning from Gemini Live
            app.transcriber.setPaused(_isListeningPaused.value)
            if (_isListeningPaused.value) {
                app.bleManager.setHardwarePaused(true)
            }

            val settings = app.settingsRepository.getSettings()
            if (stopResult.inputAudioSeconds > 0.0 || stopResult.outputAudioSeconds > 0.0) {
                app.usageTracker.recordLiveAudioUsage(
                    model = settings.liveModel,
                    inputSeconds = stopResult.inputAudioSeconds,
                    outputSeconds = stopResult.outputAudioSeconds
                )
            }

            // Save the 2-way Gemini voice conversation as QUEUED for the user's summary batch
            if (stopResult.transcript.isNotBlank()) {
                app.database.transcriptDao().insert(
                    TranscriptEntity(
                        transcript = stopResult.transcript,
                        summaryStatus = SummaryStatus.QUEUED,
                        source = TranscriptSource.GEMINI_LIVE
                    )
                )
            }
            if (resumePhoneMicAfterLive) {
                resumePhoneMicAfterLive = false
                if (!_isListeningPaused.value) {
                    app.bleManager.startPhoneMic()
                }
            }
            if (tempLiveAudioOverrideActive) {
                tempLiveAudioOverrideActive = false
                app.bleManager.setTemporaryLiveAudioOverride(false)
            }
            return
        }

        val settings = app.settingsRepository.getSettings()
        if (app.nanoEngine.promptStatus.value is NanoStatus.Checking) {
            app.nanoEngine.refreshAvailability()
        }
        val effectiveLiveMode = LiveVoiceMode.resolveEffectiveMode(
            selected = settings.liveVoiceMode,
            isNanoSupported = app.nanoEngine.isNanoSupported,
            hasApiKey = settings.geminiApiKey.isNotBlank()
        )

        val isCarConnected = HarkenizerAutoService.isConnectedToCar(app)
        val usePendantMic = !isCarConnected &&
            settings.usePendantMicForLive &&
            !app.bleManager.isUsingPhoneMic.value &&
            (app.bleManager.connectionState.value == BleConnectionState.STREAMING ||
                app.bleManager.connectionState.value == BleConnectionState.CONNECTED)

        if (usePendantMic && settings.pendantCaptureMode == PendantCaptureMode.STORE_AND_SYNC) {
            tempLiveAudioOverrideActive = true
            app.bleManager.setTemporaryLiveAudioOverride(true)
        }

        if (effectiveLiveMode == LiveVoiceMode.ON_DEVICE_NANO) {
            if (app.audioPlayer.playbackState.value.isPlaying) {
                app.audioPlayer.stop()
            }
            resumePhoneMicAfterLive = app.bleManager.pausePhoneMicForLive()
            app.transcriber.finalizeNow()
            app.transcriber.setPaused(true)
            app.bleManager.setHardwarePaused(false)

            val recent = app.database.transcriptDao().getRecent(limit = 5)
            val openTodos = app.database.todoDao().getAllNow().filter { !it.isDone }.take(6)
            val nanoContextBlock = buildString {
                append("\n\nRespond in natural spoken prose only (1 to 3 concise sentences). Never use markdown, bullet symbols, or asterisks.")
                append("\n\n")
                append(McpTimeZoneLocalizer.formatCurrentLocalContext())
                if (recent.isNotEmpty()) {
                    append("\n\nRecent recorded notes:\n")
                    recent.forEach { item ->
                        val summaryOrText = item.summary ?: item.transcript.take(180)
                        append("- [${item.category}] ${item.title ?: "Note"}: $summaryOrText\n")
                    }
                }
                if (openTodos.isNotEmpty()) {
                    append("\n\nOpen to-do items:\n")
                    openTodos.forEach { todo ->
                        append("- ${todo.text}\n")
                    }
                }
            }

            app.liveSession.startOnDevice(
                systemInstruction = settings.systemPrompt + nanoContextBlock,
                usePendantMic = usePendantMic,
                preferCarAudio = isCarConnected,
                onIdleTimeout = {
                    serviceScope.launch {
                        if (app.liveSession.isActive()) {
                            toggleGeminiLiveSession()
                        }
                    }
                }
            )
            return
        }

        if (settings.geminiApiKey.isBlank()) {
            app.liveSession.startCloud(
                apiKey = "",
                model = settings.liveModel,
                voiceName = settings.liveVoice,
                systemInstruction = settings.systemPrompt,
                usePendantMic = false
            )
            return
        }

        // Stop any active voice-note playback so media focus doesn't collide with Gemini Live
        if (app.audioPlayer.playbackState.value.isPlaying) {
            app.audioPlayer.stop()
        }

        // Release built-in phone mic if active so Gemini Live can capture with AEC cleanly
        resumePhoneMicAfterLive = app.bleManager.pausePhoneMicForLive()

        // Flush any in-progress ambient caption before switching to 2-way voice
        app.transcriber.finalizeNow()
        app.transcriber.setPaused(true)
        // Ensure pendant hardware is unmuted & blue LED is on during Gemini Live voice
        app.bleManager.setHardwarePaused(false)

        // Provide live on-the-fly local recording tools + on-device calendar/contacts + direct cloud (M365/Google) + MCP tools
        val memoryTools = RecordingMemoryTools(app.database.transcriptDao())
        val deviceTools = DeviceIntegrationTools(app)
        val deviceDecls = deviceTools.buildFunctionDeclarations()
        val directDecls = app.directCloudTools.buildFunctionDeclarations()
        val mcpServers = app.mcpRepository.getServers()
        val mcpBindings = McpGeminiBridge.buildBindings(mcpServers)
        val mcpBindingMap = mcpBindings.associateBy { it.geminiFunctionName }

        // Merge local RecordingMemoryTools + DeviceIntegrationTools + DirectCloudTools + MCP tool declarations
        val mergedDeclarations = JSONArray()
        val localDecls = memoryTools.buildToolsJsonArray()
            .optJSONObject(0)
            ?.optJSONArray("functionDeclarations")
        if (localDecls != null) {
            for (i in 0 until localDecls.length()) {
                mergedDeclarations.put(localDecls.getJSONObject(i))
            }
        }
        deviceDecls.forEach { decl ->
            mergedDeclarations.put(decl)
        }
        directDecls.forEach { decl ->
            mergedDeclarations.put(decl)
        }
        mcpBindings.forEach { binding ->
            mergedDeclarations.put(binding.declaration)
        }
        val combinedTools = JSONArray().put(
            JSONObject().put("functionDeclarations", mergedDeclarations)
        )

        val recent = app.database.transcriptDao().getRecent(limit = 5)
        val contextBlock = buildString {
            append("\n\n")
            append(McpTimeZoneLocalizer.formatCurrentLocalContext())
            append("\n\n")
            append(RecordingMemoryTools.TOOL_SYSTEM_GUIDANCE)
            if (deviceDecls.isNotEmpty()) {
                append("\n\n")
                append(DeviceIntegrationTools.TOOL_SYSTEM_GUIDANCE)
            }
            if (directDecls.isNotEmpty()) {
                append("\n\n")
                append(DirectCloudTools.TOOL_SYSTEM_GUIDANCE)
            }
            if (mcpBindings.isNotEmpty()) {
                val serverNames = mcpBindings.map { it.serverName }.distinct().joinToString(", ")
                append(
                    "\n\nYou also have live external MCP tools connected from: $serverNames " +
                        "(${mcpBindings.size} tools available, e.g. ${mcpBindings.take(6).joinToString(", ") { it.geminiFunctionName }}). " +
                        "Use these tools directly whenever the user asks about their emails, calendar, schedule, or connected accounts!"
                )
            }
            if (recent.isNotEmpty()) {
                append("\n\nSnapshot of the most recent recorded notes (use tools to search older ones or read full transcripts):\n")
                recent.forEach { item ->
                    val summaryOrText = item.summary ?: item.transcript.take(280)
                    append("- [ID ${item.id} | ${item.category}] ${item.title ?: "Note"}: $summaryOrText\n")
                }
            }
        }

        app.liveSession.startCloud(
            apiKey = settings.geminiApiKey,
            model = settings.liveModel,
            voiceName = settings.liveVoice,
            systemInstruction = settings.systemPrompt + contextBlock,
            usePendantMic = usePendantMic,
            preferCarAudio = isCarConnected,
            tools = combinedTools,
            onExecuteTool = { name, args ->
                val mcpBinding = mcpBindingMap[name]
                when {
                    mcpBinding != null -> {
                        app.mcpClient.callTool(
                            serverId = mcpBinding.serverId,
                            toolName = mcpBinding.originalToolName,
                            arguments = args
                        ).getOrElse { err ->
                            JSONObject().put("error", err.message ?: "MCP tool call failed")
                        }
                    }
                    app.directCloudTools.handlesTool(name) -> {
                        app.directCloudTools.executeTool(name, args)
                    }
                    deviceTools.handlesTool(name) -> {
                        deviceTools.executeTool(name, args)
                    }
                    else -> {
                        memoryTools.executeTool(name, args)
                    }
                }
            },
            onIdleTimeout = {
                serviceScope.launch {
                    if (app.liveSession.isActive()) {
                        toggleGeminiLiveSession()
                    }
                }
            }
        )
    }

    private suspend fun summarizeTranscriptById(id: Long, forceCloudAudio: Boolean = false) {
        if (!inFlightSummaryIds.add(id)) return
        try {
            val dao = app.database.transcriptDao()
            val entry = dao.getById(id) ?: return
            val settings = app.settingsRepository.getSettings()
            if (app.nanoEngine.promptStatus.value is NanoStatus.Checking) {
                app.nanoEngine.refreshAvailability()
            }

            val effectiveMode = if (forceCloudAudio) {
                ProcessingMode.FULL_AUDIO_CLOUD
            } else {
                ProcessingMode.resolveEffectiveMode(settings.processingMode, app.nanoEngine.isNanoSupported)
            }

            if (effectiveMode == ProcessingMode.ON_DEVICE_NANO) {
                dao.updateStatus(id, SummaryStatus.SUMMARIZING, null)
                val nanoRes = app.nanoEngine.summarizeTranscript(entry.transcript, settings.todoGenerationLevel)
                val nanoSummary = nanoRes.getOrNull()
                if (nanoSummary != null) {
                    applySummaryResultToDatabase(id, nanoSummary, settings)
                    return
                }
                val nanoErr = nanoRes.exceptionOrNull()
                if (settings.processingMode == ProcessingMode.AUTO && settings.geminiApiKey.isNotBlank()) {
                    Log.w(TAG, "Gemini Nano failed for #$id (${nanoErr?.message}); falling back to Low-Cost Cloud")
                } else {
                    dao.updateStatus(
                        id,
                        SummaryStatus.ERROR,
                        nanoErr?.message ?: "Gemini Nano summarization failed"
                    )
                    return
                }
            }

            if (settings.geminiApiKey.isBlank()) {
                dao.updateStatus(id, SummaryStatus.NO_API_KEY, "Add Gemini API key in Settings")
                return
            }

            val includeAudio = effectiveMode == ProcessingMode.FULL_AUDIO_CLOUD
            val backoffSeconds = intArrayOf(5, 15, 30, 60)
            val maxAttempts = backoffSeconds.size + 1 // 5 total attempts

            for (attempt in 1..maxAttempts) {
                if (attempt == 1) {
                    dao.updateStatus(id, SummaryStatus.SUMMARIZING, null)
                } else {
                    dao.updateStatus(
                        id,
                        SummaryStatus.RETRYING,
                        "Retrying with Gemini (attempt $attempt of $maxAttempts)..."
                    )
                }

                val voiceProfiles = if (includeAudio) app.voiceProfileRepository.getProfiles() else emptyList()
                val result = app.summarizer.summarize(
                    transcript = entry.transcript,
                    apiKey = settings.geminiApiKey,
                    model = settings.summaryModel,
                    audioFilePath = entry.audioFilePath,
                    voiceProfiles = voiceProfiles,
                    todoLevel = settings.todoGenerationLevel,
                    includeAudio = includeAudio
                )

                val summary = result.getOrNull()
                if (summary != null) {
                    app.usageTracker.recordSummaryUsage(
                        model = settings.summaryModel,
                        inputTokens = summary.inputTokens,
                        outputTokens = summary.outputTokens
                    )
                    applySummaryResultToDatabase(id, summary, settings)
                    return
                }

                val err = result.exceptionOrNull()
                val shouldRetry = err is RetryableGeminiException && attempt < maxAttempts
                if (shouldRetry) {
                    val waitSec = backoffSeconds[attempt - 1]
                    Log.w(TAG, "Gemini busy for transcript #$id; waiting ${waitSec}s before retry ${attempt + 1}/$maxAttempts")
                    dao.updateStatus(
                        id,
                        SummaryStatus.RETRYING,
                        "Gemini is busy — retrying (${attempt + 1}/$maxAttempts) in ${waitSec}s..."
                    )
                    delay(waitSec * 1000L)
                } else {
                    val friendlyMsg = if (err is RetryableGeminiException) {
                        "Gemini stayed busy after $maxAttempts tries — tap Summarize to retry"
                    } else {
                        err?.message ?: "Summarization failed"
                    }
                    dao.updateStatus(id, SummaryStatus.ERROR, friendlyMsg)
                    return
                }
            }
        } finally {
            inFlightSummaryIds.remove(id)
        }
    }

    private suspend fun retranscribeAndSummarizeWithNano(id: Long) {
        if (!inFlightSummaryIds.add(id)) return
        try {
            val dao = app.database.transcriptDao()
            val entry = dao.getById(id) ?: return
            val audioPath = entry.audioFilePath
            if (audioPath.isNullOrBlank() || !File(audioPath).exists()) {
                dao.updateStatus(id, SummaryStatus.ERROR, "Audio file missing for re-transcription")
                return
            }
            val settings = app.settingsRepository.getSettings()
            dao.updateStatus(id, SummaryStatus.SUMMARIZING, null)

            val sttRes = app.nanoEngine.retranscribeAudioFile(File(audioPath))
            val newTranscript = sttRes.getOrNull()
            if (newTranscript.isNullOrBlank()) {
                dao.updateStatus(
                    id,
                    SummaryStatus.ERROR,
                    sttRes.exceptionOrNull()?.message ?: "Gemini Nano speech recognition failed"
                )
                return
            }

            dao.updateTranscriptAndSpeakers(id, newTranscript, null)
            val sumRes = app.nanoEngine.summarizeTranscript(newTranscript, settings.todoGenerationLevel)
            val summary = sumRes.getOrNull()
            if (summary != null) {
                applySummaryResultToDatabase(id, summary, settings)
            } else {
                dao.updateStatus(
                    id,
                    SummaryStatus.ERROR,
                    "Re-transcribed locally, but Nano summary failed: ${sumRes.exceptionOrNull()?.message ?: "unknown error"}"
                )
            }
        } finally {
            inFlightSummaryIds.remove(id)
        }
    }

    private suspend fun retranscribeAndSummarizeWithLocalHd(id: Long) {
        if (!inFlightSummaryIds.add(id)) return
        try {
            val dao = app.database.transcriptDao()
            val entry = dao.getById(id) ?: return
            val audioPath = entry.audioFilePath
            if (audioPath.isNullOrBlank() || !File(audioPath).exists()) {
                dao.updateStatus(id, SummaryStatus.ERROR, "Audio file missing for re-transcription")
                return
            }

            val settings = app.settingsRepository.getSettings()
            val targetModel = settings.highAccuracySttModel
                .takeIf { it != HighAccuracySttModel.NONE && !it.isCloud && app.highAccuracyStt.isInstalled(it) }
                ?: app.highAccuracyStt.firstInstalledModel()

            if (targetModel == null) {
                dao.updateStatus(
                    id,
                    SummaryStatus.ERROR,
                    "Download Parakeet or Whisper in Settings first"
                )
                return
            }

            dao.updateStatus(id, SummaryStatus.SUMMARIZING, null)
            val sttRes = app.highAccuracyStt.transcribeWavFile(File(audioPath), targetModel)
            val refinedTranscript = sttRes.getOrNull()
            if (refinedTranscript.isNullOrBlank()) {
                dao.updateStatus(
                    id,
                    SummaryStatus.ERROR,
                    sttRes.exceptionOrNull()?.message ?: "${targetModel.shortLabel} transcription failed"
                )
                return
            }

            dao.updateTranscriptAndSpeakers(id, refinedTranscript, null)
            dao.updateStatus(id, SummaryStatus.QUEUED, null)
        } finally {
            inFlightSummaryIds.remove(id)
        }
        // Re-summarize using the user's active ProcessingMode (Nano or Cloud API)
        summarizeTranscriptById(id, forceCloudAudio = false)
    }

    private suspend fun retranscribeAndSummarizeWithGroq(id: Long) {
        if (!inFlightSummaryIds.add(id)) return
        try {
            val dao = app.database.transcriptDao()
            val entry = dao.getById(id) ?: return
            val audioPath = entry.audioFilePath
            if (audioPath.isNullOrBlank() || !File(audioPath).exists()) {
                dao.updateStatus(id, SummaryStatus.ERROR, "Audio file missing for re-transcription")
                return
            }

            val settings = app.settingsRepository.getSettings()
            if (settings.groqApiKey.isBlank()) {
                dao.updateStatus(
                    id,
                    SummaryStatus.ERROR,
                    "Add a free Groq API key in Settings → API Keys"
                )
                return
            }

            dao.updateStatus(id, SummaryStatus.SUMMARIZING, null)
            val sttRes = app.groqTranscriber.transcribeWavFile(File(audioPath), settings.groqApiKey)
            val refinedTranscript = sttRes.getOrNull()
            if (refinedTranscript.isNullOrBlank()) {
                dao.updateStatus(
                    id,
                    SummaryStatus.ERROR,
                    sttRes.exceptionOrNull()?.message ?: "Groq Whisper transcription failed"
                )
                return
            }

            dao.updateTranscriptAndSpeakers(id, refinedTranscript, null)
            dao.updateStatus(id, SummaryStatus.QUEUED, null)
        } finally {
            inFlightSummaryIds.remove(id)
        }
        // Re-summarize using the user's active ProcessingMode (Nano or Cloud API)
        summarizeTranscriptById(id, forceCloudAudio = false)
    }

    private suspend fun runQueuedSummaryBatch(force: Boolean = false) {
        if (!batchRunning.compareAndSet(false, true)) return
        try {
            val dao = app.database.transcriptDao()
            val queued = dao.getQueuedForSummary(limit = 20)
            if (queued.isEmpty()) return

            val settings = app.settingsRepository.getSettings()
            if (app.nanoEngine.promptStatus.value is NanoStatus.Checking) {
                app.nanoEngine.refreshAvailability()
            }
            var effectiveMode = ProcessingMode.resolveEffectiveMode(
                settings.processingMode,
                app.nanoEngine.isNanoSupported
            )

            if (effectiveMode == ProcessingMode.ON_DEVICE_NANO) {
                val ready = app.nanoEngine.ensurePromptModelReady()
                if (ready.isFailure) {
                    if (settings.processingMode == ProcessingMode.AUTO && settings.geminiApiKey.isNotBlank()) {
                        effectiveMode = ProcessingMode.LOW_COST_CLOUD
                    } else {
                        if (force) {
                            val msg = ready.exceptionOrNull()?.message ?: "Gemini Nano unavailable"
                            queued.forEach { dao.updateStatus(it.id, SummaryStatus.ERROR, msg) }
                        }
                        return
                    }
                } else {
                    for (item in queued) {
                        if (!inFlightSummaryIds.add(item.id)) continue
                        try {
                            dao.updateStatus(item.id, SummaryStatus.SUMMARIZING, null)
                            val res = app.nanoEngine.summarizeTranscript(item.transcript, settings.todoGenerationLevel)
                            val sum = res.getOrNull()
                            if (sum != null) {
                                applySummaryResultToDatabase(item.id, sum, settings)
                            } else {
                                dao.updateStatus(
                                    item.id,
                                    SummaryStatus.ERROR,
                                    res.exceptionOrNull()?.message ?: "Gemini Nano summary failed"
                                )
                            }
                        } finally {
                            inFlightSummaryIds.remove(item.id)
                        }
                    }
                    app.settingsRepository.setLastBatchSummaryRunMs(System.currentTimeMillis())
                    return
                }
            }

            if (effectiveMode == ProcessingMode.FULL_AUDIO_CLOUD) {
                for (item in queued) {
                    summarizeTranscriptById(item.id, forceCloudAudio = true)
                }
                app.settingsRepository.setLastBatchSummaryRunMs(System.currentTimeMillis())
                return
            }

            // LOW_COST_CLOUD: text-only batched requests (up to 4 recordings per API call to avoid timeouts)
            if (settings.geminiApiKey.isBlank()) {
                queued.forEach { dao.updateStatus(it.id, SummaryStatus.NO_API_KEY, "Add Gemini API key in Settings") }
                return
            }

            var abortBatchForQuota = false
            for (chunk in queued.chunked(4)) {
                if (abortBatchForQuota) break
                val locked = chunk.filter { inFlightSummaryIds.add(it.id) }
                if (locked.isEmpty()) continue
                try {
                    locked.forEach { dao.updateStatus(it.id, SummaryStatus.SUMMARIZING, null) }
                    val batchRes = app.summarizer.summarizeBatch(
                        entries = locked,
                        apiKey = settings.geminiApiKey,
                        model = settings.summaryModel,
                        todoLevel = settings.todoGenerationLevel
                    )
                    val batch = batchRes.getOrNull()
                    if (batch != null) {
                        app.usageTracker.recordSummaryUsage(
                            model = settings.summaryModel,
                            inputTokens = batch.inputTokens,
                            outputTokens = batch.outputTokens
                        )
                        for (item in locked) {
                            val sum = batch.resultsById[item.id]
                            if (sum != null) {
                                applySummaryResultToDatabase(item.id, sum, settings)
                            } else {
                                dao.updateStatus(item.id, SummaryStatus.QUEUED, null)
                            }
                        }
                    } else {
                        val err = batchRes.exceptionOrNull()
                        val isQuota = err is QuotaExceededGeminiException
                        val isRetryable = err is RetryableGeminiException
                        locked.forEach { item ->
                            if (isRetryable && !force) {
                                dao.updateStatus(item.id, SummaryStatus.QUEUED, null)
                            } else {
                                dao.updateStatus(
                                    item.id,
                                    SummaryStatus.ERROR,
                                    err?.message ?: "Batch summarization failed"
                                )
                            }
                        }
                        if (isQuota) {
                            Log.w(TAG, "Aborting remaining summary batch chunks due to quota/spending cap: ${err.message}")
                            abortBatchForQuota = true
                        }
                    }
                } finally {
                    locked.forEach { inFlightSummaryIds.remove(it.id) }
                }
            }
            app.settingsRepository.setLastBatchSummaryRunMs(System.currentTimeMillis())
        } finally {
            batchRunning.set(false)
        }
    }

    private suspend fun applySummaryResultToDatabase(
        id: Long,
        summary: SummaryResult,
        settings: com.harkenizer.app.data.AppSettings
    ) {
        val dao = app.database.transcriptDao()
        val latest = dao.getById(id) ?: return
        val finalCategory = if (latest.category != "Uncategorized" && latest.category.isNotBlank()) {
            latest.category
        } else {
            summary.category
        }
        val finalTagsJson = if (!latest.tagsJson.isNullOrBlank() && latest.tags().isNotEmpty()) {
            latest.tagsJson
        } else {
            summary.tagsJson()
        }
        val finalTranscript = summary.formattedTranscript?.takeIf { it.isNotBlank() } ?: latest.transcript
        dao.updateSummary(
            id = id,
            transcript = finalTranscript,
            title = summary.title,
            summary = summary.summary,
            keyPointsJson = summary.keyPointsJson(),
            actionItemsJson = summary.actionItemsJson(),
            category = finalCategory,
            tagsJson = finalTagsJson,
            isLowSubstance = summary.isLowSubstance,
            speakerSegmentsJson = summary.speakerSegmentsJson() ?: latest.speakerSegmentsJson,
            status = SummaryStatus.DONE,
            errorMessage = null
        )
        if (settings.todoGenerationLevel.isEnabled &&
            latest.source != TranscriptSource.GEMINI_LIVE &&
            !summary.isLowSubstance &&
            summary.actionItems.isNotEmpty()
        ) {
            val recordingLabel = summary.title.ifBlank { "Recording #$id" }
            val todoDao = app.database.todoDao()
            val existingTexts = todoDao.getAllNow()
                .map { it.text }
                .toMutableList()
            for (rawAction in summary.actionItems.take(settings.todoGenerationLevel.maxRecordingTodos)) {
                val clean = rawAction.trim()
                if (clean.isBlank()) continue
                if (!DigestPeriodHelper.isDuplicateTodo(clean, existingTexts)) {
                    todoDao.insert(
                        TodoItemEntity(
                            text = clean,
                            sourceType = TodoSourceType.RECORDING,
                            sourceLabel = recordingLabel,
                            sourceTranscriptId = id,
                            sourceTranscriptTitle = recordingLabel
                        )
                    )
                    existingTexts += clean
                }
            }
        }
    }

    private fun startBatchSummarySchedulerLoop() {
        serviceScope.launch {
            while (isActive) {
                delay(60_000L)
                val settings = app.settingsRepository.getSettings()
                val schedule = settings.autoSummarySchedule
                if (schedule == AutoSummarySchedule.MANUAL_ONLY || schedule.intervalMs <= 0L) {
                    continue
                }
                val now = System.currentTimeMillis()
                if (settings.lastBatchSummaryRunMs == 0L) {
                    app.settingsRepository.setLastBatchSummaryRunMs(now)
                    continue
                }
                val elapsed = now - settings.lastBatchSummaryRunMs
                if (elapsed >= schedule.intervalMs) {
                    runQueuedSummaryBatch(force = false)
                }
            }
        }
    }

    private fun startPeriodicCleanupLoop() {
        serviceScope.launch {
            while (isActive) {
                runExpiredLowSubstanceCleanup(app)
                // Re-check every 6 hours while the always-on service is running
                delay(6 * 60 * 60 * 1000L)
            }
        }
    }

    private fun startPendantSyncSchedulerLoop() {
        serviceScope.launch {
            while (isActive) {
                delay(5 * 60 * 1000L)
                val settings = app.settingsRepository.getSettings()
                val schedule = settings.pendantSyncSchedule
                if (schedule.intervalMs <= 0L) continue
                if (!app.bleManager.hasStorageService.value || app.bleManager.isUsingPhoneMic.value) continue
                if (settings.pendantSyncOnlyWhileCharging && !isDeviceCharging()) continue
                if (app.pendantStorageSyncManager.overview.value.isSyncing) continue
                val elapsed = System.currentTimeMillis() - settings.lastPendantSyncMs
                if (elapsed >= schedule.intervalMs) {
                    val overview = app.pendantStorageSyncManager.refreshInventory()
                    if (overview.recordings.isNotEmpty() && !overview.isSyncing) {
                        Log.i(TAG, "Scheduled sync triggered (${schedule.label})")
                        app.pendantStorageSyncManager.syncAllPending()
                    }
                }
            }
        }
    }

    private fun isDeviceCharging(): Boolean {
        val batteryStatus = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val status = batteryStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun startForegroundSafely(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val hasBtConnect = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
                if (hasBtConnect) {
                    type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                }
                val hasMic = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (hasMic) {
                    type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
            } else {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(contentText: String, isLiveActive: Boolean, isPaused: Boolean = false) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(contentText, isLiveActive, isPaused))
    }

    private fun buildNotification(
        contentText: String,
        isLiveActive: Boolean,
        isPaused: Boolean = false
    ): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleLiveIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OmiForegroundService::class.java).apply { action = ACTION_TOGGLE_LIVE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val togglePauseIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, OmiForegroundService::class.java).apply { action = ACTION_TOGGLE_PAUSE_LISTENING },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, OmiForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when {
            isLiveActive -> "Harkenizer • Gemini Live Active"
            isPaused -> "Harkenizer • Paused"
            else -> "Harkenizer Always-On"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_harkenizer_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                if (isPaused) "Resume" else "Pause",
                togglePauseIntent
            )
            .addAction(
                android.R.drawable.ic_btn_speak_now,
                if (isLiveActive) "End Gemini" else "Talk to Gemini",
                toggleLiveIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Stop",
                stopIntent
            )
            .build()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Harkenizer Always-On Service",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps your Omi pendant connected for always-on transcription and Gemini Live"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Harkenizer::AlwaysOnWakeLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to acquire wake lock: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    companion object {
        private const val TAG = "OmiForegroundService"
        private const val CHANNEL_ID = "harkenizer_always_on"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.harkenizer.app.ACTION_START"
        const val ACTION_STOP = "com.harkenizer.app.ACTION_STOP"
        const val ACTION_TOGGLE_LIVE = "com.harkenizer.app.ACTION_TOGGLE_LIVE"
        const val ACTION_TOGGLE_PAUSE_LISTENING = "com.harkenizer.app.ACTION_TOGGLE_PAUSE_LISTENING"
        const val ACTION_FINALIZE_NOW = "com.harkenizer.app.ACTION_FINALIZE_NOW"
        const val ACTION_RETRY_SUMMARY = "com.harkenizer.app.ACTION_RETRY_SUMMARY"
        const val ACTION_RUN_SUMMARY_BATCH = "com.harkenizer.app.ACTION_RUN_SUMMARY_BATCH"
        const val ACTION_RETRANSCRIBE_CLOUD = "com.harkenizer.app.ACTION_RETRANSCRIBE_CLOUD"
        const val ACTION_RETRANSCRIBE_NANO = "com.harkenizer.app.ACTION_RETRANSCRIBE_NANO"
        const val ACTION_RETRANSCRIBE_LOCAL_HD = "com.harkenizer.app.ACTION_RETRANSCRIBE_LOCAL_HD"
        const val ACTION_RETRANSCRIBE_GROQ = "com.harkenizer.app.ACTION_RETRANSCRIBE_GROQ"
        const val ACTION_CONNECT_DEVICE = "com.harkenizer.app.ACTION_CONNECT_DEVICE"
        const val ACTION_SYNC_PENDANT_STORAGE = "com.harkenizer.app.ACTION_SYNC_PENDANT_STORAGE"
        const val ACTION_REFRESH_PENDANT_STORAGE = "com.harkenizer.app.ACTION_REFRESH_PENDANT_STORAGE"

        const val EXTRA_TRANSCRIPT_ID = "extra_transcript_id"
        const val EXTRA_DEVICE_ADDRESS = "extra_device_address"
        const val EXTRA_DEVICE_NAME = "extra_device_name"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _isListeningPaused = MutableStateFlow(false)
        val isListeningPaused: StateFlow<Boolean> = _isListeningPaused.asStateFlow()

        fun togglePauseListening(context: Context) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_TOGGLE_PAUSE_LISTENING
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun start(context: Context) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun toggleGeminiLive(context: Context) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_TOGGLE_LIVE
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun finalizeNow(context: Context) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_FINALIZE_NOW
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun retrySummary(context: Context, transcriptId: Long) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_RETRY_SUMMARY
                putExtra(EXTRA_TRANSCRIPT_ID, transcriptId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun runSummaryBatchNow(context: Context) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_RUN_SUMMARY_BATCH
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun retranscribeWithCloudApi(context: Context, transcriptId: Long) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_RETRANSCRIBE_CLOUD
                putExtra(EXTRA_TRANSCRIPT_ID, transcriptId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun retranscribeWithNano(context: Context, transcriptId: Long) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_RETRANSCRIBE_NANO
                putExtra(EXTRA_TRANSCRIPT_ID, transcriptId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun retranscribeWithLocalHighAccuracy(context: Context, transcriptId: Long) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_RETRANSCRIBE_LOCAL_HD
                putExtra(EXTRA_TRANSCRIPT_ID, transcriptId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun retranscribeWithGroq(context: Context, transcriptId: Long) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_RETRANSCRIBE_GROQ
                putExtra(EXTRA_TRANSCRIPT_ID, transcriptId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun connectDevice(context: Context, address: String, name: String) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_CONNECT_DEVICE
                putExtra(EXTRA_DEVICE_ADDRESS, address)
                putExtra(EXTRA_DEVICE_NAME, name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun syncPendantStorage(context: Context) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_SYNC_PENDANT_STORAGE
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun refreshPendantStorage(context: Context) {
            val intent = Intent(context, OmiForegroundService::class.java).apply {
                action = ACTION_REFRESH_PENDANT_STORAGE
            }
            ContextCompat.startForegroundService(context, intent)
        }

        /**
         * Deletes unstarred low-substance recordings (and their audio files) older than
         * the user's configured retention period. Starred items are always protected.
         */
        suspend fun runExpiredLowSubstanceCleanup(app: HarkenizerApp): Int {
            val settings = app.settingsRepository.getSettings()
            if (!settings.autoDeleteLowSubstance) return 0

            val retentionMs = settings.lowSubstanceRetentionDays.coerceAtLeast(1) * 86_400_000L
            val cutoffMs = System.currentTimeMillis() - retentionMs
            val dao = app.database.transcriptDao()
            val expired = dao.getExpiredLowSubstance(cutoffMs)

            for (item in expired) {
                if (app.audioPlayer.playbackState.value.activeId == item.id) {
                    app.audioPlayer.stop()
                }
                item.audioFilePath?.let { path ->
                    try {
                        File(path).delete()
                    } catch (_: Exception) {
                    }
                }
                dao.deleteById(item.id)
            }
            if (expired.isNotEmpty()) {
                Log.i(TAG, "Auto-deleted ${expired.size} expired low-substance recording(s)")
            }
            return expired.size
        }
    }
}
