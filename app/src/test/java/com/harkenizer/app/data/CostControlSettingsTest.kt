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
    fun liveVoiceModeRoundTripsAndResolvesAuto() {
        LiveVoiceMode.entries.forEach { mode ->
            assertEquals(mode, LiveVoiceMode.fromKey(mode.key))
        }
        assertEquals(LiveVoiceMode.AUTO, LiveVoiceMode.fromKey("unknown"))

        assertEquals(
            LiveVoiceMode.ON_DEVICE_NANO,
            LiveVoiceMode.resolveEffectiveMode(LiveVoiceMode.AUTO, isNanoSupported = true, hasApiKey = true)
        )
        assertEquals(
            LiveVoiceMode.CLOUD_API,
            LiveVoiceMode.resolveEffectiveMode(LiveVoiceMode.AUTO, isNanoSupported = false, hasApiKey = true)
        )
        assertEquals(
            LiveVoiceMode.ON_DEVICE_NANO,
            LiveVoiceMode.resolveEffectiveMode(LiveVoiceMode.AUTO, isNanoSupported = false, hasApiKey = false)
        )
        assertEquals(
            LiveVoiceMode.CLOUD_API,
            LiveVoiceMode.resolveEffectiveMode(LiveVoiceMode.CLOUD_API, isNanoSupported = true, hasApiKey = true)
        )
        assertEquals(
            LiveVoiceMode.ON_DEVICE_NANO,
            LiveVoiceMode.resolveEffectiveMode(LiveVoiceMode.ON_DEVICE_NANO, isNanoSupported = false, hasApiKey = true)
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
        assertEquals(0.75 to 3.75, UsageTracker.summaryRatePerMillion("gemini-4-hydrogen"))
        assertEquals(1.25 to 10.00, UsageTracker.summaryRatePerMillion("gemini-4-carbon"))
    }
}
