package com.harkenizer.app.gemini

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiSummarizerBatchParsingTest {

    private val summarizer = GeminiSummarizer()

    @Test
    fun parsesMarkdownFencedBatchJsonArray() {
        val raw = """
            ```json
            [
              {
                "id": 101,
                "title": "Design Review",
                "summary": "Aligned on the new navigation layout.",
                "keyPoints": ["Use bottom bar", "Keep 4 tabs"],
                "actionItems": ["Update Figma mocks", "Share with team", "Check contrast"],
                "category": "Work",
                "tags": ["#ui", "Roadmap"],
                "isLowSubstance": false,
                "formattedTranscript": "Speaker 1: Let's simplify the tabs."
              },
              {
                "id": 102,
                "title": "Quick Hello",
                "summary": "Brief greeting.",
                "keyPoints": [],
                "actionItems": [],
                "category": "Small Talk",
                "tags": [],
                "isLowSubstance": true,
                "formattedTranscript": "Speaker 1: Hey there."
              }
            ]
            ```
        """.trimIndent()

        val parsed = summarizer.parseBatchSummaryJson(raw, maxActionItems = 2)

        assertEquals(2, parsed.size)
        val first = parsed[101L]!!
        assertEquals("Design Review", first.title)
        assertEquals("Work", first.category)
        assertEquals(listOf("ui", "roadmap"), first.tags)
        assertEquals(2, first.actionItems.size)
        assertFalse(first.isLowSubstance)
        assertEquals("Speaker 1: Let's simplify the tabs.", first.formattedTranscript)

        val second = parsed[102L]!!
        assertTrue(second.isLowSubstance)
    }

    @Test
    fun parsesWrappedItemsObjectAndSkipsInvalidIds() {
        val raw = """
            {
              "items": [
                {"id": 0, "title": "Invalid", "summary": "Should skip"},
                {"id": 55, "title": "Grocery Run", "summary": "Need milk and coffee.", "actionItems": ["Buy coffee"]}
              ]
            }
        """.trimIndent()

        val parsed = summarizer.parseBatchSummaryJson(raw, maxActionItems = 4)

        assertEquals(1, parsed.size)
        assertEquals("Grocery Run", parsed[55L]?.title)
        assertEquals(listOf("Buy coffee"), parsed[55L]?.actionItems)
    }
}
