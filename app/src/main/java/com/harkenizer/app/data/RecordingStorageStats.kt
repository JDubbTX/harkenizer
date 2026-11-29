package com.harkenizer.app.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class DailyUsageRecord(
    val spendUsd: Double = 0.0,
    val summaryCalls: Int = 0,
    val liveMinutes: Double = 0.0
)

data class RecordingStorageItem(
    val id: Long,
    val title: String,
    val timestampMs: Long,
    val durationSeconds: Int,
    val fileSizeBytes: Long,
    val isStarred: Boolean,
    val isLowSubstance: Boolean,
    val source: String
)

data class RecordingStorageSummary(
    val totalBytes: Long = 0L,
    val totalRecordings: Int = 0,
    val totalDurationSeconds: Int = 0,
    val items: List<RecordingStorageItem> = emptyList()
)

enum class StorageSortBy(val label: String) {
    FILE_SIZE("File Size"),
    LENGTH("Length")
}

enum class UsagePeriod(val label: String) {
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly")
}

enum class UsageChartMetric(val label: String) {
    SPEND("API Spend"),
    RECORDING_MINUTES("Recorded Time")
}

data class UsageChartBucket(
    val key: String,
    val label: String,
    val spendUsd: Double,
    val recordingMinutes: Double
)

fun formatHumanBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    if (safe < 1024L) return "$safe B"
    val kb = safe / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}

fun formatDurationShort(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    val secs = safe % 60
    return when {
        hours > 0 -> String.format(Locale.US, "%dh %02dm", hours, minutes)
        minutes > 0 -> String.format(Locale.US, "%dm %02ds", minutes, secs)
        else -> "${secs}s"
    }
}

fun sortStorageItems(
    items: List<RecordingStorageItem>,
    sortBy: StorageSortBy,
    descending: Boolean
): List<RecordingStorageItem> {
    val comparator = when (sortBy) {
        StorageSortBy.FILE_SIZE -> compareBy<RecordingStorageItem> { it.fileSizeBytes }
            .thenBy { it.durationSeconds }
            .thenBy { it.timestampMs }
        StorageSortBy.LENGTH -> compareBy<RecordingStorageItem> { it.durationSeconds }
            .thenBy { it.fileSizeBytes }
            .thenBy { it.timestampMs }
    }
    return if (descending) {
        items.sortedWith(comparator.reversed())
    } else {
        items.sortedWith(comparator)
    }
}

object UsageChartAggregator {

    private val dayKeyFormatter: SimpleDateFormat
        get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private val dayLabelFormatter: SimpleDateFormat
        get() = SimpleDateFormat("EEE", Locale.US)

    private val weekLabelFormatter: SimpleDateFormat
        get() = SimpleDateFormat("MMM d", Locale.US)

    private val monthKeyFormatter: SimpleDateFormat
        get() = SimpleDateFormat("yyyy-MM", Locale.US)

    private val monthLabelFormatter: SimpleDateFormat
        get() = SimpleDateFormat("MMM", Locale.US)

    fun buildBuckets(
        period: UsagePeriod,
        dailyHistory: Map<String, DailyUsageRecord>,
        transcripts: List<TranscriptEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): List<UsageChartBucket> {
        return when (period) {
            UsagePeriod.DAILY -> buildDailyBuckets(dailyHistory, transcripts, nowMs)
            UsagePeriod.WEEKLY -> buildWeeklyBuckets(dailyHistory, transcripts, nowMs)
            UsagePeriod.MONTHLY -> buildMonthlyBuckets(dailyHistory, transcripts, nowMs)
        }
    }

    private fun buildDailyBuckets(
        dailyHistory: Map<String, DailyUsageRecord>,
        transcripts: List<TranscriptEntity>,
        nowMs: Long
    ): List<UsageChartBucket> {
        val dayFmt = dayKeyFormatter
        val labelFmt = dayLabelFormatter
        val recordedByDay = HashMap<String, Double>()
        for (entity in transcripts) {
            val key = dayFmt.format(Date(entity.timestampMs))
            recordedByDay[key] = (recordedByDay[key] ?: 0.0) + (entity.durationSeconds.coerceAtLeast(0) / 60.0)
        }

        val cal = startOfDayCalendar(nowMs)
        cal.add(Calendar.DAY_OF_YEAR, -6)

        val buckets = ArrayList<UsageChartBucket>(7)
        repeat(7) {
            val date = cal.time
            val key = dayFmt.format(date)
            buckets.add(
                UsageChartBucket(
                    key = key,
                    label = labelFmt.format(date),
                    spendUsd = dailyHistory[key]?.spendUsd ?: 0.0,
                    recordingMinutes = recordedByDay[key] ?: 0.0
                )
            )
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return buckets
    }

    private fun buildWeeklyBuckets(
        dailyHistory: Map<String, DailyUsageRecord>,
        transcripts: List<TranscriptEntity>,
        nowMs: Long
    ): List<UsageChartBucket> {
        val dayFmt = dayKeyFormatter
        val labelFmt = weekLabelFormatter

        // 6 Monday-aligned calendar weeks ending with the current week
        val currentWeekStart = startOfDayCalendar(nowMs).apply {
            val dayOfWeek = get(Calendar.DAY_OF_WEEK)
            val daysSinceMonday = (dayOfWeek - Calendar.MONDAY + 7) % 7
            add(Calendar.DAY_OF_YEAR, -daysSinceMonday)
        }

        val weekStarts = ArrayList<Long>(6)
        val weekLabels = ArrayList<String>(6)
        val weekKeys = ArrayList<String>(6)
        val spendSums = DoubleArray(6)
        val minuteSums = DoubleArray(6)

        val cursor = (currentWeekStart.clone() as Calendar).apply {
            add(Calendar.WEEK_OF_YEAR, -5)
        }
        for (i in 0 until 6) {
            val startDate = cursor.time
            weekStarts.add(cursor.timeInMillis)
            weekKeys.add(dayFmt.format(startDate))
            weekLabels.add(labelFmt.format(startDate))
            cursor.add(Calendar.WEEK_OF_YEAR, 1)
        }
        val windowEndMs = cursor.timeInMillis

        for ((dayKey, record) in dailyHistory) {
            val parsed = runCatching { dayFmt.parse(dayKey) }.getOrNull() ?: continue
            val idx = findWindowIndex(parsed.time, weekStarts, windowEndMs)
            if (idx >= 0) {
                spendSums[idx] += record.spendUsd
            }
        }

        for (entity in transcripts) {
            val idx = findWindowIndex(entity.timestampMs, weekStarts, windowEndMs)
            if (idx >= 0) {
                minuteSums[idx] += entity.durationSeconds.coerceAtLeast(0) / 60.0
            }
        }

        return (0 until 6).map { i ->
            UsageChartBucket(
                key = weekKeys[i],
                label = weekLabels[i],
                spendUsd = spendSums[i],
                recordingMinutes = minuteSums[i]
            )
        }
    }

    private fun buildMonthlyBuckets(
        dailyHistory: Map<String, DailyUsageRecord>,
        transcripts: List<TranscriptEntity>,
        nowMs: Long
    ): List<UsageChartBucket> {
        val dayFmt = dayKeyFormatter
        val monthFmt = monthKeyFormatter
        val labelFmt = monthLabelFormatter

        val spendByMonth = HashMap<String, Double>()
        for ((dayKey, record) in dailyHistory) {
            val parsed = runCatching { dayFmt.parse(dayKey) }.getOrNull() ?: continue
            val mKey = monthFmt.format(parsed)
            spendByMonth[mKey] = (spendByMonth[mKey] ?: 0.0) + record.spendUsd
        }

        val minutesByMonth = HashMap<String, Double>()
        for (entity in transcripts) {
            val mKey = monthFmt.format(Date(entity.timestampMs))
            minutesByMonth[mKey] = (minutesByMonth[mKey] ?: 0.0) + (entity.durationSeconds.coerceAtLeast(0) / 60.0)
        }

        val cal = startOfDayCalendar(nowMs).apply {
            set(Calendar.DAY_OF_MONTH, 1)
            add(Calendar.MONTH, -5)
        }
        val buckets = ArrayList<UsageChartBucket>(6)
        repeat(6) {
            val date = cal.time
            val key = monthFmt.format(date)
            buckets.add(
                UsageChartBucket(
                    key = key,
                    label = labelFmt.format(date),
                    spendUsd = spendByMonth[key] ?: 0.0,
                    recordingMinutes = minutesByMonth[key] ?: 0.0
                )
            )
            cal.add(Calendar.MONTH, 1)
        }
        return buckets
    }

    private fun startOfDayCalendar(timeMs: Long): Calendar {
        return Calendar.getInstance().apply {
            timeInMillis = timeMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }

    private fun findWindowIndex(timestampMs: Long, windowStarts: List<Long>, windowEndMs: Long): Int {
        if (timestampMs < windowStarts.first() || timestampMs >= windowEndMs) return -1
        for (i in windowStarts.indices.reversed()) {
            if (timestampMs >= windowStarts[i]) return i
        }
        return -1
    }
}
