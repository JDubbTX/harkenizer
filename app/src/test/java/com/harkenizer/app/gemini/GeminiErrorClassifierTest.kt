package com.harkenizer.app.gemini

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiErrorClassifierTest {

    @Test
    fun dailyFreeTierQuotaIsNotRetriedAndFormatsClearly() {
        val raw = "You exceeded your current quota, please check your plan and billing details.\n" +
            "* Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, " +
            "limit: 20, model: gemini-3.8-flash, description: Generate content requests per day limit exceeded on Free Tier.\n" +
            "Please retry in 12h41m25.824273081s."

        val ex = GeminiSummarizer.classifyApiError(429, raw, "gemini-3.8-flash")
        assertTrue(ex is QuotaExceededGeminiException)
        assertFalse(ex is RetryableGeminiException)
        val msg = ex.message.orEmpty()
        assertTrue("Expected free-tier mention, got: $msg", msg.contains("Daily free-tier quota reached"))
        assertTrue("Expected 20/day mention, got: $msg", msg.contains("20/day"))
        assertTrue("Expected reset time mention, got: $msg", msg.contains("~12h 41m"))
    }

    @Test
    fun transientHighVolumeErrorStillRetries() {
        val raw = "The model is currently experiencing high demand. Please try again later."
        val ex = GeminiSummarizer.classifyApiError(503, raw, "gemini-3.8-flash")
        assertTrue(ex is RetryableGeminiException)
    }

    @Test
    fun shortPerMinuteRateLimitStillRetries() {
        val raw = "Resource has been exhausted (e.g. check rate limit). Please retry in 12s."
        val ex = GeminiSummarizer.classifyApiError(429, raw, "gemini-3.8-flash")
        assertTrue(ex is RetryableGeminiException)
    }

    @Test
    fun modelNotFoundIsNotRetriedAndReturnsClearException() {
        val raw = "models/gemini-3.8-pro is not found for API version v1beta, or is not supported for generateContent."
        val ex = GeminiSummarizer.classifyApiError(404, raw, "gemini-3.8-pro")
        assertTrue(ex is ModelNotFoundGeminiException)
        assertFalse(ex is RetryableGeminiException)
        assertTrue(ex.message.orEmpty().contains("gemini-3.8-pro"))
    }

    @Test
    fun monthlySpendingCapIsNotRetriedAndMentionsSpendPageAndNano() {
        val raw = "Your project has exceeded its monthly spending cap. Please go to AI Studio at https://aistudio.google.com/spend to manage your project spend cap."
        val ex = GeminiSummarizer.classifyApiError(429, raw, "gemini-3.5-flash-lite")
        assertTrue(ex is QuotaExceededGeminiException)
        assertFalse(ex is RetryableGeminiException)
        val msg = ex.message.orEmpty()
        assertTrue("Expected spending cap mention, got: $msg", msg.contains("spending cap", ignoreCase = true))
        assertTrue("Expected spend URL mention, got: $msg", msg.contains("aistudio.google.com/spend"))
        assertTrue("Expected Gemini Nano mention, got: $msg", msg.contains("Gemini Nano"))
    }
}
