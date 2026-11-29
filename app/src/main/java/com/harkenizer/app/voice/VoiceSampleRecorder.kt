package com.harkenizer.app.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.harkenizer.app.ble.BleConnectionState
import com.harkenizer.app.ble.OmiBleManager
import com.harkenizer.app.ble.OmiProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.sqrt

sealed class VoiceRecorderState {
    data object Idle : VoiceRecorderState()
    data class Recording(
        val elapsedSec: Float,
        val maxSec: Int,
        val level: Float,
        val usingPendant: Boolean
    ) : VoiceRecorderState()
    data class Recorded(
        val tempFilePath: String,
        val durationSeconds: Int
    ) : VoiceRecorderState()
    data class Error(val message: String) : VoiceRecorderState()
}

/**
 * Records a short (up to 10s) 16kHz 16-bit mono .wav voice sample for enrolling or re-recording
 * a person's Voice Profile, supporting either the phone microphone or the connected Omi pendant.
 */
class VoiceSampleRecorder(
    private val context: Context,
    private val bleManager: OmiBleManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<VoiceRecorderState>(VoiceRecorderState.Idle)
    val state: StateFlow<VoiceRecorderState> = _state.asStateFlow()

    private var recordJob: Job? = null
    private val samplesBuffer = mutableListOf<Short>()
    private val bufferLock = Any()

    @Volatile
    private var stopRequested = false

    fun startRecording(usePendant: Boolean, maxSeconds: Int = DEFAULT_MAX_SECONDS) {
        cancelRecording()
        stopRequested = false
        synchronized(bufferLock) { samplesBuffer.clear() }

        val canUsePendant = usePendant &&
            (bleManager.connectionState.value == BleConnectionState.STREAMING ||
                bleManager.connectionState.value == BleConnectionState.CONNECTED)

        if (usePendant && !canUsePendant) {
            _state.value = VoiceRecorderState.Error("Omi pendant is not streaming. Switch to Phone Mic or connect your pendant.")
            return
        }

        _state.value = VoiceRecorderState.Recording(
            elapsedSec = 0f,
            maxSec = maxSeconds,
            level = 0f,
            usingPendant = canUsePendant
        )

        recordJob = if (canUsePendant) {
            recordFromPendant(maxSeconds)
        } else {
            recordFromPhoneMic(maxSeconds)
        }
    }

    fun stopAndFinalize() {
        stopRequested = true
    }

    fun cancelRecording() {
        stopRequested = true
        recordJob?.cancel()
        recordJob = null
        synchronized(bufferLock) { samplesBuffer.clear() }
        val prev = _state.value
        if (prev is VoiceRecorderState.Recorded) {
            runCatching { File(prev.tempFilePath).delete() }
        }
        _state.value = VoiceRecorderState.Idle
    }

    fun resetToIdle(deleteTemp: Boolean = false) {
        val prev = _state.value
        if (deleteTemp && prev is VoiceRecorderState.Recorded) {
            runCatching { File(prev.tempFilePath).delete() }
        }
        _state.value = VoiceRecorderState.Idle
    }

    private fun recordFromPendant(maxSeconds: Int): Job = scope.launch {
        val maxSamples = maxSeconds * SAMPLE_RATE
        val startMs = System.currentTimeMillis()
        try {
            bleManager.pcmAudioFlow.collect { chunk ->
                if (!isActive || stopRequested) {
                    throw StopCaptureSignal()
                }
                val totalCount: Int
                synchronized(bufferLock) {
                    for (s in chunk) {
                        if (samplesBuffer.size < maxSamples) samplesBuffer.add(s)
                    }
                    totalCount = samplesBuffer.size
                }
                val elapsed = totalCount.toFloat() / SAMPLE_RATE.toFloat()
                _state.value = VoiceRecorderState.Recording(
                    elapsedSec = elapsed.coerceAtMost(maxSeconds.toFloat()),
                    maxSec = maxSeconds,
                    level = computeRmsLevel(chunk),
                    usingPendant = true
                )
                if (totalCount >= maxSamples || System.currentTimeMillis() - startMs > (maxSeconds + 2) * 1000L) {
                    throw StopCaptureSignal()
                }
            }
        } catch (_: StopCaptureSignal) {
            finalizeBuffer()
        } catch (e: Exception) {
            if (isActive && !stopRequested) {
                Log.e(TAG, "Pendant voice sample capture failed", e)
                _state.value = VoiceRecorderState.Error(e.message ?: "Failed capturing audio from pendant")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun recordFromPhoneMic(maxSeconds: Int): Job = scope.launch {
        val maxSamples = maxSeconds * SAMPLE_RATE
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        var audioRecord: AudioRecord? = null
        try {
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                _state.value = VoiceRecorderState.Error("Microphone unavailable. Check mic permission.")
                return@launch
            }
            audioRecord.startRecording()
            val buf = ShortArray(1600) // 100ms chunks
            while (isActive && !stopRequested) {
                val read = audioRecord.read(buf, 0, buf.size)
                if (read > 0) {
                    val totalCount: Int
                    synchronized(bufferLock) {
                        for (i in 0 until read) {
                            if (samplesBuffer.size < maxSamples) samplesBuffer.add(buf[i])
                        }
                        totalCount = samplesBuffer.size
                    }
                    val elapsed = totalCount.toFloat() / SAMPLE_RATE.toFloat()
                    _state.value = VoiceRecorderState.Recording(
                        elapsedSec = elapsed.coerceAtMost(maxSeconds.toFloat()),
                        maxSec = maxSeconds,
                        level = computeRmsLevel(buf, read),
                        usingPendant = false
                    )
                    if (totalCount >= maxSamples) break
                }
            }
            finalizeBuffer()
        } catch (e: Exception) {
            if (isActive && !stopRequested) {
                Log.e(TAG, "Phone mic voice sample capture failed", e)
                _state.value = VoiceRecorderState.Error(e.message ?: "Could not record from microphone")
            }
        } finally {
            runCatching { audioRecord?.stop() }
            runCatching { audioRecord?.release() }
        }
    }

    private fun finalizeBuffer() {
        val pcm: ShortArray = synchronized(bufferLock) {
            val arr = ShortArray(samplesBuffer.size) { samplesBuffer[it] }
            samplesBuffer.clear()
            arr
        }
        if (pcm.size < SAMPLE_RATE) {
            _state.value = VoiceRecorderState.Error("Recording was too short. Please speak for at least 2–3 seconds.")
            return
        }
        try {
            val tempDir = File(context.cacheDir, "voice_samples").apply { mkdirs() }
            val tempFile = File(tempDir, "sample_${System.currentTimeMillis()}.wav")
            val durSec = VoiceAudioUtils.writePcm16ToWav(pcm, tempFile, SAMPLE_RATE)
            _state.value = VoiceRecorderState.Recorded(
                tempFilePath = tempFile.absolutePath,
                durationSeconds = durSec
            )
        } catch (e: Exception) {
            _state.value = VoiceRecorderState.Error(e.message ?: "Failed saving voice sample")
        }
    }

    private fun computeRmsLevel(samples: ShortArray, count: Int = samples.size): Float {
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val v = samples[i].toDouble() / 32768.0
            sumSq += v * v
        }
        return (sqrt(sumSq / count) * 4.5).toFloat().coerceIn(0f, 1f)
    }

    private class StopCaptureSignal : RuntimeException()

    companion object {
        private const val TAG = "VoiceSampleRecorder"
        private const val SAMPLE_RATE = OmiProtocol.TARGET_SAMPLE_RATE
        const val DEFAULT_MAX_SECONDS = 10
    }
}
