package com.harkenizer.app.auto

import android.app.PendingIntent
import android.content.Intent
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
import com.harkenizer.app.data.TranscriptEntity
import com.harkenizer.app.gemini.LiveSessionState
import com.harkenizer.app.service.OmiForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

object AutoMediaCatalog {
    const val MEDIA_ID_ROOT = "__ROOT__"
    const val MEDIA_ID_TOGGLE_RECORDING = "__TOGGLE_RECORDING__"
    const val MEDIA_ID_TALK_GEMINI = "__TALK_GEMINI__"
    const val MEDIA_ID_RECENT_RECORDINGS = "__RECENT_RECORDINGS__"
    const val MEDIA_ID_RECORDING_PREFIX = "recording:"
    const val ACTION_TOGGLE_VEHICLE_RECORDING = "com.harkenizer.app.auto.ACTION_TOGGLE_VEHICLE_RECORDING"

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
 * Exposes a prominent Start / Stop Recording (Vehicle Mic) action both on the Android Auto
 * Now Playing bar and at the top of the car display menu, plus steering-wheel Play/Pause to
 * start/stop a 2-way Gemini Live voice conversation and Next to toggle vehicle recording.
 */
class HarkenizerAutoService : MediaBrowserServiceCompat() {

    private data class AutoUiState(
        val liveState: LiveSessionState,
        val isPlayingAudio: Boolean,
        val listeningPaused: Boolean,
        val bleState: BleConnectionState,
        val isUsingPhoneMic: Boolean
    ) {
        val isRecording: Boolean
            get() = isUsingPhoneMic || bleState == BleConnectionState.STREAMING
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var mediaSession: MediaSessionCompat
    private var lastReportedRecording: Boolean? = null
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

        scope.launch {
            combine(
                app.liveSession.state,
                app.audioPlayer.playbackState,
                OmiForegroundService.isListeningPaused,
                app.bleManager.connectionState,
                app.bleManager.isUsingPhoneMic
            ) { liveState, playbackState, listeningPaused, bleState, usingPhoneMic ->
                AutoUiState(
                    liveState = liveState,
                    isPlayingAudio = playbackState.isPlaying,
                    listeningPaused = listeningPaused,
                    bleState = bleState,
                    isUsingPhoneMic = usingPhoneMic
                )
            }.collect { state ->
                if (lastReportedRecording != null && lastReportedRecording != state.isRecording) {
                    notifyChildrenChanged(AutoMediaCatalog.MEDIA_ID_ROOT)
                }
                lastReportedRecording = state.isRecording
                publishSessionState(state)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MediaButtonReceiver.handleIntent(mediaSession, intent)
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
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
                val recordIconUri = Uri.parse(
                    "android.resource://$packageName/${if (recordingNow) R.drawable.ic_auto_mic_stop else R.drawable.ic_auto_mic_record}"
                )

                val items = mutableListOf(
                    buildPlayableItem(
                        mediaId = AutoMediaCatalog.MEDIA_ID_TOGGLE_RECORDING,
                        title = if (recordingNow) "Stop Recording" else "Start Recording (Vehicle Mic)",
                        subtitle = if (recordingNow) {
                            "Recording active • Tap or press Next to stop"
                        } else {
                            "Listen & transcribe using vehicle / Bluetooth mic"
                        },
                        iconUri = recordIconUri
                    ),
                    buildPlayableItem(
                        mediaId = AutoMediaCatalog.MEDIA_ID_TALK_GEMINI,
                        title = "Talk to Gemini Live",
                        subtitle = "Press steering wheel Play/Pause anytime to start or stop"
                    ),
                    buildBrowsableItem(
                        mediaId = AutoMediaCatalog.MEDIA_ID_RECENT_RECORDINGS,
                        title = "Recent Recordings",
                        subtitle = "Play saved voice notes"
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
        if (!OmiForegroundService.isRunning.value) {
            OmiForegroundService.start(this)
        }
        OmiForegroundService.toggleGeminiLive(this)
    }

    private fun ensureGeminiLiveStarted() {
        val current = app.liveSession.state.value
        if (current == LiveSessionState.IDLE || current == LiveSessionState.ERROR) {
            startOrToggleGeminiLive()
        }
    }

    private val sessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlay() {
            if (app.audioPlayer.playbackState.value.isPlaying) {
                app.audioPlayer.stop()
            } else {
                startOrToggleGeminiLive()
            }
        }

        override fun onPause() {
            val liveState = app.liveSession.state.value
            when {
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

        override fun onSkipToNext() {
            toggleVehicleRecording()
        }

        override fun onCustomAction(action: String?, extras: Bundle?) {
            if (action == AutoMediaCatalog.ACTION_TOGGLE_VEHICLE_RECORDING) {
                toggleVehicleRecording()
            }
        }

        override fun onPlayFromSearch(query: String?, extras: Bundle?) {
            ensureGeminiLiveStarted()
        }

        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            when (mediaId) {
                AutoMediaCatalog.MEDIA_ID_TOGGLE_RECORDING -> toggleVehicleRecording()
                AutoMediaCatalog.MEDIA_ID_TALK_GEMINI -> startOrToggleGeminiLive()
                else -> {
                    val recId = AutoMediaCatalog.parseRecordingId(mediaId) ?: return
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

        val playbackStateCode = when {
            liveState == LiveSessionState.CONNECTING -> PlaybackStateCompat.STATE_CONNECTING
            liveState == LiveSessionState.LISTENING || liveState == LiveSessionState.SPEAKING ->
                PlaybackStateCompat.STATE_PLAYING
            liveState == LiveSessionState.ERROR -> PlaybackStateCompat.STATE_ERROR
            state.isPlayingAudio -> PlaybackStateCompat.STATE_PLAYING
            isRecording -> PlaybackStateCompat.STATE_PLAYING
            else -> PlaybackStateCompat.STATE_PAUSED
        }

        val (title, subtitle) = when {
            liveState == LiveSessionState.CONNECTING ->
                "Gemini Live" to "Connecting..."
            liveState == LiveSessionState.LISTENING ->
                "Gemini Live • Listening" to "Speak now • Press wheel Play/Pause to end"
            liveState == LiveSessionState.SPEAKING ->
                "Gemini Live • Speaking" to "Press wheel Play/Pause to stop"
            liveState == LiveSessionState.ERROR ->
                "Gemini Live Error" to (app.liveSession.errorMessage.value ?: "Tap Play to retry")
            state.isPlayingAudio ->
                "Playing Recording" to "Harkenizer audio playback"
            isRecording && state.listeningPaused ->
                "Recording Paused" to "Tap Mic button to stop • Play for Gemini Live"
            isRecording -> {
                val src = app.bleManager.connectedDeviceName.value ?: "Vehicle Mic"
                "Recording ($src)" to "Tap Stop button to finish • Play for Gemini Live"
            }
            else ->
                "Harkenizer" to "Tap Mic to record • Press Play for Gemini Live"
        }

        mediaSession.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
                .build()
        )

        val recordAction = PlaybackStateCompat.CustomAction.Builder(
            AutoMediaCatalog.ACTION_TOGGLE_VEHICLE_RECORDING,
            if (isRecording) "Stop Recording" else "Start Recording",
            if (isRecording) R.drawable.ic_auto_mic_stop else R.drawable.ic_auto_mic_record
        ).build()

        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_STOP or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID or
            PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH

        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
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
        subtitle: String
    ): MediaBrowserCompat.MediaItem {
        val desc = MediaDescriptionCompat.Builder()
            .setMediaId(mediaId)
            .setTitle(title)
            .setSubtitle(subtitle)
            .build()
        return MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_BROWSABLE)
    }

    private fun TranscriptEntity.displayTitle(): String {
        return title?.takeIf { it.isNotBlank() }
            ?: transcript.trim().replace('\n', ' ').take(42).ifBlank { "Recording #$id" }
    }
}
