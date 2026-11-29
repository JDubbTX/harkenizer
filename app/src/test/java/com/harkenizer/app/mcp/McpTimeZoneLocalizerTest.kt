package com.harkenizer.app.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class McpTimeZoneLocalizerTest {

    private val chicago = ZoneId.of("America/Chicago")

    @Test
    fun convertsMicrosoftGraphCalendarEventFromUtcToLocalStandardTime() {
        val raw = """
            {
              "value": [
                {
                  "subject": "Dentist Appointment",
                  "isAllDay": false,
                  "start": { "dateTime": "2026-11-29T18:30:00.0000000", "timeZone": "UTC" },
                  "end":   { "dateTime": "2026-11-29T19:30:00.0000000", "timeZone": "UTC" }
                }
              ]
            }
        """.trimIndent()

        val localized = JSONObject(McpTimeZoneLocalizer.localizeText(raw, chicago))
        val event = localized.getJSONArray("value").getJSONObject(0)
        val start = event.getJSONObject("start")
        val end = event.getJSONObject("end")

        assertEquals("America/Chicago", start.getString("timeZone"))
        assertEquals("2026-11-29T12:30:00-06:00", start.getString("dateTime"))
        assertTrue(start.getString("localTime").contains("12:30 PM CST"))
        assertEquals("2026-11-29T13:30:00-06:00", end.getString("dateTime"))
        assertTrue(end.getString("localTime").contains("1:30 PM CST"))
    }

    @Test
    fun handlesDaylightSavingTimeCorrectly() {
        val raw = """
            {
              "start": { "dateTime": "2026-07-15T18:30:00.0000000", "timeZone": "UTC" }
            }
        """.trimIndent()

        val localized = JSONObject(McpTimeZoneLocalizer.localizeText(raw, chicago))
        val start = localized.getJSONObject("start")

        assertEquals("2026-07-15T13:30:00-05:00", start.getString("dateTime"))
        assertTrue(start.getString("localTime").contains("1:30 PM CDT"))
    }

    @Test
    fun preservesAllDayCalendarEventDateWithoutShiftingDayBackwards() {
        val raw = """
            {
              "subject": "Thanksgiving",
              "isAllDay": true,
              "start": { "dateTime": "2026-11-29T00:00:00.0000000", "timeZone": "UTC" },
              "end":   { "dateTime": "2026-11-30T00:00:00.0000000", "timeZone": "UTC" }
            }
        """.trimIndent()

        val localized = JSONObject(McpTimeZoneLocalizer.localizeText(raw, chicago))
        val start = localized.getJSONObject("start")

        assertEquals("2026-11-29T00:00:00", start.getString("dateTime"))
        assertTrue(start.getString("localTime").contains("Nov 29, 2026"))
    }

    @Test
    fun convertsEmailIsoUtcTimestampsToLocal() {
        val raw = """
            {
              "subject": "Flight Confirmation",
              "receivedDateTime": "2026-11-29T18:45:00Z"
            }
        """.trimIndent()

        val localized = JSONObject(McpTimeZoneLocalizer.localizeText(raw, chicago))
        val received = localized.getString("receivedDateTime")

        assertTrue("Expected 12:45 PM CST, got: $received", received.contains("12:45 PM CST"))
    }

    @Test
    fun convertsPlainTextUtcTimestampsToLocal() {
        val raw = "Meeting starts at 2026-11-29T20:00:00Z and ends at 2026-11-29T21:00:00Z."
        val localized = McpTimeZoneLocalizer.localizeText(raw, chicago)

        assertTrue(localized.contains("2:00 PM CST"))
        assertTrue(localized.contains("3:00 PM CST"))
    }
}
