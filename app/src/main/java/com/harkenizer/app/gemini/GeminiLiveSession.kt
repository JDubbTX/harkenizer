package com.harkenizer.app.gemini

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import android.util.Log
import com.harkenizer.app.ble.OmiAudioDecoder
import com.harkenizer.app.ble.OmiProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.sqrt

enum class LiveSessionState {
    IDLE,
    CONNECTING,
    LISTENING,
    SPEAKING,
    ERROR
}

data class LiveChatTurn(
    val isUser: Boolean,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class LiveSessionStopResult(
    val transcript: String,
    val inputAudioSeconds: Double,
    val outputAudioSeconds: Double
)

/**
 * Manages a real-time 2-way voice conversation with Google Gemini via the Gemini Live WebSocket API
 * (BidiGenerateContent). Accepts 16kHz PCM audio from the Omi pendant (or optional phone mic with
 * hardware Acoustic Echo Cancellation) and streams 24kHz PCM voice replies straight to the phone
 * speaker or Bluetooth earbuds, with adaptive speaker-echo protection so Gemini doesn't interrupt itself.
 */
class GeminiLiveSession(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(LiveSessionState.IDLE)
    val state: StateFlow<LiveSessionState> = _state.asStateFlow()

    private val _turns = MutableStateFlow<List<LiveChatTurn>>(emptyList())
    val turns: StateFlow<List<LiveChatTurn>> = _turns.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private var webSocket: WebSocket? = null
    @Volatile
    private var setupComplete = false
    @Volatile
    private var usePhoneMic = false
    @Volatile
    private var echoGateActive = false

    private val audioTrackLock = Any()
    private var audioTrack: AudioTrack? = null
    private var playbackChannel: Channel<ByteArray>? = null
    private var playbackJob: Job? = null

    private var phoneAudioRecord: AudioRecord? = null
    private var phoneMicJob: Job? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var previousAudioMode: Int? = null

    private val pcmInputAccumulator = ByteArrayOutputStream(4096)
    private val pcmLock = Any()

    private var currentUserTranscript = StringBuilder()
    private var currentModelTranscript = StringBuilder()
    private val inputBytesCounter = AtomicLong(0L)
    private val outputBytesCounter = AtomicLong(0L)
    private var loggedFirstChunk = false
    private var toolsJson: JSONArray? = null
    private var toolExecutor: (suspend (String, JSONObject) -> JSONObject)? = null

    // Adaptive echo-gate state (protects pendant mic when playing through phone loudspeaker without earbuds)
    @Volatile
    private var estimatedPlaybackEndMs: Long = 0L
    @Volatile
    private var recentOutputRms: Float = 0f
    private var loudBargeInStreak: Int = 0
    private val silenceChunk = ByteArray(INPUT_CHUNK_BYTES)

    fun isActive(): Boolean {
        return _state.value == LiveSessionState.CONNECTING ||
            _state.value == LiveSessionState.LISTENING ||
            _state.value == LiveSessionState.SPEAKING
    }

    fun start(
        apiKey: String,
        model: String,
        voiceName: String,
        systemInstruction: String,
        usePendantMic: Boolean,
        tools: JSONArray? = null,
        onExecuteTool: (suspend (name: String, args: JSONObject) -> JSONObject)? = null
    ) {
        if (apiKey.isBlank()) {
            _errorMessage.value = "Add your Gemini API key in Settings to start a live voice conversation."
            _state.value = LiveSessionState.ERROR
            return
        }

        stop(playEndTone = false)

        toolsJson = tools
        toolExecutor = onExecuteTool

        _errorMessage.value = null
        _turns.value = emptyList()
        currentUserTranscript.clear()
        currentModelTranscript.clear()
        inputBytesCounter.set(0L)
        outputBytesCounter.set(0L)
        loggedFirstChunk = false
        estimatedPlaybackEndMs = 0L
        recentOutputRms = 0f
        loudBargeInStreak = 0
        setupComplete = false
        usePhoneMic = !usePendantMic
        val headphonesOn = areHeadphonesConnected()
        // Only enable speaker-echo gating when using the pendant mic on the phone's loudspeaker
        echoGateActive = usePendantMic && !headphonesOn
        Log.i(TAG, "Starting Gemini Live (usePendantMic=$usePendantMic, headphones=$headphonesOn, echoGate=$echoGateActive)")

        _state.value = LiveSessionState.CONNECTING

        playTone(ToneGenerator.TONE_PROP_BEEP)
        initAudioPlayback()

        val wsUrl =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        val request = Request.Builder().url(wsUrl).build()

        val cleanModel = if (model.startsWith("models/")) model else "models/$model"

        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                Log.i(TAG, "Gemini Live WebSocket opened; sending setup for $cleanModel")
                val setupJson = buildSetupJson(
                    model = cleanModel,
                    voiceName = voiceName,
                    systemInstruction = systemInstruction,
                    echoGuarded = echoGateActive
                )
                ws.send(setupJson)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleServerJson(text)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                handleServerJson(bytes.utf8())
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                Log.i(TAG, "Gemini Live WebSocket closing: code=$code reason=$reason")
                ws.close(1000, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                Log.i(TAG, "Gemini Live WebSocket closed: code=$code reason=$reason")
                if (_state.value != LiveSessionState.IDLE) {
                    cleanupResources()
                    if (code != 1000 && reason.isNotBlank()) {
                        _errorMessage.value = "Session ended: $reason"
                        _state.value = LiveSessionState.ERROR
                    } else {
                        _state.value = LiveSessionState.IDLE
                    }
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                val httpInfo = response?.let { " (HTTP ${it.code})" }.orEmpty()
                Log.e(TAG, "Gemini Live WebSocket failure$httpInfo: ${t.message}", t)
                cleanupResources()
                _errorMessage.value = "${t.message ?: "Connection failed"}$httpInfo"
                _state.value = LiveSessionState.ERROR
            }
        })
    }

    /**
     * Feed decoded 16kHz 16-bit mono PCM from the Omi pendant into the active Gemini Live session.
     */
    fun feedPendantPcm(samples: ShortArray) {
        if (!setupComplete || usePhoneMic || !isActive() || samples.isEmpty()) return
        val bytes = OmiAudioDecoder.pcm16ToLittleEndianBytes(samples)
        enqueueOutgoingPcmBytes(bytes)
    }

    private fun enqueueOutgoingPcmBytes(pcmBytes: ByteArray) {
        var chunkToSend: ByteArray? = null
        synchronized(pcmLock) {
            pcmInputAccumulator.write(pcmBytes)
            // Send ~100ms chunks (16000 Hz * 2 bytes/sample * 0.1s = 3200 bytes)
            if (pcmInputAccumulator.size() >= INPUT_CHUNK_BYTES) {
                chunkToSend = pcmInputAccumulator.toByteArray()
                pcmInputAccumulator.reset()
            }
        }
        chunkToSend?.let { rawChunk ->
            val gatedChunk = applySpeakerEchoGateIfNeeded(rawChunk)
            sendAudioChunk(gatedChunk)
        }
    }

    /**
     * When using the Omi pendant mic next to the phone's loudspeaker (no earbuds),
     * suppresses Gemini's own echoed loudspeaker voice so Gemini doesn't barge-in on itself.
     * If a human speaks loudly/clearly near the pendant (above the echo floor for ~200ms),
     * lets the voice through immediately to trigger barge-in interruption!
     */
    private fun applySpeakerEchoGateIfNeeded(chunk: ByteArray): ByteArray {
        if (!echoGateActive) return chunk
        val now = System.currentTimeMillis()
        val speakerActive = now < estimatedPlaybackEndMs + ECHO_TAIL_MS
        if (!speakerActive) {
            loudBargeInStreak = 0
            return chunk
        }

        val inputRms = computePcm16BytesRms(chunk)
        // Human speaking close to the pendant is significantly stronger than phone speaker spill
        val bargeInThreshold = max(0.24f, recentOutputRms * 1.45f)
        return if (inputRms >= bargeInThreshold) {
            loudBargeInStreak++
            if (loudBargeInStreak >= 2) {
                // Deliberate human barge-in detected -> flush local speaker immediately & forward speech
                Log.i(TAG, "Local human barge-in detected (rms=%.2f >= %.2f)".format(inputRms, bargeInThreshold))
                flushAudioPlayback()
                chunk
            } else {
                silenceChunk
            }
        } else {
            loudBargeInStreak = 0
            silenceChunk
        }
    }

    private fun sendAudioChunk(pcm16kBytes: ByteArray) {
        val ws = webSocket ?: return
        inputBytesCounter.addAndGet(pcm16kBytes.size.toLong())
        val b64 = Base64.encodeToString(pcm16kBytes, Base64.NO_WRAP)
        val json = JSONObject().apply {
            put(
                "realtimeInput",
                JSONObject().apply {
                    put(
                        "audio",
                        JSONObject().apply {
                            put("mimeType", "audio/pcm;rate=16000")
                            put("data", b64)
                        }
                    )
                }
            )
        }
        val sent = ws.send(json.toString())
        if (!loggedFirstChunk) {
            loggedFirstChunk = true
            Log.i(TAG, "First audio chunk sent (${pcm16kBytes.size} bytes, queued=$sent, usePhoneMic=$usePhoneMic)")
        }
    }

    fun stop(playEndTone: Boolean = true): LiveSessionStopResult {
        val wasActive = isActive()
        setupComplete = false
        try {
            webSocket?.close(1000, "User ended session")
        } catch (_: Exception) {
        }
        webSocket = null
        cleanupResources()
        _state.value = LiveSessionState.IDLE
        if (wasActive && playEndTone) {
            playTone(ToneGenerator.TONE_PROP_NACK)
        }
        // Input is 16kHz 16-bit mono (32,000 bytes/sec); output is 24kHz 16-bit mono (48,000 bytes/sec)
        val inSec = inputBytesCounter.getAndSet(0L) / 32_000.0
        val outSec = outputBytesCounter.getAndSet(0L) / 48_000.0
        return LiveSessionStopResult(
            transcript = buildConversationTranscript(),
            inputAudioSeconds = inSec,
            outputAudioSeconds = outSec
        )
    }

    private fun buildConversationTranscript(): String {
        val list = _turns.value
        if (list.isEmpty()) return ""
        return list.joinToString("\n") { turn ->
            val speaker = if (turn.isUser) "You" else "Gemini"
            "$speaker: ${turn.text}"
        }
    }

    private fun buildSetupJson(
        model: String,
        voiceName: String,
        systemInstruction: String,
        echoGuarded: Boolean
    ): String {
        val startSensitivity = if (echoGuarded) "START_SENSITIVITY_LOW" else "START_SENSITIVITY_HIGH"
        return JSONObject().apply {
            put(
                "setup",
                JSONObject().apply {
                    put("model", model)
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
                    put(
                        "systemInstruction",
                        JSONObject().apply {
                            put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", systemInstruction))
                            )
                        }
                    )
                    put(
                        "realtimeInputConfig",
                        JSONObject().apply {
                            put(
                                "automaticActivityDetection",
                                JSONObject().apply {
                                    put("disabled", false)
                                    put("startOfSpeechSensitivity", startSensitivity)
                                    put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                                    put("prefixPaddingMs", 200)
                                    put("silenceDurationMs", 700)
                                }
                            )
                            put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS")
                        }
                    )
                    put("inputAudioTranscription", JSONObject())
                    put("outputAudioTranscription", JSONObject())
                    toolsJson?.let { put("tools", it) }
                }
            )
        }.toString()
    }

    private fun handleServerJson(raw: String) {
        try {
            val root = JSONObject(raw)

            if (root.has("setupComplete")) {
                Log.i(TAG, "Gemini Live setupComplete received — ready for 2-way voice!")
                setupComplete = true
                _state.value = LiveSessionState.LISTENING
                if (usePhoneMic) {
                    startPhoneMicCapture()
                }
                return
            }

            // Handle live on-the-fly tool calls (e.g. searching/reading recorded conversations)
            root.optJSONObject("toolCall")?.let { toolCall ->
                handleToolCall(toolCall)
                return
            }

            val serverContent = root.optJSONObject("serverContent")
            if (serverContent == null) {
                if (raw.length > 4) {
                    Log.d(TAG, "Server event: ${raw.take(200)}")
                }
                return
            }

            // Handle barge-in interruption immediately
            if (serverContent.optBoolean("interrupted", false)) {
                Log.i(TAG, "Barge-in detected by Gemini: flushing audio playback buffer")
                flushAudioPlayback()
                _state.value = LiveSessionState.LISTENING
            }

            // Live input transcription (what the user said)
            serverContent.optJSONObject("inputTranscription")?.optString("text")?.let { text ->
                if (text.isNotEmpty()) {
                    Log.d(TAG, "User heard: $text")
                    currentUserTranscript.append(text)
                    upsertLiveTurn(isUser = true, text = currentUserTranscript.toString().trim())
                }
            }

            // Live output transcription (what Gemini spoke)
            serverContent.optJSONObject("outputTranscription")?.optString("text")?.let { text ->
                if (text.isNotEmpty()) {
                    Log.d(TAG, "Gemini spoke: $text")
                    currentModelTranscript.append(text)
                    upsertLiveTurn(isUser = false, text = currentModelTranscript.toString().trim())
                }
            }

            // Native audio output chunks (24kHz 16-bit PCM)
            val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val inlineData = part.optJSONObject("inlineData")
                    if (inlineData != null) {
                        val mime = inlineData.optString("mimeType")
                        val b64 = inlineData.optString("data")
                        if (mime.startsWith("audio/pcm") && b64.isNotEmpty()) {
                            val pcmBytes = Base64.decode(b64, Base64.DEFAULT)
                            outputBytesCounter.addAndGet(pcmBytes.size.toLong())
                            // Track exact estimated speaker playback window (24kHz * 2 bytes = 48 bytes/ms)
                            val chunkMs = (pcmBytes.size / 48L).coerceAtLeast(10L)
                            val now = System.currentTimeMillis()
                            estimatedPlaybackEndMs = max(estimatedPlaybackEndMs, now) + chunkMs
                            recentOutputRms = computePcm16BytesRms(pcmBytes)
                            _state.value = LiveSessionState.SPEAKING
                            playbackChannel?.trySend(pcmBytes)
                        }
                    }
                    val partText = part.optString("text")
                    if (partText.isNotBlank() && currentModelTranscript.isEmpty()) {
                        upsertLiveTurn(isUser = false, text = partText.trim())
                    }
                }
            }

            if (serverContent.optBoolean("turnComplete", false)) {
                currentUserTranscript.clear()
                currentModelTranscript.clear()
                if (_state.value != LiveSessionState.IDLE) {
                    _state.value = LiveSessionState.LISTENING
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing Gemini Live message", e)
        }
    }

    private fun handleToolCall(toolCall: JSONObject) {
        val functionCalls = toolCall.optJSONArray("functionCalls") ?: return
        val executor = toolExecutor ?: return
        val ws = webSocket ?: return

        scope.launch {
            val responsesArray = JSONArray()
            for (i in 0 until functionCalls.length()) {
                val fc = functionCalls.optJSONObject(i) ?: continue
                val callId = fc.optString("id")
                val name = fc.optString("name")
                val args = fc.optJSONObject("args") ?: JSONObject()

                Log.i(TAG, "Gemini Live requested tool '$name' (id=$callId) args=$args")
                val resultObj = try {
                    executor(name, args)
                } catch (e: Exception) {
                    Log.e(TAG, "Tool '$name' failed", e)
                    JSONObject().put("error", e.message ?: "Tool error")
                }

                responsesArray.put(
                    JSONObject().apply {
                        put("id", callId)
                        put("name", name)
                        put("response", resultObj)
                    }
                )
            }

            val payload = JSONObject().put(
                "toolResponse",
                JSONObject().put("functionResponses", responsesArray)
            )
            val sent = ws.send(payload.toString())
            Log.i(TAG, "Sent toolResponse for ${responsesArray.length()} call(s) (queued=$sent)")
        }
    }

    private fun upsertLiveTurn(isUser: Boolean, text: String) {
        if (text.isBlank()) return
        val current = _turns.value.toMutableList()
        if (current.isNotEmpty() && current.last().isUser == isUser) {
            current[current.lastIndex] = current.last().copy(text = text)
        } else {
            current.add(LiveChatTurn(isUser = isUser, text = text))
        }
        _turns.value = current
    }

    private fun areHeadphonesConnected(): Boolean {
        return try {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { dev ->
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    dev.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun initAudioPlayback() {
        if (usePhoneMic) {
            try {
                previousAudioMode = audioManager.mode
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            } catch (_: Exception) {
            }
        }

        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        val usage = if (usePhoneMic) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
            AudioAttributes.USAGE_MEDIA
        }

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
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

        synchronized(audioTrackLock) {
            track.play()
            audioTrack = track
        }

        val channel = Channel<ByteArray>(capacity = 256)
        playbackChannel = channel
        playbackJob = scope.launch {
            for (chunk in channel) {
                synchronized(audioTrackLock) {
                    val t = audioTrack ?: return@synchronized
                    try {
                        if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                            t.write(chunk, 0, chunk.size)
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "AudioTrack write error: ${e.message}")
                    }
                }
            }
        }
    }

    private fun flushAudioPlayback() {
        estimatedPlaybackEndMs = 0L
        recentOutputRms = 0f
        while (playbackChannel?.tryReceive()?.isSuccess == true) {
            // Drain queued audio
        }
        synchronized(audioTrackLock) {
            val t = audioTrack ?: return
            try {
                t.pause()
                t.flush()
                t.play()
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startPhoneMicCapture() {
        stopPhoneMicCapture()
        try {
            val minBuf = AudioRecord.getMinBufferSize(
                OmiProtocol.TARGET_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(INPUT_CHUNK_BYTES * 2)

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                OmiProtocol.TARGET_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )

            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply {
                    enabled = true
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(recorder.audioSessionId)?.apply {
                    enabled = true
                }
            }

            recorder.startRecording()
            phoneAudioRecord = recorder
            phoneMicJob = scope.launch {
                val buf = ByteArray(INPUT_CHUNK_BYTES)
                while (isActive && setupComplete) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        sendAudioChunk(if (read == buf.size) buf else buf.copyOf(read))
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start phone mic capture", e)
            _errorMessage.value = "Phone microphone error: ${e.message}"
        }
    }

    private fun stopPhoneMicCapture() {
        phoneMicJob?.cancel()
        phoneMicJob = null
        try {
            echoCanceler?.release()
        } catch (_: Exception) {
        }
        echoCanceler = null
        try {
            noiseSuppressor?.release()
        } catch (_: Exception) {
        }
        noiseSuppressor = null
        try {
            phoneAudioRecord?.stop()
            phoneAudioRecord?.release()
        } catch (_: Exception) {
        }
        phoneAudioRecord = null
    }

    private fun cleanupResources() {
        stopPhoneMicCapture()
        playbackJob?.cancel()
        playbackJob = null
        playbackChannel?.close()
        playbackChannel = null
        synchronized(audioTrackLock) {
            try {
                audioTrack?.stop()
                audioTrack?.release()
            } catch (_: Exception) {
            }
            audioTrack = null
        }
        previousAudioMode?.let { mode ->
            try {
                audioManager.mode = mode
            } catch (_: Exception) {
            }
            previousAudioMode = null
        }
        estimatedPlaybackEndMs = 0L
        recentOutputRms = 0f
        loudBargeInStreak = 0
        synchronized(pcmLock) {
            pcmInputAccumulator.reset()
        }
    }

    private fun computePcm16BytesRms(bytes: ByteArray): Float {
        val sampleCount = bytes.size / 2
        if (sampleCount <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort() / 32768.0
            sumSq += sample * sample
        }
        return sqrt(sumSq / sampleCount).toFloat().coerceIn(0f, 1f)
    }

    private fun playTone(toneType: Int) {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tg.startTone(toneType, 140)
            scope.launch {
                kotlinx.coroutines.delay(220)
                tg.release()
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "GeminiLiveSession"
        private const val OUTPUT_SAMPLE_RATE = 24000
        private const val INPUT_CHUNK_BYTES = 3200 // 100ms @ 16kHz 16-bit mono
        private const val ECHO_TAIL_MS = 450L
    }
}
