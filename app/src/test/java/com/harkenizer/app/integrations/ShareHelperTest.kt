package com.harkenizer.app.integrations

import com.harkenizer.app.data.DigestEntity
import com.harkenizer.app.data.DigestPeriodType
import com.harkenizer.app.data.TranscriptEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareHelperTest {

    @Test
    fun formatTranscriptSummaryForShare_includesAllPopulatedSections() {
        val item = TranscriptEntity(
            id = 42L,
            timestampMs = 1_700_000_000_000L,
            transcript = "Speaker 1: Let's ship the release tomorrow.",
            title = "Q4 Planning Sync",
            summary = "Aligned on the release timeline and owner assignments.",
            keyPointsJson = """["Release cut is Friday morning","QA sign-off required"]""",
            actionItemsJson = """["Send release notes","Verify crash metrics"]""",
            category = "Meeting",
            tagsJson = """["release","q4"]"""
        )

        val formatted = ShareHelper.formatTranscriptSummaryForShare(item, "Dec 4, 2026 9:30 AM")

        val expected = """
            Q4 Planning Sync
            Dec 4, 2026 9:30 AM • Meeting
            Tags: #release #q4

            Aligned on the release timeline and owner assignments.

            Key Points:
            - Release cut is Friday morning
            - QA sign-off required

            Action Items:
            - [ ] Send release notes
            - [ ] Verify crash metrics
        """.trimIndent()

        assertEquals(expected, formatted)
    }

    @Test
    fun formatTranscriptSummaryForShare_omitsUncategorizedAndEmptySections() {
        val item = TranscriptEntity(
            id = 2L,
            transcript = "Quick reminder to buy coffee beans.",
            title = "Coffee Reminder",
            summary = "Reminder to pick up coffee beans on the way home.",
            keyPointsJson = "[]",
            actionItemsJson = null,
            category = "Uncategorized",
            tagsJson = "[]"
        )

        val formatted = ShareHelper.formatTranscriptSummaryForShare(item)

        assertEquals(
            "Coffee Reminder\n\nReminder to pick up coffee beans on the way home.",
            formatted
        )
        assertFalse(formatted.contains("Uncategorized"))
        assertFalse(formatted.contains("Key Points:"))
        assertFalse(formatted.contains("Action Items:"))
        assertFalse(formatted.contains("Tags:"))
    }

    @Test
    fun formatTranscriptSummaryForShare_fallsBackToDefaultTitleAndTranscriptWhenSummaryMissing() {
        val item = TranscriptEntity(
            id = 3L,
            transcript = "  Need to call the dentist at 2pm.  ",
            title = null,
            summary = null,
            keyPointsJson = null,
            actionItemsJson = null,
            category = "Personal"
        )

        val formatted = ShareHelper.formatTranscriptSummaryForShare(item, "Dec 4, 2026 1:00 PM")

        assertTrue(formatted.startsWith("Recording Summary\nDec 4, 2026 1:00 PM • Personal"))
        assertTrue(formatted.contains("Transcript:\nNeed to call the dentist at 2pm."))
    }

    @Test
    fun formatDigestSummaryForShare_includesHighlightsAndActionItems() {
        val digest = DigestEntity(
            id = 10L,
            periodType = DigestPeriodType.DAILY,
            periodKey = "2026-12-04",
            periodLabel = "Dec 4, 2026",
            title = "Daily Wrap-Up",
            summary = "Productive day covering design reviews and sprint planning.",
            highlightsJson = """["Design review approved","Sprint 14 scoped"]""",
            todoItemsJson = """["Share Figma link","Book customer call"]""",
            recordingCount = 3
        )

        val formatted = ShareHelper.formatDigestSummaryForShare(digest)

        val expected = """
            Daily Wrap-Up (Dec 4, 2026)

            Productive day covering design reviews and sprint planning.

            Highlights:
            - Design review approved
            - Sprint 14 scoped

            Action Items:
            - [ ] Share Figma link
            - [ ] Book customer call
        """.trimIndent()

        assertEquals(expected, formatted)
    }

    @Test
    fun formatDigestSummaryForShare_handlesEmptyHighlightsAndActionItems() {
        val digest = DigestEntity(
            id = 11L,
            periodType = DigestPeriodType.WEEKLY,
            periodKey = "2026-W49",
            periodLabel = "Nov 30 – Dec 6, 2026",
            title = "Weekly Briefing",
            summary = "Quiet week with two short check-ins.",
            highlightsJson = "[]",
            todoItemsJson = "[]",
            recordingCount = 2
        )

        val formatted = ShareHelper.formatDigestSummaryForShare(digest)

        assertEquals(
            "Weekly Briefing (Nov 30 – Dec 6, 2026)\n\nQuiet week with two short check-ins.",
            formatted
        )
    }

    @Test
    fun resolveAudioMimeType_mapsKnownExtensionsAndFallsBackSafely() {
        assertEquals("audio/wav", ShareHelper.resolveAudioMimeType("omi_1700000000.wav"))
        assertEquals("audio/mp4", ShareHelper.resolveAudioMimeType("import_1700000000.m4a"))
        assertEquals("audio/mpeg", ShareHelper.resolveAudioMimeType("clip.mp3"))
        assertEquals("audio/ogg", ShareHelper.resolveAudioMimeType("voice.ogg"))
        assertEquals("audio/opus", ShareHelper.resolveAudioMimeType("pendant.opus"))
        assertEquals("audio/aac", ShareHelper.resolveAudioMimeType("memo.aac"))
        assertEquals("audio/3gpp", ShareHelper.resolveAudioMimeType("note.3gp"))
        assertEquals("audio/flac", ShareHelper.resolveAudioMimeType("studio.FLAC"))
        assertEquals(
            "audio/wav",
            ShareHelper.resolveAudioMimeType("/data/user/0/com.harkenizer.app/files/recordings/omi_123.wav")
        )
        assertEquals(
            "audio/*",
            ShareHelper.resolveAudioMimeType("/data/user/0/com.harkenizer.app/files/recordings/no_extension")
        )
        assertEquals("audio/*", ShareHelper.resolveAudioMimeType("recording.unknown"))
    }
}
