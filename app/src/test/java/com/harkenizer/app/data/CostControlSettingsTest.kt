package com.harkenizer.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class CostControlSettingsTest {

    @Test
    fun autoModeResolvesToNanoWhenSupportedOtherwiseLowCostCloud() {
        assertEquals(
            ProcessingMode.ON_DEVICE_NANO,
            ProcessingMode.resolveEffectiveMode(ProcessingMode.AUTO, isNanoSupported = true)
        )
        assertEquals(
            ProcessingMode.LOW_COST_CLOUD,
            ProcessingMode.resolveEffectiveMode(ProcessingMode.AUTO, isNanoSupported = false)
        )
        assertEquals(
            ProcessingMode.FULL_AUDIO_CLOUD,
            ProcessingMode.resolveEffectiveMode(ProcessingMode.FULL_AUDIO_CLOUD, isNanoSupported = true)
        )
        assertEquals(
            ProcessingMode.LOW_COST_CLOUD,
            ProcessingMode.resolveEffectiveMode(ProcessingMode.LOW_COST_CLOUD, isNanoSupported = true)
        )
    }

    @Test
    fun autoSummaryScheduleIntervalsAndKeyRoundTrips() {
        assertEquals(1L * 3_600_000L, AutoSummarySchedule.HOURLY.intervalMs)
        assertEquals(3L * 3_600_000L, AutoSummarySchedule.EVERY_3_HOURS.intervalMs)
        assertEquals(6L * 3_600_000L, AutoSummarySchedule.EVERY_6_HOURS.intervalMs)
        assertEquals(12L * 3_600_000L, AutoSummarySchedule.EVERY_12_HOURS.intervalMs)
        assertEquals(24L * 3_600_000L, AutoSummarySchedule.DAILY.intervalMs)
        assertEquals(0L, AutoSummarySchedule.MANUAL_ONLY.intervalMs)

        AutoSummarySchedule.entries.forEach { schedule ->
            assertEquals(schedule, AutoSummarySchedule.fromKey(schedule.key))
        }
        assertEquals(AutoSummarySchedule.EVERY_3_HOURS, AutoSummarySchedule.fromKey("unknown"))
    }

    @Test
    fun usageTrackerRatesMatchGcpFlashPricing() {
        assertEquals(0.75 to 3.75, UsageTracker.summaryRatePerMillion("gemini-3.8-flash"))
        assertEquals(0.30 to 1.20, UsageTracker.summaryRatePerMillion("gemini-3.5-flash-lite"))
        assertEquals(1.25 to 10.00, UsageTracker.summaryRatePerMillion("gemini-3.8-pro"))
    }
}
