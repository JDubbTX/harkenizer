package com.harkenizer.app.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class TimeWindow(
    val key: String,
    val label: String,
    val startMs: Long,
    val endMs: Long
)

object DigestPeriodType {
    const val DAILY = "DAILY"
    const val WEEKLY = "WEEKLY"
}

object TodoSourceType {
    const val DAILY = "DAILY"
    const val WEEKLY = "WEEKLY"
    const val RECORDING = "RECORDING"
    const val MANUAL = "MANUAL"
}

object DigestPeriodHelper {

    private val keyFormatter: SimpleDateFormat
        get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private val dayLabelFormatter: SimpleDateFormat
        get() = SimpleDateFormat("EEE, MMM d", Locale.US)

    private val weekLabelFormatter: SimpleDateFormat
        get() = SimpleDateFormat("MMM d", Locale.US)

    fun todayWindow(nowMs: Long = System.currentTimeMillis()): TimeWindow {
        val start = startOfDay(nowMs)
        val end = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        return TimeWindow(
            key = keyFormatter.format(Date(start.timeInMillis)),
            label = dayLabelFormatter.format(Date(start.timeInMillis)),
            startMs = start.timeInMillis,
            endMs = end.timeInMillis
        )
    }

    fun yesterdayWindow(nowMs: Long = System.currentTimeMillis()): TimeWindow {
        val end = startOfDay(nowMs)
        val start = (end.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        return TimeWindow(
            key = keyFormatter.format(Date(start.timeInMillis)),
            label = dayLabelFormatter.format(Date(start.timeInMillis)),
            startMs = start.timeInMillis,
            endMs = end.timeInMillis
        )
    }

    fun currentWeekWindow(nowMs: Long = System.currentTimeMillis()): TimeWindow {
        val start = startOfMondayWeek(nowMs)
        val end = (start.clone() as Calendar).apply { add(Calendar.WEEK_OF_YEAR, 1) }
        return TimeWindow(
            key = keyFormatter.format(Date(start.timeInMillis)),
            label = "Week of ${weekLabelFormatter.format(Date(start.timeInMillis))}",
            startMs = start.timeInMillis,
            endMs = end.timeInMillis
        )
    }

    fun previousWeekWindow(nowMs: Long = System.currentTimeMillis()): TimeWindow {
        val end = startOfMondayWeek(nowMs)
        val start = (end.clone() as Calendar).apply { add(Calendar.WEEK_OF_YEAR, -1) }
        return TimeWindow(
            key = keyFormatter.format(Date(start.timeInMillis)),
            label = "Week of ${weekLabelFormatter.format(Date(start.timeInMillis))}",
            startMs = start.timeInMillis,
            endMs = end.timeInMillis
        )
    }

    fun normalizeTodoKey(text: String): String {
        return text.trim()
            .replace(Regex("\\s+"), " ")
            .lowercase(Locale.US)
    }

    private fun startOfDay(timeMs: Long): Calendar {
        return Calendar.getInstance().apply {
            timeInMillis = timeMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }

    private fun startOfMondayWeek(timeMs: Long): Calendar {
        return startOfDay(timeMs).apply {
            val dayOfWeek = get(Calendar.DAY_OF_WEEK)
            val daysSinceMonday = (dayOfWeek - Calendar.MONDAY + 7) % 7
            add(Calendar.DAY_OF_YEAR, -daysSinceMonday)
        }
    }
}
