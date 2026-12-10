package com.harkenizer.app.auto

import android.app.PendingIntent
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat
import androidx.media.session.MediaButtonReceiver
import com.harkenizer.app.HarkenizerApp
import com.harkenizer.app.MainActivity
import com.harkenizer.app.R
import com.harkenizer.app.audio.MicInputPreference
import com.harkenizer.app.ble.BleConnectionState
import com.harkenizer.app.data.DigestEntity
import com.harkenizer.app.data.DigestPeriodHelper
import com.harkenizer.app.data.DigestPeriodType
import com.harkenizer.app.data.TranscriptEntity
import com.harkenizer.app.gemini.LiveSessionState
import com.harkenizer.app.gemini.LiveVoiceBackend
import com.harkenizer.app.service.OmiForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

object AutoMediaCatalog {
    const val MEDIA_ID_ROOT = "__ROOT__"
    const val MEDIA_ID_TOGGLE_RECORDING = "__TOGGLE_RECORDING__"
    const val MEDIA_ID_TALK_GEMINI = "__TALK_GEMINI__"
    const val MEDIA_ID_RECENT_RECORDINGS = "__RECENT_RECORDINGS__"
    const val MEDIA_ID_RECORDING_PREFIX = "recording:"
    const val ACTION_TOGGLE_VEHICLE_RECORDING = "com.harkenizer.app.auto.ACTION_TOGGLE_VEHICLE_RECORDING"
    const val ACTION_TOGGLE_GEMINI_LIVE = "com.harkenizer.app.auto.ACTION_TOGGLE_GEMINI_LIVE"

    fun buildRecordingMediaId(id: Long): String = "$MEDIA_ID_RECORDING_PREFIX$id"

    fun parseRecordingId(mediaId: String?): Long? {
        if (mediaId == null || !mediaId.startsWith(MEDIA_ID_RECORDING_PREFIX)) return null
        val id = mediaId.removePrefix(MEDIA_ID_RECORDING_PREFIX).toLongOrNull() ?: return null
        return id.takeIf { it > 0L }
    }
}

/**
 * Android Auto MediaBrowserServiceCompat client for Harkenizer.
 *
 * Exposes dedicated Android Auto custom actions for 2-way Gemini Live (Sparkle icon) and
 * Start / Stop Recording (Mic icon), paired with vibrant state-aware 512x512 artwork so
 * Android Auto renders a color-matched dashboard interface without confusing track-skip buttons.
 */
class HarkenizerAutoService : MediaBrowserServiceCompat() {

    private data class HardwareAutoState(
        val liveState: LiveSessionState,
        val isPlayingAudio: Boolean,
        val listeningPaused: Boolean,
        val bleState: BleConnectionState,
        val isUsingPhoneMic: Boolean
    )

    private data class BriefingAutoState(
        val isSpeakingBriefing: Boolean,
        val isGeneratingBriefing: Boolean,
        val selectedDayOffset: Int,
        val selectedDayDigestTitle: String?
    )

    private data class AutoUiState(
        val liveState: LiveSessionState,
        val activeAudioRoute: String?,
        val isPlayingAudio: Boolean,
        val listeningPaused: Boolean,
        val bleState: BleConnectionState,
        val isUsingPhoneMic: Boolean,
        val isSpeakingBriefing: Boolean,
        val isGeneratingBriefing: Boolean,
        val selectedDayOffset: Int,
        val selectedDayDigestTitle: String?
    ) {
        val isRecording: Boolean
            get() = isUsingPhoneMic || bleState == BleConnectionState.STREAMING

        val isGeminiLiveActive: Boolean
            get() = liveState == LiveSessionState.CONNECTING ||
                liveState == LiveSessionState.LISTENING ||
                liveState == LiveSessionState.SPEAKING
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var mediaSession: MediaSessionCompat
    private val briefingSpeaker by lazy { DailyBriefingSpeaker(applicationContext) }
    private val selectedDayOffset = MutableStateFlow(-1)
    private val isGeneratingBriefing = MutableStateFlow(false)
    private val selectedDayDigestTitle = MutableStateFlow<String?>(null)
    private var briefingJob: Job? = null
    private var previewJob: Job? = null
    private var lastReportedRecording: Boolean? = null
    private var lastReportedLiveActive: Boolean? = null
    private val app: HarkenizerApp
        get() = applicationContext as HarkenizerApp

    override fun onCreate() {
        super.onCreate()

        val activityIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            activityIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSessionCompat(this, "HarkenizerAutoService").apply {
            setSessionActivity(pendingIntent)
            setCallback(sessionCallback)
            isActive = true
        }
        sessionToken = mediaSession.sessionToken

        loadDigestPreviewForSelectedDay()

        val hardwareFlow = combine(
            app.liveSession.state,
            app.audioPlayer.playbackState,
            OmiForegroundService.isListeningPaused,
            app.bleManager.connectionState,
            app.bleManager.isUsingPhoneMic
        ) { liveState, playbackState, listeningPaused, bleState, usingPhoneMic ->
            HardwareAutoState(
                liveState = liveState,
                isPlayingAudio = playbackState.isPlaying,
                listeningPaused = listeningPaused,
                bleState = bleState,
                isUsingPhoneMic = usingPhoneMic
            )
        }

        val briefingFlow = combine(
            briefingSpeaker.isSpeaking,
            isGeneratingBriefing,
            selectedDayOffset,
            selectedDayDigestTitle
        ) { speaking, generating, dayOffset, digestTitle ->
            BriefingAutoState(
                isSpeakingBriefing = speaking,
                isGeneratingBriefing = generating,
                selectedDayOffset = dayOffset,
                selectedDayDigestTitle = digestTitle
            )
        }

        scope.launch {
            combine(
                hardwareFlow,
                briefingFlow,
                app.liveSession.activeAudioRoute
            ) { hw, br, activeAudioRoute ->
                AutoUiState(
                    liveState = hw.liveState,
                    activeAudioRoute = activeAudioRoute,
                    isPlayingAudio = hw.isPlayingAudio,
                    listeningPaused = hw.listeningPaused,
                    bleState = hw.bleState,
                    isUsingPhoneMic = hw.isUsingPhoneMic,
                    isSpeakingBriefing = br.isSpeakingBriefing,
                    isGeneratingBriefing = br.isGeneratingBriefing,
                    selectedDayOffset = br.selectedDayOffset,
                    selectedDayDigestTitle = br.selectedDayDigestTitle
                )
            }.collect { state ->
                if ((lastReportedRecording != null && lastReportedRecording != state.isRecording) ||
                    (lastReportedLiveActive != null && lastReportedLiveActive != state.isGeminiLiveActive)
                ) {
                    notifyChildrenChanged(AutoMediaCatalog.MEDIA_ID_ROOT)
                }
                lastReportedRecording = state.isRecording
                lastReportedLiveActive = state.isGeminiLiveActive
                publishSessionState(state)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MediaButtonReceiver.handleIntent(mediaSession, intent)
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        _isAutoConnected.value = false
        briefingJob?.cancel()
        previewJob?.cancel()
        briefingSpeaker.release()
        mediaSession.isActive = false
        mediaSession.release()
        scope.cancel()
        super.onDestroy()
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        if (isAndroidAutoClientPackage(clientPackageName) || isSystemCarMode(this)) {
            _isAutoConnected.value = true
        }
        val extras = Bundle().apply {
            putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
            putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1)
            putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
        }
        return BrowserRoot(AutoMediaCatalog.MEDIA_ID_ROOT, extras)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        when (parentId) {
            AutoMediaCatalog.MEDIA_ID_ROOT -> {
                val recordingNow = app.bleManager.isUsingPhoneMic.value ||
                    app.bleManager.connectionState.value == BleConnectionState.STREAMING
                val liveState = app.liveSession.state.value
                val liveNow = liveState == LiveSessionState.CONNECTING ||
                    liveState == LiveSessionState.LISTENING ||
                    liveState == LiveSessionState.SPEAKING

                val recordIconUri = Uri.parse(
                    "android.resource://$packageName/${if (recordingNow) R.drawable.ic_auto_mic_stop else R.drawable.ic_auto_mic_record}"
                )
                val geminiIconUri = Uri.parse(
                    "android.resource://$packageName/${if (liveNow) R.drawable.ic_auto_gemini_stop else R.drawable.ic_auto_gemini_live}"
                )
                val listIconUri = Uri.parse(
                    "android.resource://$packageName/${R.drawable.ic_auto_recordings_list}"
                )

                val items = mutableListOf(
                    buildPlayableItem(
                        mediaId = AutoMediaCatalog.MEDIA_ID_TALK_GEMINI,
                        title = if (liveNow) "End Gemini Live" else "Talk to Gemini Live",
                        subtitle = if (liveNow) {
                            "2-way voice active • Tap to end"
                        } else {
                            "Hands-free 2-way voice assistant"
                        },
                        iconUri = geminiIconUri
                    ),
                    buildPlayableItem(
                        mediaId = AutoMediaCatalog.MEDIA_ID_TOGGLE_RECORDING,
                        title = if (recordingNow) "Stop Recording" else "Start Recording (Vehicle Mic)",
                        subtitle = if (recordingNow) {
                            "Recording active • Tap to stop"
                        } else {
                            "Listen & transcribe using vehicle / Bluetooth mic"
                        },
                        iconUri = recordIconUri
                    ),
                    buildBrowsableItem(
                        mediaId = AutoMediaCatalog.MEDIA_ID_RECENT_RECORDINGS,
                        title = "Recent Recordings",
                        subtitle = "Play saved voice notes",
                        iconUri = listIconUri
                    )
                )
                result.sendResult(items)
            }
            AutoMediaCatalog.MEDIA_ID_RECENT_RECORDINGS -> {
                result.detach()
                scope.launch {
                    val recents = withContext(Dispatchers.IO) {
                        app.database.transcriptDao().getRecent(limit = 15)
                            .filter { entity ->
                                val path = entity.audioFilePath
                                !path.isNullOrBlank() && File(path).exists()
                            }
                    }
                    val mediaItems = recents.map { entity ->
                        buildPlayableItem(
                            mediaId = AutoMediaCatalog.buildRecordingMediaId(entity.id),
                            title = entity.displayTitle(),
                            subtitle = "${entity.category} • ${entity.durationSeconds}s"
                        )
                    }.toMutableList()
                    result.sendResult(mediaItems)
                }
            }
            else -> result.sendResult(mutableListOf())
        }
    }

    private fun toggleVehicleRecording() {
        briefingJob?.cancel()
        briefingSpeaker.stop()
        val currentlyRecording = app.bleManager.isUsingPhoneMic.value ||
            app.bleManager.connectionState.value == BleConnectionState.STREAMING

        if (currentlyRecording) {
            app.bleManager.disconnect()
        } else {
            if (!OmiForegroundService.isRunning.value) {
                OmiForegroundService.start(this)
            }
            if (OmiForegroundService.isListeningPaused.value) {
                OmiForegroundService.togglePauseListening(this)
            }
            app.bleManager.refreshExternalMics()
            app.bleManager.setMicPreference(MicInputPreference.AUTO)
            app.bleManager.startPhoneMic()
        }
    }

    private fun startOrToggleGeminiLive() {
        markAutoSessionActiveIfTriggered()
        briefingJob?.cancel()
        briefingSpeaker.stop()
        if (!OmiForegroundService.isRunning.value) {
            OmiForegroundService.start(this)
        }
        OmiForegroundService.toggleGeminiLive(this)
    }

    private fun ensureGeminiLiveStarted() {
        markAutoSessionActiveIfTriggered()
        briefingJob?.cancel()
        briefingSpeaker.stop()
        val current = app.liveSession.state.value
        if (current == LiveSessionState.IDLE || current == LiveSessionState.ERROR) {
            startOrToggleGeminiLive()
        }
    }

    private fun markAutoSessionActiveIfTriggered() {
        if (!isConnectedToCar(this)) {
            val browserPkg = runCatching { currentBrowserInfo.packageName }.getOrNull()
            if (browserPkg == null || isAndroidAutoClientPackage(browserPkg)) {
                _isAutoConnected.value = true
            }
        }
    }

    private fun loadDigestPreviewForSelectedDay() {
        val offset = selectedDayOffset.value
        previewJob?.cancel()
        previewJob = scope.launch {
            val window = DigestPeriodHelper.dayWindowForOffset(offset)
            val title = withContext(Dispatchers.IO) {
                app.database.digestDao()
                    .getByPeriod(DigestPeriodType.DAILY, window.key)
                    ?.title
                    ?.takeIf { it.isNotBlank() }
            }
            if (selectedDayOffset.value == offset) {
                selectedDayDigestTitle.value = title
            }
        }
    }

    private fun stepDay(delta: Int) {
        val nextOffset = (selectedDayOffset.value + delta).coerceAtMost(0)
        if (nextOffset == selectedDayOffset.value) return
        val wasSpeaking = briefingSpeaker.isSpeaking.value || isGeneratingBriefing.value
        selectedDayOffset.value = nextOffset
        loadDigestPreviewForSelectedDay()
        if (wasSpeaking) {
            playBriefingForSelectedDay()
        }
    }

    private fun playBriefingForSelectedDay() {
        val offset = selectedDayOffset.value
        briefingJob?.cancel()
        briefingSpeaker.stop()
        if (app.audioPlayer.playbackState.value.isPlaying) {
            app.audioPlayer.stop()
        }

        briefingJob = scope.launch {
            val window = DigestPeriodHelper.dayWindowForOffset(offset)
            val heading = DigestPeriodHelper.relativeDayHeading(offset, window)

            val existingDigest = withContext(Dispatchers.IO) {
                app.database.digestDao().getByPeriod(DigestPeriodType.DAILY, window.key)
            }
            if (existingDigest != null) {
                selectedDayDigestTitle.value = existingDigest.title.takeIf { it.isNotBlank() }
                briefingSpeaker.speak(DailyBriefingSpeaker.formatSpokenBriefing(heading, existingDigest))
                return@launch
            }

            val recs = withContext(Dispatchers.IO) {
                app.database.transcriptDao().getInRange(window.startMs, window.endMs)
            }
            if (recs.isEmpty()) {
                selectedDayDigestTitle.value = null
                briefingSpeaker.speak("There are no recordings for $heading.")
                return@launch
            }

            val settings = withContext(Dispatchers.IO) {
                app.settingsRepository.getSettings()
            }
            if (settings.geminiApiKey.isBlank()) {
                briefingSpeaker.speak(DailyBriefingSpeaker.formatFallbackBriefing(heading, recs))
                return@launch
            }

            isGeneratingBriefing.value = true
            try {
                val res = app.summarizer.generatePeriodDigest(
                    periodType = DigestPeriodType.DAILY,
                    periodLabel = window.label,
                    transcripts = recs,
                    apiKey = settings.geminiApiKey,
                    model = settings.summaryModel,
                    todoLevel = settings.todoGenerationLevel
                )
                val digestResult = res.getOrNull()
                if (digestResult != null) {
                    app.usageTracker.recordSummaryUsage(
                        settings.summaryModel,
                        digestResult.inputTokens,
                        digestResult.outputTokens
                    )
                    val entity = DigestEntity(
                        periodType = DigestPeriodType.DAILY,
                        periodKey = window.key,
                        periodLabel = window.label,
                        title = digestResult.title,
                        summary = digestResult.summary,
                        highlightsJson = JSONArray(digestResult.highlights).toString(),
                        todoItemsJson = JSONArray(digestResult.todoItems).toString(),
                        recordingCount = recs.size,
                        generatedAtMs = System.currentTimeMillis()
                    )
                    withContext(Dispatchers.IO) {
                        app.database.digestDao().upsert(entity)
                    }
                    selectedDayDigestTitle.value = entity.title.takeIf { it.isNotBlank() }
                    briefingSpeaker.speak(DailyBriefingSpeaker.formatSpokenBriefing(heading, entity))
                } else {
                    briefingSpeaker.speak(DailyBriefingSpeaker.formatFallbackBriefing(heading, recs))
                }
            } finally {
                isGeneratingBriefing.value = false
            }
        }
    }

    private val sessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlay() {
            val liveState = app.liveSession.state.value
            when {
                briefingSpeaker.isSpeaking.value || isGeneratingBriefing.value -> {
                    briefingJob?.cancel()
                    isGeneratingBriefing.value = false
                    briefingSpeaker.stop()
                }
                app.audioPlayer.playbackState.value.isPlaying -> app.audioPlayer.stop()
                liveState == LiveSessionState.CONNECTING ||
                    liveState == LiveSessionState.LISTENING ||
                    liveState == LiveSessionState.SPEAKING -> {
                    OmiForegroundService.toggleGeminiLive(this@HarkenizerAutoService)
                }
                else -> playBriefingForSelectedDay()
            }
        }

        override fun onPause() {
            val liveState = app.liveSession.state.value
            when {
                briefingSpeaker.isSpeaking.value || isGeneratingBriefing.value -> {
                    briefingJob?.cancel()
                    isGeneratingBriefing.value = false
                    briefingSpeaker.stop()
                }
                app.audioPlayer.playbackState.value.isPlaying -> app.audioPlayer.stop()
                liveState == LiveSessionState.CONNECTING ||
                    liveState == LiveSessionState.LISTENING ||
                    liveState == LiveSessionState.SPEAKING -> {
                    OmiForegroundService.toggleGeminiLive(this@HarkenizerAutoService)
                }
            }
        }

        override fun onStop() {
            val liveState = app.liveSession.state.value
            briefingJob?.cancel()
            isGeneratingBriefing.value = false
            briefingSpeaker.stop()
            if (app.audioPlayer.playbackState.value.isPlaying) {
                app.audioPlayer.stop()
            }
            if (liveState == LiveSessionState.CONNECTING ||
                liveState == LiveSessionState.LISTENING ||
                liveState == LiveSessionState.SPEAKING
            ) {
                OmiForegroundService.toggleGeminiLive(this@HarkenizerAutoService)
            }
        }

        override fun onSkipToPrevious() {
            stepDay(-1)
        }

        override fun onSkipToNext() {
            stepDay(+1)
        }

        override fun onCustomAction(action: String?, extras: Bundle?) {
            _isAutoConnected.value = true
            when (action) {
                AutoMediaCatalog.ACTION_TOGGLE_GEMINI_LIVE -> startOrToggleGeminiLive()
                AutoMediaCatalog.ACTION_TOGGLE_VEHICLE_RECORDING -> toggleVehicleRecording()
            }
        }

        override fun onPlayFromSearch(query: String?, extras: Bundle?) {
            _isAutoConnected.value = true
            ensureGeminiLiveStarted()
        }

        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            _isAutoConnected.value = true
            when (mediaId) {
                AutoMediaCatalog.MEDIA_ID_TOGGLE_RECORDING -> toggleVehicleRecording()
                AutoMediaCatalog.MEDIA_ID_TALK_GEMINI -> startOrToggleGeminiLive()
                else -> {
                    val recId = AutoMediaCatalog.parseRecordingId(mediaId) ?: return
                    briefingJob?.cancel()
                    briefingSpeaker.stop()
                    scope.launch {
                        val entity = withContext(Dispatchers.IO) {
                            app.database.transcriptDao().getById(recId)
                        } ?: return@launch
                        val path = entity.audioFilePath ?: return@launch
                        app.audioPlayer.togglePlayPause(entity.id, path)
                    }
                }
            }
        }
    }

    private fun publishSessionState(state: AutoUiState) {
        val liveState = state.liveState
        val isRecording = state.isRecording
        val liveActive = state.isGeminiLiveActive
        val dayWindow = DigestPeriodHelper.dayWindowForOffset(state.selectedDayOffset)
        val dayHeading = DigestPeriodHelper.relativeDayHeading(state.selectedDayOffset, dayWindow)

        val playbackStateCode = when {
            liveState == LiveSessionState.CONNECTING -> PlaybackStateCompat.STATE_CONNECTING
            liveActive -> PlaybackStateCompat.STATE_PLAYING
            liveState == LiveSessionState.ERROR -> PlaybackStateCompat.STATE_ERROR
            state.isGeneratingBriefing -> PlaybackStateCompat.STATE_BUFFERING
            state.isSpeakingBriefing -> PlaybackStateCompat.STATE_PLAYING
            state.isPlayingAudio -> PlaybackStateCompat.STATE_PLAYING
            isRecording -> PlaybackStateCompat.STATE_PLAYING
            else -> PlaybackStateCompat.STATE_PAUSED
        }

        val visualState = when {
            liveState == LiveSessionState.ERROR -> AutoArtworkRenderer.AutoVisualState.ERROR
            liveState == LiveSessionState.SPEAKING -> AutoArtworkRenderer.AutoVisualState.LIVE_SPEAKING
            liveState == LiveSessionState.CONNECTING || liveState == LiveSessionState.LISTENING ->
                AutoArtworkRenderer.AutoVisualState.LIVE_LISTENING
            state.isGeneratingBriefing || state.isSpeakingBriefing || state.isPlayingAudio ->
                AutoArtworkRenderer.AutoVisualState.PLAYBACK
            isRecording -> AutoArtworkRenderer.AutoVisualState.RECORDING
            else -> AutoArtworkRenderer.AutoVisualState.IDLE
        }

        val liveLabel = if (app.liveSession.activeBackend.value == LiveVoiceBackend.ON_DEVICE_NANO) {
            "Gemini Nano Live"
        } else {
            "Gemini Live"
        }

        val (title, subtitle) = when {
            liveState == LiveSessionState.CONNECTING ->
                liveLabel to "Connecting voice assistant..."
            liveState == LiveSessionState.LISTENING -> {
                val route = state.activeAudioRoute?.takeIf { it.isNotBlank() }
                val listeningSubtitle = if (route != null) {
                    "$route \u2022 Tap Stop to end"
                } else {
                    "Speak now \u2022 Tap Stop to end conversation"
                }
                "$liveLabel \u2022 Listening" to listeningSubtitle
            }
            liveState == LiveSessionState.SPEAKING ->
                "$liveLabel \u2022 Speaking" to "Tap Stop to end conversation"
            liveState == LiveSessionState.ERROR ->
                "$liveLabel Error" to (app.liveSession.errorMessage.value ?: "Tap Sparkle to retry")
            state.isGeneratingBriefing ->
                dayHeading to "Summarizing recordings..."
            state.isSpeakingBriefing ->
                dayHeading to (state.selectedDayDigestTitle ?: "Playing daily summary")
            state.isPlayingAudio ->
                "Playing Recording" to "Harkenizer voice note playback"
            isRecording && state.listeningPaused ->
                "Recording Paused" to "Tap Stop to finish \u2022 Tap Sparkle for Gemini"
            isRecording -> {
                val src = app.bleManager.connectedDeviceName.value ?: "Vehicle Mic"
                "Recording ($src)" to "Tap Stop when finished \u2022 Tap Sparkle for Gemini"
            }
            else -> {
                val summaryLabel = state.selectedDayDigestTitle ?: "Daily Summary"
                dayHeading to "$summaryLabel \u2022 Press Play to listen"
            }
        }

        val artwork = AutoArtworkRenderer.render(visualState)
        mediaSession.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artwork)
                .putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, artwork)
                .build()
        )

        val geminiAction = PlaybackStateCompat.CustomAction.Builder(
            AutoMediaCatalog.ACTION_TOGGLE_GEMINI_LIVE,
            if (liveActive) "End Gemini" else "Gemini Live",
            if (liveActive) R.drawable.ic_auto_gemini_stop else R.drawable.ic_auto_gemini_live
        ).build()

        val recordAction = PlaybackStateCompat.CustomAction.Builder(
            AutoMediaCatalog.ACTION_TOGGLE_VEHICLE_RECORDING,
            if (isRecording) "Stop Recording" else "Record",
            if (isRecording) R.drawable.ic_auto_mic_stop else R.drawable.ic_auto_mic_record
        ).build()

        var actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_STOP or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID or
            PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH
        if (state.selectedDayOffset < 0) {
            actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_NEXT
        }

        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .addCustomAction(geminiAction)
                .addCustomAction(recordAction)
                .setState(playbackStateCode, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                .apply {
                    if (liveState == LiveSessionState.ERROR) {
                        setErrorMessage(
                            PlaybackStateCompat.ERROR_CODE_APP_ERROR,
                            app.liveSession.errorMessage.value ?: "Gemini Live failed"
                        )
                    }
                }
                .build()
        )
    }

    private fun buildPlayableItem(
        mediaId: String,
        title: String,
        subtitle: String,
        iconUri: Uri? = null
    ): MediaBrowserCompat.MediaItem {
        val desc = MediaDescriptionCompat.Builder()
            .setMediaId(mediaId)
            .setTitle(title)
            .setSubtitle(subtitle)
            .apply { if (iconUri != null) setIconUri(iconUri) }
            .build()
        return MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE)
    }

    private fun buildBrowsableItem(
        mediaId: String,
        title: String,
        subtitle: String,
        iconUri: Uri? = null
    ): MediaBrowserCompat.MediaItem {
        val desc = MediaDescriptionCompat.Builder()
            .setMediaId(mediaId)
            .setTitle(title)
            .setSubtitle(subtitle)
            .apply { if (iconUri != null) setIconUri(iconUri) }
            .build()
        return MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_BROWSABLE)
    }

    private fun TranscriptEntity.displayTitle(): String {
        return title?.takeIf { it.isNotBlank() }
            ?: transcript.trim().replace('\n', ' ').take(42).ifBlank { "Recording #$id" }
    }

    companion object {
        private val _isAutoConnected = MutableStateFlow(false)
        val isAutoConnected: StateFlow<Boolean> = _isAutoConnected.asStateFlow()

        fun isAndroidAutoClientPackage(packageName: String?): Boolean {
            if (packageName.isNullOrBlank()) return false
            val pkg = packageName.lowercase()
            return pkg == "com.google.android.projection.gearhead" ||
                pkg == "com.android.car" ||
                pkg == "com.google.android.apps.automotive" ||
                pkg.contains("gearhead") ||
                pkg.contains("projection")
        }

        fun isConnectedToCar(context: Context): Boolean {
            return isSystemCarMode(context) || _isAutoConnected.value
        }

        private fun isSystemCarMode(context: Context): Boolean {
            val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            return uiMode?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        }
    }
}
