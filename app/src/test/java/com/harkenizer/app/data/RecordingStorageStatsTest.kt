package com.harkenizer.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class RecordingStorageStatsTest {

    @Test
    fun formatHumanBytes_formatsAcrossUnits() {
        assertEquals("0 B", formatHumanBytes(-10L))
        assertEquals("0 B", formatHumanBytes(0L))
        assertEquals("512 B", formatHumanBytes(512L))
        assertEquals("1.0 KB", formatHumanBytes(1024L))
        assertEquals("1.5 KB", formatHumanBytes(1536L))
        assertEquals("2.5 MB", formatHumanBytes((2.5 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", formatHumanBytes((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun formatDurationShort_formatsSecondsMinutesHours() {
        assertEquals("0s", formatDurationShort(-5))
        assertEquals("42s", formatDurationShort(42))
        assertEquals("3m 05s", formatDurationShort(185))
        assertEquals("1h 05m", formatDurationShort(3900))
    }

    @Test
    fun sortStorageItems_sortsByFileSizeAndLength() {
        val a = RecordingStorageItem(1L, "Small Long", 100L, 120, 500L, false, false, TranscriptSource.PHONE_MIC)
        val b = RecordingStorageItem(2L, "Large Short", 200L, 20, 50_000L, false, false, TranscriptSource.PENDANT)
        val c = RecordingStorageItem(3L, "Medium Medium", 300L, 60, 10_000L, true, false, TranscriptSource.PHONE_MIC)

        assertEquals(
            listOf(2L, 3L, 1L),
            sortStorageItems(listOf(a, b, c), StorageSortBy.FILE_SIZE, descending = true).map { it.id }
        )
        assertEquals(
            listOf(1L, 3L, 2L),
            sortStorageItems(listOf(a, b, c), StorageSortBy.FILE_SIZE, descending = false).map { it.id }
        )
        assertEquals(
            listOf(1L, 3L, 2L),
            sortStorageItems(listOf(a, b, c), StorageSortBy.LENGTH, descending = true).map { it.id }
        )
        assertEquals(
            listOf(2L, 3L, 1L),
            sortStorageItems(listOf(a, b, c), StorageSortBy.LENGTH, descending = false).map { it.id }
        )
    }

    @Test
    fun usageChartAggregator_buildsExpectedDailyWeeklyMonthlyBuckets() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 29, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nowMs = cal.timeInMillis

        val yesterdayMs = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
        val twoWeeksAgoMs = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -14) }.timeInMillis

        val todayKey = UsageTracker.currentDayKey(nowMs)
        val yesterdayKey = UsageTracker.currentDayKey(yesterdayMs)
        val twoWeeksAgoKey = UsageTracker.currentDayKey(twoWeeksAgoMs)

        val history = mapOf(
            todayKey to DailyUsageRecord(spendUsd = 0.25, summaryCalls = 3, liveMinutes = 2.0),
            yesterdayKey to DailyUsageRecord(spendUsd = 0.10, summaryCalls = 1, liveMinutes = 0.0),
            twoWeeksAgoKey to DailyUsageRecord(spendUsd = 0.50, summaryCalls = 5, liveMinutes = 1.0)
        )
        val transcripts = listOf(
            TranscriptEntity(id = 1, timestampMs = nowMs, transcript = "Today", durationSeconds = 180),
            TranscriptEntity(id = 2, timestampMs = yesterdayMs, transcript = "Yesterday", durationSeconds = 120),
            TranscriptEntity(id = 3, timestampMs = twoWeeksAgoMs, transcript = "Old", durationSeconds = 300)
        )

        val daily = UsageChartAggregator.buildBuckets(UsagePeriod.DAILY, history, transcripts, nowMs)
        assertEquals(7, daily.size)
        assertEquals(0.25, daily.last().spendUsd, 1e-6)
        assertEquals(3.0, daily.last().recordingMinutes, 1e-6)
        assertEquals(0.10, daily[daily.lastIndex - 1].spendUsd, 1e-6)
        assertEquals(2.0, daily[daily.lastIndex - 1].recordingMinutes, 1e-6)

        val weekly = UsageChartAggregator.buildBuckets(UsagePeriod.WEEKLY, history, transcripts, nowMs)
        assertEquals(6, weekly.size)
        assertTrue(weekly.sumOf { it.spendUsd } >= 0.85 - 1e-6)
        assertEquals(10.0, weekly.sumOf { it.recordingMinutes }, 1e-6)

        val monthly = UsageChartAggregator.buildBuckets(UsagePeriod.MONTHLY, history, transcripts, nowMs)
        assertEquals(6, monthly.size)
        assertEquals(0.85, monthly.last().spendUsd, 1e-6)
        assertEquals(10.0, monthly.last().recordingMinutes, 1e-6)
    }

    @Test
    fun usageTracker_parseAndSerializeDailyHistory_roundTripsAndPrunes() {
        val input = linkedMapOf(
            "2026-01-01" to DailyUsageRecord(0.05, 1, 0.5),
            "2026-11-28" to DailyUsageRecord(0.15, 2, 1.5),
            "2026-11-29" to DailyUsageRecord(0.30, 4, 3.0)
        )
        val json = UsageTracker.serializeDailyHistory(input, maxEntries = 2)
        val parsed = UsageTracker.parseDailyHistory(json)

        assertEquals(2, parsed.size)
        assertTrue("2026-11-28" in parsed)
        assertTrue("2026-11-29" in parsed)
        assertEquals(0.30, parsed.getValue("2026-11-29").spendUsd, 1e-6)
        assertEquals(4, parsed.getValue("2026-11-29").summaryCalls)
        assertEquals(3.0, parsed.getValue("2026-11-29").liveMinutes, 1e-6)
    }
}
