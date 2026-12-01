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
        return dayWindowForOffset(-1, nowMs)
    }

    fun dayWindowForOffset(dayOffset: Int, nowMs: Long = System.currentTimeMillis()): TimeWindow {
        val start = startOfDay(nowMs).apply { add(Calendar.DAY_OF_YEAR, dayOffset) }
        val end = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        return TimeWindow(
            key = keyFormatter.format(Date(start.timeInMillis)),
            label = dayLabelFormatter.format(Date(start.timeInMillis)),
            startMs = start.timeInMillis,
            endMs = end.timeInMillis
        )
    }

    fun relativeDayHeading(dayOffset: Int, window: TimeWindow): String {
        return when (dayOffset) {
            0 -> "Today (${window.label})"
            -1 -> "Yesterday (${window.label})"
            else -> window.label
        }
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

    private val duplicateStopWords = setOf(
        "the", "and", "for", "about", "with", "from", "that", "this",
        "your", "todo", "item", "items", "task", "tasks", "please",
        "need", "should", "have", "into", "onto"
    )

    private fun stripPunctuation(text: String): String {
        return text.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Checks whether [candidate] matches or paraphrases any existing TODO in [existingTexts],
     * ignoring punctuation, casing, containment, and common filler words.
     */
    fun isDuplicateTodo(candidate: String, existingTexts: Collection<String>): Boolean {
        val candNorm = stripPunctuation(candidate)
        if (candNorm.isEmpty()) return true
        val candTokens = candNorm.split(' ')
            .filter { it.length >= 3 && it !in duplicateStopWords }
            .toSet()

        for (existing in existingTexts) {
            val existNorm = stripPunctuation(existing)
            if (existNorm.isEmpty()) continue
            if (candNorm == existNorm) return true
            if (candNorm.length >= 12 && existNorm.length >= 12 &&
                (candNorm.contains(existNorm) || existNorm.contains(candNorm))
            ) {
                return true
            }
            val existTokens = existNorm.split(' ')
                .filter { it.length >= 3 && it !in duplicateStopWords }
                .toSet()
            if (candTokens.isNotEmpty() && existTokens.isNotEmpty()) {
                val overlap = candTokens.intersect(existTokens).size
                val minSize = minOf(candTokens.size, existTokens.size)
                val unionSize = candTokens.size + existTokens.size - overlap
                if ((unionSize > 0 && overlap.toDouble() / unionSize >= 0.65) ||
                    (minSize >= 3 && overlap.toDouble() / minSize >= 0.75)
                ) {
                    return true
                }
            }
        }
        return false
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
