package com.harkenizer.app.stt

import android.util.Log
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.harkenizer.app.audio.WavRecorder
import com.harkenizer.app.ble.OmiAudioDecoder
import com.harkenizer.app.ble.OmiProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CompletedTranscript(
    val text: String,
    val durationSeconds: Int,
    val audioFilePath: String? = null
)

data class LiveSttDecodeResult(
    val partialText: String,
    val finalizedSegment: String?
)

/**
 * Always-on streaming speech-to-text engine running locally on the phone via Sherpa-ONNX.
 * Consumes 16kHz PCM audio frames decoded from the Omi pendant, emits live captions,
 * saves playable .wav audio recordings per segment, and finalizes transcripts automatically
 * after a configurable pause.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AlwaysOnTranscriber(private val wavRecorder: WavRecorder) {

    private val sttDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + sttDispatcher)

    private var recognizer: OnlineRecognizer? = null
    private var stream: OnlineStream? = null
    private var silenceWatchdogJob: Job? = null

    private val finalizedUtterances = StringBuilder()
    private var currentPartial: String = ""
    private var segmentStartMs: Long = 0L
    private var lastSpeechUpdateMs: Long = 0L

    @Volatile
    private var silenceTimeoutMs: Long = 12_000L

    @Volatile
    private var isPaused: Boolean = false

    @Volatile
    private var filterConfig: ConversationFilterConfig = ConversationFilterConfig()

    private val _isInitialized = MutableStateFlow(false)
    val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    private val _liveTranscript = MutableStateFlow("")
    val liveTranscript: StateFlow<String> = _liveTranscript.asStateFlow()

    private val _completedTranscripts = MutableSharedFlow<CompletedTranscript>(
        replay = 0,
        extraBufferCapacity = 16
    )
    val completedTranscripts: SharedFlow<CompletedTranscript> = _completedTranscripts.asSharedFlow()

    fun setSilenceTimeoutSeconds(seconds: Int) {
        silenceTimeoutMs = (seconds.coerceIn(4, 120)) * 1000L
    }

    fun setConversationFilterConfig(config: ConversationFilterConfig) {
        filterConfig = config
    }

    fun setPaused(paused: Boolean) {
        isPaused = paused
    }

    fun initialize(paths: SttModelPaths) {
        scope.launch {
            releaseInternal()
            try {
                val config = OnlineRecognizerConfig(
                    featConfig = FeatureConfig(
                        sampleRate = OmiProtocol.TARGET_SAMPLE_RATE,
                        featureDim = 80
                    ),
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig(
                            encoder = paths.encoder,
                            decoder = paths.decoder,
                            joiner = paths.joiner
                        ),
                        tokens = paths.tokens,
                        numThreads = paths.numThreads.coerceIn(
                            1,
                            Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                        ),
                        debug = false,
                        provider = "cpu",
                        modelType = paths.modelType
                    ),
                    enableEndpoint = true,
                    endpointConfig = EndpointConfig(
                        rule1 = EndpointRule(false, 2.4f, 0f),
                        rule2 = EndpointRule(true, 1.4f, 0f),
                        rule3 = EndpointRule(false, 0f, 20f)
                    ),
                    decodingMethod = "greedy_search"
                )

                val rec = OnlineRecognizer(assetManager = null, config = config)
                val st = rec.createStream("")
                recognizer = rec
                stream = st
                _isInitialized.value = true
                startSilenceWatchdog()
                Log.i(TAG, "Sherpa-ONNX OnlineRecognizer initialized successfully (${paths.modelKey})")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize Sherpa-ONNX OnlineRecognizer (${paths.modelKey})", e)
                _isInitialized.value = false
            }
        }
    }

    fun acceptPcm(samples: ShortArray) {
        if (isPaused || !_isInitialized.value || samples.isEmpty()) return
        val floats = OmiAudioDecoder.pcm16ToFloatArray(samples)
        scope.launch {
            val rec = recognizer ?: return@launch
            val st = stream ?: return@launch
            if (isPaused) return@launch

            try {
                st.acceptWaveform(floats, OmiProtocol.TARGET_SAMPLE_RATE)
                while (rec.isReady(st)) {
                    rec.decode(st)
                }

                val text = rec.getResult(st).text.trim()
                val now = System.currentTimeMillis()
                val hasActiveSpeech = finalizedUtterances.isNotEmpty() || text.isNotEmpty()

                if (text.isNotEmpty() && text != currentPartial) {
                    if (segmentStartMs == 0L) {
                        segmentStartMs = now
                        wavRecorder.startSegmentIfNeeded()
                    }
                    lastSpeechUpdateMs = now
                    currentPartial = text
                    updateCombinedLiveTranscript()
                }

                // Buffer pre-roll while idle or record PCM while speech segment is open
                wavRecorder.onAudioChunk(samples, isSpeechActive = hasActiveSpeech)

                if (rec.isEndpoint(st)) {
                    if (text.isNotEmpty()) {
                        appendUtterance(text)
                        currentPartial = ""
                        lastSpeechUpdateMs = now
                        updateCombinedLiveTranscript()
                    }
                    rec.reset(st)
                }

                // Auto-split very long continuous monologues (> 10 minutes)
                if (segmentStartMs > 0L && now - segmentStartMs >= MAX_SEGMENT_DURATION_MS) {
                    finalizeCurrentSegmentInternal(forceSave = false)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error during Sherpa-ONNX decode", e)
            }
        }
    }

    fun finalizeNow(forceSave: Boolean = true) {
        scope.launch {
            finalizeCurrentSegmentInternal(forceSave = forceSave)
        }
    }

    /**
     * Dedicated streaming decoder handle backed by the loaded Sherpa-ONNX recognizer for
     * low-latency turn-by-turn voice conversations when GenAI speech recognition is unavailable.
     */
    inner class LiveTurnDecoder internal constructor(
        private val rec: OnlineRecognizer,
        private val tempStream: OnlineStream
    ) {
        suspend fun acceptPcmBytes(pcm16kBytes: ByteArray): LiveSttDecodeResult = withContext(sttDispatcher) {
            val sampleCount = pcm16kBytes.size / 2
            if (sampleCount <= 0) {
                return@withContext LiveSttDecodeResult(partialText = "", finalizedSegment = null)
            }
            val floats = FloatArray(sampleCount) { i ->
                val lo = pcm16kBytes[i * 2].toInt() and 0xFF
                val hi = pcm16kBytes[i * 2 + 1].toInt()
                ((hi shl 8) or lo).toShort() / 32768f
            }
            tempStream.acceptWaveform(floats, OmiProtocol.TARGET_SAMPLE_RATE)
            while (rec.isReady(tempStream)) {
                rec.decode(tempStream)
            }
            val text = rec.getResult(tempStream).text.trim()
            if (rec.isEndpoint(tempStream)) {
                rec.reset(tempStream)
                LiveSttDecodeResult(partialText = "", finalizedSegment = text.takeIf { it.isNotBlank() })
            } else {
                LiveSttDecodeResult(partialText = text, finalizedSegment = null)
            }
        }

        suspend fun reset() = withContext(sttDispatcher) {
            runCatching { rec.reset(tempStream) }
        }

        suspend fun release() = withContext(sttDispatcher) {
            runCatching { tempStream.release() }
        }
    }

    suspend fun openLiveTurnDecoder(): LiveTurnDecoder? = withContext(sttDispatcher) {
        val rec = recognizer ?: return@withContext null
        runCatching { LiveTurnDecoder(rec, rec.createStream("")) }.getOrNull()
    }

    /**
     * Transcribes an entire imported 16kHz mono PCM audio buffer offline on a dedicated stream
     * without disturbing the active live Omi pendant stream.
     */
    suspend fun transcribeImportedPcm(samples: ShortArray): Result<String> = withContext(sttDispatcher) {
        val rec = recognizer ?: return@withContext Result.failure(
            IllegalStateException("Download the on-device speech model on the Live tab first.")
        )
        if (samples.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Audio recording is empty"))
        }

        val tempStream = rec.createStream("")
        val sb = StringBuilder()
        try {
            val chunkSize = OmiProtocol.TARGET_SAMPLE_RATE / 2 // 0.5s chunks
            var offset = 0
            while (offset < samples.size) {
                val end = (offset + chunkSize).coerceAtMost(samples.size)
                val floats = FloatArray(end - offset) { idx -> samples[offset + idx] / 32768f }
                tempStream.acceptWaveform(floats, OmiProtocol.TARGET_SAMPLE_RATE)
                while (rec.isReady(tempStream)) {
                    rec.decode(tempStream)
                }
                if (rec.isEndpoint(tempStream)) {
                    val part = formatUtterance(rec.getResult(tempStream).text)
                    if (part.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append("\n")
                        sb.append(part)
                    }
                    rec.reset(tempStream)
                }
                offset = end
            }

            // Flush trailing audio with short silence tail
            tempStream.acceptWaveform(FloatArray(OmiProtocol.TARGET_SAMPLE_RATE / 2), OmiProtocol.TARGET_SAMPLE_RATE)
            tempStream.inputFinished()
            while (rec.isReady(tempStream)) {
                rec.decode(tempStream)
            }
            val tail = formatUtterance(rec.getResult(tempStream).text)
            if (tail.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append("\n")
                sb.append(tail)
            }

            val finalText = sb.toString().trim()
            if (finalText.isBlank()) {
                Result.failure(IllegalStateException("No clear speech was detected in this recording."))
            } else {
                Result.success(finalText)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed transcribing imported audio", e)
            Result.failure(e)
        } finally {
            try {
                tempStream.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun startSilenceWatchdog() {
        silenceWatchdogJob?.cancel()
        silenceWatchdogJob = scope.launch {
            while (isActive) {
                delay(1_000L)
                if (isPaused) continue
                val hasText = finalizedUtterances.isNotEmpty() || currentPartial.isNotEmpty()
                if (hasText && lastSpeechUpdateMs > 0L) {
                    val elapsedSilence = System.currentTimeMillis() - lastSpeechUpdateMs
                    if (elapsedSilence >= silenceTimeoutMs) {
                        finalizeCurrentSegmentInternal(forceSave = false)
                    }
                }
            }
        }
    }

    private fun appendUtterance(utterance: String) {
        val clean = formatUtterance(utterance)
        if (clean.isEmpty()) return
        if (finalizedUtterances.isNotEmpty()) {
            finalizedUtterances.append("\n")
        }
        finalizedUtterances.append(clean)
    }

    private fun formatUtterance(raw: String): String {
        val trimmed = raw.trim().lowercase().replaceFirstChar { it.uppercase() }
        if (trimmed.isEmpty()) return ""
        return if (trimmed.last() in listOf('.', '!', '?')) trimmed else "$trimmed."
    }

    private fun updateCombinedLiveTranscript() {
        val combined = buildString {
            if (finalizedUtterances.isNotEmpty()) {
                append(finalizedUtterances)
            }
            if (currentPartial.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append(currentPartial.lowercase().replaceFirstChar { it.uppercase() })
            }
        }
        _liveTranscript.value = combined
    }

    private fun finalizeCurrentSegmentInternal(forceSave: Boolean = false) {
        if (currentPartial.isNotEmpty()) {
            appendUtterance(currentPartial)
            currentPartial = ""
        }
        val finalText = finalizedUtterances.toString().trim()
        finalizedUtterances.clear()

        // Measure active speech window excluding trailing silence watchdog wait
        val activeSpeechSec = if (segmentStartMs > 0L && lastSpeechUpdateMs >= segmentStartMs) {
            ((lastSpeechUpdateMs - segmentStartMs) / 1000L).toInt().coerceAtLeast(1)
        } else {
            1
        }
        segmentStartMs = 0L
        lastSpeechUpdateMs = 0L
        _liveTranscript.value = ""

        try {
            val rec = recognizer
            val st = stream
            if (rec != null && st != null) {
                rec.reset(st)
            }
        } catch (_: Exception) {
        }

        val wordCount = finalText.split(Regex("\\s+")).count { it.isNotBlank() }
        val keep = ConversationFilter.shouldKeepConversation(
            text = finalText,
            activeSpeechSeconds = activeSpeechSec,
            config = filterConfig,
            forceSave = forceSave
        )
        if (keep) {
            val savedAudioPath = wavRecorder.finishAndSave()
            Log.i(TAG, "Finalized transcript (${activeSpeechSec}s speech, $wordCount words, audio=$savedAudioPath): $finalText")
            _completedTranscripts.tryEmit(CompletedTranscript(finalText, activeSpeechSec, savedAudioPath))
        } else {
            Log.d(TAG, "Discarded short/noise segment (${activeSpeechSec}s speech, $wordCount words)")
            wavRecorder.discardActive()
        }
    }

    fun release() {
        scope.launch {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        silenceWatchdogJob?.cancel()
        silenceWatchdogJob = null
        try {
            stream?.release()
        } catch (_: Exception) {
        }
        try {
            recognizer?.release()
        } catch (_: Exception) {
        }
        stream = null
        recognizer = null
        finalizedUtterances.clear()
        wavRecorder.discardActive()
        currentPartial = ""
        segmentStartMs = 0L
        lastSpeechUpdateMs = 0L
        _liveTranscript.value = ""
        _isInitialized.value = false
    }

    companion object {
        private const val TAG = "AlwaysOnTranscriber"
        private const val MAX_SEGMENT_DURATION_MS = 600_000L
    }
}
