package com.harkenizer.app.gemini

import android.util.Base64
import android.util.Log
import com.harkenizer.app.data.AppSettings
import com.harkenizer.app.data.DefaultCategories
import com.harkenizer.app.data.DigestPeriodHelper
import com.harkenizer.app.data.DigestPeriodType
import com.harkenizer.app.data.TodoGenerationLevel
import com.harkenizer.app.data.TranscriptEntity
import com.harkenizer.app.data.TranscriptSource
import com.harkenizer.app.voice.SpeakerSegment
import com.harkenizer.app.voice.VoiceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class SummaryResult(
    val title: String,
    val summary: String,
    val keyPoints: List<String>,
    val actionItems: List<String>,
    val category: String = "Other",
    val tags: List<String> = emptyList(),
    val isLowSubstance: Boolean = false,
    val formattedTranscript: String? = null,
    val speakerSegments: List<SpeakerSegment> = emptyList(),
    val inputTokens: Int = 0,
    val outputTokens: Int = 0
) {
    fun keyPointsJson(): String = JSONArray(keyPoints).toString()
    fun actionItemsJson(): String = JSONArray(actionItems).toString()
    fun tagsJson(): String = JSONArray(tags).toString()
    fun speakerSegmentsJson(): String? =
        speakerSegments.takeIf { it.isNotEmpty() }?.let { SpeakerSegment.listToJson(it) }
}

data class DigestTodoItem(
    val text: String,
    val sourceTranscriptId: Long? = null
)

data class PeriodDigestResult(
    val title: String,
    val summary: String,
    val highlights: List<String>,
    val todoItems: List<String>,
    val todoEntries: List<DigestTodoItem> = todoItems.map { DigestTodoItem(it) },
    val inputTokens: Int = 0,
    val outputTokens: Int = 0
)

data class BatchSummaryResponse(
    val resultsById: Map<Long, SummaryResult>,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0
)

data class AvailableGeminiModels(
    val summaryModels: List<String>,
    val liveModels: List<String>
)

class RetryableGeminiException(message: String) : IllegalStateException(message)

class QuotaExceededGeminiException(message: String) : IllegalStateException(message)

class ModelNotFoundGeminiException(val model: String, message: String) : IllegalStateException(message)

/**
 * Calls Google Gemini REST API to summarize, categorize, tag, assess substance,
 * and produce a clean speaker-diarized script transcript (listening directly to the
 * saved audio recording when available for accurate speaker identification).
 */
class GeminiSummarizer {

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(150, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .build()

    /**
     * Lightweight free check to verify that a user's Gemini API key is valid and active.
     */
    suspend fun verifyApiKey(apiKey: String): Result<Unit> = withContext(Dispatchers.IO) {
        val trimmed = apiKey.trim()
        if (trimmed.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Please paste your Gemini API key first."))
        }
        val url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1&key=$trimmed"
        val request = Request.Builder().url(url).get().build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    Result.success(Unit)
                } else {
                    val bodyStr = response.body?.string().orEmpty()
                    val apiMsg = parseGeminiError(bodyStr)
                    val friendly = when {
                        response.code == 400 || response.code == 403 ->
                            "Key not accepted. Make sure you copied the full key starting with AIza..."
                        !apiMsg.isNullOrBlank() -> apiMsg
                        else -> "Verification failed (HTTP ${response.code})"
                    }
                    Result.failure(IllegalStateException(friendly))
                }
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Network error: ${e.message ?: "check internet connection"}"))
        }
    }

    /**
     * Fetches the live list of summary and Bidi/Live Gemini models enabled for [apiKey].
     */
    suspend fun fetchAvailableModels(apiKey: String): Result<AvailableGeminiModels> = withContext(Dispatchers.IO) {
        val trimmed = apiKey.trim()
        if (trimmed.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Gemini API key is not set"))
        }
        val url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100&key=$trimmed"
        val request = Request.Builder().url(url).get().build()
        try {
            client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val apiMsg = parseGeminiError(bodyStr) ?: "HTTP ${response.code}"
                    return@withContext Result.failure(IllegalStateException("Could not load models: $apiMsg"))
                }
                Result.success(parseAvailableModelsJson(bodyStr))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Network error loading models: ${e.message ?: "check internet connection"}"))
        }
    }

    suspend fun summarize(
        transcript: String,
        apiKey: String,
        model: String,
        audioFilePath: String? = null,
        voiceProfiles: List<VoiceProfile> = emptyList(),
        todoLevel: TodoGenerationLevel = TodoGenerationLevel.MEDIUM,
        includeAudio: Boolean = false
    ): Result<SummaryResult> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key is not set"))
        }
        if (transcript.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Transcript is empty"))
        }

        val audioFile = if (includeAudio) {
            audioFilePath?.let { File(it) }?.takeIf {
                it.exists() && it.length() in 1024L..MAX_INLINE_AUDIO_BYTES
            }
        } else {
            null
        }
        val hasAudio = audioFile != null

        // Attach enrolled Voice Profile reference clips when we have recording audio to match against
        val attachedProfiles = if (hasAudio) {
            var remainingBudget = MAX_TOTAL_PROFILE_AUDIO_BYTES
            voiceProfiles.mapNotNull { profile ->
                val f = File(profile.audioFilePath)
                if (f.exists() && f.length() in 1024L..MAX_SINGLE_PROFILE_AUDIO_BYTES && f.length() <= remainingBudget) {
                    remainingBudget -= f.length()
                    profile to f
                } else {
                    null
                }
            }.take(MAX_VOICE_PROFILES)
        } else {
            emptyList()
        }

        val categoryList = DefaultCategories.ALL.joinToString(", ")

        val sourceInstruction = when {
            hasAudio && attachedProfiles.isNotEmpty() -> {
                val names = attachedProfiles.joinToString(", ") { "\"${it.first.name}\"" }
                "You are given ${attachedProfiles.size} KNOWN VOICE PROFILE reference audio clips ($names), " +
                    "followed by the MAIN RECORDING to transcribe and summarize (plus a rough offline draft transcript for reference). " +
                    "Listen carefully to the vocal characteristics (pitch, timbre, tone, cadence, accent) of each speaker in the MAIN RECORDING " +
                    "and compare them against the KNOWN VOICE PROFILES."
            }
            hasAudio -> {
                "Listen carefully to the attached audio recording (a rough offline draft transcript is also included for reference). " +
                    "Use the actual voices in the audio to produce a clean, accurate, speaker-diarized script transcript."
            }
            else -> {
                "Analyze the transcript below (captured by a wearable AI pendant or voice chat) and format it cleanly as a speaker-diarized script."
            }
        }

        val voiceRecognitionRules = if (attachedProfiles.isNotEmpty()) {
            val names = attachedProfiles.joinToString(", ") { "\"${it.first.name}\"" }
            """
            - VOICE RECOGNITION: You have enrolled voice samples for: $names. Whenever a voice in the MAIN RECORDING clearly matches one of these voice profiles, label EVERY turn by that speaker with that exact profile name (e.g. "${attachedProfiles.first().first.name}:").
            - Only use a profile name when the voice genuinely matches. For any speaker whose voice does NOT match an enrolled profile, use "Speaker 1:", "Speaker 2:", etc. (keep "You:" / "Gemini:" if it is a Gemini Live chat).
            """.trimIndent()
        } else {
            """
            - Prefix EVERY turn with a speaker label followed by a colon (e.g., "Speaker 1:", "Speaker 2:", or real names if speakers are clearly named in the conversation; keep "You:" / "Gemini:" if it is a Gemini Live chat).
            """.trimIndent()
        }

        val speakerSegmentsField = if (hasAudio) {
            """
              "speakerSegments": [
                { "label": "Speaker 1", "startSec": 1.0, "endSec": 7.5 }
              ],
            """.trimIndent()
        } else {
            ""
        }

        val speakerSegmentsRule = if (hasAudio) {
            """

            Rules for "speakerSegments":
            - Include one entry per distinct speaker label that appears in "formattedTranscript" (matching the exact label string without the colon).
            - For each speaker, give startSec and endSec (in seconds from the start of the MAIN RECORDING) pointing to the single cleanest 4 to 9 second solo window where ONLY that speaker is talking with minimal background noise or overlap.
            """.trimIndent()
        } else {
            ""
        }

        val actionItemsPromptField = if (todoLevel.isEnabled) {
            "[\"Any specific task, reminder, or follow-up mentioned (empty array if none; at most ${todoLevel.maxRecordingTodos})\"]"
        } else {
            "[]"
        }
        val actionItemsRules = buildRecordingActionItemsRule(todoLevel)

        val prompt = """
            $sourceInstruction
            Return ONLY valid JSON with these exact fields:
            {
              "title": "Short 3-6 word title",
              "summary": "Clear, concise 1-3 sentence summary of what was said",
              "keyPoints": ["Concise key point 1", "Concise key point 2"],
              "actionItems": $actionItemsPromptField,
              "category": "Pick the single best category from: $categoryList",
              "tags": ["0 to 3 short lowercase tags describing topics, people, or projects"],
              "isLowSubstance": false,
              $speakerSegmentsField
              "formattedTranscript": "Speaker 1: First line spoken...\nSpeaker 2: Reply from second speaker...\nSpeaker 1: Follow-up..."
            }

            Rules for "formattedTranscript":
            - Format it like a clean dialogue script with one speaker turn per line, separated by \n.
            $voiceRecognitionRules
            - Distinguish different speakers accurately whenever the voice changes. If only one person speaks, break longer thoughts into clean paragraphs prefixed with their label.
            - Fix obvious speech-to-text typos and add natural punctuation, while staying faithful to what was actually said.
            $speakerSegmentsRule

            Rules for "actionItems":
            $actionItemsRules

            Set "isLowSubstance" to true ONLY if the recording has little to no lasting value—such as accidental noise, garbled fragments, one-line greetings, brief small talk ("okay thanks", "see you later"), or filler chatter with no useful information, ideas, decisions, or tasks. Otherwise set it to false.

            Draft Transcript:
            $transcript
        """.trimIndent()

        val partsArray = JSONArray()
        attachedProfiles.forEachIndexed { idx, (profile, profileFile) ->
            try {
                val b64 = Base64.encodeToString(profileFile.readBytes(), Base64.NO_WRAP)
                partsArray.put(
                    JSONObject().put(
                        "text",
                        "KNOWN VOICE PROFILE #${idx + 1} — Exact Name: \"${profile.name}\""
                    )
                )
                partsArray.put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject().apply {
                            put("mimeType", mimeTypeForFile(profileFile))
                            put("data", b64)
                        }
                    )
                )
            } catch (e: Exception) {
                Log.w(TAG, "Skipping voice profile '${profile.name}': ${e.message}")
            }
        }
        if (audioFile != null) {
            try {
                if (attachedProfiles.isNotEmpty()) {
                    partsArray.put(
                        JSONObject().put(
                            "text",
                            "MAIN RECORDING TO TRANSCRIBE, IDENTIFY SPEAKERS, AND SUMMARIZE:"
                        )
                    )
                }
                val audioBytes = audioFile.readBytes()
                val audioB64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
                partsArray.put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject().apply {
                            put("mimeType", mimeTypeForFile(audioFile))
                            put("data", audioB64)
                        }
                    )
                )
            } catch (e: Exception) {
                Log.w(TAG, "Could not attach audio file for diarization, using text only: ${e.message}")
            }
        }
        partsArray.put(JSONObject().put("text", prompt))

        val cleanModel = model.removePrefix("models/").ifBlank { AppSettings.DEFAULT_SUMMARY_MODEL }
        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", partsArray)
                    }
                )
            )
            put("generationConfig", buildGenerationConfig(cleanModel, maxOutputTokens = 4096))
        }

        executeGenerateContent(payload, apiKey, cleanModel, "summarize").map { (text, inputTokens, outputTokens) ->
            parseSummaryJson(text, todoLevel.maxRecordingTodos).copy(
                inputTokens = inputTokens,
                outputTokens = outputTokens
            )
        }
    }

    /**
     * Summarizes multiple queued text transcripts in a single Gemini API request to drastically
     * reduce per-request prompt overhead and credit burn.
     */
    suspend fun summarizeBatch(
        entries: List<TranscriptEntity>,
        apiKey: String,
        model: String,
        todoLevel: TodoGenerationLevel = TodoGenerationLevel.MEDIUM
    ): Result<BatchSummaryResponse> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key is not set"))
        }
        val validEntries = entries.filter { it.transcript.isNotBlank() }.take(MAX_BATCH_ITEMS)
        if (validEntries.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No transcripts to summarize"))
        }

        val categoryList = DefaultCategories.ALL.joinToString(", ")
        val actionItemsRule = buildRecordingActionItemsRule(todoLevel)
        val actionItemsField = if (todoLevel.isEnabled) {
            "[\"Any specific task, reminder, or follow-up mentioned (empty array if none; at most ${todoLevel.maxRecordingTodos})\"]"
        } else {
            "[]"
        }

        val corpusBuilder = StringBuilder()
        var includedCount = 0
        for (item in validEntries) {
            val block = buildString {
                append("=== [Recording ID: ").append(item.id).append("] ===\n")
                append(item.transcript.trim().take(6_000)).append("\n\n")
            }
            if (includedCount > 0 && corpusBuilder.length + block.length > MAX_BATCH_INPUT_CHARS) break
            corpusBuilder.append(block)
            includedCount++
        }

        val prompt = """
            Analyze each recorded conversation below independently and return ONLY a valid JSON array with one object per Recording ID:
            [
              {
                "id": 123,
                "title": "Short 3-6 word title",
                "summary": "Clear, concise 1-3 sentence summary of what was said",
                "keyPoints": ["Concise key point 1", "Concise key point 2"],
                "actionItems": $actionItemsField,
                "category": "Pick the single best category from: $categoryList",
                "tags": ["0 to 3 short lowercase tags"],
                "isLowSubstance": false,
                "formattedTranscript": "Speaker 1: Clean punctuated dialogue..."
              }
            ]

            Rules:
            - Return an entry for every Recording ID provided, preserving its exact numeric "id".
            - Format "formattedTranscript" cleanly with speaker labels (e.g. "Speaker 1:", "Speaker 2:", or "You:"/"Gemini:") separated by \n.
            $actionItemsRule
            - Set "isLowSubstance" to true ONLY if that recording has little to no lasting value (noise, fragments, small talk with no useful info/decisions/tasks).

            Recordings:
            $corpusBuilder
        """.trimIndent()

        val cleanModel = model.removePrefix("models/").ifBlank { AppSettings.DEFAULT_SUMMARY_MODEL }
        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    }
                )
            )
            put("generationConfig", buildGenerationConfig(cleanModel, maxOutputTokens = 8192))
        }

        executeGenerateContent(payload, apiKey, cleanModel, "batch summarize").map { (text, inputTokens, outputTokens) ->
            val parsedMap = parseBatchSummaryJson(text, todoLevel.maxRecordingTodos)
            BatchSummaryResponse(
                resultsById = parsedMap,
                inputTokens = inputTokens,
                outputTokens = outputTokens
            )
        }
    }

    /**
     * Generates a consolidated Daily or Weekly executive digest + deduplicated TODO list
     * across all recordings captured during [periodLabel].
     */
    suspend fun generatePeriodDigest(
        periodType: String,
        periodLabel: String,
        transcripts: List<TranscriptEntity>,
        apiKey: String,
        model: String,
        todoLevel: TodoGenerationLevel = TodoGenerationLevel.MEDIUM
    ): Result<PeriodDigestResult> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key is not set"))
        }
        if (transcripts.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No recordings found for $periodLabel"))
        }

        val substantive = transcripts.filter { !it.isLowSubstance }
        val selected = if (substantive.isNotEmpty()) substantive else transcripts
        val timeFmt = SimpleDateFormat("EEE MMM d, h:mm a", Locale.US)

        val corpusBuilder = StringBuilder()
        for (item in selected) {
            val block = buildString {
                append("--- [Recording ID: ").append(item.id).append(" | ")
                append(timeFmt.format(Date(item.timestampMs))).append("] ")
                append(item.title?.takeIf { it.isNotBlank() } ?: "Recording #${item.id}")
                append(" (").append(item.category).append(")")
                if (item.source == TranscriptSource.GEMINI_LIVE) {
                    append(" [Gemini Live Q&A]")
                }
                append(" ---\n")
                if (!item.summary.isNullOrBlank()) {
                    append("Summary: ").append(item.summary).append("\n")
                }
                val actions = item.actionItems()
                if (actions.isNotEmpty()) {
                    append("Action Items: ").append(actions.joinToString("; ")).append("\n")
                }
                val body = item.transcript.trim()
                if (body.isNotBlank()) {
                    append("Transcript: ").append(body.take(1800)).append("\n")
                }
                append("\n")
            }
            if (corpusBuilder.length + block.length > MAX_DIGEST_INPUT_CHARS) break
            corpusBuilder.append(block)
        }

        val periodWord = if (periodType == DigestPeriodType.WEEKLY) "weekly" else "daily"
        val digestTodoPromptField = if (todoLevel.isEnabled) {
            """[{"text": "Specific concrete action/TODO item 1", "recordingId": 42}]"""
        } else {
            "[]"
        }
        val digestTodoRules = buildDigestTodoRules(periodType, todoLevel)
        val prompt = """
            Review the user's recorded conversations and notes for $periodLabel and write a cohesive $periodWord briefing with clear, actionable TODO items.
            Return ONLY valid JSON with these exact fields:
            {
              "title": "Short descriptive $periodWord heading (3-7 words)",
              "summary": "Cohesive 2-5 sentence overview synthesizing main themes, decisions, and outcomes from $periodLabel",
              "highlights": ["Key highlight or decision 1", "Key highlight 2"],
              "todoItems": $digestTodoPromptField
            }

            Rules:
            $digestTodoRules
            - Keep highlights specific and non-redundant (up to 6 items).

            Recordings ($periodLabel):
            $corpusBuilder
        """.trimIndent()

        val cleanModel = model.removePrefix("models/").ifBlank { AppSettings.DEFAULT_SUMMARY_MODEL }
        val partsArray = JSONArray().put(JSONObject().put("text", prompt))
        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", partsArray)
                    }
                )
            )
            put("generationConfig", buildGenerationConfig(cleanModel, maxOutputTokens = 4096))
        }

        executeGenerateContent(payload, apiKey, cleanModel, "period digest").map { (text, inputTokens, outputTokens) ->
            parsePeriodDigestJson(
                raw = text,
                fallbackLabel = periodLabel,
                maxTodoItems = todoLevel.maxDigestTodos(periodType)
            ).copy(
                inputTokens = inputTokens,
                outputTokens = outputTokens
            )
        }
    }

    private fun executeGenerateContent(
        payload: JSONObject,
        apiKey: String,
        cleanModel: String,
        errorLabel: String,
        allowFallback: Boolean = true,
        allowStripThinking: Boolean = true
    ): Result<Triple<String, Int, Int>> {
        val url =
            "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent?key=$apiKey"
        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val apiMsg = parseGeminiError(bodyStr) ?: "HTTP ${response.code}"
                    Log.e(TAG, "Gemini $errorLabel failed (${response.code}): $apiMsg")

                    // Retry once without thinkingConfig if this model rejects the parameter
                    if (response.code == 400 &&
                        allowStripThinking &&
                        apiMsg.lowercase().contains("thinking") &&
                        payload.optJSONObject("generationConfig")?.has("thinkingConfig") == true
                    ) {
                        val stripped = JSONObject(payload.toString())
                        stripped.optJSONObject("generationConfig")?.remove("thinkingConfig")
                        Log.w(TAG, "Retrying $errorLabel for $cleanModel without thinkingConfig")
                        return executeGenerateContent(
                            payload = stripped,
                            apiKey = apiKey,
                            cleanModel = cleanModel,
                            errorLabel = errorLabel,
                            allowFallback = allowFallback,
                            allowStripThinking = false
                        )
                    }

                    val classified = classifyApiError(response.code, apiMsg, cleanModel)
                    if (classified is ModelNotFoundGeminiException &&
                        allowFallback &&
                        cleanModel != AppSettings.DEFAULT_SUMMARY_MODEL
                    ) {
                        val fallbackModel = AppSettings.DEFAULT_SUMMARY_MODEL
                        Log.w(TAG, "Model '$cleanModel' not found; falling back once to '$fallbackModel'")
                        val fallbackPayload = JSONObject(payload.toString())
                        val maxTok = fallbackPayload.optJSONObject("generationConfig")
                            ?.optInt("maxOutputTokens", 4096) ?: 4096
                        fallbackPayload.put("generationConfig", buildGenerationConfig(fallbackModel, maxTok))
                        return executeGenerateContent(
                            payload = fallbackPayload,
                            apiKey = apiKey,
                            cleanModel = fallbackModel,
                            errorLabel = errorLabel,
                            allowFallback = false,
                            allowStripThinking = true
                        )
                    }
                    return Result.failure(classified)
                }

                val root = JSONObject(bodyStr)
                val text = extractResponseText(root)

                if (text.isBlank()) {
                    return Result.failure(IllegalStateException("Gemini returned an empty response"))
                }

                val usageMeta = root.optJSONObject("usageMetadata")
                val inputTokens = usageMeta?.optInt("promptTokenCount", 0) ?: 0
                val outputTokens = usageMeta?.optInt("candidatesTokenCount", 0) ?: 0
                Result.success(Triple(text, inputTokens, outputTokens))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gemini $errorLabel exception", e)
            val isTimeout = e is java.net.SocketTimeoutException || e is java.io.InterruptedIOException
            if (isTimeout) {
                return Result.failure(
                    RetryableGeminiException(
                        "Request timed out waiting for $cleanModel. Try gemini-3.5-flash-lite in Settings for faster responses."
                    )
                )
            }
            val isNetworkTransient = e is java.io.IOException
            Result.failure(if (isNetworkTransient) RetryableGeminiException(e.message ?: "Network error") else e)
        }
    }

    internal fun buildRecordingActionItemsRule(todoLevel: TodoGenerationLevel): String {
        val sharedLiveQaRule =
            "- ONLY include NEW tasks, commitments, or follow-ups created in this conversation. If this is a Gemini Live Q&A where Gemini is merely reading back existing to-dos, reminders, calendar events, or summaries of past recordings, return []."
        return when (todoLevel) {
            TodoGenerationLevel.OFF ->
                "- TODO generation is currently DISABLED by the user. ALWAYS return [] for \"actionItems\"."
            TodoGenerationLevel.LOW -> """
                - TODO volume is set to LOW: be very selective and include ONLY critical commitments, urgent tasks, or explicit deadlines (at most ${todoLevel.maxRecordingTodos} items; prefer [] if nothing urgent was committed).
                $sharedLiveQaRule
            """.trimIndent()
            TodoGenerationLevel.MEDIUM -> """
                - TODO volume is set to MEDIUM: include clear, concrete tasks, commitments, or follow-ups (at most ${todoLevel.maxRecordingTodos} items; empty array [] if none).
                $sharedLiveQaRule
            """.trimIndent()
            TodoGenerationLevel.HIGH -> """
                - TODO volume is set to HIGH: thoroughly capture specific tasks, reminders, follow-up ideas, and next steps mentioned (up to ${todoLevel.maxRecordingTodos} items; empty array [] if none).
                $sharedLiveQaRule
            """.trimIndent()
        }
    }

    internal fun buildDigestTodoRules(periodType: String, todoLevel: TodoGenerationLevel): String {
        if (!todoLevel.isEnabled) {
            return "- TODO generation is currently DISABLED by the user. ALWAYS return [] for \"todoItems\"."
        }
        val maxItems = todoLevel.maxDigestTodos(periodType)
        val volumeGuidance = when (todoLevel) {
            TodoGenerationLevel.OFF -> ""
            TodoGenerationLevel.LOW ->
                "- TODO volume is set to LOW: be very selective and include ONLY critical commitments, urgent tasks, or explicit deadlines (at most $maxItems items; return [] if there are none)."
            TodoGenerationLevel.MEDIUM ->
                "- TODO volume is set to MEDIUM: extract concrete, genuine tasks, follow-ups, commitments, or reminders (at most $maxItems items; return [] if there are no clear tasks)."
            TodoGenerationLevel.HIGH ->
                "- TODO volume is set to HIGH: thoroughly extract tasks, reminders, follow-ups, commitments, and helpful next steps across the recordings (at most $maxItems items; return [] if there are none)."
        }
        return """
            $volumeGuidance
            - For each TODO in "todoItems", set "recordingId" to the numeric Recording ID from [Recording ID: N] that generated it (or null if synthesized across multiple recordings).
            - Merge duplicate or overlapping TODO items and phrase each one as a crisp imperative task starting with a verb.
            - Do NOT re-extract or duplicate existing TODOs, calendar events, or reminders that Gemini merely read aloud during a [Gemini Live Q&A] recap.
        """.trimIndent()
    }

    internal fun parsePeriodDigestJson(
        raw: String,
        fallbackLabel: String,
        maxTodoItems: Int = 12
    ): PeriodDigestResult {
        val cleaned = raw
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return try {
            val obj = JSONObject(cleaned)
            val title = obj.optString("title").trim().ifBlank { "$fallbackLabel Summary" }
            val summary = obj.optString("summary").trim().ifBlank { cleaned }
            val highlights = jsonArrayToList(obj.optJSONArray("highlights")).take(6)
            val todoEntries = if (maxTodoItems <= 0) {
                emptyList()
            } else {
                parseDigestTodos(obj.optJSONArray("todoItems")).take(maxTodoItems)
            }
            PeriodDigestResult(
                title = title,
                summary = summary,
                highlights = highlights,
                todoItems = todoEntries.map { it.text },
                todoEntries = todoEntries
            )
        } catch (_: Exception) {
            PeriodDigestResult(
                title = "$fallbackLabel Summary",
                summary = cleaned,
                highlights = emptyList(),
                todoItems = emptyList(),
                todoEntries = emptyList()
            )
        }
    }

    private fun parseDigestTodos(arr: JSONArray?): List<DigestTodoItem> {
        if (arr == null) return emptyList()
        val seenKeys = HashSet<String>()
        val result = ArrayList<DigestTodoItem>()
        for (i in 0 until arr.length()) {
            val raw = arr.opt(i) ?: continue
            val entry = when (raw) {
                is JSONObject -> {
                    val text = raw.optString("text").trim()
                    if (text.isBlank()) continue
                    val recId = if (raw.isNull("recordingId")) {
                        null
                    } else {
                        raw.optLong("recordingId", -1L).takeIf { it > 0L }
                    }
                    DigestTodoItem(text = text, sourceTranscriptId = recId)
                }
                else -> {
                    val text = raw.toString().trim()
                    if (text.isBlank()) continue
                    DigestTodoItem(text = text, sourceTranscriptId = null)
                }
            }
            if (seenKeys.add(DigestPeriodHelper.normalizeTodoKey(entry.text))) {
                result += entry
            }
        }
        return result
    }

    private fun mimeTypeForFile(file: File): String {
        return when (file.extension.lowercase()) {
            "wav" -> "audio/wav"
            "m4a", "mp4", "aac" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "ogg", "opus" -> "audio/ogg"
            "flac" -> "audio/flac"
            "3gp" -> "audio/3gpp"
            else -> "audio/wav"
        }
    }

    internal fun parseBatchSummaryJson(
        raw: String,
        maxActionItems: Int = TodoGenerationLevel.MEDIUM.maxRecordingTodos
    ): Map<Long, SummaryResult> {
        val cleaned = raw
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val array = try {
            if (cleaned.startsWith("{")) {
                val root = JSONObject(cleaned)
                root.optJSONArray("items")
                    ?: root.optJSONArray("summaries")
                    ?: root.optJSONArray("recordings")
                    ?: JSONArray()
            } else {
                JSONArray(cleaned)
            }
        } catch (_: Exception) {
            return emptyMap()
        }

        val out = LinkedHashMap<Long, SummaryResult>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optLong("id", -1L)
            if (id <= 0L) continue
            out[id] = parseSummaryJsonObject(obj, maxActionItems)
        }
        return out
    }

    internal fun parseSummaryJson(
        raw: String,
        maxActionItems: Int = TodoGenerationLevel.MEDIUM.maxRecordingTodos
    ): SummaryResult {
        val cleaned = raw
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        return try {
            parseSummaryJsonObject(JSONObject(cleaned), maxActionItems)
        } catch (_: Exception) {
            SummaryResult(
                title = "Captured Note",
                summary = cleaned,
                keyPoints = emptyList(),
                actionItems = emptyList()
            )
        }
    }

    private fun parseSummaryJsonObject(
        obj: JSONObject,
        maxActionItems: Int
    ): SummaryResult {
        val title = obj.optString("title").ifBlank { "Captured Note" }
        val summary = obj.optString("summary").ifBlank { "" }
        val keyPoints = jsonArrayToList(obj.optJSONArray("keyPoints"))
        val actionItems = if (maxActionItems <= 0) {
            emptyList()
        } else {
            jsonArrayToList(obj.optJSONArray("actionItems")).take(maxActionItems)
        }
        val category = obj.optString("category").trim().ifBlank { "Other" }
        val tags = jsonArrayToList(obj.optJSONArray("tags"))
            .map { it.lowercase().removePrefix("#").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(5)
        val isLowSubstance = obj.optBoolean("isLowSubstance", false)
        val formattedTranscript = obj.optString("formattedTranscript")
            .trim()
            .takeIf { it.isNotBlank() }
        val speakerSegments = obj.optJSONArray("speakerSegments")?.let { arr ->
            (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let { SpeakerSegment.fromJson(it) }
            }
        }.orEmpty()

        return SummaryResult(
            title = title,
            summary = summary,
            keyPoints = keyPoints,
            actionItems = actionItems,
            category = category,
            tags = tags,
            isLowSubstance = isLowSubstance,
            formattedTranscript = formattedTranscript,
            speakerSegments = speakerSegments
        )
    }

    private fun jsonArrayToList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return List(arr.length()) { i -> arr.optString(i).trim() }.filter { it.isNotEmpty() }
    }

    private fun parseGeminiError(body: String): String? {
        return try {
            JSONObject(body).optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val TAG = "GeminiSummarizer"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        // Keep inline base64 audio safely under Gemini's 20 MB request ceiling (~7.5 min of 16kHz WAV or ~25 min of M4A)
        private const val MAX_INLINE_AUDIO_BYTES = 12L * 1024L * 1024L
        private const val MAX_SINGLE_PROFILE_AUDIO_BYTES = 512L * 1024L
        private const val MAX_TOTAL_PROFILE_AUDIO_BYTES = 3L * 1024L * 1024L
        private const val MAX_VOICE_PROFILES = 12
        private const val MAX_DIGEST_INPUT_CHARS = 36_000
        private const val MAX_BATCH_INPUT_CHARS = 16_000
        private const val MAX_BATCH_ITEMS = 4

        private val EXCLUDED_MODEL_MARKERS = listOf(
            "embedding", "imagen", "veo", "tts", "aqa", "robotics",
            "computer-use", "image", "tuning", "vision", "deep-research",
            "thinking", "nano-banana", "learnlm", "gemma", "customtools",
            "-exp", "-latest"
        )
        private val LIVE_ONLY_MARKERS = listOf("live", "native-audio", "transcribe")
        private val DATED_SNAPSHOT_REGEX = Regex("""(-\d{3}|-\d{2}-\d{2}|-\d{2}-\d{4})$""")
        private const val MAX_DISPLAYED_SUMMARY_MODELS = 4
        private const val MAX_DISPLAYED_LIVE_MODELS = 3
        private val PREFERRED_SUMMARY_ORDER = listOf(
            "gemini-3.5-flash-lite",
            "gemini-3.8-flash",
            "gemini-4-hydrogen",
            "gemini-4-carbon",
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash",
            "gemini-2.5-pro"
        )
        private val PREFERRED_LIVE_ORDER = listOf(
            "gemini-3.8-live",
            "gemini-live-1",
            "gemini-4-live",
            "gemini-2.5-flash-native-audio-preview-12-2025"
        )

        private val LIMIT_REGEX = Regex("""limit:\s*(\d+)""", RegexOption.IGNORE_CASE)
        private val RETRY_HOURS_REGEX = Regex("""retry in\s+(\d+)h(?:(\d+)m)?""", RegexOption.IGNORE_CASE)

        internal fun buildThinkingConfig(model: String): JSONObject? {
            val lower = model.removePrefix("models/").lowercase()
            return when {
                lower.contains("3.5-flash-lite") -> JSONObject().put("thinkingLevel", "MINIMAL")
                lower.contains("gemini-3") || lower.contains("gemini-4") -> JSONObject().put("thinkingLevel", "LOW")
                lower.contains("2.5-flash") -> JSONObject().put("thinkingBudget", 0)
                else -> null
            }
        }

        internal fun buildGenerationConfig(model: String, maxOutputTokens: Int): JSONObject {
            return JSONObject().apply {
                put("temperature", 0.2)
                put("responseMimeType", "application/json")
                put("maxOutputTokens", maxOutputTokens)
                buildThinkingConfig(model)?.let { put("thinkingConfig", it) }
            }
        }

        internal fun extractResponseText(root: JSONObject): String {
            val parts = root.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: return ""

            val nonThoughtTexts = mutableListOf<String>()
            val allTexts = mutableListOf<String>()
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val text = part.optString("text", "")
                if (text.isBlank()) continue
                allTexts += text
                if (!part.optBoolean("thought", false)) {
                    nonThoughtTexts += text
                }
            }
            val chosen = if (nonThoughtTexts.isNotEmpty()) nonThoughtTexts else allTexts
            return chosen.joinToString("\n").trim()
        }

        internal fun describeSummaryModel(model: String): String {
            val lower = model.removePrefix("models/").lowercase()
            return when {
                lower.contains("flash-lite") ->
                    "Fastest & lowest cost — great for quick voice transcription & summaries"
                lower.contains("3.8-flash") || lower.contains("2.5-flash") ->
                    "Balanced speed, audio accuracy & speaker diarization"
                lower.contains("hydrogen") || lower.contains("helium") ->
                    "Next-gen fast multimodal for voice & transcripts"
                lower.contains("carbon") || lower.contains("neon") || lower.contains("pro") ->
                    "Deepest reasoning for complex meetings (slower, higher cost)"
                else ->
                    "Multimodal Gemini model for voice transcription & summaries"
            }
        }

        internal fun parseAvailableModelsJson(body: String): AvailableGeminiModels {
            val root = try {
                JSONObject(body)
            } catch (_: Exception) {
                return AvailableGeminiModels(emptyList(), emptyList())
            }
            val models = root.optJSONArray("models") ?: return AvailableGeminiModels(emptyList(), emptyList())
            val summary = LinkedHashSet<String>()
            val live = LinkedHashSet<String>()

            for (i in 0 until models.length()) {
                val obj = models.optJSONObject(i) ?: continue
                val cleanName = obj.optString("name").removePrefix("models/").trim()
                if (cleanName.isBlank()) continue
                val lower = cleanName.lowercase()
                if (!lower.startsWith("gemini-")) continue
                if (lower.startsWith("gemini-1.") || lower.startsWith("gemini-2.0")) continue
                if (EXCLUDED_MODEL_MARKERS.any { lower.contains(it) }) continue

                val methods = obj.optJSONArray("supportedGenerationMethods") ?: continue
                var supportsGenerate = false
                var supportsBidi = false
                for (j in 0 until methods.length()) {
                    when (methods.optString(j)) {
                        "generateContent" -> supportsGenerate = true
                        "bidiGenerateContent" -> supportsBidi = true
                    }
                }
                val isDatedSnapshot = DATED_SNAPSHOT_REGEX.containsMatchIn(lower)
                if (supportsBidi &&
                    (!isDatedSnapshot || cleanName == "gemini-2.5-flash-native-audio-preview-12-2025")
                ) {
                    live += cleanName
                }
                if (supportsGenerate &&
                    !isDatedSnapshot &&
                    LIVE_ONLY_MARKERS.none { lower.contains(it) }
                ) {
                    summary += cleanName
                }
            }

            fun sortWithPriority(items: Set<String>, preferred: List<String>, maxCount: Int): List<String> {
                val rank = preferred.withIndex().associate { (idx, name) -> name to idx }
                val nonPreview = items.filterNot { it.lowercase().contains("preview") }
                val base = if (nonPreview.isNotEmpty()) nonPreview else items.toList()
                return base.sortedWith(
                    compareBy<String>(
                        { rank[it] ?: Int.MAX_VALUE },
                        { it }
                    )
                ).take(maxCount)
            }

            val sortedLive = run {
                val rank = PREFERRED_LIVE_ORDER.withIndex().associate { (idx, name) -> name to idx }
                live.sortedWith(
                    compareBy<String>(
                        { rank[it] ?: Int.MAX_VALUE },
                        { it }
                    )
                ).take(MAX_DISPLAYED_LIVE_MODELS)
            }

            return AvailableGeminiModels(
                summaryModels = sortWithPriority(summary, PREFERRED_SUMMARY_ORDER, MAX_DISPLAYED_SUMMARY_MODELS),
                liveModels = sortedLive
            )
        }

        internal fun classifyApiError(httpCode: Int, apiMsg: String, model: String): Exception {
            val lower = apiMsg.lowercase()

            if (httpCode == 404 ||
                lower.contains("is not found") ||
                lower.contains("not supported for generatecontent")
            ) {
                return ModelNotFoundGeminiException(
                    model = model,
                    message = "Model '$model' is not recognized by the Gemini API. Select an available model in Settings."
                )
            }

            val isSpendCap = lower.contains("spending cap") ||
                lower.contains("spend cap") ||
                lower.contains("monthly spend")
            if (isSpendCap) {
                return QuotaExceededGeminiException(
                    "Monthly Gemini API spending cap reached. Manage your cap at aistudio.google.com/spend, or switch to Free On-Device Gemini Nano in Settings."
                )
            }

            val isHardQuota = lower.contains("per day") ||
                lower.contains("free_tier") ||
                lower.contains("free tier") ||
                lower.contains("exceeded your current quota") ||
                lower.contains("limit: 0") ||
                lower.contains("billing") ||
                RETRY_HOURS_REGEX.containsMatchIn(apiMsg)

            if (isHardQuota) {
                val limitVal = LIMIT_REGEX.find(apiMsg)?.groupValues?.getOrNull(1)
                val retryMatch = RETRY_HOURS_REGEX.find(apiMsg)
                val resetPart = retryMatch?.let { m ->
                    val h = m.groupValues[1]
                    val mins = m.groupValues.getOrNull(2).orEmpty()
                    if (mins.isNotBlank()) "resets in ~${h}h ${mins}m" else "resets in ~${h}h"
                }
                val tierLabel = if (lower.contains("free_tier") || lower.contains("free tier")) {
                    "Daily free-tier quota reached"
                } else {
                    "Daily Gemini quota reached"
                }
                val details = listOfNotNull(
                    limitVal?.let { "$it/day" },
                    resetPart
                ).joinToString(", ")
                val detailSuffix = if (details.isNotEmpty()) " ($details)" else ""
                return QuotaExceededGeminiException(
                    "$tierLabel for $model$detailSuffix. Switch models in Settings or link billing in Google AI Studio."
                )
            }

            val isTransient = httpCode in listOf(408, 429, 500, 502, 503, 504) ||
                lower.contains("high demand") ||
                lower.contains("high volume") ||
                lower.contains("overloaded") ||
                lower.contains("try again") ||
                lower.contains("temporarily unavailable") ||
                lower.contains("resource exhausted")

            return if (isTransient) {
                RetryableGeminiException(apiMsg)
            } else {
                IllegalStateException(apiMsg)
            }
        }
    }
}
