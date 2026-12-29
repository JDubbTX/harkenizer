package com.harkenizer.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

private val Context.usageDataStore: DataStore<Preferences> by preferencesDataStore(name = "harkenizer_usage")

data class GeminiUsageSnapshot(
    val monthKey: String = currentMonthKey(),
    val monthlyBudgetUsd: Double = DEFAULT_PRO_CREDIT_USD,
    val estimatedSpendUsd: Double = 0.0,
    val summaryCalls: Int = 0,
    val summaryInputTokens: Long = 0L,
    val summaryOutputTokens: Long = 0L,
    val liveInputSeconds: Double = 0.0,
    val liveOutputSeconds: Double = 0.0,
    val dailyHistory: Map<String, DailyUsageRecord> = emptyMap()
) {
    val remainingUsd: Double
        get() = (monthlyBudgetUsd - estimatedSpendUsd).coerceAtLeast(0.0)

    val usedFraction: Float
        get() = if (monthlyBudgetUsd > 0.0) {
            (estimatedSpendUsd / monthlyBudgetUsd).toFloat().coerceIn(0f, 1f)
        } else {
            1f
        }

    val remainingFraction: Float
        get() = (1f - usedFraction).coerceIn(0f, 1f)

    val remainingPercent: Int
        get() = (remainingFraction * 100f).toInt().coerceIn(0, 100)

    val totalLiveMinutes: Double
        get() = (liveInputSeconds + liveOutputSeconds) / 60.0

    companion object {
        const val DEFAULT_PRO_CREDIT_USD = 10.0

        fun currentMonthKey(): String =
            SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
    }
}

/**
 * Tracks local Gemini API token & live-audio usage against your monthly Google AI Pro
 * developer credit budget (defaults to $10.00/month and resets automatically on the 1st of each month).
 */
class UsageTracker(private val context: Context) {

    private object Keys {
        val MONTH_KEY = stringPreferencesKey("month_key")
        val MONTHLY_BUDGET_USD = doublePreferencesKey("monthly_budget_usd")
        val ESTIMATED_SPEND_USD = doublePreferencesKey("estimated_spend_usd")
        val SUMMARY_CALLS = intPreferencesKey("summary_calls")
        val SUMMARY_INPUT_TOKENS = longPreferencesKey("summary_input_tokens")
        val SUMMARY_OUTPUT_TOKENS = longPreferencesKey("summary_output_tokens")
        val LIVE_INPUT_SECONDS = doublePreferencesKey("live_input_seconds")
        val LIVE_OUTPUT_SECONDS = doublePreferencesKey("live_output_seconds")
        val DAILY_USAGE_HISTORY_JSON = stringPreferencesKey("daily_usage_history_json")
    }

    val usageFlow: Flow<GeminiUsageSnapshot> = context.usageDataStore.data.map { prefs ->
        val nowMonth = GeminiUsageSnapshot.currentMonthKey()
        val storedMonth = prefs[Keys.MONTH_KEY] ?: nowMonth
        val budget = prefs[Keys.MONTHLY_BUDGET_USD] ?: GeminiUsageSnapshot.DEFAULT_PRO_CREDIT_USD
        val history = parseDailyHistory(prefs[Keys.DAILY_USAGE_HISTORY_JSON])

        if (storedMonth != nowMonth) {
            // Fresh calendar month -> display fresh full budget automatically, while preserving historical charts
            GeminiUsageSnapshot(
                monthKey = nowMonth,
                monthlyBudgetUsd = budget,
                dailyHistory = history
            )
        } else {
            GeminiUsageSnapshot(
                monthKey = storedMonth,
                monthlyBudgetUsd = budget,
                estimatedSpendUsd = prefs[Keys.ESTIMATED_SPEND_USD] ?: 0.0,
                summaryCalls = prefs[Keys.SUMMARY_CALLS] ?: 0,
                summaryInputTokens = prefs[Keys.SUMMARY_INPUT_TOKENS] ?: 0L,
                summaryOutputTokens = prefs[Keys.SUMMARY_OUTPUT_TOKENS] ?: 0L,
                liveInputSeconds = prefs[Keys.LIVE_INPUT_SECONDS] ?: 0.0,
                liveOutputSeconds = prefs[Keys.LIVE_OUTPUT_SECONDS] ?: 0.0,
                dailyHistory = history
            )
        }
    }

    suspend fun recordSummaryUsage(model: String, inputTokens: Int, outputTokens: Int) {
        val (inPerM, outPerM) = summaryRatePerMillion(model)
        val costUsd = (inputTokens / 1_000_000.0) * inPerM + (outputTokens / 1_000_000.0) * outPerM
        val nowMonth = GeminiUsageSnapshot.currentMonthKey()
        val nowDay = currentDayKey()

        context.usageDataStore.edit { prefs ->
            rollOverIfNewMonth(prefs, nowMonth)
            prefs[Keys.SUMMARY_CALLS] = (prefs[Keys.SUMMARY_CALLS] ?: 0) + 1
            prefs[Keys.SUMMARY_INPUT_TOKENS] = (prefs[Keys.SUMMARY_INPUT_TOKENS] ?: 0L) + inputTokens.coerceAtLeast(0)
            prefs[Keys.SUMMARY_OUTPUT_TOKENS] = (prefs[Keys.SUMMARY_OUTPUT_TOKENS] ?: 0L) + outputTokens.coerceAtLeast(0)
            prefs[Keys.ESTIMATED_SPEND_USD] = (prefs[Keys.ESTIMATED_SPEND_USD] ?: 0.0) + costUsd

            val updatedHistory = parseDailyHistory(prefs[Keys.DAILY_USAGE_HISTORY_JSON]).toMutableMap()
            val prev = updatedHistory[nowDay] ?: DailyUsageRecord()
            updatedHistory[nowDay] = prev.copy(
                spendUsd = prev.spendUsd + costUsd,
                summaryCalls = prev.summaryCalls + 1
            )
            prefs[Keys.DAILY_USAGE_HISTORY_JSON] = serializeDailyHistory(updatedHistory)
        }
    }

    suspend fun recordLiveAudioUsage(model: String, inputSeconds: Double, outputSeconds: Double) {
        if (inputSeconds <= 0.0 && outputSeconds <= 0.0) return
        // Gemini Live native audio streams at ~32 tokens/second for audio input & output
        val inAudioTokens = inputSeconds * 32.0
        val outAudioTokens = outputSeconds * 32.0
        val (inPerM, outPerM) = liveAudioRatePerMillion(model)
        val costUsd = (inAudioTokens / 1_000_000.0) * inPerM + (outAudioTokens / 1_000_000.0) * outPerM
        val nowMonth = GeminiUsageSnapshot.currentMonthKey()
        val nowDay = currentDayKey()
        val addedMinutes = (inputSeconds.coerceAtLeast(0.0) + outputSeconds.coerceAtLeast(0.0)) / 60.0

        context.usageDataStore.edit { prefs ->
            rollOverIfNewMonth(prefs, nowMonth)
            prefs[Keys.LIVE_INPUT_SECONDS] = (prefs[Keys.LIVE_INPUT_SECONDS] ?: 0.0) + inputSeconds.coerceAtLeast(0.0)
            prefs[Keys.LIVE_OUTPUT_SECONDS] = (prefs[Keys.LIVE_OUTPUT_SECONDS] ?: 0.0) + outputSeconds.coerceAtLeast(0.0)
            prefs[Keys.ESTIMATED_SPEND_USD] = (prefs[Keys.ESTIMATED_SPEND_USD] ?: 0.0) + costUsd

            val updatedHistory = parseDailyHistory(prefs[Keys.DAILY_USAGE_HISTORY_JSON]).toMutableMap()
            val prev = updatedHistory[nowDay] ?: DailyUsageRecord()
            updatedHistory[nowDay] = prev.copy(
                spendUsd = prev.spendUsd + costUsd,
                liveMinutes = prev.liveMinutes + addedMinutes
            )
            prefs[Keys.DAILY_USAGE_HISTORY_JSON] = serializeDailyHistory(updatedHistory)
        }
    }

    suspend fun setMonthlyBudgetUsd(budgetUsd: Double) {
        val clamped = budgetUsd.coerceIn(1.0, 1000.0)
        context.usageDataStore.edit { prefs ->
            prefs[Keys.MONTHLY_BUDGET_USD] = clamped
        }
    }

    suspend fun resetCurrentMonth() {
        val nowMonth = GeminiUsageSnapshot.currentMonthKey()
        context.usageDataStore.edit { prefs ->
            prefs[Keys.MONTH_KEY] = nowMonth
            prefs[Keys.ESTIMATED_SPEND_USD] = 0.0
            prefs[Keys.SUMMARY_CALLS] = 0
            prefs[Keys.SUMMARY_INPUT_TOKENS] = 0L
            prefs[Keys.SUMMARY_OUTPUT_TOKENS] = 0L
            prefs[Keys.LIVE_INPUT_SECONDS] = 0.0
            prefs[Keys.LIVE_OUTPUT_SECONDS] = 0.0
        }
    }

    private fun rollOverIfNewMonth(prefs: androidx.datastore.preferences.core.MutablePreferences, nowMonth: String) {
        val stored = prefs[Keys.MONTH_KEY]
        if (stored != nowMonth) {
            prefs[Keys.MONTH_KEY] = nowMonth
            prefs[Keys.ESTIMATED_SPEND_USD] = 0.0
            prefs[Keys.SUMMARY_CALLS] = 0
            prefs[Keys.SUMMARY_INPUT_TOKENS] = 0L
            prefs[Keys.SUMMARY_OUTPUT_TOKENS] = 0L
            prefs[Keys.LIVE_INPUT_SECONDS] = 0.0
            prefs[Keys.LIVE_OUTPUT_SECONDS] = 0.0
        }
    }

    private fun liveAudioRatePerMillion(model: String): Pair<Double, Double> {
        val lower = model.lowercase()
        return when {
            lower.contains("3.8-live") || lower.contains("native-audio") -> 3.00 to 12.00
            else -> 1.00 to 2.50
        }
    }

    companion object {
        private const val MAX_HISTORY_DAYS = 366

        internal fun summaryRatePerMillion(model: String): Pair<Double, Double> {
            val lower = model.lowercase()
            return when {
                lower.contains("pro") || lower.contains("carbon") || lower.contains("neon") -> 1.25 to 10.00
                lower.contains("flash-lite") -> 0.30 to 1.20
                lower.contains("2.0-flash") -> 0.10 to 0.40
                else -> 0.75 to 3.75 // gemini-3.8-flash / gemini-4-hydrogen tier ($0.75 in / $3.75 out)
            }
        }

        fun currentDayKey(nowMs: Long = System.currentTimeMillis()): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))

        fun parseDailyHistory(raw: String?): Map<String, DailyUsageRecord> {
            if (raw.isNullOrBlank()) return emptyMap()
            return try {
                val obj = JSONObject(raw)
                val out = LinkedHashMap<String, DailyUsageRecord>(obj.length())
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val day = keys.next()
                    val entry = obj.optJSONObject(day) ?: continue
                    out[day] = DailyUsageRecord(
                        spendUsd = entry.optDouble("spendUsd", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                        summaryCalls = entry.optInt("summaryCalls", 0).coerceAtLeast(0),
                        liveMinutes = entry.optDouble("liveMinutes", 0.0).takeIf { !it.isNaN() } ?: 0.0
                    )
                }
                out
            } catch (_: Exception) {
                emptyMap()
            }
        }

        fun serializeDailyHistory(
            map: Map<String, DailyUsageRecord>,
            maxEntries: Int = MAX_HISTORY_DAYS
        ): String {
            val trimmedKeys = map.keys.sorted().takeLast(maxEntries.coerceAtLeast(1))
            val obj = JSONObject()
            for (day in trimmedKeys) {
                val rec = map[day] ?: continue
                obj.put(
                    day,
                    JSONObject().apply {
                        put("spendUsd", rec.spendUsd)
                        put("summaryCalls", rec.summaryCalls)
                        put("liveMinutes", rec.liveMinutes)
                    }
                )
            }
            return obj.toString()
        }
    }
}
