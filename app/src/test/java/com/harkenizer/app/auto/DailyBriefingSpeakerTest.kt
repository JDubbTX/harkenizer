package com.harkenizer.app.auto

import com.harkenizer.app.data.DigestEntity
import com.harkenizer.app.data.DigestPeriodType
import com.harkenizer.app.data.TranscriptEntity
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyBriefingSpeakerTest {

    @Test
    fun formatSpokenBriefing_includesHeadingTitleSummaryHighlightsAndTodos() {
        val digest = DigestEntity(
            periodType = DigestPeriodType.DAILY,
            periodKey = "2026-11-29",
            periodLabel = "Sun, Nov 29",
            title = "Weekend Errands & Sprint Prep",
            summary = "Reviewed Monday meetings and picked up groceries",
            highlightsJson = """["CI pipelines meeting at noon","Confirmed launch checklist"]""",
            todoItemsJson = """["Send status email","Buy coffee beans"]""",
            recordingCount = 2
        )

        val spoken = DailyBriefingSpeaker.formatSpokenBriefing("Yesterday (Sun, Nov 29)", digest)

        assertTrue(spoken.contains("Summary for Yesterday (Sun, Nov 29)."))
        assertTrue(spoken.contains("Weekend Errands & Sprint Prep."))
        assertTrue(spoken.contains("Reviewed Monday meetings and picked up groceries."))
        assertTrue(spoken.contains("Key highlights: CI pipelines meeting at noon."))
        assertTrue(spoken.contains("Action items: Send status email."))
    }

    @Test
    fun formatFallbackBriefing_handlesEmptyAndNonEmptyRecordings() {
        val emptyMsg = DailyBriefingSpeaker.formatFallbackBriefing("Yesterday (Sun, Nov 29)", emptyList())
        assertTrue(emptyMsg.contains("no recordings"))

        val recs = listOf(
            TranscriptEntity(
                id = 1L,
                timestampMs = 1_700_000_000_000L,
                durationSeconds = 30,
                transcript = "Need to call the mechanic tomorrow morning.",
                title = "Car Service Note",
                summary = "Reminder to call mechanic."
            )
        )
        val fallback = DailyBriefingSpeaker.formatFallbackBriefing("Yesterday (Sun, Nov 29)", recs)
        assertTrue(fallback.contains("1 recording for Yesterday (Sun, Nov 29)."))
        assertTrue(fallback.contains("Car Service Note: Reminder to call mechanic."))
    }
}
