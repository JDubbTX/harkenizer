package com.harkenizer.app.stt

data class ConversationFilterConfig(
    val enabled: Boolean = true,
    val minWords: Int = 20,
    val minActiveSpeechSeconds: Int = 10
)

/**
 * Pure local gate that filters out brief ambient noise, cough hallucinations,
 * and trivial 1-line small talk before persisting recordings or calling AI APIs.
 */
object ConversationFilter {
    private val FILLER_WORDS = setOf(
        "uh", "um", "yeah", "yep", "okay", "ok", "hmm", "huh",
        "ah", "oh", "hi", "hey", "hello", "thanks", "bye",
        "right", "sure", "yes", "no"
    )

    private val NON_WORD_REGEX = Regex("[^a-z0-9']")

    fun shouldKeepConversation(
        text: String,
        activeSpeechSeconds: Int,
        config: ConversationFilterConfig,
        forceSave: Boolean = false
    ): Boolean {
        val trimmed = text.trim()
        val words = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (trimmed.length < 6 || words.size < 2) {
            return false
        }
        if (forceSave || !config.enabled) {
            return true
        }
        if (words.size < config.minWords || activeSpeechSeconds < config.minActiveSpeechSeconds) {
            return false
        }

        val meaningfulWords = words.count { raw ->
            val clean = raw.lowercase().replace(NON_WORD_REGEX, "")
            clean.isNotEmpty() && clean !in FILLER_WORDS
        }
        val minMeaningful = maxOf(4, config.minWords / 3)
        return meaningfulWords >= minMeaningful
    }
}
