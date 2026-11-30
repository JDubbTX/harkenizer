package com.harkenizer.app.gemini

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeminiSummarizerDigestParsingTest {

    private val summarizer = GeminiSummarizer()

    @Test
    fun parsesObjectTodoItemsWithRecordingId() {
        val raw = """
            {
              "title": "Daily Wrap-Up",
              "summary": "Reviewed roadmap and synced with Alex.",
              "highlights": ["Confirmed Q2 launch"],
              "todoItems": [
                {"text": "Email launch checklist to Alex", "recordingId": 42},
                {"text": "Schedule follow-up review", "recordingId": null}
              ]
            }
        """.trimIndent()

        val parsed = summarizer.parsePeriodDigestJson(raw, "Sun, Nov 29")

        assertEquals("Daily Wrap-Up", parsed.title)
        assertEquals(2, parsed.todoEntries.size)
        assertEquals("Email launch checklist to Alex", parsed.todoEntries[0].text)
        assertEquals(42L, parsed.todoEntries[0].sourceTranscriptId)
        assertEquals("Schedule follow-up review", parsed.todoEntries[1].text)
        assertNull(parsed.todoEntries[1].sourceTranscriptId)
        assertEquals(listOf("Email launch checklist to Alex", "Schedule follow-up review"), parsed.todoItems)
    }

    @Test
    fun parsesLegacyStringTodoItems() {
        val raw = """
            {
              "title": "Weekly Digest",
              "summary": "Covered onboarding and bug fixes.",
              "highlights": [],
              "todoItems": ["Send release notes", "Update FAQ"]
            }
        """.trimIndent()

        val parsed = summarizer.parsePeriodDigestJson(raw, "Week of Nov 23")

        assertEquals(2, parsed.todoEntries.size)
        assertEquals("Send release notes", parsed.todoEntries[0].text)
        assertNull(parsed.todoEntries[0].sourceTranscriptId)
        assertEquals("Update FAQ", parsed.todoEntries[1].text)
        assertNull(parsed.todoEntries[1].sourceTranscriptId)
    }

    @Test
    fun deduplicatesMixedTodoItemsAndIgnoresInvalidIds() {
        val raw = """
            {
              "title": "Mixed Digest",
              "summary": "Summary text",
              "highlights": [],
              "todoItems": [
                {"text": "  Review   PR #10 ", "recordingId": 15},
                "review pr #10",
                {"text": "Call hardware vendor", "recordingId": 0},
                {"text": "   ", "recordingId": 99}
              ]
            }
        """.trimIndent()

        val parsed = summarizer.parsePeriodDigestJson(raw, "Sun, Nov 29")

        assertEquals(2, parsed.todoEntries.size)
        assertEquals("Review   PR #10", parsed.todoEntries[0].text)
        assertEquals(15L, parsed.todoEntries[0].sourceTranscriptId)
        assertEquals("Call hardware vendor", parsed.todoEntries[1].text)
        assertNull(parsed.todoEntries[1].sourceTranscriptId)
    }
}
