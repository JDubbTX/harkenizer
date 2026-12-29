package com.harkenizer.app.gemini

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeminiModelDiscoveryAndConfigTest {

    @Test
    fun buildThinkingConfigMatchesModelGeneration() {
        assertEquals(
            "MINIMAL",
            GeminiSummarizer.buildThinkingConfig("gemini-3.5-flash-lite")?.optString("thinkingLevel")
        )
        assertEquals(
            "LOW",
            GeminiSummarizer.buildThinkingConfig("gemini-3.8-flash")?.optString("thinkingLevel")
        )
        assertEquals(
            "LOW",
            GeminiSummarizer.buildThinkingConfig("gemini-4-hydrogen")?.optString("thinkingLevel")
        )
        assertEquals(
            "LOW",
            GeminiSummarizer.buildThinkingConfig("gemini-4-carbon")?.optString("thinkingLevel")
        )
        assertEquals(
            0,
            GeminiSummarizer.buildThinkingConfig("gemini-2.5-flash")?.optInt("thinkingBudget")
        )
        assertNull(GeminiSummarizer.buildThinkingConfig("gemini-1.5-flash"))
    }

    @Test
    fun extractResponseTextSkipsThoughtParts() {
        val withThought = JSONObject().put(
            "candidates",
            JSONArray().put(
                JSONObject().put(
                    "content",
                    JSONObject().put(
                        "parts",
                        JSONArray()
                            .put(JSONObject().put("text", "internal reasoning").put("thought", true))
                            .put(JSONObject().put("text", """{"title":"Sync"}"""))
                    )
                )
            )
        )
        assertEquals("""{"title":"Sync"}""", GeminiSummarizer.extractResponseText(withThought))

        val plain = JSONObject().put(
            "candidates",
            JSONArray().put(
                JSONObject().put(
                    "content",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", """{"title":"Plain"}"""))
                    )
                )
            )
        )
        assertEquals("""{"title":"Plain"}""", GeminiSummarizer.extractResponseText(plain))
    }

    @Test
    fun parseAvailableModelsSeparatesSummaryAndLiveAndFiltersNoise() {
        val body = """
            {
              "models": [
                {
                  "name": "models/gemini-4-carbon",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-3.8-flash",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-3.5-flash-lite",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-4-hydrogen",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-live-1",
                  "supportedGenerationMethods": ["bidiGenerateContent"]
                },
                {
                  "name": "models/gemini-3.8-live",
                  "supportedGenerationMethods": ["bidiGenerateContent", "generateContent"]
                },
                {
                  "name": "models/text-embedding-004",
                  "supportedGenerationMethods": ["embedContent"]
                },
                {
                  "name": "models/gemini-tts-preview",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/imagen-3.0-generate-002",
                  "supportedGenerationMethods": ["predict"]
                },
                {
                  "name": "models/gemini-1.5-pro",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-2.0-flash-001",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-2.5-flash-preview-05-20",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-deep-research-pro",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-2.5-pro-exp-03-25",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-flash-latest",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-4-neon",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-2.5-flash",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-2.5-pro",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-4-live",
                  "supportedGenerationMethods": ["bidiGenerateContent"]
                },
                {
                  "name": "models/gemini-2.5-flash-native-audio-preview-12-2025",
                  "supportedGenerationMethods": ["bidiGenerateContent"]
                }
              ]
            }
        """.trimIndent()

        val parsed = GeminiSummarizer.parseAvailableModelsJson(body)

        assertEquals(
            listOf(
                "gemini-3.5-flash-lite",
                "gemini-3.8-flash",
                "gemini-4-hydrogen",
                "gemini-4-carbon"
            ),
            parsed.summaryModels
        )
        assertEquals(
            listOf("gemini-3.8-live", "gemini-live-1", "gemini-4-live"),
            parsed.liveModels
        )
    }
}
