package com.harkenizer.app.gemini

import android.content.Context
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.prompt.Content
import com.google.mlkit.genai.prompt.Feature
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import com.harkenizer.app.data.DefaultCategories
import com.harkenizer.app.data.DigestPeriodType
import com.harkenizer.app.data.TodoGenerationLevel
import com.harkenizer.app.data.TranscriptEntity
import com.harkenizer.app.data.TranscriptSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed class NanoStatus {
    data object Checking : NanoStatus()
    data object Available : NanoStatus()
    data object Downloadable : NanoStatus()
    data class Downloading(val bytesDownloaded: Long) : NanoStatus()
    data class Unavailable(val reason: String) : NanoStatus()
}

/**
 * On-device Gemini Nano engine powered by Android AICore & ML Kit GenAI APIs.
 * Runs summarization, daily/weekly digests, and advanced audio re-transcription locally
 * for $0 without sending data to the cloud.
 */
class GeminiNanoEngine(
    private val context: Context,
    private val summarizer: GeminiSummarizer
) {
    private val _promptStatus = MutableStateFlow<NanoStatus>(NanoStatus.Checking)
    val promptStatus: StateFlow<NanoStatus> = _promptStatus.asStateFlow()

    private val _speechStatus = MutableStateFlow<NanoStatus>(NanoStatus.Checking)
    val speechStatus: StateFlow<NanoStatus> = _speechStatus.asStateFlow()

    val isNanoSupported: Boolean
        get() = when (_promptStatus.value) {
            is NanoStatus.Available,
            is NanoStatus.Downloadable,
            is NanoStatus.Downloading -> true
            else -> false
        }

    val isSpeechSupported: Boolean
        get() = when (_speechStatus.value) {
            is NanoStatus.Available,
            is NanoStatus.Downloadable,
            is NanoStatus.Downloading -> true
            else -> false
        }

    private val promptClientLock = Any()
    @Volatile
    private var promptClient: GenerativeModel? = null

    private val speechClientLock = Any()
    @Volatile
    private var speechClient: SpeechRecognizer? = null

    private fun getOrCreatePromptClient(): GenerativeModel? {
        promptClient?.let { return it }
        synchronized(promptClientLock) {
            promptClient?.let { return it }
            return runCatching { Generation.getClient() }
                .onFailure { Log.w(TAG, "Unable to initialize ML Kit Prompt client: ${it.message}") }
                .getOrNull()
                ?.also { promptClient = it }
        }
    }

    private fun getOrCreateSpeechClient(): SpeechRecognizer? {
        speechClient?.let { return it }
        synchronized(speechClientLock) {
            speechClient?.let { return it }
            return runCatching {
                val options = speechRecognizerOptions {
                    locale = Locale.getDefault()
                    preferredMode = SpeechRecognizerOptions.Mode.MODE_ADVANCED
                }
                SpeechRecognition.getClient(options)
            }
                .onFailure { Log.w(TAG, "Unable to initialize ML Kit SpeechRecognition client: ${it.message}") }
                .getOrNull()
                ?.also { speechClient = it }
        }
    }

    suspend fun refreshAvailability() = withContext(Dispatchers.IO) {
        val model = getOrCreatePromptClient()
        if (model == null) {
            _promptStatus.value = NanoStatus.Unavailable("AICore Gemini Nano is not available on this device")
        } else {
            runCatching { model.checkStatus() }
                .onSuccess { status -> _promptStatus.value = mapFeatureStatus(status, "Gemini Nano Prompt") }
                .onFailure { err ->
                    _promptStatus.value = NanoStatus.Unavailable(err.message ?: "AICore unavailable")
                }
        }

        val speech = getOrCreateSpeechClient()
        if (speech == null) {
            _speechStatus.value = NanoStatus.Unavailable("On-device GenAI speech recognition unavailable")
        } else {
            runCatching { speech.checkStatus() }
                .onSuccess { status -> _speechStatus.value = mapFeatureStatus(status, "GenAI Speech Recognition") }
                .onFailure { err ->
                    _speechStatus.value = NanoStatus.Unavailable(err.message ?: "GenAI Speech unavailable")
                }
        }
    }

    suspend fun ensurePromptModelReady(): Result<Unit> = withContext(Dispatchers.IO) {
        val model = getOrCreatePromptClient()
            ?: return@withContext Result.failure(IllegalStateException("Gemini Nano is not supported on this device"))

        try {
            val status = model.checkStatus()
            _promptStatus.value = mapFeatureStatus(status, "Gemini Nano Prompt")
            when (status) {
                FeatureStatus.AVAILABLE -> Result.success(Unit)
                FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> {
                    var failedError: Throwable? = null
                    model.download().collect { dl ->
                        when (dl) {
                            is DownloadStatus.DownloadStarted -> {
                                _promptStatus.value = NanoStatus.Downloading(0L)
                            }
                            is DownloadStatus.DownloadProgress -> {
                                _promptStatus.value = NanoStatus.Downloading(dl.totalBytesDownloaded)
                            }
                            is DownloadStatus.DownloadCompleted -> {
                                _promptStatus.value = NanoStatus.Available
                            }
                            is DownloadStatus.DownloadFailed -> {
                                failedError = dl.e
                                _promptStatus.value = NanoStatus.Unavailable(
                                    dl.e.message ?: "Gemini Nano download failed"
                                )
                            }
                        }
                    }
                    failedError?.let { Result.failure(it) } ?: Result.success(Unit)
                }
                else -> Result.failure(IllegalStateException("Gemini Nano is unavailable on this device"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "ensurePromptModelReady failed", e)
            _promptStatus.value = NanoStatus.Unavailable(e.message ?: "Gemini Nano check failed")
            Result.failure(e)
        }
    }

    suspend fun ensureSpeechModelReady(): Result<Unit> = withContext(Dispatchers.IO) {
        val recognizer = getOrCreateSpeechClient()
            ?: return@withContext Result.failure(IllegalStateException("On-device GenAI speech recognition is not supported"))

        try {
            val status = recognizer.checkStatus()
            _speechStatus.value = mapFeatureStatus(status, "GenAI Speech Recognition")
            when (status) {
                FeatureStatus.AVAILABLE -> Result.success(Unit)
                FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> {
                    var failedError: Throwable? = null
                    recognizer.download().collect { dl ->
                        when (dl) {
                            is DownloadStatus.DownloadStarted -> {
                                _speechStatus.value = NanoStatus.Downloading(0L)
                            }
                            is DownloadStatus.DownloadProgress -> {
                                _speechStatus.value = NanoStatus.Downloading(dl.totalBytesDownloaded)
                            }
                            is DownloadStatus.DownloadCompleted -> {
                                _speechStatus.value = NanoStatus.Available
                            }
                            is DownloadStatus.DownloadFailed -> {
                                failedError = dl.e
                                _speechStatus.value = NanoStatus.Unavailable(
                                    dl.e.message ?: "Speech model download failed"
                                )
                            }
                        }
                    }
                    failedError?.let { Result.failure(it) } ?: Result.success(Unit)
                }
                else -> Result.failure(IllegalStateException("On-device GenAI speech recognition is unavailable on this device"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "ensureSpeechModelReady failed", e)
            _speechStatus.value = NanoStatus.Unavailable(e.message ?: "Speech model check failed")
            Result.failure(e)
        }
    }

    suspend fun warmupPromptModel(): Result<Unit> = withContext(Dispatchers.IO) {
        val ready = ensurePromptModelReady()
        if (ready.isFailure) return@withContext ready
        runCatching { getOrCreatePromptClient()?.warmup() }
            .onFailure { Log.d(TAG, "Gemini Nano warmup skipped/failed: ${it.message}") }
        Result.success(Unit)
    }

    fun createStreamingSpeechClient(useAdvancedMode: Boolean = true): SpeechRecognizer? {
        return runCatching {
            val options = speechRecognizerOptions {
                locale = Locale.getDefault()
                preferredMode = if (useAdvancedMode) {
                    SpeechRecognizerOptions.Mode.MODE_ADVANCED
                } else {
                    SpeechRecognizerOptions.Mode.MODE_BASIC
                }
            }
            SpeechRecognition.getClient(options)
        }.onFailure {
            Log.w(TAG, "Unable to create streaming ML Kit SpeechRecognizer: ${it.message}")
        }.getOrNull()
    }

    fun streamVoiceReply(
        systemInstruction: String,
        history: List<LiveChatTurn>,
        userMessage: String
    ): Flow<String> = flow {
        ensurePromptModelReady().getOrThrow()
        val model = getOrCreatePromptClient()
            ?: throw IllegalStateException("Gemini Nano client unavailable")

        val cleanUser = userMessage.trim()
        if (cleanUser.isEmpty()) return@flow

        val supportsSystemPrompt = runCatching {
            Feature.SYSTEM_PROMPT in model.getAvailableFeatures()
        }.getOrDefault(false)
        var emittedAny = false

        if (supportsSystemPrompt) {
            val boundedSystem = systemInstruction.trim().take(MAX_NANO_VOICE_SYSTEM_CHARS)
            val contents = buildList {
                history.takeLast(6).forEach { turn ->
                    val text = turn.text.trim()
                    if (text.isNotEmpty()) {
                        val role = if (turn.isUser) Content.Role.USER else Content.Role.MODEL
                        add(Content.Builder().role(role).text(text).build())
                    }
                }
                add(Content.Builder().role(Content.Role.USER).text(cleanUser).build())
            }
            val request = GenerateContentRequest.Builder(contents).apply {
                if (boundedSystem.isNotEmpty()) {
                    this.systemInstruction = SystemInstruction(boundedSystem)
                }
                temperature = 0.5f
                maxOutputTokens = 256
                enableThinking = false
            }.build()

            val accumulated = StringBuilder()
            try {
                model.generateContentStream(request).collect { response ->
                    val chunk = response.candidates.firstOrNull()?.text.orEmpty()
                    val delta = NanoVoiceTextHelper.extractStreamDelta(accumulated.toString(), chunk)
                    if (delta.isNotEmpty()) {
                        accumulated.append(delta)
                        if (delta.isNotBlank()) emittedAny = true
                        emit(delta)
                    }
                }
                if (emittedAny) return@flow
            } catch (e: Exception) {
                if (emittedAny) throw e
                Log.w(TAG, "Multi-turn Nano stream failed; falling back to single prompt: ${e.message}")
            }
        }

        val fallbackPrompt = NanoVoiceTextHelper.buildVoiceConversationPrompt(
            systemInstruction = systemInstruction,
            history = history,
            userMessage = cleanUser
        )
        val fallbackRequest = GenerateContentRequest.Builder(TextPart(fallbackPrompt)).apply {
            temperature = 0.5f
            maxOutputTokens = 256
            enableThinking = false
        }.build()

        val accumulated = StringBuilder()
        model.generateContentStream(fallbackRequest).collect { response ->
            val chunk = response.candidates.firstOrNull()?.text.orEmpty()
            val delta = NanoVoiceTextHelper.extractStreamDelta(accumulated.toString(), chunk)
            if (delta.isNotEmpty()) {
                accumulated.append(delta)
                emit(delta)
            }
        }
    }.flowOn(Dispatchers.IO)

    suspend fun summarizeTranscript(
        transcript: String,
        todoLevel: TodoGenerationLevel
    ): Result<SummaryResult> = withContext(Dispatchers.IO) {
        if (transcript.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Transcript is empty"))
        }
        val ready = ensurePromptModelReady()
        if (ready.isFailure) {
            return@withContext Result.failure(
                ready.exceptionOrNull() ?: IllegalStateException("Gemini Nano unavailable")
            )
        }
        val model = getOrCreatePromptClient()
            ?: return@withContext Result.failure(IllegalStateException("Gemini Nano client unavailable"))

        try {
            val truncatedTranscript = truncateForNano(transcript, MAX_NANO_TRANSCRIPT_CHARS)
            val categoryList = DefaultCategories.ALL.joinToString(", ")
            val actionRule = summarizer.buildRecordingActionItemsRule(todoLevel)
            val actionField = if (todoLevel.isEnabled) {
                "[\"Concise task if committed (up to ${todoLevel.maxRecordingTodos}, else [])\"]"
            } else {
                "[]"
            }

            val prompt = """
                Summarize this conversation transcript. Return ONLY valid JSON with these exact keys (do NOT include formattedTranscript):
                {
                  "title": "Short 3-6 word title",
                  "summary": "Clear 1-3 sentence summary",
                  "keyPoints": ["Concise key point 1", "Concise key point 2"],
                  "actionItems": $actionField,
                  "category": "Best single match from: $categoryList",
                  "tags": ["0 to 3 short lowercase tags"],
                  "isLowSubstance": false
                }

                Action items rule:
                $actionRule
                Set "isLowSubstance" to true only if this has no useful info, ideas, decisions, or tasks.

                Transcript:
                $truncatedTranscript
            """.trimIndent()

            val request = generateContentRequest(TextPart(prompt)) {
                temperature = 0.2f
                maxOutputTokens = 512
            }
            val response = model.generateContent(request)
            val raw = response.candidates.firstOrNull()?.text?.trim().orEmpty()
            if (raw.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Gemini Nano returned an empty response"))
            }

            val parsed = parseNanoSummaryWithFallback(raw, transcript, todoLevel.maxRecordingTodos)
            Result.success(
                parsed.copy(
                    formattedTranscript = null,
                    inputTokens = 0,
                    outputTokens = 0
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Gemini Nano summarization failed", e)
            Result.failure(e)
        }
    }

    suspend fun generatePeriodDigest(
        periodType: String,
        periodLabel: String,
        transcripts: List<TranscriptEntity>,
        todoLevel: TodoGenerationLevel
    ): Result<PeriodDigestResult> = withContext(Dispatchers.IO) {
        if (transcripts.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No recordings found for $periodLabel"))
        }
        val ready = ensurePromptModelReady()
        if (ready.isFailure) {
            return@withContext Result.failure(
                ready.exceptionOrNull() ?: IllegalStateException("Gemini Nano unavailable")
            )
        }
        val model = getOrCreatePromptClient()
            ?: return@withContext Result.failure(IllegalStateException("Gemini Nano client unavailable"))

        try {
            val substantive = transcripts.filter { !it.isLowSubstance }
            val selected = if (substantive.isNotEmpty()) substantive else transcripts
            val timeFmt = SimpleDateFormat("EEE h:mm a", Locale.US)

            val corpus = StringBuilder()
            for (item in selected) {
                val block = buildString {
                    append("- [ID ").append(item.id).append(" | ")
                    append(timeFmt.format(Date(item.timestampMs))).append("] ")
                    append(item.title?.takeIf { it.isNotBlank() } ?: "Note #${item.id}")
                    if (item.source == TranscriptSource.GEMINI_LIVE) append(" [Live]")
                    append(": ")
                    val body = item.summary?.takeIf { it.isNotBlank() } ?: item.transcript.take(360)
                    append(body.trim()).append("\n")
                }
                if (corpus.length + block.length > MAX_NANO_DIGEST_CHARS) break
                corpus.append(block)
            }

            val periodWord = if (periodType == DigestPeriodType.WEEKLY) "weekly" else "daily"
            val todoField = if (todoLevel.isEnabled) {
                """[{"text": "Concrete action item", "recordingId": 1}]"""
            } else {
                "[]"
            }
            val todoRules = summarizer.buildDigestTodoRules(periodType, todoLevel)

            val prompt = """
                Write a concise $periodWord briefing for $periodLabel from these notes. Return ONLY valid JSON:
                {
                  "title": "Short $periodWord heading (3-7 words)",
                  "summary": "2-4 sentence synthesis of main themes, decisions, and outcomes",
                  "highlights": ["Key highlight 1", "Key highlight 2"],
                  "todoItems": $todoField
                }

                Rules:
                $todoRules
                - Up to 6 highlights.

                Notes ($periodLabel):
                $corpus
            """.trimIndent()

            val request = generateContentRequest(TextPart(prompt)) {
                temperature = 0.2f
                maxOutputTokens = 512
            }
            val response = model.generateContent(request)
            val raw = response.candidates.firstOrNull()?.text?.trim().orEmpty()
            if (raw.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Gemini Nano returned an empty digest"))
            }

            val jsonBlock = extractJsonObject(raw) ?: raw
            val parsed = summarizer.parsePeriodDigestJson(
                raw = jsonBlock,
                fallbackLabel = periodLabel,
                maxTodoItems = todoLevel.maxDigestTodos(periodType)
            )
            Result.success(parsed.copy(inputTokens = 0, outputTokens = 0))
        } catch (e: Exception) {
            Log.e(TAG, "Gemini Nano period digest failed", e)
            Result.failure(e)
        }
    }

    suspend fun retranscribeAudioFile(audioFile: File): Result<String> = withContext(Dispatchers.IO) {
        if (!audioFile.exists() || audioFile.length() <= 44L) {
            return@withContext Result.failure(IllegalArgumentException("Audio recording file is missing or empty"))
        }
        val ready = ensureSpeechModelReady()
        if (ready.isFailure) {
            return@withContext Result.failure(
                ready.exceptionOrNull() ?: IllegalStateException("On-device GenAI speech recognition unavailable")
            )
        }
        val recognizer = getOrCreateSpeechClient()
            ?: return@withContext Result.failure(IllegalStateException("Speech recognizer unavailable"))

        try {
            val sb = StringBuilder()
            var streamError: Throwable? = null
            AudioSource.fromFile(audioFile).use { source ->
                val request = speechRecognizerRequest {
                    audioSource = source
                }
                recognizer.startRecognition(request)
                    .takeWhile { resp ->
                        when (resp) {
                            is SpeechRecognizerResponse.FinalTextResponse -> {
                                val piece = resp.text.trim()
                                if (piece.isNotEmpty()) {
                                    if (sb.isNotEmpty()) sb.append(' ')
                                    sb.append(piece)
                                }
                                true
                            }
                            is SpeechRecognizerResponse.ErrorResponse -> {
                                streamError = resp.e
                                false
                            }
                            is SpeechRecognizerResponse.CompletedResponse -> false
                            else -> true
                        }
                    }
                    .collect { }
            }

            streamError?.let { return@withContext Result.failure(it) }
            val resultText = sb.toString().trim()
            if (resultText.isBlank()) {
                Result.failure(IllegalStateException("No speech recognized by on-device Gemini Nano speech model"))
            } else {
                Result.success(resultText)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gemini Nano audio re-transcription failed", e)
            Result.failure(e)
        }
    }

    private fun parseNanoSummaryWithFallback(
        raw: String,
        originalTranscript: String,
        maxActionItems: Int
    ): SummaryResult {
        val jsonCandidate = extractJsonObject(raw)
        if (jsonCandidate != null) {
            return summarizer.parseSummaryJson(jsonCandidate, maxActionItems)
        }
        val cleanText = raw.trim()
        val firstLine = cleanText.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val fallbackTitle = firstLine
            .split(Regex("\\s+"))
            .take(6)
            .joinToString(" ")
            .trimEnd('.', ',', ':', ';')
            .ifBlank {
                originalTranscript.trim().split(Regex("\\s+")).take(5).joinToString(" ").ifBlank { "Captured Note" }
            }
        return SummaryResult(
            title = fallbackTitle,
            summary = cleanText,
            keyPoints = emptyList(),
            actionItems = emptyList()
        )
    }

    private fun extractJsonObject(raw: String): String? {
        val trimmed = raw
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else null
    }

    private fun truncateForNano(text: String, maxChars: Int): String {
        val clean = text.trim()
        if (clean.length <= maxChars) return clean
        val headChars = (maxChars * 0.7f).toInt()
        val tailChars = maxChars - headChars
        return clean.take(headChars) + "\n...[middle omitted]...\n" + clean.takeLast(tailChars)
    }

    private fun mapFeatureStatus(status: Int, label: String): NanoStatus {
        return when (status) {
            FeatureStatus.AVAILABLE -> NanoStatus.Available
            FeatureStatus.DOWNLOADABLE -> NanoStatus.Downloadable
            FeatureStatus.DOWNLOADING -> NanoStatus.Downloading(0L)
            else -> NanoStatus.Unavailable("$label is not supported on this device")
        }
    }

    companion object {
        private const val TAG = "GeminiNanoEngine"
        private const val MAX_NANO_TRANSCRIPT_CHARS = 7_500
        private const val MAX_NANO_DIGEST_CHARS = 7_500
        private const val MAX_NANO_VOICE_SYSTEM_CHARS = 2_400
    }
}
