package com.harkenizer.app.gemini

import com.harkenizer.app.data.DigestPeriodType
import com.harkenizer.app.data.TodoGenerationLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun capsPeriodDigestTodosByConfiguredMax() {
        val raw = """
            {
              "title": "Busy Week",
              "summary": "Lots of action items.",
              "highlights": [],
              "todoItems": [
                {"text": "Task 1", "recordingId": 1},
                {"text": "Task 2", "recordingId": 2},
                {"text": "Task 3", "recordingId": 3},
                {"text": "Task 4", "recordingId": 4},
                {"text": "Task 5", "recordingId": 5},
                {"text": "Task 6", "recordingId": 6},
                {"text": "Task 7", "recordingId": 7},
                {"text": "Task 8", "recordingId": 8},
                {"text": "Task 9", "recordingId": 9},
                {"text": "Task 10", "recordingId": 10},
                {"text": "Task 11", "recordingId": 11},
                {"text": "Task 12", "recordingId": 12}
              ]
            }
        """.trimIndent()

        assertEquals(0, summarizer.parsePeriodDigestJson(raw, "Today", maxTodoItems = 0).todoEntries.size)
        assertEquals(3, summarizer.parsePeriodDigestJson(raw, "Today", maxTodoItems = 3).todoEntries.size)
        assertEquals(6, summarizer.parsePeriodDigestJson(raw, "Today", maxTodoItems = 6).todoEntries.size)
        assertEquals(12, summarizer.parsePeriodDigestJson(raw, "Today", maxTodoItems = 12).todoEntries.size)
    }

    @Test
    fun capsSummaryActionItemsByConfiguredMax() {
        val raw = """
            {
              "title": "Planning Sync",
              "summary": "Discussed multiple follow-ups.",
              "keyPoints": ["Reviewed roadmap"],
              "actionItems": [
                "Action 1",
                "Action 2",
                "Action 3",
                "Action 4",
                "Action 5",
                "Action 6",
                "Action 7",
                "Action 8",
                "Action 9"
              ],
              "category": "Work",
              "tags": ["planning"],
              "isLowSubstance": false,
              "formattedTranscript": "Speaker 1: Let's plan the sprint."
            }
        """.trimIndent()

        assertEquals(0, summarizer.parseSummaryJson(raw, maxActionItems = 0).actionItems.size)
        assertEquals(2, summarizer.parseSummaryJson(raw, maxActionItems = 2).actionItems.size)
        assertEquals(4, summarizer.parseSummaryJson(raw, maxActionItems = 4).actionItems.size)
        assertEquals(8, summarizer.parseSummaryJson(raw, maxActionItems = 8).actionItems.size)
    }

    @Test
    fun buildsDistinctPromptRulesForEachTodoGenerationLevel() {
        val offRecording = summarizer.buildRecordingActionItemsRule(TodoGenerationLevel.OFF)
        assertTrue(offRecording.contains("DISABLED"))
        assertTrue(offRecording.contains("[]"))

        val lowRecording = summarizer.buildRecordingActionItemsRule(TodoGenerationLevel.LOW)
        assertTrue(lowRecording.contains("LOW"))
        assertTrue(lowRecording.contains("at most 2"))

        val mediumRecording = summarizer.buildRecordingActionItemsRule(TodoGenerationLevel.MEDIUM)
        assertTrue(mediumRecording.contains("MEDIUM"))
        assertTrue(mediumRecording.contains("at most 4"))

        val highRecording = summarizer.buildRecordingActionItemsRule(TodoGenerationLevel.HIGH)
        assertTrue(highRecording.contains("HIGH"))
        assertTrue(highRecording.contains("up to 8"))

        val offDigest = summarizer.buildDigestTodoRules(DigestPeriodType.DAILY, TodoGenerationLevel.OFF)
        assertTrue(offDigest.contains("DISABLED"))

        val lowWeekly = summarizer.buildDigestTodoRules(DigestPeriodType.WEEKLY, TodoGenerationLevel.LOW)
        assertTrue(lowWeekly.contains("LOW"))
        assertTrue(lowWeekly.contains("at most 5"))

        val highWeekly = summarizer.buildDigestTodoRules(DigestPeriodType.WEEKLY, TodoGenerationLevel.HIGH)
        assertTrue(highWeekly.contains("HIGH"))
        assertTrue(highWeekly.contains("at most 15"))
    }
}
