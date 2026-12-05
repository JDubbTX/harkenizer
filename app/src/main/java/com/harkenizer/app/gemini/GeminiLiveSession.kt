package com.harkenizer.app.gemini

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Base64
import android.util.Log
import com.harkenizer.app.ble.OmiAudioDecoder
import com.harkenizer.app.ble.OmiProtocol
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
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

    private val _activeAudioRoute = MutableStateFlow<String?>(null)
    val activeAudioRoute: StateFlow<String?> = _activeAudioRoute.asStateFlow()

    private var webSocket: WebSocket? = null
    @Volatile
    private var setupComplete = false
    @Volatile
    private var usePhoneMic = false
    @Volatile
    private var echoGate = LiveEchoGate.forRoute(
        usePendantMic = false,
        hasWiredHeadphones = false,
        hasBluetoothAudio = false
    )

    private val audioTrackLock = Any()
    private var audioTrack: AudioTrack? = null
    private var playbackChannel: Channel<ByteArray>? = null
    private var playbackJob: Job? = null

    private var phoneAudioRecord: AudioRecord? = null
    private var phoneMicJob: Job? = null
    private var phoneMicStartJob: Job? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var previousAudioMode: Int? = null
    private var previousSpeakerphoneOn: Boolean? = null
    private var activeRoutePlan: LiveAudioRoutePlan? = null
    private var activeFocusRequest: AudioFocusRequest? = null
    private var commDeviceSet = false
    private var legacyScoStarted = false
    private var lastPreferCarAudio = false
    private var commDeviceListener: Any? = null
    private var scoReceiver: BroadcastReceiver? = null
    private var commRouteReadyDeferred: CompletableDeferred<Boolean>? = null

    private val pcmInputAccumulator = ByteArrayOutputStream(4096)
    private val pcmLock = Any()

    private var currentUserTranscript = StringBuilder()
    private var currentModelTranscript = StringBuilder()
    private val inputBytesCounter = AtomicLong(0L)
    private val outputBytesCounter = AtomicLong(0L)
    private val lastVoiceActivityMs = AtomicLong(0L)
    private val lastSessionActivityMs = AtomicLong(0L)
    private var idleWatchdogJob: Job? = null
    private var onIdleTimeoutCallback: (() -> Unit)? = null
    private var loggedFirstChunk = false
    private var toolsJson: JSONArray? = null
    private var toolExecutor: (suspend (String, JSONObject) -> JSONObject)? = null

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
        preferCarAudio: Boolean = false,
        tools: JSONArray? = null,
        onExecuteTool: (suspend (name: String, args: JSONObject) -> JSONObject)? = null,
        onIdleTimeout: (() -> Unit)? = null
    ) {
        if (apiKey.isBlank()) {
            _errorMessage.value = "Add your Gemini API key in Settings to start a live voice conversation."
            _state.value = LiveSessionState.ERROR
            return
        }

        stop(playEndTone = false)

        toolsJson = tools
        toolExecutor = onExecuteTool
        onIdleTimeoutCallback = onIdleTimeout

        _errorMessage.value = null
        _turns.value = emptyList()
        currentUserTranscript.clear()
        currentModelTranscript.clear()
        inputBytesCounter.set(0L)
        outputBytesCounter.set(0L)
        val now = System.currentTimeMillis()
        lastVoiceActivityMs.set(now)
        lastSessionActivityMs.set(now)
        loggedFirstChunk = false
        setupComplete = false
        lastPreferCarAudio = preferCarAudio

        val commDevices = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                audioManager.availableCommunicationDevices.map { it.toSnapshot() }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val outputDevices = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.toSnapshot() }
        }.getOrDefault(emptyList())
        val inputDevices = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).map { it.toSnapshot() }
        }.getOrDefault(emptyList())

        val initialPlan = LiveAudioRoutePlanner.plan(
            preferCarAudio = preferCarAudio,
            requestedPendantMic = usePendantMic,
            communicationDevices = commDevices,
            outputDevices = outputDevices,
            inputDevices = inputDevices
        )
        val plan = activateAudioRouteAndFocus(
            initialPlan = initialPlan,
            preferCarAudio = preferCarAudio,
            inputDevices = inputDevices
        )

        echoGate = LiveEchoGate.forRoute(
            usePendantMic = plan.usePendantMic,
            hasWiredHeadphones = plan.disableEchoGate,
            hasBluetoothAudio = plan.useCarEchoProfile,
            isCarAudio = preferCarAudio
        )
        echoGate.resetPlayback()
        Log.i(
            TAG,
            "Starting Gemini Live (strategy=${plan.strategy}, route=${plan.routeLabel}, preferCarAudio=$preferCarAudio, " +
                "usePendantMic=${plan.usePendantMic}, commId=${plan.communicationDeviceId}, " +
                "outId=${plan.preferredOutputDeviceId}, inId=${plan.preferredInputDeviceId}, " +
                "echoGate=${echoGate.enabled}, tail=${echoGate.echoTailMs}ms)"
        )

        _state.value = LiveSessionState.CONNECTING

        playTone(ToneGenerator.TONE_PROP_BEEP)
        initAudioPlayback(plan)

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
                    echoGuarded = echoGate.enabled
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
            processAndMaybeSendOutgoingChunk(rawChunk)
        }
    }

    /**
     * Applies speaker-echo protection and suppresses sustained dead silence after a 3-second
     * hangover so Gemini Live does not continuously burn $3/M audio tokens when nobody is talking.
     */
    private fun processAndMaybeSendOutgoingChunk(rawChunk: ByteArray) {
        val now = System.currentTimeMillis()
        val inputRms = computePcm16BytesRms(rawChunk)
        val gate = echoGate

        if (gate.enabled) {
            when (gate.evaluateInput(inputRms, now)) {
                LiveEchoGate.GateDecision.PASS -> Unit
                LiveEchoGate.GateDecision.BARGE_IN -> {
                    Log.i(TAG, "Local human barge-in detected (rms=%.2f)".format(inputRms))
                    flushAudioPlayback()
                }
                LiveEchoGate.GateDecision.SUPPRESS -> {
                    if (now - lastVoiceActivityMs.get() <= SUPPRESSED_SILENCE_HANGOVER_MS) {
                        sendAudioChunk(silenceChunk)
                    }
                    return
                }
            }
        }

        if (inputRms >= LIVE_VOICE_RMS_THRESHOLD) {
            lastVoiceActivityMs.set(now)
            lastSessionActivityMs.set(now)
            sendAudioChunk(rawChunk)
        } else if (now - lastVoiceActivityMs.get() <= SILENCE_HANGOVER_MS) {
            sendAudioChunk(rawChunk)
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
        val endToneStream = if (lastPreferCarAudio) {
            AudioManager.STREAM_MUSIC
        } else {
            AudioManager.STREAM_NOTIFICATION
        }
        setupComplete = false
        try {
            webSocket?.close(1000, "User ended session")
        } catch (_: Exception) {
        }
        webSocket = null
        cleanupResources()
        _state.value = LiveSessionState.IDLE
        if (wasActive && playEndTone) {
            playTone(ToneGenerator.TONE_PROP_NACK, streamOverride = endToneStream)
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
                val now = System.currentTimeMillis()
                lastVoiceActivityMs.set(now)
                lastSessionActivityMs.set(now)
                startIdleWatchdog()
                _state.value = LiveSessionState.LISTENING
                if (usePhoneMic) {
                    phoneMicStartJob?.cancel()
                    phoneMicStartJob = scope.launch {
                        val deferred = commRouteReadyDeferred
                        if (deferred != null && !deferred.isCompleted) {
                            withTimeoutOrNull(COMM_ROUTE_WAIT_TIMEOUT_MS) {
                                deferred.await()
                            }
                        }
                        if (!setupComplete || !isActive() || !usePhoneMic) return@launch

                        val plan = activeRoutePlan
                        if (plan?.strategy == LiveRouteStrategy.BLUETOOTH_COMMUNICATION) {
                            if (isBluetoothCommunicationRouteActive()) {
                                Log.i(TAG, "Confirmed active Bluetooth communication route")
                                ensureActiveTrackRoutedToBluetooth()
                            } else if (lastPreferCarAudio || hasBluetoothA2dpOutput()) {
                                Log.w(
                                    TAG,
                                    "Bluetooth communication route did not activate within ${COMM_ROUTE_WAIT_TIMEOUT_MS}ms; falling back to media audio"
                                )
                                fallbackToCarMediaRoute()
                            }
                        }

                        if (setupComplete && isActive() && usePhoneMic) {
                            startPhoneMicCapture()
                        }
                    }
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
                            echoGate.recordPlaybackChunk(
                                durationMs = chunkMs,
                                rms = computePcm16BytesRms(pcmBytes),
                                nowMs = System.currentTimeMillis()
                            )
                            lastSessionActivityMs.set(System.currentTimeMillis())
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
        lastSessionActivityMs.set(System.currentTimeMillis())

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

    private fun AudioDeviceInfo.toSnapshot(): AudioDeviceSnapshot {
        val addr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { address }.getOrDefault("")
        } else {
            ""
        }
        return AudioDeviceSnapshot(
            id = id,
            type = type,
            name = productName?.toString()?.trim().orEmpty(),
            address = addr
        )
    }

    @Suppress("DEPRECATION")
    private fun activateAudioRouteAndFocus(
        initialPlan: LiveAudioRoutePlan,
        preferCarAudio: Boolean,
        inputDevices: List<AudioDeviceSnapshot>
    ): LiveAudioRoutePlan {
        var resolvedPlan = initialPlan

        // Request AudioFocus FIRST so Android 15/16 AudioService grants communication mode/device ownership.
        requestLiveAudioFocus(resolvedPlan)

        if (resolvedPlan.useCommunicationMode) {
            try {
                if (previousAudioMode == null) {
                    previousAudioMode = audioManager.mode
                }
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            } catch (e: Exception) {
                Log.w(TAG, "Unable to enter MODE_IN_COMMUNICATION: ${e.message}")
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val target = findLiveCommunicationDeviceApi31(resolvedPlan)
                if (target != null) {
                    val ready = CompletableDeferred<Boolean>()
                    commRouteReadyDeferred = ready
                    registerCommDeviceListenerApi31(target, ready)
                    val ok = runCatching { audioManager.setCommunicationDevice(target) }
                        .onFailure { Log.w(TAG, "setCommunicationDevice failed: ${it.message}") }
                        .getOrDefault(false)
                    commDeviceSet = ok
                    if (ok) {
                        val currentComm = runCatching { audioManager.communicationDevice }.getOrNull()
                        if (currentComm != null && (currentComm.id == target.id || currentComm.type == target.type)) {
                            ready.complete(true)
                        }
                    } else {
                        unregisterCommDeviceListenerApi31()
                        commRouteReadyDeferred = null
                        if (resolvedPlan.strategy == LiveRouteStrategy.BLUETOOTH_COMMUNICATION &&
                            (preferCarAudio || hasBluetoothA2dpOutput())
                        ) {
                            resolvedPlan = downgradeToCarMediaPlan(preferCarAudio, inputDevices)
                        }
                    }
                } else if (resolvedPlan.strategy == LiveRouteStrategy.BLUETOOTH_COMMUNICATION &&
                    (preferCarAudio || hasBluetoothA2dpOutput())
                ) {
                    resolvedPlan = downgradeToCarMediaPlan(preferCarAudio, inputDevices)
                }
            } else {
                if (resolvedPlan.needsLegacyBluetoothSco) {
                    val ready = CompletableDeferred<Boolean>()
                    commRouteReadyDeferred = ready
                    registerLegacyScoReceiver(ready)
                    val scoRequested = runCatching {
                        audioManager.startBluetoothSco()
                        audioManager.isBluetoothScoOn = true
                        legacyScoStarted = true
                        true
                    }.onFailure {
                        Log.w(TAG, "Legacy startBluetoothSco failed: ${it.message}")
                    }.getOrDefault(false)
                    if (!scoRequested) {
                        unregisterLegacyScoReceiver()
                        commRouteReadyDeferred = null
                        if (resolvedPlan.strategy == LiveRouteStrategy.BLUETOOTH_COMMUNICATION &&
                            (preferCarAudio || hasBluetoothA2dpOutput())
                        ) {
                            resolvedPlan = downgradeToCarMediaPlan(preferCarAudio, inputDevices)
                        }
                    } else if (audioManager.isBluetoothScoOn) {
                        ready.complete(true)
                    }
                } else if (resolvedPlan.useLegacySpeakerphone) {
                    runCatching {
                        if (previousSpeakerphoneOn == null) {
                            previousSpeakerphoneOn = audioManager.isSpeakerphoneOn
                        }
                        audioManager.isSpeakerphoneOn = true
                    }
                }
            }
        }

        activeRoutePlan = resolvedPlan
        usePhoneMic = !resolvedPlan.usePendantMic
        _activeAudioRoute.value = resolvedPlan.routeLabel
        return resolvedPlan
    }

    private fun downgradeToCarMediaPlan(
        preferCarAudio: Boolean,
        inputDevices: List<AudioDeviceSnapshot>
    ): LiveAudioRoutePlan {
        abandonAudioFocus()
        restoreAudioModeAndSpeakerphone()
        val label = if (preferCarAudio) "Car Media Audio" else "Bluetooth Media Audio"
        val fallback = LiveAudioRoutePlanner.buildCarMediaFallbackPlan(inputDevices, routeLabel = label)
        requestLiveAudioFocus(fallback)
        return fallback
    }

    private fun findLiveCommunicationDeviceApi31(plan: LiveAudioRoutePlan): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val available = runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
        plan.communicationDeviceId?.let { id ->
            available.firstOrNull { it.id == id }?.let { return it }
        }
        val preferredTypes = when (plan.strategy) {
            LiveRouteStrategy.BLUETOOTH_COMMUNICATION -> intArrayOf(
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_HEADSET
            )
            LiveRouteStrategy.WIRED_COMMUNICATION -> intArrayOf(
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            )
            LiveRouteStrategy.PHONE_SPEAKER_COMMUNICATION -> intArrayOf(
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            )
            else -> intArrayOf()
        }
        for (type in preferredTypes) {
            available.firstOrNull { it.type == type }?.let { return it }
        }
        return null
    }

    private fun isBluetoothCommunicationRouteActive(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val activeType = runCatching { audioManager.communicationDevice?.type }.getOrNull()
            activeType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                activeType == AudioDeviceInfo.TYPE_BLE_HEADSET
        } else {
            @Suppress("DEPRECATION")
            runCatching { audioManager.isBluetoothScoOn }.getOrDefault(false)
        }
    }

    private fun hasBluetoothA2dpOutput(): Boolean {
        return runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }.getOrDefault(false)
    }

    private fun ensureActiveTrackRoutedToBluetooth() {
        val btOut = runCatching {
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    audioManager.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    }
                } else {
                    null
                }
        }.getOrNull() ?: return

        synchronized(audioTrackLock) {
            val track = audioTrack ?: return
            val currentType = runCatching { track.routedDevice?.type }.getOrNull()
            if (currentType != AudioDeviceInfo.TYPE_BLUETOOTH_SCO &&
                currentType != AudioDeviceInfo.TYPE_BLE_HEADSET
            ) {
                val ok = runCatching { track.setPreferredDevice(btOut) }.getOrDefault(false)
                Log.i(TAG, "Re-applied AudioTrack preferred BT output '${btOut.productName}' applied=$ok")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun fallbackToCarMediaRoute() {
        unregisterCommDeviceListenerApi31()
        unregisterLegacyScoReceiver()
        commRouteReadyDeferred = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && commDeviceSet) {
            runCatching { audioManager.clearCommunicationDevice() }
                .onFailure { Log.w(TAG, "clearCommunicationDevice failed during fallback: ${it.message}") }
            commDeviceSet = false
        }
        if (legacyScoStarted) {
            runCatching {
                audioManager.stopBluetoothSco()
                audioManager.isBluetoothScoOn = false
            }.onFailure { Log.w(TAG, "stopBluetoothSco failed during fallback: ${it.message}") }
            legacyScoStarted = false
        }

        restoreAudioModeAndSpeakerphone()
        abandonAudioFocus()

        val currentInputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).map { it.toSnapshot() }
        }.getOrDefault(emptyList())
        val label = if (lastPreferCarAudio) "Car Media Audio" else "Bluetooth Media Audio"
        val fallbackPlan = LiveAudioRoutePlanner.buildCarMediaFallbackPlan(currentInputs, routeLabel = label)
        activeRoutePlan = fallbackPlan
        usePhoneMic = !fallbackPlan.usePendantMic
        _activeAudioRoute.value = fallbackPlan.routeLabel

        requestLiveAudioFocus(fallbackPlan)

        val newTrack = createAudioTrack(fallbackPlan)
        synchronized(audioTrackLock) {
            val oldTrack = audioTrack
            audioTrack = newTrack
            try {
                oldTrack?.pause()
                oldTrack?.flush()
                oldTrack?.stop()
                oldTrack?.release()
            } catch (_: Exception) {
            }
        }
        Log.i(TAG, "Switched active playback to ${fallbackPlan.routeLabel} (USAGE_MEDIA)")
    }

    private fun abandonAudioFocus() {
        val focusReq = activeFocusRequest
        activeFocusRequest = null
        if (focusReq != null) {
            runCatching { audioManager.abandonAudioFocusRequest(focusReq) }
        }
    }

    private fun requestLiveAudioFocus(plan: LiveAudioRoutePlan) {
        val focusGain = if (plan.useCommunicationMode) {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
        } else {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        }
        val usage = if (plan.useVoiceCommunicationUsage) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
            AudioAttributes.USAGE_MEDIA
        }
        val attributes = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val focusReq = AudioFocusRequest.Builder(focusGain)
            .setAudioAttributes(attributes)
            .setWillPauseWhenDucked(false)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        Log.i(TAG, "Audio focus lost ($change); stopping Gemini Live session")
                        scope.launch {
                            if (isActive()) {
                                stop(playEndTone = false)
                            }
                        }
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                        synchronized(audioTrackLock) {
                            runCatching { audioTrack?.setVolume(DUCKED_OUTPUT_VOLUME) }
                        }
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        synchronized(audioTrackLock) {
                            runCatching { audioTrack?.setVolume(1.0f) }
                        }
                    }
                }
            }
            .build()

        val result = runCatching { audioManager.requestAudioFocus(focusReq) }
            .onFailure { Log.w(TAG, "requestAudioFocus failed: ${it.message}") }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            activeFocusRequest = focusReq
        } else {
            Log.w(TAG, "Audio focus not granted (result=$result)")
            activeFocusRequest = focusReq
        }
    }

    private fun registerCommDeviceListenerApi31(
        target: AudioDeviceInfo,
        ready: CompletableDeferred<Boolean>
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        unregisterCommDeviceListenerApi31()
        val listener = AudioManager.OnCommunicationDeviceChangedListener { device ->
            if (device != null && (device.id == target.id || device.type == target.type)) {
                ready.complete(true)
            }
        }
        commDeviceListener = listener
        runCatching {
            audioManager.addOnCommunicationDeviceChangedListener(context.mainExecutor, listener)
        }.onFailure {
            Log.w(TAG, "Failed registering communication device listener: ${it.message}")
            commDeviceListener = null
        }
    }

    private fun unregisterCommDeviceListenerApi31() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val listener = commDeviceListener as? AudioManager.OnCommunicationDeviceChangedListener ?: return
        commDeviceListener = null
        runCatching { audioManager.removeOnCommunicationDeviceChangedListener(listener) }
    }

    @Suppress("DEPRECATION")
    private fun registerLegacyScoReceiver(ready: CompletableDeferred<Boolean>) {
        unregisterLegacyScoReceiver()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) {
                    val state = intent.getIntExtra(
                        AudioManager.EXTRA_SCO_AUDIO_STATE,
                        AudioManager.SCO_AUDIO_STATE_ERROR
                    )
                    if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                        ready.complete(true)
                    }
                }
            }
        }
        scoReceiver = receiver
        runCatching {
            context.registerReceiver(receiver, IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED))
        }.onFailure {
            Log.w(TAG, "Failed registering legacy SCO receiver: ${it.message}")
            scoReceiver = null
        }
    }

    private fun unregisterLegacyScoReceiver() {
        val receiver = scoReceiver ?: return
        scoReceiver = null
        runCatching { context.unregisterReceiver(receiver) }
    }

    private fun createAudioTrack(plan: LiveAudioRoutePlan): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        val usage = if (plan.useVoiceCommunicationUsage) {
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

        val preferredOutId = plan.preferredOutputDeviceId
        if (preferredOutId != null) {
            val outDev = runCatching {
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { it.id == preferredOutId }
                    ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        audioManager.availableCommunicationDevices.firstOrNull { it.id == preferredOutId }
                    } else {
                        null
                    }
            }.getOrNull()
            if (outDev != null) {
                val ok = runCatching { track.setPreferredDevice(outDev) }.getOrDefault(false)
                Log.i(TAG, "AudioTrack preferred output '${outDev.productName}' (type=${outDev.type}) applied=$ok")
            }
        }

        track.play()
        val routed = runCatching { track.routedDevice }.getOrNull()
        Log.i(TAG, "AudioTrack started (usage=$usage); routedDevice=${routed?.productName} (type=${routed?.type})")
        return track
    }

    private fun initAudioPlayback(plan: LiveAudioRoutePlan) {
        val track = createAudioTrack(plan)
        synchronized(audioTrackLock) {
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
                            val chunkMs = (chunk.size / 48L).coerceAtLeast(10L)
                            echoGate.extendPlaybackTail(System.currentTimeMillis() + chunkMs)
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "AudioTrack write error: ${e.message}")
                    }
                }
            }
        }
    }

    private fun flushAudioPlayback() {
        echoGate.resetPlayback()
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
            val plan = activeRoutePlan
            val minBuf = AudioRecord.getMinBufferSize(
                OmiProtocol.TARGET_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(INPUT_CHUNK_BYTES * 2)

            val audioSource = if (plan?.useVoiceCommunicationSource != false) {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            } else {
                MediaRecorder.AudioSource.VOICE_RECOGNITION
            }

            val recorder = AudioRecord(
                audioSource,
                OmiProtocol.TARGET_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                Log.e(TAG, "AudioRecord failed to initialize (source=$audioSource)")
                _errorMessage.value = "Microphone not available (check microphone permission)"
                return
            }

            if (plan != null && (plan.preferredInputDeviceId != null || plan.strategy == LiveRouteStrategy.BLUETOOTH_COMMUNICATION)) {
                val inputDevices = runCatching {
                    audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                }.getOrDefault(emptyArray())
                val preferredInput = plan.preferredInputDeviceId?.let { id ->
                    inputDevices.firstOrNull { it.id == id }
                } ?: if (plan.strategy == LiveRouteStrategy.BLUETOOTH_COMMUNICATION) {
                    inputDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                        ?: inputDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                } else {
                    null
                }
                if (preferredInput != null) {
                    val ok = runCatching { recorder.setPreferredDevice(preferredInput) }.getOrDefault(false)
                    Log.i(TAG, "AudioRecord preferred input '${preferredInput.productName}' (type=${preferredInput.type}) applied=$ok")
                }
            }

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
            val routedInput = runCatching { recorder.routedDevice }.getOrNull()
            Log.i(TAG, "AudioRecord started (source=$audioSource); routedDevice=${routedInput?.productName} (type=${routedInput?.type})")

            phoneMicJob = scope.launch {
                val buf = ByteArray(INPUT_CHUNK_BYTES)
                while (isActive && setupComplete) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        val rawChunk = if (read == buf.size) buf else buf.copyOf(read)
                        processAndMaybeSendOutgoingChunk(rawChunk)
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

    private fun startIdleWatchdog() {
        idleWatchdogJob?.cancel()
        idleWatchdogJob = scope.launch {
            while (isActive && setupComplete) {
                kotlinx.coroutines.delay(5_000L)
                if (!setupComplete || !isActive()) break
                val idleMs = System.currentTimeMillis() - lastSessionActivityMs.get()
                if (idleMs >= IDLE_TIMEOUT_MS) {
                    Log.i(TAG, "Gemini Live idle for ${idleMs / 1000}s; auto-ending session to save credits")
                    onIdleTimeoutCallback?.invoke()
                    break
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun cleanupResources() {
        idleWatchdogJob?.cancel()
        idleWatchdogJob = null
        phoneMicStartJob?.cancel()
        phoneMicStartJob = null
        commRouteReadyDeferred?.cancel()
        commRouteReadyDeferred = null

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

        unregisterCommDeviceListenerApi31()
        unregisterLegacyScoReceiver()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && commDeviceSet) {
            runCatching { audioManager.clearCommunicationDevice() }
                .onFailure { Log.w(TAG, "clearCommunicationDevice failed: ${it.message}") }
            commDeviceSet = false
        }
        if (legacyScoStarted) {
            runCatching {
                audioManager.stopBluetoothSco()
                audioManager.isBluetoothScoOn = false
            }.onFailure { Log.w(TAG, "stopBluetoothSco failed: ${it.message}") }
            legacyScoStarted = false
        }

        restoreAudioModeAndSpeakerphone()
        abandonAudioFocus()

        activeRoutePlan = null
        _activeAudioRoute.value = null
        lastPreferCarAudio = false
        echoGate.resetPlayback()
        synchronized(pcmLock) {
            pcmInputAccumulator.reset()
        }
    }

    @Suppress("DEPRECATION")
    private fun restoreAudioModeAndSpeakerphone() {
        previousSpeakerphoneOn?.let { prev ->
            runCatching { audioManager.isSpeakerphoneOn = prev }
            previousSpeakerphoneOn = null
        }
        previousAudioMode?.let { mode ->
            runCatching { audioManager.mode = mode }
            previousAudioMode = null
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

    private fun resolveToneStream(): Int {
        val plan = activeRoutePlan
        return when {
            plan?.useCommunicationMode == true -> AudioManager.STREAM_VOICE_CALL
            lastPreferCarAudio || plan?.strategy == LiveRouteStrategy.CAR_MEDIA_FALLBACK ->
                AudioManager.STREAM_MUSIC
            else -> AudioManager.STREAM_NOTIFICATION
        }
    }

    private fun playTone(toneType: Int, streamOverride: Int? = null) {
        try {
            val stream = streamOverride ?: resolveToneStream()
            val tg = ToneGenerator(stream, 75)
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
        private const val COMM_ROUTE_WAIT_TIMEOUT_MS = 1200L
        private const val DUCKED_OUTPUT_VOLUME = 0.25f
        private const val LIVE_VOICE_RMS_THRESHOLD = 0.012f
        private const val SILENCE_HANGOVER_MS = 3_000L
        private const val SUPPRESSED_SILENCE_HANGOVER_MS = 1_500L
        private const val IDLE_TIMEOUT_MS = 45_000L
    }
}
