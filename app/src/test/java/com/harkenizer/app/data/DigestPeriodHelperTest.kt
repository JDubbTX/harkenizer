package com.harkenizer.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class DigestPeriodHelperTest {

    @Test
    fun todayAndYesterdayWindow_respectLocalMidnightBoundaries() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 29, 16, 29, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nowMs = cal.timeInMillis

        val today = DigestPeriodHelper.todayWindow(nowMs)
        val yesterday = DigestPeriodHelper.yesterdayWindow(nowMs)

        assertEquals("2026-11-29", today.key)
        assertEquals("2026-11-28", yesterday.key)
        assertEquals(yesterday.endMs, today.startMs)
        assertEquals(24 * 60 * 60 * 1000L, today.endMs - today.startMs)
        assertEquals(24 * 60 * 60 * 1000L, yesterday.endMs - yesterday.startMs)
    }

    @Test
    fun weeklyWindows_alignToMondayFromSundayAndMonday() {
        // Sunday Nov 29, 2026 -> current week started Monday Nov 23, previous week started Monday Nov 16
        val sundayCal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 29, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val currFromSun = DigestPeriodHelper.currentWeekWindow(sundayCal.timeInMillis)
        val prevFromSun = DigestPeriodHelper.previousWeekWindow(sundayCal.timeInMillis)

        assertEquals("2026-11-23", currFromSun.key)
        assertEquals("2026-11-16", prevFromSun.key)
        assertEquals(prevFromSun.endMs, currFromSun.startMs)

        // Monday Nov 30, 2026 -> current week starts Monday Nov 30, previous week started Monday Nov 23
        val mondayCal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 30, 8, 15, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val currFromMon = DigestPeriodHelper.currentWeekWindow(mondayCal.timeInMillis)
        val prevFromMon = DigestPeriodHelper.previousWeekWindow(mondayCal.timeInMillis)

        assertEquals("2026-11-30", currFromMon.key)
        assertEquals("2026-11-23", prevFromMon.key)
        assertEquals(prevFromMon.endMs, currFromMon.startMs)
    }

    @Test
    fun normalizeTodoKey_collapsesWhitespaceAndCase() {
        assertEquals(
            "send proposal to sarah",
            DigestPeriodHelper.normalizeTodoKey("  Send   proposal  to   Sarah \n")
        )
    }

    @Test
    fun isDuplicateTodo_catchesPunctuationParaphrasesAndAllowsDistinct() {
        val existing = listOf(
            "Email Alex about Q2 launch checklist",
            "Schedule dentist appointment"
        )

        // Punctuation and case variants
        assertTrue(DigestPeriodHelper.isDuplicateTodo("email alex about q2 launch checklist.", existing))

        // Paraphrased / subset phrasing from a 2-way Q&A recap
        assertTrue(DigestPeriodHelper.isDuplicateTodo("Send email to Alex about the Q2 launch checklist", existing))

        // Distinct task should not be blocked
        assertFalse(DigestPeriodHelper.isDuplicateTodo("Buy milk and eggs", existing))
    }

    @Test
    fun dayWindowForOffset_stepsBackwardAndFormatsRelativeHeadings() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 30, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nowMs = cal.timeInMillis

        val today = DigestPeriodHelper.dayWindowForOffset(0, nowMs)
        val yesterday = DigestPeriodHelper.dayWindowForOffset(-1, nowMs)
        val twoDaysAgo = DigestPeriodHelper.dayWindowForOffset(-2, nowMs)

        assertEquals("2026-11-30", today.key)
        assertEquals("2026-11-29", yesterday.key)
        assertEquals("2026-11-28", twoDaysAgo.key)
        assertEquals(twoDaysAgo.endMs, yesterday.startMs)
        assertEquals(yesterday.endMs, today.startMs)

        assertEquals("Today (${today.label})", DigestPeriodHelper.relativeDayHeading(0, today))
        assertEquals("Yesterday (${yesterday.label})", DigestPeriodHelper.relativeDayHeading(-1, yesterday))
        assertEquals(twoDaysAgo.label, DigestPeriodHelper.relativeDayHeading(-2, twoDaysAgo))
    }
}
