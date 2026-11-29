package com.harkenizer.app.mcp

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Automatically translates UTC and remote-timezone timestamps inside MCP tool results
 * (such as Microsoft Graph calendar events and emails) into the phone's local time zone
 * before passing them to Gemini Live — preventing UTC readouts and DST conversion errors.
 */
object McpTimeZoneLocalizer {

    private val HUMAN_TIME_FMT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE, MMM d, yyyy 'at' h:mm a z", Locale.US)

    private val HUMAN_DATE_FMT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)

    private val ISO_OFFSET_FMT: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    private val ISO_UTC_REGEX = Regex(
        """\b(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z)\b"""
    )

    private val WINDOWS_TO_IANA: Map<String, String> = mapOf(
        "utc" to "UTC",
        "coordinated universal time" to "UTC",
        "gmt standard time" to "Europe/London",
        "greenwich standard time" to "UTC",
        "eastern standard time" to "America/New_York",
        "us eastern standard time" to "America/Indiana/Indianapolis",
        "central standard time" to "America/Chicago",
        "mountain standard time" to "America/Denver",
        "us mountain standard time" to "America/Phoenix",
        "pacific standard time" to "America/Los_Angeles",
        "alaskan standard time" to "America/Anchorage",
        "hawaiian standard time" to "Pacific/Honolulu",
        "atlantic standard time" to "America/Halifax",
        "central european standard time" to "Europe/Berlin",
        "w. europe standard time" to "Europe/Berlin",
        "romance standard time" to "Europe/Paris",
        "india standard time" to "Asia/Kolkata",
        "tokyo standard time" to "Asia/Tokyo",
        "china standard time" to "Asia/Shanghai",
        "aus eastern standard time" to "Australia/Sydney"
    )

    /**
     * Localizes timestamps inside an MCP text payload (either JSON object/array or plain text).
     */
    fun localizeText(raw: String, targetZone: ZoneId = ZoneId.systemDefault()): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return raw

        if (trimmed.startsWith("{")) {
            try {
                val obj = JSONObject(trimmed)
                localizeJsonObject(obj, targetZone)
                return obj.toString()
            } catch (_: Exception) {
                // Fall through to regex replacement on plain text
            }
        } else if (trimmed.startsWith("[")) {
            try {
                val arr = JSONArray(trimmed)
                localizeJsonArray(arr, targetZone)
                return arr.toString()
            } catch (_: Exception) {
                // Fall through to regex replacement on plain text
            }
        }

        return replaceInlineUtcTimestamps(raw, targetZone)
    }

    /**
     * Formats the phone's current local date, time, and time zone for Gemini Live instructions.
     */
    fun formatCurrentLocalContext(
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())
    ): String {
        val zone = now.zone
        val formatted = now.format(
            DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy 'at' h:mm a z (XXX)", Locale.US)
        )
        return "Current local date and time: $formatted (Time zone: ${zone.id}). " +
            "TIME ZONE RULE: ALWAYS speak all calendar events, meeting times, reminders, and email timestamps " +
            "in the user's local time zone (${zone.id}) — NEVER read times in UTC. " +
            "Calendar tool responses have already been converted to the user's local time zone (${zone.id}) " +
            "with a 'localTime' field you can read directly. When passing startDateTime/endDateTime filters " +
            "to calendar tools, account for the user's local offset (${now.offset}) so morning and evening " +
            "events on the requested local day are included."
    }

    private fun localizeJsonObject(obj: JSONObject, targetZone: ZoneId) {
        val isAllDayEvent = obj.optBoolean("isAllDay", false)
        val keys = obj.keys().asSequence().toList()
        for (key in keys) {
            val value = obj.opt(key)
            when (value) {
                is JSONObject -> {
                    if (isGraphDateTimeTimeZone(value)) {
                        convertGraphDateTimeObject(
                            dtObj = value,
                            targetZone = targetZone,
                            preserveAllDayDate = isAllDayEvent && (key == "start" || key == "end")
                        )
                    } else {
                        localizeJsonObject(value, targetZone)
                    }
                }
                is JSONArray -> localizeJsonArray(value, targetZone)
                is String -> {
                    val converted = convertUtcIsoStringIfExact(value, targetZone)
                    if (converted != null) {
                        obj.put(key, converted)
                    }
                }
            }
        }
    }

    private fun localizeJsonArray(arr: JSONArray, targetZone: ZoneId) {
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            when (item) {
                is JSONObject -> localizeJsonObject(item, targetZone)
                is JSONArray -> localizeJsonArray(item, targetZone)
                is String -> {
                    val converted = convertUtcIsoStringIfExact(item, targetZone)
                    if (converted != null) {
                        arr.put(i, converted)
                    }
                }
            }
        }
    }

    private fun isGraphDateTimeTimeZone(obj: JSONObject): Boolean {
        return obj.has("dateTime") && obj.has("timeZone") &&
            obj.opt("dateTime") is String && obj.opt("timeZone") is String
    }

    private fun convertGraphDateTimeObject(
        dtObj: JSONObject,
        targetZone: ZoneId,
        preserveAllDayDate: Boolean
    ) {
        val rawDt = dtObj.optString("dateTime").trim()
        val rawTz = dtObj.optString("timeZone").trim()
        if (rawDt.isEmpty()) return

        if (preserveAllDayDate) {
            val datePart = rawDt.take(10)
            val parsedDate = runCatching { LocalDate.parse(datePart) }.getOrNull()
            if (parsedDate != null) {
                dtObj.put("dateTime", "${datePart}T00:00:00")
                dtObj.put("timeZone", targetZone.id)
                dtObj.put("localTime", "All day (${parsedDate.format(HUMAN_DATE_FMT)})")
                return
            }
        }

        val zoned = parseDateTimeWithZone(rawDt, rawTz) ?: return
        val localZoned = zoned.withZoneSameInstant(targetZone)
        dtObj.put("dateTime", localZoned.format(ISO_OFFSET_FMT))
        dtObj.put("timeZone", targetZone.id)
        dtObj.put("localTime", localZoned.format(HUMAN_TIME_FMT))
    }

    private fun parseDateTimeWithZone(rawDateTime: String, rawTimeZone: String): ZonedDateTime? {
        // 1. If the dateTime itself already includes an offset or Z (e.g. 2026-11-29T18:00:00Z)
        runCatching { return OffsetDateTime.parse(rawDateTime).toZonedDateTime() }

        // 2. Microsoft Graph typically sends local-format strings like "2026-11-29T18:30:00.0000000"
        //    paired with a separate "timeZone": "UTC" field.
        val localDt = runCatching { LocalDateTime.parse(rawDateTime) }.getOrNull() ?: return null
        val sourceZone = resolveZoneId(rawTimeZone) ?: return null
        return localDt.atZone(sourceZone)
    }

    private fun resolveZoneId(rawTimeZone: String): ZoneId? {
        val trimmed = rawTimeZone.trim()
        if (trimmed.isEmpty()) return ZoneOffset.UTC
        if (trimmed.equals("UTC", ignoreCase = true) || trimmed.equals("GMT", ignoreCase = true)) {
            return ZoneOffset.UTC
        }
        WINDOWS_TO_IANA[trimmed.lowercase(Locale.US)]?.let { mapped ->
            return runCatching { ZoneId.of(mapped) }.getOrNull()
        }
        return runCatching { ZoneId.of(trimmed) }.getOrNull()
    }

    private fun convertUtcIsoStringIfExact(value: String, targetZone: ZoneId): String? {
        val trimmed = value.trim()
        if (!trimmed.endsWith("Z") || trimmed.length < 20 || trimmed.length > 35 || !trimmed.contains('T')) {
            return null
        }
        val instant = runCatching { Instant.parse(trimmed) }.getOrNull() ?: return null
        val localZoned = instant.atZone(targetZone)
        return "${localZoned.format(HUMAN_TIME_FMT)} (${localZoned.format(ISO_OFFSET_FMT)})"
    }

    private fun replaceInlineUtcTimestamps(text: String, targetZone: ZoneId): String {
        return ISO_UTC_REGEX.replace(text) { match ->
            val iso = match.groupValues[1]
            val instant = runCatching { Instant.parse(iso) }.getOrNull()
            if (instant != null) {
                instant.atZone(targetZone).format(HUMAN_TIME_FMT)
            } else {
                match.value
            }
        }
    }
}
