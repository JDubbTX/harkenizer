package com.harkenizer.app.gemini

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

sealed class VoicePreviewState {
    data object Idle : VoicePreviewState()
    data class Loading(val voiceName: String) : VoicePreviewState()
    data class Playing(val voiceName: String) : VoicePreviewState()
    data class Error(val message: String) : VoicePreviewState()
}

/**
 * Plays a short real sample of each Gemini prebuilt voice (Aoede, Puck, Kore, Charon, Fenrir)
 * over the Gemini Live WebSocket API and caches the 24kHz PCM sample locally so re-playing is instant.
 */
class GeminiVoicePreviewer(context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheDir = File(context.cacheDir, "voice_previews").apply { mkdirs() }

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow<VoicePreviewState>(VoicePreviewState.Idle)
    val state: StateFlow<VoicePreviewState> = _state.asStateFlow()

    private var activeWebSocket: WebSocket? = null
    private var activeTrack: AudioTrack? = null
    private var playbackJob: Job? = null

    fun previewVoice(voiceName: String, apiKey: String, liveModel: String) {
        stop()

        val cacheFile = File(cacheDir, "${voiceName.lowercase()}.pcm")
        if (cacheFile.exists() && cacheFile.length() > 4000L) {
            playCachedPcm(voiceName, cacheFile)
            return
        }

        if (apiKey.isBlank()) {
            _state.value = VoicePreviewState.Error("Save your Gemini API key above to preview voices.")
            return
        }

        _state.value = VoicePreviewState.Loading(voiceName)
        val cleanModel = if (liveModel.startsWith("models/")) liveModel else "models/$liveModel"
        val wsUrl =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        val request = Request.Builder().url(wsUrl).build()

        val pcmAccumulator = ByteArrayOutputStream()
        val track = createAudioTrack()
        activeTrack = track

        activeWebSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                val setup = JSONObject().apply {
                    put(
                        "setup",
                        JSONObject().apply {
                            put("model", cleanModel)
                            put(
                                "generationConfig",
                                JSONObject().apply {
                                    put("responseModalities", JSONArray().put("AUDIO"))
                                    put(
                                        "speechConfig",
                                        JSONObject().apply {
                                            put(
                                                "voiceConfig",
                                                JSONObject().apply {
                                                    put(
                                                        "prebuiltVoiceConfig",
                                                        JSONObject().put("voiceName", voiceName)
                                                    )
                                                }
                                            )
                                        }
                                    )
                                }
                            )
                        }
                    )
                }
                ws.send(setup.toString())
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleMessage(ws, text, voiceName, cacheFile, pcmAccumulator, track)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                handleMessage(ws, bytes.utf8(), voiceName, cacheFile, pcmAccumulator, track)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (activeWebSocket !== ws) return
                Log.e(TAG, "Voice preview failed for $voiceName", t)
                releaseAudioTrack(track)
                activeWebSocket = null
                _state.value = VoicePreviewState.Error("Preview failed: ${t.message ?: "connection error"}")
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (activeWebSocket !== ws) return
                activeWebSocket = null
            }
        })
    }

    private fun handleMessage(
        ws: WebSocket,
        raw: String,
        voiceName: String,
        cacheFile: File,
        accumulator: ByteArrayOutputStream,
        track: AudioTrack
    ) {
        if (activeWebSocket !== ws) return
        try {
            val root = JSONObject(raw)
            if (root.has("setupComplete")) {
                val prompt = JSONObject().apply {
                    put(
                        "clientContent",
                        JSONObject().apply {
                            put(
                                "turns",
                                JSONArray().put(
                                    JSONObject().apply {
                                        put("role", "user")
                                        put(
                                            "parts",
                                            JSONArray().put(
                                                JSONObject().put(
                                                    "text",
                                                    "Say ONLY this exact sentence warmly and naturally: Hi, I'm $voiceName, your Harkenizer voice assistant. Press your pendant button anytime you want to talk!"
                                                )
                                            )
                                        )
                                    }
                                )
                            )
                            put("turnComplete", true)
                        }
                    )
                }
                ws.send(prompt.toString())
                return
            }

            val serverContent = root.optJSONObject("serverContent") ?: return
            val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val inlineData = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                    val mime = inlineData.optString("mimeType")
                    val b64 = inlineData.optString("data")
                    if (mime.startsWith("audio/pcm") && b64.isNotEmpty()) {
                        val pcm = Base64.decode(b64, Base64.DEFAULT)
                        accumulator.write(pcm)
                        if (_state.value !is VoicePreviewState.Playing) {
                            _state.value = VoicePreviewState.Playing(voiceName)
                        }
                        try {
                            track.write(pcm, 0, pcm.size)
                        } catch (_: Exception) {
                        }
                    }
                }
            }

            if (serverContent.optBoolean("turnComplete", false)) {
                val allBytes = accumulator.toByteArray()
                if (allBytes.size > 4000) {
                    try {
                        cacheFile.writeBytes(allBytes)
                    } catch (_: Exception) {
                    }
                }
                activeWebSocket = null
                ws.close(1000, "Preview complete")
                // Give AudioTrack a brief moment to finish draining the last buffer
                playbackJob = scope.launch {
                    kotlinx.coroutines.delay(500L)
                    releaseAudioTrack(track)
                    if (_state.value is VoicePreviewState.Playing || _state.value is VoicePreviewState.Loading) {
                        _state.value = VoicePreviewState.Idle
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing voice preview message", e)
        }
    }

    private fun playCachedPcm(voiceName: String, file: File) {
        _state.value = VoicePreviewState.Playing(voiceName)
        playbackJob = scope.launch {
            val track = createAudioTrack()
            activeTrack = track
            try {
                val bytes = file.readBytes()
                val chunkSize = 4800
                var offset = 0
                while (isActive && offset < bytes.size) {
                    val len = (bytes.size - offset).coerceAtMost(chunkSize)
                    track.write(bytes, offset, len)
                    offset += len
                }
                kotlinx.coroutines.delay(250L)
            } catch (e: Exception) {
                Log.w(TAG, "Cached voice playback error: ${e.message}")
            } finally {
                releaseAudioTrack(track)
                if (_state.value is VoicePreviewState.Playing) {
                    _state.value = VoicePreviewState.Idle
                }
            }
        }
    }

    fun stop() {
        playbackJob?.cancel()
        playbackJob = null
        try {
            activeWebSocket?.close(1000, "Cancelled")
        } catch (_: Exception) {
        }
        activeWebSocket = null
        activeTrack?.let { releaseAudioTrack(it) }
        activeTrack = null
        if (_state.value !is VoicePreviewState.Idle) {
            _state.value = VoicePreviewState.Idle
        }
    }

    private fun createAudioTrack(): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUTPUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .apply { play() }
    }

    private fun releaseAudioTrack(track: AudioTrack) {
        try {
            track.stop()
            track.release()
        } catch (_: Exception) {
        }
        if (activeTrack === track) {
            activeTrack = null
        }
    }

    companion object {
        private const val TAG = "GeminiVoicePreviewer"
        private const val OUTPUT_SAMPLE_RATE = 24000
    }
}
