package com.harkenizer.app.integrations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class DeviceIntegrationToolsTest {

    @Test
    fun parseDateTimeMs_parsesLocalDateAndTime() {
        val ms = DeviceIntegrationTools.parseDateTimeMs("2026-11-30T14:30")
        assertNotNull(ms)
        val cal = Calendar.getInstance().apply { timeInMillis = ms!! }
        assertEquals(2026, cal.get(Calendar.YEAR))
        assertEquals(Calendar.NOVEMBER, cal.get(Calendar.MONTH))
        assertEquals(30, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(14, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(30, cal.get(Calendar.MINUTE))
    }

    @Test
    fun parseDateTimeMs_parsesDateOnlyToMorningNineAm() {
        val ms = DeviceIntegrationTools.parseDateTimeMs("2026-12-01")
        assertNotNull(ms)
        val cal = Calendar.getInstance().apply { timeInMillis = ms!! }
        assertEquals(2026, cal.get(Calendar.YEAR))
        assertEquals(Calendar.DECEMBER, cal.get(Calendar.MONTH))
        assertEquals(1, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(9, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))
    }

    @Test
    fun parseDateTimeMs_parsesZonedUtcTimestamp() {
        val ms = DeviceIntegrationTools.parseDateTimeMs("2026-11-30T15:00:00Z")
        assertNotNull(ms)
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = ms!! }
        assertEquals(15, utc.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, utc.get(Calendar.MINUTE))
    }

    @Test
    fun parseDateTimeMs_invalidInput_returnsNull() {
        assertNull(DeviceIntegrationTools.parseDateTimeMs(""))
        assertNull(DeviceIntegrationTools.parseDateTimeMs("next tuesday"))
    }

    @Test
    fun toolNames_containsExpectedTools() {
        assertTrue("get_calendar_events" in DeviceIntegrationTools.TOOL_NAMES)
        assertTrue("create_calendar_event" in DeviceIntegrationTools.TOOL_NAMES)
        assertTrue("search_contacts" in DeviceIntegrationTools.TOOL_NAMES)
    }
}
