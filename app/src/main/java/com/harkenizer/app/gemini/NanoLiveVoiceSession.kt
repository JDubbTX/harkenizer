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
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import com.harkenizer.app.ble.OmiAudioDecoder
import com.harkenizer.app.ble.OmiProtocol
import com.harkenizer.app.stt.AlwaysOnTranscriber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

/**
 * $0 free, 100% on-device 2-way voice conversation engine powered by Pixel built-in AI:
 * - Speech-to-Text: ML Kit GenAI Speech Recognition via AICore (with Sherpa-ONNX fallback)
 * - Intelligence: Gemini Nano via ML Kit GenAI Prompt API (streaming responses)
 * - Voice Output: Android on-device neural TextToSpeech with sentence-level streaming & barge-in
 */
class NanoLiveVoiceSession(
    private val context: Context,
    private val nanoEngine: GeminiNanoEngine,
    private val transcriber: AlwaysOnTranscriber
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _state = MutableStateFlow(LiveSessionState.IDLE)
    val state: StateFlow<LiveSessionState> = _state.asStateFlow()

    private val _turns = MutableStateFlow<List<LiveChatTurn>>(emptyList())
    val turns: StateFlow<List<LiveChatTurn>> = _turns.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _activeAudioRoute = MutableStateFlow<String?>(null)
    val activeAudioRoute: StateFlow<String?> = _activeAudioRoute.asStateFlow()

    private val _statusDetail = MutableStateFlow<String?>(null)
    val statusDetail: StateFlow<String?> = _statusDetail.asStateFlow()

    @Volatile
    private var sessionActive = false
    @Volatile
    private var usePhoneMic = false
    @Volatile
    private var useGenAiSpeech = false
    @Volatile
    private var activeSystemInstruction = ""
    @Volatile
    private var echoGate = LiveEchoGate.forRoute(
        usePendantMic = false,
        hasWiredHeadphones = false,
        hasBluetoothAudio = false
    )

    private var sessionJob: Job? = null
    private var listenTurnJob: Job? = null
    private var responseJob: Job? = null
    private var idleWatchdogJob: Job? = null
    private var phoneMicJob: Job? = null

    private var phoneAudioRecord: AudioRecord? = null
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

    private val endpointTracker = NanoTurnEndpointTracker()
    private val endpointLock = Any()
    private var sttPcmChannel: Channel<ByteArray>? = null
    private var activeWritePfd: ParcelFileDescriptor? = null
    private var activeSpeechClient: SpeechRecognizer? = null
    private var activeSherpaDecoder: AlwaysOnTranscriber.LiveTurnDecoder? = null

    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    private var ttsReadyDeferred: CompletableDeferred<Boolean>? = null
    private val pendingUtterances = AtomicInteger(0)
    @Volatile
    private var streamCompletedForSpeech = false
    @Volatile
    private var speechDoneDeferred: CompletableDeferred<Boolean>? = null

    private val lastSessionActivityMs = AtomicLong(0L)
    private var onIdleTimeoutCallback: (() -> Unit)? = null
    private var bargeInConsecutiveHits = 0

    fun isActive(): Boolean {
        return _state.value == LiveSessionState.CONNECTING ||
            _state.value == LiveSessionState.LISTENING ||
            _state.value == LiveSessionState.SPEAKING
    }

    fun start(
        systemInstruction: String,
        usePendantMic: Boolean,
        preferCarAudio: Boolean = false,
        onIdleTimeout: (() -> Unit)? = null
    ) {
        stop(playEndTone = false)

        activeSystemInstruction = systemInstruction
        onIdleTimeoutCallback = onIdleTimeout
        _errorMessage.value = null
        _turns.value = emptyList()
        _statusDetail.value = "Preparing Gemini Nano..."
        lastPreferCarAudio = preferCarAudio
        lastSessionActivityMs.set(System.currentTimeMillis())
        bargeInConsecutiveHits = 0
        synchronized(endpointLock) { endpointTracker.reset() }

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

        sessionActive = true
        _state.value = LiveSessionState.CONNECTING
        playTone(ToneGenerator.TONE_PROP_BEEP)

        sessionJob = scope.launch {
            try {
                // 1. Wait briefly for Bluetooth comm route if needed
                if (usePhoneMic) {
                    val deferred = commRouteReadyDeferred
                    if (deferred != null && !deferred.isCompleted) {
                        withTimeoutOrNull(COMM_ROUTE_WAIT_TIMEOUT_MS) {
                            deferred.await()
                        }
                    }
                    if (!sessionActive) return@launch
                    val curPlan = activeRoutePlan
                    if (curPlan?.strategy == LiveRouteStrategy.BLUETOOTH_COMMUNICATION &&
                        !isBluetoothCommunicationRouteActive() &&
                        (lastPreferCarAudio || hasBluetoothA2dpOutput())
                    ) {
                        Log.w(TAG, "BT comm route did not activate; falling back to media audio")
                        fallbackToCarMediaRoute()
                    }
                }

                // 2. Initialize Android on-device neural TextToSpeech
                _statusDetail.value = "Initializing device voice..."
                val ttsOk = initTtsAndAwait(activeRoutePlan ?: plan)
                if (!ttsOk) {
                    Log.w(TAG, "Android TextToSpeech unavailable; replies will still show as text")
                }
                if (!sessionActive) return@launch

                // 3. Warm up Gemini Nano via AICore
                _statusDetail.value = "Warming up Gemini Nano..."
                val nanoReady = nanoEngine.warmupPromptModel()
                if (nanoReady.isFailure) {
                    val reason = nanoReady.exceptionOrNull()?.message ?: "Gemini Nano unavailable"
                    failSession("Gemini Nano is unavailable on this device ($reason). Switch to Cloud API in Live Voice or Settings.")
                    return@launch
                }
                if (!sessionActive) return@launch

                // 4. Verify on-device speech recognition (GenAI Speech primary, Sherpa-ONNX fallback)
                _statusDetail.value = "Checking on-device speech model..."
                val speechReady = nanoEngine.ensureSpeechModelReady()
                if (speechReady.isSuccess) {
                    useGenAiSpeech = true
                } else if (transcriber.isInitialized.value) {
                    Log.w(
                        TAG,
                        "GenAI Speech unavailable (${speechReady.exceptionOrNull()?.message}); using Sherpa-ONNX fallback"
                    )
                    useGenAiSpeech = false
                } else {
                    val reason = speechReady.exceptionOrNull()?.message ?: "No on-device speech model ready"
                    failSession("On-device speech recognition unavailable ($reason). Download the speech model or switch to Cloud API.")
                    return@launch
                }
                if (!sessionActive) return@launch

                // 5. Start mic capture (if using phone/BT/car mic) + idle watchdog + first listening turn
                if (usePhoneMic) {
                    startPhoneMicCapture()
                }
                if (!sessionActive) return@launch

                lastSessionActivityMs.set(System.currentTimeMillis())
                startIdleWatchdog()
                startListeningTurn()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "NanoLiveVoiceSession startup failed", e)
                failSession(e.message ?: "Failed to start Gemini Nano Live Voice")
            }
        }
    }

    fun feedPendantPcm(samples: ShortArray) {
        if (!sessionActive || usePhoneMic || !isActive() || samples.isEmpty()) return
        val bytes = OmiAudioDecoder.pcm16ToLittleEndianBytes(samples)
        var chunkToProcess: ByteArray? = null
        synchronized(pcmLock) {
            pcmInputAccumulator.write(bytes)
            if (pcmInputAccumulator.size() >= INPUT_CHUNK_BYTES) {
                chunkToProcess = pcmInputAccumulator.toByteArray()
                pcmInputAccumulator.reset()
            }
        }
        chunkToProcess?.let { onIncomingPcmChunk(it) }
    }

    fun stop(playEndTone: Boolean = true): LiveSessionStopResult {
        val wasActive = isActive()
        val endToneStream = if (lastPreferCarAudio) {
            AudioManager.STREAM_MUSIC
        } else {
            AudioManager.STREAM_NOTIFICATION
        }

        sessionActive = false
        sessionJob?.cancel()
        sessionJob = null
        cleanupResources()
        _state.value = LiveSessionState.IDLE
        _statusDetail.value = null

        if (wasActive && playEndTone) {
            playTone(ToneGenerator.TONE_PROP_NACK, streamOverride = endToneStream)
        }

        return LiveSessionStopResult(
            transcript = buildConversationTranscript(),
            inputAudioSeconds = 0.0,
            outputAudioSeconds = 0.0
        )
    }

    private fun failSession(message: String) {
        sessionActive = false
        cleanupResources()
        _errorMessage.value = message
        _statusDetail.value = null
        _state.value = LiveSessionState.ERROR
    }

    private fun onIncomingPcmChunk(pcm16kBytes: ByteArray) {
        if (!sessionActive) return
        val now = System.currentTimeMillis()
        val rms = computePcm16BytesRms(pcm16kBytes)
        val currentState = _state.value

        if (currentState == LiveSessionState.SPEAKING) {
            // Barge-in check while TTS is speaking; do NOT feed playback echo into STT.
            val bargeThreshold = if (!echoGate.enabled) WIRED_BARGE_IN_RMS else SPEAKER_BARGE_IN_RMS
            val requiredHits = if (!echoGate.enabled) 2 else 3
            if (rms >= bargeThreshold) {
                bargeInConsecutiveHits++
                if (bargeInConsecutiveHits >= requiredHits) {
                    bargeInConsecutiveHits = 0
                    Log.i(TAG, "Barge-in detected on Nano Live (rms=%.3f); interrupting TTS".format(rms))
                    triggerBargeIn()
                }
            } else {
                bargeInConsecutiveHits = 0
            }
            return
        }

        if (currentState == LiveSessionState.LISTENING) {
            bargeInConsecutiveHits = 0
            synchronized(endpointLock) {
                endpointTracker.onAudioRms(rms, now)
            }
            if (rms >= NanoTurnEndpointTracker.VOICE_RMS_THRESHOLD) {
                lastSessionActivityMs.set(now)
            }
            sttPcmChannel?.trySend(pcm16kBytes)
        }
    }

    private fun triggerBargeIn() {
        responseJob?.cancel()
        responseJob = null
        stopTtsPlaybackOnly()
        startListeningTurn()
    }

    private fun startListeningTurn() {
        if (!sessionActive) return
        cancelListeningTurnResources()

        synchronized(endpointLock) { endpointTracker.reset() }
        bargeInConsecutiveHits = 0
        _state.value = LiveSessionState.LISTENING
        _statusDetail.value = if (useGenAiSpeech) {
            "Listening (Pixel AI Speech)"
        } else {
            "Listening (Local STT)"
        }

        val pcmChannel = Channel<ByteArray>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        sttPcmChannel = pcmChannel

        listenTurnJob = scope.launch {
            val useGenAi = useGenAiSpeech
            var writerJob: Job? = null
            var recognizeJob: Job? = null

            try {
                if (useGenAi) {
                    val speechClient = nanoEngine.createStreamingSpeechClient(useAdvancedMode = true)
                    if (speechClient == null) {
                        fallbackTurnToSherpaOrFail("Unable to create GenAI Speech client")
                        return@launch
                    }
                    activeSpeechClient = speechClient
                    val pipe = ParcelFileDescriptor.createPipe()
                    val readFd = pipe[0]
                    val writeFd = pipe[1]
                    activeWritePfd = writeFd

                    val format = AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(OmiProtocol.TARGET_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                    val audioSource = AudioSource.fromPfd(readFd, AudioSource.Mode.STREAMING, format)

                    writerJob = launch(Dispatchers.IO) {
                        ParcelFileDescriptor.AutoCloseOutputStream(writeFd).use { out ->
                            for (chunk in pcmChannel) {
                                if (!isActive || !sessionActive) break
                                out.write(chunk)
                                out.flush()
                            }
                        }
                    }

                    recognizeJob = launch {
                        try {
                            audioSource.use { src ->
                                val req = speechRecognizerRequest {
                                    this.audioSource = src
                                }
                                speechClient.startRecognition(req)
                                    .takeWhile { resp ->
                                        isActive && sessionActive && resp !is SpeechRecognizerResponse.CompletedResponse
                                    }
                                    .collect { resp ->
                                        val now = System.currentTimeMillis()
                                        when (resp) {
                                            is SpeechRecognizerResponse.PartialTextResponse -> {
                                                val combined = synchronized(endpointLock) {
                                                    endpointTracker.onPartialText(resp.text, now)
                                                }
                                                if (combined.isNotBlank()) {
                                                    lastSessionActivityMs.set(now)
                                                    upsertLiveTurn(isUser = true, text = combined)
                                                }
                                            }
                                            is SpeechRecognizerResponse.FinalTextResponse -> {
                                                val combined = synchronized(endpointLock) {
                                                    endpointTracker.onFinalText(resp.text, now)
                                                }
                                                if (combined.isNotBlank()) {
                                                    lastSessionActivityMs.set(now)
                                                    upsertLiveTurn(isUser = true, text = combined)
                                                }
                                            }
                                            is SpeechRecognizerResponse.ErrorResponse -> {
                                                Log.w(TAG, "GenAI Speech error: ${resp.e.message}")
                                                if (sessionActive && _state.value == LiveSessionState.LISTENING) {
                                                    fallbackTurnToSherpaOrFail(
                                                        resp.e.message ?: "Speech recognition error"
                                                    )
                                                }
                                            }
                                            else -> Unit
                                        }
                                    }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (sessionActive && _state.value == LiveSessionState.LISTENING) {
                                Log.w(TAG, "GenAI Speech stream ended unexpectedly: ${e.message}")
                                fallbackTurnToSherpaOrFail(e.message ?: "Speech stream error")
                            }
                        }
                    }
                } else {
                    val decoder = transcriber.openLiveTurnDecoder()
                    if (decoder == null) {
                        failSession("On-device Sherpa-ONNX speech model is not initialized.")
                        return@launch
                    }
                    activeSherpaDecoder = decoder
                    recognizeJob = launch {
                        for (chunk in pcmChannel) {
                            if (!isActive || !sessionActive) break
                            val res = decoder.acceptPcmBytes(chunk)
                            val now = System.currentTimeMillis()
                            if (!res.finalizedSegment.isNullOrBlank()) {
                                val combined = synchronized(endpointLock) {
                                    endpointTracker.onFinalText(res.finalizedSegment, now)
                                }
                                if (combined.isNotBlank()) {
                                    lastSessionActivityMs.set(now)
                                    upsertLiveTurn(isUser = true, text = combined)
                                }
                            } else if (res.partialText.isNotBlank()) {
                                val combined = synchronized(endpointLock) {
                                    endpointTracker.onPartialText(res.partialText, now)
                                }
                                if (combined.isNotBlank()) {
                                    lastSessionActivityMs.set(now)
                                    upsertLiveTurn(isUser = true, text = combined)
                                }
                            }
                        }
                    }
                }

                // Endpoint detection monitor loop
                while (isActive && sessionActive && _state.value == LiveSessionState.LISTENING) {
                    delay(ENDPOINT_POLL_MS)
                    val readyText = synchronized(endpointLock) {
                        if (endpointTracker.shouldCommitTurn(System.currentTimeMillis())) {
                            endpointTracker.consumeTurnText()
                        } else {
                            null
                        }
                    }
                    if (!readyText.isNullOrBlank()) {
                        upsertLiveTurn(isUser = true, text = readyText)
                        pcmChannel.close()
                        writerJob?.cancel()
                        recognizeJob.cancel()
                        closeActiveSpeechHandles()
                        respondToUserTurn(readyText)
                        return@launch
                    }
                }
            } finally {
                pcmChannel.close()
                writerJob?.cancel()
                recognizeJob?.cancel()
                closeActiveSpeechHandles()
            }
        }
    }

    private suspend fun fallbackTurnToSherpaOrFail(reason: String) {
        if (!sessionActive) return
        if (transcriber.isInitialized.value) {
            Log.i(TAG, "Falling back to Sherpa-ONNX live decoder ($reason)")
            useGenAiSpeech = false
            startListeningTurn()
        } else {
            failSession("Speech recognition failed ($reason)")
        }
    }

    private fun respondToUserTurn(userText: String) {
        if (!sessionActive) return
        responseJob?.cancel()
        responseJob = scope.launch {
            _state.value = LiveSessionState.SPEAKING
            _statusDetail.value = "Thinking on-device..."
            bargeInConsecutiveHits = 0
            lastSessionActivityMs.set(System.currentTimeMillis())

            val historyBeforeCurrent = _turns.value.dropLast(1)
            val fullReply = StringBuilder()
            val sentenceBuffer = StringBuilder()
            var spokenAnything = false

            pendingUtterances.set(0)
            streamCompletedForSpeech = false
            val doneDeferred = CompletableDeferred<Boolean>()
            speechDoneDeferred = doneDeferred

            try {
                nanoEngine.streamVoiceReply(
                    systemInstruction = activeSystemInstruction,
                    history = historyBeforeCurrent,
                    userMessage = userText
                ).collect { delta ->
                    if (!isActive || !sessionActive) return@collect
                    lastSessionActivityMs.set(System.currentTimeMillis())
                    fullReply.append(delta)
                    sentenceBuffer.append(delta)

                    val visible = fullReply.toString().trim()
                    if (visible.isNotEmpty()) {
                        upsertLiveTurn(isUser = false, text = visible)
                    }

                    val sentences = NanoVoiceTextHelper.extractSpeakableSentences(
                        buffer = sentenceBuffer,
                        flushAll = false
                    )
                    for (sentence in sentences) {
                        if (!spokenAnything) {
                            _statusDetail.value = "Speaking on-device..."
                        }
                        spokenAnything = true
                        queueSpeakSentence(sentence)
                    }
                }

                val trailing = NanoVoiceTextHelper.extractSpeakableSentences(
                    buffer = sentenceBuffer,
                    flushAll = true
                )
                for (sentence in trailing) {
                    if (!spokenAnything) {
                        _statusDetail.value = "Speaking on-device..."
                    }
                    spokenAnything = true
                    queueSpeakSentence(sentence)
                }

                streamCompletedForSpeech = true
                if (pendingUtterances.get() <= 0 || !ttsReady) {
                    doneDeferred.complete(true)
                } else {
                    val timeoutMs = ((fullReply.length * 95L) + 4_000L).coerceIn(6_000L, 45_000L)
                    withTimeoutOrNull(timeoutMs) {
                        doneDeferred.await()
                    }
                }

                if (spokenAnything) {
                    delay(ECHO_SETTLE_DELAY_MS)
                }
                if (isActive && sessionActive) {
                    startListeningTurn()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini Nano voice reply failed", e)
                if (sessionActive) {
                    failSession(e.message ?: "Gemini Nano failed to reply")
                }
            }
        }
    }

    private fun queueSpeakSentence(sentence: String) {
        val engine = tts
        if (!ttsReady || engine == null || sentence.isBlank()) return
        val uid = "nano-${UUID.randomUUID()}"
        val queueMode = if (pendingUtterances.getAndIncrement() == 0) {
            TextToSpeech.QUEUE_FLUSH
        } else {
            TextToSpeech.QUEUE_ADD
        }
        val streamType = if (activeRoutePlan?.useVoiceCommunicationUsage == true) {
            AudioManager.STREAM_VOICE_CALL
        } else {
            AudioManager.STREAM_MUSIC
        }
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, streamType)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val res = runCatching { engine.speak(sentence, queueMode, params, uid) }.getOrDefault(TextToSpeech.ERROR)
        if (res != TextToSpeech.SUCCESS) {
            if (pendingUtterances.decrementAndGet() <= 0 && streamCompletedForSpeech) {
                speechDoneDeferred?.complete(true)
            }
        }
    }

    private suspend fun initTtsAndAwait(plan: LiveAudioRoutePlan): Boolean {
        val readyDeferred = CompletableDeferred<Boolean>()
        ttsReadyDeferred = readyDeferred
        ttsReady = false

        val usage = if (plan.useVoiceCommunicationUsage) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
            AudioAttributes.USAGE_MEDIA
        }
        val attrs = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        var instance: TextToSpeech? = null
        withContext(Dispatchers.Main) {
            instance = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val engine = instance
                    if (engine != null) {
                        runCatching {
                            engine.setAudioAttributes(attrs)
                            val locale = Locale.getDefault()
                            engine.language = locale
                            val bestOfflineVoice = engine.voices
                                ?.filter { !it.isNetworkConnectionRequired && it.locale.language == locale.language }
                                ?.maxByOrNull { it.quality }
                            if (bestOfflineVoice != null) {
                                engine.voice = bestOfflineVoice
                            }
                            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) = Unit

                                override fun onDone(utteranceId: String?) {
                                    if (pendingUtterances.decrementAndGet() <= 0 && streamCompletedForSpeech) {
                                        speechDoneDeferred?.complete(true)
                                    }
                                }

                                @Deprecated("Deprecated in Java")
                                override fun onError(utteranceId: String?) {
                                    if (pendingUtterances.decrementAndGet() <= 0 && streamCompletedForSpeech) {
                                        speechDoneDeferred?.complete(true)
                                    }
                                }

                                override fun onError(utteranceId: String?, errorCode: Int) {
                                    if (pendingUtterances.decrementAndGet() <= 0 && streamCompletedForSpeech) {
                                        speechDoneDeferred?.complete(true)
                                    }
                                }
                            })
                        }
                    }
                    ttsReady = true
                    readyDeferred.complete(true)
                } else {
                    ttsReady = false
                    readyDeferred.complete(false)
                }
            }
        }
        tts = instance
        return withTimeoutOrNull(TTS_INIT_TIMEOUT_MS) { readyDeferred.await() } ?: false
    }

    private fun stopTtsPlaybackOnly() {
        pendingUtterances.set(0)
        streamCompletedForSpeech = false
        speechDoneDeferred?.complete(true)
        speechDoneDeferred = null
        if (ttsReady) {
            runCatching { tts?.stop() }
        }
    }

    private fun releaseTts() {
        stopTtsPlaybackOnly()
        ttsReady = false
        ttsReadyDeferred?.cancel()
        ttsReadyDeferred = null
        val engine = tts
        tts = null
        if (engine != null) {
            runCatching { engine.shutdown() }
        }
    }

    private fun closeActiveSpeechHandles() {
        runCatching { activeWritePfd?.close() }
        activeWritePfd = null
        val client = activeSpeechClient
        activeSpeechClient = null
        if (client != null) {
            scope.launch {
                runCatching { client.stopRecognition() }
                runCatching { client.close() }
            }
        }
        val decoder = activeSherpaDecoder
        activeSherpaDecoder = null
        if (decoder != null) {
            scope.launch {
                runCatching { decoder.release() }
            }
        }
    }

    private fun cancelListeningTurnResources() {
        listenTurnJob?.cancel()
        listenTurnJob = null
        sttPcmChannel?.close()
        sttPcmChannel = null
        closeActiveSpeechHandles()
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

    private fun buildConversationTranscript(): String {
        val list = _turns.value
        if (list.isEmpty()) return ""
        return list.joinToString("\n") { turn ->
            val speaker = if (turn.isUser) "You" else "Gemini Nano"
            "$speaker: ${turn.text}"
        }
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

    @Suppress("DEPRECATION")
    private fun fallbackToCarMediaRoute() {
        unregisterCommDeviceListenerApi31()
        unregisterLegacyScoReceiver()
        commRouteReadyDeferred = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && commDeviceSet) {
            runCatching { audioManager.clearCommunicationDevice() }
            commDeviceSet = false
        }
        if (legacyScoStarted) {
            runCatching {
                audioManager.stopBluetoothSco()
                audioManager.isBluetoothScoOn = false
            }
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

        tts?.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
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
                if (change == AudioManager.AUDIOFOCUS_LOSS ||
                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                ) {
                    Log.i(TAG, "Audio focus lost ($change); stopping Nano Live session")
                    scope.launch {
                        if (isActive()) {
                            stop(playEndTone = false)
                        }
                    }
                }
            }
            .build()

        runCatching { audioManager.requestAudioFocus(focusReq) }
        activeFocusRequest = focusReq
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
        }.onFailure { commDeviceListener = null }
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
        }.onFailure { scoReceiver = null }
    }

    private fun unregisterLegacyScoReceiver() {
        val receiver = scoReceiver ?: return
        scoReceiver = null
        runCatching { context.unregisterReceiver(receiver) }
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
                failSession("Microphone not available (check microphone permission)")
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
                    runCatching { recorder.setPreferredDevice(preferredInput) }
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
            phoneMicJob = scope.launch {
                val buf = ByteArray(INPUT_CHUNK_BYTES)
                while (isActive && sessionActive) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        val rawChunk = if (read == buf.size) buf else buf.copyOf(read)
                        onIncomingPcmChunk(rawChunk)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start phone mic capture for Nano Live", e)
            failSession("Phone microphone error: ${e.message}")
        }
    }

    private fun stopPhoneMicCapture() {
        phoneMicJob?.cancel()
        phoneMicJob = null
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching {
            phoneAudioRecord?.stop()
            phoneAudioRecord?.release()
        }
        phoneAudioRecord = null
    }

    private fun startIdleWatchdog() {
        idleWatchdogJob?.cancel()
        idleWatchdogJob = scope.launch {
            while (isActive && sessionActive) {
                delay(5_000L)
                if (!sessionActive || !isActive()) break
                val idleMs = System.currentTimeMillis() - lastSessionActivityMs.get()
                if (idleMs >= IDLE_TIMEOUT_MS) {
                    Log.i(TAG, "Nano Live idle for ${idleMs / 1000}s; auto-ending session")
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
        responseJob?.cancel()
        responseJob = null
        cancelListeningTurnResources()
        commRouteReadyDeferred?.cancel()
        commRouteReadyDeferred = null

        stopPhoneMicCapture()
        releaseTts()

        unregisterCommDeviceListenerApi31()
        unregisterLegacyScoReceiver()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && commDeviceSet) {
            runCatching { audioManager.clearCommunicationDevice() }
            commDeviceSet = false
        }
        if (legacyScoStarted) {
            runCatching {
                audioManager.stopBluetoothSco()
                audioManager.isBluetoothScoOn = false
            }
            legacyScoStarted = false
        }

        restoreAudioModeAndSpeakerphone()
        abandonAudioFocus()

        activeRoutePlan = null
        _activeAudioRoute.value = null
        lastPreferCarAudio = false
        echoGate.resetPlayback()
        synchronized(pcmLock) { pcmInputAccumulator.reset() }
        synchronized(endpointLock) { endpointTracker.reset() }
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
                delay(220)
                tg.release()
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "NanoLiveVoiceSession"
        private const val INPUT_CHUNK_BYTES = 3200 // 100ms @ 16kHz 16-bit mono
        private const val COMM_ROUTE_WAIT_TIMEOUT_MS = 1200L
        private const val TTS_INIT_TIMEOUT_MS = 3000L
        private const val ENDPOINT_POLL_MS = 150L
        private const val ECHO_SETTLE_DELAY_MS = 300L
        private const val WIRED_BARGE_IN_RMS = 0.035f
        private const val SPEAKER_BARGE_IN_RMS = 0.22f
        private const val IDLE_TIMEOUT_MS = 60_000L
    }
}
