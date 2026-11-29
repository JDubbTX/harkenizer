package com.harkenizer.app.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class PlaybackState(
    val activeId: Long? = null,
    val isPlaying: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0
)

/**
 * Plays back saved .wav recordings inside the Recordings & Summaries tab.
 */
class AudioPlayerManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    fun togglePlayPause(id: Long, filePath: String) {
        val current = _playbackState.value
        if (current.activeId == id && mediaPlayer != null) {
            val mp = mediaPlayer ?: return
            if (mp.isPlaying) {
                mp.pause()
                _playbackState.value = current.copy(isPlaying = false, positionMs = mp.currentPosition)
            } else {
                mp.start()
                _playbackState.value = current.copy(isPlaying = true)
                startProgressUpdates()
            }
            return
        }

        stop()

        val file = File(filePath)
        if (!file.exists()) {
            Log.w(TAG, "Audio file not found: $filePath")
            return
        }

        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    _playbackState.value = _playbackState.value.copy(
                        isPlaying = false,
                        positionMs = 0
                    )
                    try {
                        seekTo(0)
                    } catch (_: Exception) {
                    }
                    progressJob?.cancel()
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            _playbackState.value = PlaybackState(
                activeId = id,
                isPlaying = true,
                positionMs = 0,
                durationMs = mp.duration.coerceAtLeast(1)
            )
            startProgressUpdates()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to play recording: $filePath", e)
            stop()
        }
    }

    fun seekTo(id: Long, positionMs: Int) {
        val mp = mediaPlayer ?: return
        if (_playbackState.value.activeId != id) return
        val clamped = positionMs.coerceIn(0, mp.duration.coerceAtLeast(1))
        try {
            mp.seekTo(clamped)
            _playbackState.value = _playbackState.value.copy(positionMs = clamped)
        } catch (_: Exception) {
        }
    }

    fun stop() {
        progressJob?.cancel()
        progressJob = null
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        _playbackState.value = PlaybackState()
    }

    private fun startProgressUpdates() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer ?: break
                if (mp.isPlaying) {
                    _playbackState.value = _playbackState.value.copy(
                        positionMs = mp.currentPosition,
                        durationMs = mp.duration.coerceAtLeast(1)
                    )
                }
                delay(150L)
            }
        }
    }

    companion object {
        private const val TAG = "AudioPlayerManager"
    }
}
