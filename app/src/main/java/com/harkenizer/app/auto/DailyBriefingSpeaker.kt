package com.harkenizer.app.auto

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.harkenizer.app.data.DigestEntity
import com.harkenizer.app.data.TranscriptEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

/**
 * Speaks daily summary briefings over Android Auto's media stream using [TextToSpeech].
 */
class DailyBriefingSpeaker(context: Context) {

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val mediaAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(mediaAttributes)
        .setAcceptsDelayedFocusGain(false)
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS ||
                change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
            ) {
                stop()
            }
        }
        .build()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    @Volatile
    private var ready = false

    @Volatile
    private var pendingText: String? = null

    @Volatile
    private var lastUtteranceId: String? = null

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            configureAndMarkReady()
        } else {
            Log.w(TAG, "TextToSpeech init failed with status=$status")
            abandonAudioFocus()
            _isSpeaking.value = false
        }
    }

    private fun configureAndMarkReady() {
        tts.setAudioAttributes(mediaAttributes)
        tts.language = Locale.getDefault()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _isSpeaking.value = true
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == null || utteranceId == lastUtteranceId) {
                    abandonAudioFocus()
                    _isSpeaking.value = false
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == null || utteranceId == lastUtteranceId) {
                    abandonAudioFocus()
                    _isSpeaking.value = false
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId == null || utteranceId == lastUtteranceId) {
                    abandonAudioFocus()
                    _isSpeaking.value = false
                }
            }
        })
        ready = true
        val queued = pendingText
        pendingText = null
        if (!queued.isNullOrBlank()) {
            enqueueSpeech(queued)
        }
    }

    fun speak(text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        if (!ready) {
            pendingText = clean
            _isSpeaking.value = true
            return
        }
        enqueueSpeech(clean)
    }

    private fun enqueueSpeech(text: String) {
        val chunks = chunkText(text, MAX_UTTERANCE_CHARS)
        if (chunks.isEmpty()) {
            abandonAudioFocus()
            _isSpeaking.value = false
            return
        }
        audioManager.requestAudioFocus(focusRequest)
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        _isSpeaking.value = true
        chunks.forEachIndexed { index, chunk ->
            val uid = "briefing-${UUID.randomUUID()}"
            if (index == chunks.lastIndex) {
                lastUtteranceId = uid
            }
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts.speak(chunk, mode, params, uid)
        }
    }

    fun stop() {
        pendingText = null
        lastUtteranceId = null
        if (ready) {
            runCatching { tts.stop() }
        }
        abandonAudioFocus()
        _isSpeaking.value = false
    }

    fun release() {
        stop()
        runCatching { tts.shutdown() }
    }

    private fun abandonAudioFocus() {
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
    }

    companion object {
        private const val TAG = "DailyBriefingSpeaker"
        private const val MAX_UTTERANCE_CHARS = 3500

        internal fun chunkText(text: String, maxChars: Int): List<String> {
            val trimmed = text.trim()
            if (trimmed.isBlank()) return emptyList()
            if (trimmed.length <= maxChars) return listOf(trimmed)

            val result = mutableListOf<String>()
            var remaining = trimmed
            while (remaining.length > maxChars) {
                val slice = remaining.substring(0, maxChars)
                val splitAt = listOf(
                    slice.lastIndexOf(". "),
                    slice.lastIndexOf("! "),
                    slice.lastIndexOf("? "),
                    slice.lastIndexOf(' ')
                ).maxOrNull()?.takeIf { it > maxChars / 3 } ?: maxChars
                val head = remaining.substring(0, splitAt).trim()
                if (head.isNotEmpty()) result += head
                remaining = remaining.substring(splitAt).trim()
            }
            if (remaining.isNotEmpty()) result += remaining
            return result
        }

        fun formatSpokenBriefing(dayHeading: String, digest: DigestEntity): String {
            return buildString {
                append("Summary for ").append(dayHeading).append(". ")
                if (digest.title.isNotBlank()) {
                    append(digest.title.trim().trimEnd('.')).append(". ")
                }
                if (digest.summary.isNotBlank()) {
                    append(digest.summary.trim())
                    if (!digest.summary.trim().endsWith(".")) append(".")
                    append(" ")
                }
                val highlights = digest.highlights().take(4)
                if (highlights.isNotEmpty()) {
                    append("Key highlights: ")
                    highlights.forEach { h ->
                        append(h.trim().trimEnd('.')).append(". ")
                    }
                }
                val todos = digest.todoItems().take(4)
                if (todos.isNotEmpty()) {
                    append("Action items: ")
                    todos.forEach { t ->
                        append(t.trim().trimEnd('.')).append(". ")
                    }
                }
            }.trim()
        }

        fun formatFallbackBriefing(dayHeading: String, recordings: List<TranscriptEntity>): String {
            if (recordings.isEmpty()) {
                return "There are no recordings for $dayHeading."
            }
            val countWord = if (recordings.size == 1) "recording" else "recordings"
            return buildString {
                append("You have ").append(recordings.size).append(' ').append(countWord)
                append(" for ").append(dayHeading).append(". ")
                recordings.take(4).forEachIndexed { idx, rec ->
                    val heading = rec.title?.takeIf { it.isNotBlank() } ?: "Note ${idx + 1}"
                    val snippet = rec.summary?.takeIf { it.isNotBlank() }
                        ?: rec.transcript.trim().take(160)
                    append(heading.trimEnd('.')).append(": ")
                    if (snippet.isNotBlank()) {
                        append(snippet.trim().trimEnd('.')).append(". ")
                    }
                }
            }.trim()
        }
    }
}
