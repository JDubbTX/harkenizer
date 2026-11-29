package com.harkenizer.app.integrations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class DirectCloudToolsTest {

    @Test
    fun sha256Base64Url_matchesRfc7636TestVector() {
        // RFC 7636 Appendix B test vector
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expected = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expected, DirectOAuthManager.sha256Base64Url(verifier))
    }

    @Test
    fun buildRawRfc2822Email_encodesSubjectRecipientAndBodyAsBase64Url() {
        val encoded = DirectCloudTools.buildRawRfc2822Email(
            to = "alex@example.com",
            subject = "Weekly Follow-Up",
            body = "Hi Alex, following up on our notes."
        )
        val decoded = String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8)
        assertTrue(decoded.contains("To: alex@example.com"))
        assertTrue(decoded.contains("Subject: Weekly Follow-Up"))
        assertTrue(decoded.contains("Hi Alex, following up on our notes."))
    }

    @Test
    fun allToolNames_includesBothM365AndGoogleTools() {
        assertTrue("m365_search_emails" in DirectCloudTools.ALL_TOOL_NAMES)
        assertTrue("m365_draft_email" in DirectCloudTools.ALL_TOOL_NAMES)
        assertTrue("m365_get_calendar_events" in DirectCloudTools.ALL_TOOL_NAMES)
        assertTrue("m365_create_todo_task" in DirectCloudTools.ALL_TOOL_NAMES)
        assertTrue("google_search_emails" in DirectCloudTools.ALL_TOOL_NAMES)
        assertTrue("google_draft_email" in DirectCloudTools.ALL_TOOL_NAMES)
        assertTrue("google_get_calendar_events" in DirectCloudTools.ALL_TOOL_NAMES)
        assertTrue("google_create_task" in DirectCloudTools.ALL_TOOL_NAMES)
    }
}
