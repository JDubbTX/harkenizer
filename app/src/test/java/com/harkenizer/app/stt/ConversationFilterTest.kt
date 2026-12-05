package com.harkenizer.app.stt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationFilterTest {

    private val defaultConfig = ConversationFilterConfig(
        enabled = true,
        minWords = 20,
        minActiveSpeechSeconds = 10
    )

    @Test
    fun keepsRealSustainedConversation() {
        val text = "Hey Sarah, let's review the Q3 product roadmap before Friday's meeting and confirm which API endpoints we need to migrate first."
        assertTrue(
            ConversationFilter.shouldKeepConversation(
                text = text,
                activeSpeechSeconds = 14,
                config = defaultConfig
            )
        )
    }

    @Test
    fun rejectsShortAmbientBlipEvenIfLongEnoughTextCheckFails() {
        assertFalse(
            ConversationFilter.shouldKeepConversation(
                text = "Okay thanks",
                activeSpeechSeconds = 12,
                config = defaultConfig
            )
        )
        assertFalse(
            ConversationFilter.shouldKeepConversation(
                text = "a b",
                activeSpeechSeconds = 20,
                config = defaultConfig
            )
        )
    }

    @Test
    fun rejectsBelowDurationThreshold() {
        val text = "This is a twenty two word sentence that is spoken very quickly in just four seconds of active audio capture time."
        assertFalse(
            ConversationFilter.shouldKeepConversation(
                text = text,
                activeSpeechSeconds = 4,
                config = defaultConfig
            )
        )
    }

    @Test
    fun rejectsPureFillerChatter() {
        val filler = "uh um yeah okay ok hmm huh ah oh hi hey hello thanks bye right sure yes no yeah okay uh um"
        assertFalse(
            ConversationFilter.shouldKeepConversation(
                text = filler,
                activeSpeechSeconds = 18,
                config = defaultConfig
            )
        )
    }

    @Test
    fun allowsManualForceSaveAndDisabledFilter() {
        assertTrue(
            ConversationFilter.shouldKeepConversation(
                text = "Call mom tomorrow",
                activeSpeechSeconds = 2,
                config = defaultConfig,
                forceSave = true
            )
        )
        assertTrue(
            ConversationFilter.shouldKeepConversation(
                text = "Call mom tomorrow",
                activeSpeechSeconds = 2,
                config = defaultConfig.copy(enabled = false),
                forceSave = false
            )
        )
    }
}
