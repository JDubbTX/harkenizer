package com.harkenizer.app.gemini

/**
 * Pure text-formatting, prompt-building, and streaming-sentence extraction utilities
 * for on-device Gemini Nano 2-way voice conversations.
 */
object NanoVoiceTextHelper {

    private val markdownLinkRegex = Regex("""\[([^\]]+)]\(([^)]+)\)""")
    private val bulletPrefixRegex = Regex("""(?m)^\s*([*\-•]+|\d+\.)\s+""")
    private val headingPrefixRegex = Regex("""(?m)^\s*#{1,6}\s+""")
    private val whitespaceRegex = Regex("""\s+""")

    /**
     * Returns only the newly generated incremental text from a streaming [chunkText],
     * handling both delta-based and cumulative streaming implementations safely.
     */
    fun extractStreamDelta(accumulated: String, chunkText: String): String {
        if (chunkText.isEmpty()) return ""
        return if (accumulated.isNotEmpty() && chunkText.startsWith(accumulated)) {
            chunkText.substring(accumulated.length)
        } else {
            chunkText
        }
    }

    /**
     * Strips markdown formatting and collapses whitespace so TextToSpeech speaks natural prose
     * instead of reading out asterisks, backticks, or URLs.
     */
    fun sanitizeForSpeech(text: String): String {
        if (text.isBlank()) return ""
        return text
            .replace(markdownLinkRegex, "$1")
            .replace(headingPrefixRegex, "")
            .replace(bulletPrefixRegex, "")
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
            .replace("*", "")
            .replace(whitespaceRegex, " ")
            .trim()
    }

    /**
     * Consumes completed speakable sentences from [buffer] once a natural boundary is reached
     * (punctuation followed by whitespace, or a newline). When [flushAll] is true, drains any
     * remaining text in [buffer].
     */
    fun extractSpeakableSentences(
        buffer: StringBuilder,
        flushAll: Boolean,
        minSentenceChars: Int = 18
    ): List<String> {
        val out = mutableListOf<String>()

        while (buffer.isNotEmpty()) {
            var splitAt = -1
            for (i in 0 until buffer.length) {
                val ch = buffer[i]
                if (ch == '\n') {
                    val prefix = buffer.substring(0, i)
                    if (prefix.isNotBlank()) {
                        splitAt = i + 1
                        break
                    }
                } else if ((ch == '.' || ch == '!' || ch == '?') && i + 1 < buffer.length && buffer[i + 1].isWhitespace()) {
                    if (i + 1 >= minSentenceChars) {
                        splitAt = i + 2
                        break
                    }
                }
            }

            if (splitAt > 0) {
                val raw = buffer.substring(0, splitAt)
                buffer.delete(0, splitAt)
                val clean = sanitizeForSpeech(raw)
                if (clean.isNotEmpty()) {
                    out += clean
                }
            } else {
                break
            }
        }

        if (flushAll && buffer.isNotEmpty()) {
            val remaining = sanitizeForSpeech(buffer.toString())
            buffer.clear()
            if (remaining.isNotEmpty()) {
                out += remaining
            }
        }

        return out
    }

    /**
     * Builds a bounded single-prompt conversation transcript for on-device Gemini Nano models
     * when multi-turn system instructions are not supported or fail.
     */
    fun buildVoiceConversationPrompt(
        systemInstruction: String,
        history: List<LiveChatTurn>,
        userMessage: String,
        maxChars: Int = 5_000
    ): String {
        val cleanUser = userMessage.trim()
        val recentTurns = history.takeLast(6).toMutableList()
        val maxSystemChars = (maxChars * 0.45f).toInt().coerceAtLeast(120)
        val cleanSystem = systemInstruction.trim().let {
            if (it.length > maxSystemChars) it.take(maxSystemChars).trimEnd() else it
        }

        fun render(sys: String, turns: List<LiveChatTurn>): String = buildString {
            if (sys.isNotEmpty()) {
                append(sys).append("\n\n")
            }
            if (turns.isNotEmpty()) {
                append("Conversation so far:\n")
                turns.forEach { turn ->
                    val speaker = if (turn.isUser) "User" else "Assistant"
                    append(speaker).append(": ").append(turn.text.trim()).append('\n')
                }
                append('\n')
            }
            append("User: ").append(cleanUser).append("\nAssistant:")
        }

        var candidate = render(cleanSystem, recentTurns)
        while (candidate.length > maxChars && recentTurns.isNotEmpty()) {
            recentTurns.removeAt(0)
            candidate = render(cleanSystem, recentTurns)
        }
        if (candidate.length <= maxChars) return candidate

        val suffix = render("", recentTurns)
        val availableSystemChars = (maxChars - suffix.length - 4).coerceAtLeast(0)
        val boundedSystem = if (availableSystemChars > 0) {
            cleanSystem.take(availableSystemChars).trimEnd()
        } else {
            ""
        }
        val trimmed = render(boundedSystem, recentTurns)
        return if (trimmed.length <= maxChars) trimmed else trimmed.takeLast(maxChars)
    }
}

/**
 * Tracks speech recognition partials/finals and microphone RMS energy to decide when
 * the user has finished speaking a turn in an on-device 2-way voice conversation.
 */
class NanoTurnEndpointTracker(
    private val voiceRmsThreshold: Float = VOICE_RMS_THRESHOLD,
    private val fastFinalSilenceMs: Long = FAST_FINAL_SILENCE_MS,
    private val fastFinalVoiceQuietMs: Long = FAST_FINAL_VOICE_QUIET_MS,
    private val partialSilenceMs: Long = PARTIAL_SILENCE_MS,
    private val partialVoiceQuietMs: Long = PARTIAL_VOICE_QUIET_MS,
    private val maxStaleTextMs: Long = MAX_STALE_TEXT_MS
) {
    private val committedText = StringBuilder()
    private var partialText: String = ""
    private var lastTextChangeMs: Long = 0L
    private var lastVoiceActiveMs: Long = 0L
    private var hasFinalSegment: Boolean = false

    fun reset() {
        committedText.clear()
        partialText = ""
        lastTextChangeMs = 0L
        lastVoiceActiveMs = 0L
        hasFinalSegment = false
    }

    fun onPartialText(text: String, nowMs: Long): String {
        val clean = text.trim()
        val prevCombined = currentCombinedText()
        if (clean.isEmpty()) {
            return prevCombined
        }

        val committed = committedText.toString().trim()
        partialText = if (committed.isNotEmpty() && clean.startsWith(committed, ignoreCase = true)) {
            clean.substring(committed.length).trim()
        } else {
            clean
        }

        val nextCombined = currentCombinedText()
        if (nextCombined != prevCombined) {
            lastTextChangeMs = nowMs
        }
        return nextCombined
    }

    fun onFinalText(text: String, nowMs: Long): String {
        val clean = text.trim()
        if (clean.isNotEmpty()) {
            val committed = committedText.toString().trim()
            val toAppend = when {
                committed.isEmpty() -> clean
                clean.equals(committed, ignoreCase = true) || committed.endsWith(clean, ignoreCase = true) -> ""
                clean.startsWith(committed, ignoreCase = true) -> clean.substring(committed.length).trim()
                else -> clean
            }
            if (toAppend.isNotEmpty()) {
                if (committedText.isNotEmpty()) committedText.append(' ')
                committedText.append(toAppend)
            }
            partialText = ""
            hasFinalSegment = true
            lastTextChangeMs = nowMs
        }
        return currentCombinedText()
    }

    fun onAudioRms(rms: Float, nowMs: Long) {
        if (rms >= voiceRmsThreshold) {
            lastVoiceActiveMs = nowMs
        }
    }

    fun currentCombinedText(): String {
        val committed = committedText.toString().trim()
        val partial = partialText.trim()
        return when {
            committed.isEmpty() -> partial
            partial.isEmpty() -> committed
            else -> "$committed $partial"
        }
    }

    fun shouldCommitTurn(nowMs: Long): Boolean {
        if (currentCombinedText().trim().length < 2 || lastTextChangeMs <= 0L) {
            return false
        }
        val textQuietMs = (nowMs - lastTextChangeMs).coerceAtLeast(0L)
        val voiceQuietMs = if (lastVoiceActiveMs > 0L) {
            (nowMs - lastVoiceActiveMs).coerceAtLeast(0L)
        } else {
            textQuietMs
        }

        if (hasFinalSegment &&
            partialText.isBlank() &&
            textQuietMs >= fastFinalSilenceMs &&
            voiceQuietMs >= fastFinalVoiceQuietMs
        ) {
            return true
        }
        if (textQuietMs >= partialSilenceMs && voiceQuietMs >= partialVoiceQuietMs) {
            return true
        }
        return textQuietMs >= maxStaleTextMs
    }

    fun consumeTurnText(): String {
        val captured = currentCombinedText().trim()
        reset()
        return captured
    }

    companion object {
        const val VOICE_RMS_THRESHOLD = 0.012f
        const val FAST_FINAL_SILENCE_MS = 900L
        const val FAST_FINAL_VOICE_QUIET_MS = 700L
        const val PARTIAL_SILENCE_MS = 1_400L
        const val PARTIAL_VOICE_QUIET_MS = 1_000L
        const val MAX_STALE_TEXT_MS = 2_400L
    }
}
