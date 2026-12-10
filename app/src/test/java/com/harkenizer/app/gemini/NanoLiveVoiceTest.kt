package com.harkenizer.app.gemini

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NanoLiveVoiceTest {

    @Test
    fun extractStreamDeltaHandlesIncrementalCumulativeAndEmpty() {
        assertEquals("", NanoVoiceTextHelper.extractStreamDelta("Hello", ""))
        assertEquals(" world", NanoVoiceTextHelper.extractStreamDelta("Hello", " world"))
        assertEquals(" world!", NanoVoiceTextHelper.extractStreamDelta("Hello", "Hello world!"))
        assertEquals("Hello", NanoVoiceTextHelper.extractStreamDelta("", "Hello"))
    }

    @Test
    fun sanitizeForSpeechStripsMarkdownLinksAndFormatting() {
        val raw = """
            ### Daily Summary
            - **Meeting** at [Calendar](https://example.com)
            * Check `status` __now__
        """.trimIndent()
        val clean = NanoVoiceTextHelper.sanitizeForSpeech(raw)
        assertEquals("Daily Summary Meeting at Calendar Check status now", clean)
    }

    @Test
    fun extractSpeakableSentencesRespectsMinLengthAndFlushAll() {
        val buf = StringBuilder("Hi. ")
        // Shorter than default minSentenceChars (18), so waits for more context
        assertEquals(emptyList<String>(), NanoVoiceTextHelper.extractSpeakableSentences(buf, flushAll = false))

        buf.append("Your next meeting starts at three o'clock. Let me know if you need anything")
        val firstPass = NanoVoiceTextHelper.extractSpeakableSentences(buf, flushAll = false)
        assertEquals(listOf("Hi. Your next meeting starts at three o'clock."), firstPass)
        assertEquals("Let me know if you need anything", buf.toString())

        val flushed = NanoVoiceTextHelper.extractSpeakableSentences(buf, flushAll = true)
        assertEquals(listOf("Let me know if you need anything"), flushed)
        assertEquals("", buf.toString())
    }

    @Test
    fun buildVoiceConversationPromptBoundsLengthAndKeepsRecentHistory() {
        val longSys = "System ".repeat(300)
        val history = (1..8).map { idx ->
            LiveChatTurn(isUser = idx % 2 == 1, text = "Turn $idx message content")
        }
        val prompt = NanoVoiceTextHelper.buildVoiceConversationPrompt(
            systemInstruction = longSys,
            history = history,
            userMessage = "What is on my schedule?",
            maxChars = 600
        )
        assertTrue(prompt.length <= 600)
        assertTrue(prompt.contains("User: What is on my schedule?"))
        assertTrue(prompt.endsWith("Assistant:"))
        assertFalse(prompt.contains("Turn 1 message content"))
        assertTrue(prompt.contains("Turn 8 message content"))
    }

    @Test
    fun endpointTrackerFastCommitsAfterFinalSegmentAndSilence() {
        val tracker = NanoTurnEndpointTracker()
        tracker.onAudioRms(0.05f, 1000L)
        tracker.onPartialText("hello there", 1100L)
        assertFalse(tracker.shouldCommitTurn(1500L))

        tracker.onFinalText("hello there", 1600L)
        // Before 900ms quiet
        assertFalse(tracker.shouldCommitTurn(2200L))
        // After >= 900ms text quiet & >= 700ms voice quiet
        assertTrue(tracker.shouldCommitTurn(2500L))

        val committed = tracker.consumeTurnText()
        assertEquals("hello there", committed)
        assertEquals("", tracker.currentCombinedText())
        assertFalse(tracker.shouldCommitTurn(3000L))
    }

    @Test
    fun endpointTrackerHandlesPartialSilenceAndVoiceRmsReset() {
        val tracker = NanoTurnEndpointTracker()
        tracker.onPartialText("remind me to call Alex", 1000L)
        tracker.onAudioRms(0.05f, 1200L)
        // Text quiet 1400ms, voice quiet 1200ms -> partial silence threshold met
        assertTrue(tracker.shouldCommitTurn(2400L))

        // Voice activity resets voice quiet timer, delaying until maxStaleTextMs
        tracker.onAudioRms(0.05f, 2300L)
        assertFalse(tracker.shouldCommitTurn(2500L))
        // Stale text cap (2400ms since 1000L = 3400L) forces commit even in noisy environment
        assertTrue(tracker.shouldCommitTurn(3400L))
    }
}
