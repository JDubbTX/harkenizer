package com.harkenizer.app.integrations

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class SyncedCalendarInfo(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val isPrimary: Boolean
)

/**
 * Zero-setup on-device integrations for Gemini Live using Android's synced CalendarContract
 * (covers Google Calendar, Outlook / M365, and local calendars already on the phone) and ContactsContract.
 */
class DeviceIntegrationTools(private val context: Context) {

    fun hasCalendarPermission(): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun hasContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun listSyncedCalendars(): List<SyncedCalendarInfo> {
        if (!hasCalendarPermission()) return emptyList()
        val results = mutableListOf<SyncedCalendarInfo>()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.IS_PRIMARY
        )
        runCatching {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                "${CalendarContract.Calendars.VISIBLE} = 1",
                null,
                "${CalendarContract.Calendars.IS_PRIMARY} DESC, ${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
                val acctIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_NAME)
                val typeIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_TYPE)
                val primIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.IS_PRIMARY)
                while (cursor.moveToNext()) {
                    results.add(
                        SyncedCalendarInfo(
                            id = cursor.getLong(idIdx),
                            displayName = cursor.getString(nameIdx).orEmpty().ifBlank { "Calendar" },
                            accountName = cursor.getString(acctIdx).orEmpty(),
                            accountType = cursor.getString(typeIdx).orEmpty(),
                            isPrimary = cursor.getInt(primIdx) == 1
                        )
                    )
                }
            }
        }.onFailure {
            Log.w(TAG, "Failed reading synced calendars", it)
        }
        return results
    }

    fun handlesTool(name: String): Boolean = name in TOOL_NAMES

    fun buildFunctionDeclarations(): List<JSONObject> {
        val list = mutableListOf<JSONObject>()
        if (hasCalendarPermission()) {
            list.add(
                JSONObject().apply {
                    put("name", "get_calendar_events")
                    put(
                        "description",
                        "Read upcoming or recent events from all calendars synced to the user's phone (Google Calendar, Outlook/Microsoft 365, and local calendars)."
                    )
                    put(
                        "parameters",
                        JSONObject().apply {
                            put("type", "OBJECT")
                            put(
                                "properties",
                                JSONObject().apply {
                                    put(
                                        "daysAhead",
                                        JSONObject().apply {
                                            put("type", "INTEGER")
                                            put("description", "How many days ahead from today to inspect (default 7, max 30)")
                                        }
                                    )
                                    put(
                                        "daysBack",
                                        JSONObject().apply {
                                            put("type", "INTEGER")
                                            put("description", "How many days back from today to include (default 0, max 14)")
                                        }
                                    )
                                    put(
                                        "query",
                                        JSONObject().apply {
                                            put("type", "STRING")
                                            put("description", "Optional keyword filter against title, location, or description")
                                        }
                                    )
                                }
                            )
                        }
                    )
                }
            )
            list.add(
                JSONObject().apply {
                    put("name", "create_calendar_event")
                    put(
                        "description",
                        "Create a new event on the user's primary synced calendar (Google Calendar / Outlook on phone)."
                    )
                    put(
                        "parameters",
                        JSONObject().apply {
                            put("type", "OBJECT")
                            put(
                                "properties",
                                JSONObject().apply {
                                    put(
                                        "title",
                                        JSONObject().apply {
                                            put("type", "STRING")
                                            put("description", "Event title")
                                        }
                                    )
                                    put(
                                        "startIso",
                                        JSONObject().apply {
                                            put("type", "STRING")
                                            put("description", "Start date/time in local ISO format, e.g. '2026-11-30T14:00' or '2026-11-30T14:00:00-06:00'")
                                        }
                                    )
                                    put(
                                        "durationMinutes",
                                        JSONObject().apply {
                                            put("type", "INTEGER")
                                            put("description", "Duration in minutes (default 30)")
                                        }
                                    )
                                    put(
                                        "location",
                                        JSONObject().apply {
                                            put("type", "STRING")
                                            put("description", "Optional event location or meeting link")
                                        }
                                    )
                                    put(
                                        "description",
                                        JSONObject().apply {
                                            put("type", "STRING")
                                            put("description", "Optional event notes")
                                        }
                                    )
                                }
                            )
                            put("required", JSONArray().put("title").put("startIso"))
                        }
                    )
                }
            )
        }
        if (hasContactsPermission()) {
            list.add(
                JSONObject().apply {
                    put("name", "search_contacts")
                    put(
                        "description",
                        "Look up contacts stored on the user's phone by name, email, or phone number."
                    )
                    put(
                        "parameters",
                        JSONObject().apply {
                            put("type", "OBJECT")
                            put(
                                "properties",
                                JSONObject().apply {
                                    put(
                                        "query",
                                        JSONObject().apply {
                                            put("type", "STRING")
                                            put("description", "Person name or partial email/phone to search")
                                        }
                                    )
                                    put(
                                        "limit",
                                        JSONObject().apply {
                                            put("type", "INTEGER")
                                            put("description", "Maximum contacts to return (default 8)")
                                        }
                                    )
                                }
                            )
                            put("required", JSONArray().put("query"))
                        }
                    )
                }
            )
        }
        return list
    }

    suspend fun executeTool(name: String, args: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        try {
            when (name) {
                "get_calendar_events" -> getCalendarEvents(args)
                "create_calendar_event" -> createCalendarEvent(args)
                "search_contacts" -> searchContacts(args)
                else -> JSONObject().put("error", "Unknown device integration tool: $name")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Device integration tool '$name' failed", e)
            JSONObject().put("error", e.message ?: "Tool execution failed")
        }
    }

    @SuppressLint("MissingPermission")
    private fun getCalendarEvents(args: JSONObject): JSONObject {
        if (!hasCalendarPermission()) {
            return JSONObject().put("error", "Calendar permission is not granted in Harkenizer Settings.")
        }
        val daysAhead = args.optInt("daysAhead", 7).coerceIn(1, 30)
        val daysBack = args.optInt("daysBack", 0).coerceIn(0, 14)
        val query = args.optString("query").trim()

        val startCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, -daysBack)
        }
        val endCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
            add(Calendar.DAY_OF_YEAR, daysAhead)
        }

        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, startCal.timeInMillis)
        ContentUris.appendId(builder, endCal.timeInMillis)

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME
        )

        val fmt = SimpleDateFormat("EEE, MMM d h:mm a", Locale.US)
        val eventsArray = JSONArray()

        context.contentResolver.query(
            builder.build(),
            projection,
            null,
            null,
            "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_ID)
            val titleIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
            val beginIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
            val endIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.END)
            val allDayIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.ALL_DAY)
            val locIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_LOCATION)
            val descIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.DESCRIPTION)
            val calIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.CALENDAR_DISPLAY_NAME)

            while (cursor.moveToNext() && eventsArray.length() < 30) {
                val title = cursor.getString(titleIdx).orEmpty().ifBlank { "(No title)" }
                val loc = cursor.getString(locIdx).orEmpty()
                val desc = cursor.getString(descIdx).orEmpty()
                if (query.isNotBlank()) {
                    val matches = title.contains(query, ignoreCase = true) ||
                        loc.contains(query, ignoreCase = true) ||
                        desc.contains(query, ignoreCase = true)
                    if (!matches) continue
                }
                val beginMs = cursor.getLong(beginIdx)
                val endMs = cursor.getLong(endIdx)
                val allDay = cursor.getInt(allDayIdx) == 1
                eventsArray.put(
                    JSONObject().apply {
                        put("eventId", cursor.getLong(idIdx))
                        put("title", title)
                        put("calendar", cursor.getString(calIdx).orEmpty())
                        put("allDay", allDay)
                        put("startLocal", fmt.format(Date(beginMs)))
                        put("endLocal", fmt.format(Date(endMs)))
                        if (loc.isNotBlank()) put("location", loc)
                        if (desc.isNotBlank()) put("description", desc.take(240))
                    }
                )
            }
        }

        return JSONObject().apply {
            put("timezone", TimeZone.getDefault().id)
            put("count", eventsArray.length())
            put("events", eventsArray)
        }
    }

    @SuppressLint("MissingPermission")
    private fun createCalendarEvent(args: JSONObject): JSONObject {
        if (!hasCalendarPermission()) {
            return JSONObject().put("error", "Calendar permission is not granted in Harkenizer Settings.")
        }
        val title = args.optString("title").trim()
        val startIso = args.optString("startIso").trim()
        if (title.isBlank() || startIso.isBlank()) {
            return JSONObject().put("error", "Both 'title' and 'startIso' are required.")
        }

        val startMs = parseDateTimeMs(startIso)
            ?: return JSONObject().put("error", "Could not parse startIso '$startIso'. Use YYYY-MM-DDTHH:MM.")
        val durationMin = args.optInt("durationMinutes", 30).coerceIn(5, 720)
        val endMs = startMs + durationMin * 60_000L

        val writableCalendar = findPrimaryWritableCalendar()
            ?: return JSONObject().put("error", "No writable calendar found on this device.")

        val values = ContentValues().apply {
            put(CalendarContract.Events.DTSTART, startMs)
            put(CalendarContract.Events.DTEND, endMs)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.CALENDAR_ID, writableCalendar.first)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            val loc = args.optString("location").trim()
            if (loc.isNotBlank()) put(CalendarContract.Events.EVENT_LOCATION, loc)
            val desc = args.optString("description").trim()
            if (desc.isNotBlank()) put(CalendarContract.Events.DESCRIPTION, desc)
        }

        val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: return JSONObject().put("error", "Failed to insert calendar event.")
        val eventId = uri.lastPathSegment?.toLongOrNull() ?: -1L
        val fmt = SimpleDateFormat("EEE, MMM d h:mm a", Locale.US)

        return JSONObject().apply {
            put("created", true)
            put("eventId", eventId)
            put("calendarName", writableCalendar.second)
            put("title", title)
            put("startLocal", fmt.format(Date(startMs)))
            put("endLocal", fmt.format(Date(endMs)))
        }
    }

    @SuppressLint("MissingPermission")
    private fun findPrimaryWritableCalendar(): Pair<Long, String>? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.IS_PRIMARY
        )
        val selection = "${CalendarContract.Calendars.VISIBLE} = 1 AND " +
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}"
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            null,
            "${CalendarContract.Calendars.IS_PRIMARY} DESC, ${CalendarContract.Calendars._ID} ASC"
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID))
                val name = cursor.getString(
                    cursor.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
                ).orEmpty().ifBlank { "Primary Calendar" }
                return id to name
            }
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun searchContacts(args: JSONObject): JSONObject {
        if (!hasContactsPermission()) {
            return JSONObject().put("error", "Contacts permission is not granted in Harkenizer Settings.")
        }
        val query = args.optString("query").trim()
        if (query.isBlank()) {
            return JSONObject().put("error", "Search query is empty.")
        }
        val limit = args.optInt("limit", 8).coerceIn(1, 20)
        val likeArg = "%$query%"

        data class ContactAccumulator(
            val name: String,
            val emails: LinkedHashSet<String> = linkedSetOf(),
            val phones: LinkedHashSet<String> = linkedSetOf()
        )

        val byName = LinkedHashMap<String, ContactAccumulator>()

        // 1. Emails
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Email.DISPLAY_NAME_PRIMARY,
                ContactsContract.CommonDataKinds.Email.ADDRESS
            ),
            "${ContactsContract.CommonDataKinds.Email.DISPLAY_NAME_PRIMARY} LIKE ? OR ${ContactsContract.CommonDataKinds.Email.ADDRESS} LIKE ?",
            arrayOf(likeArg, likeArg),
            "${ContactsContract.CommonDataKinds.Email.DISPLAY_NAME_PRIMARY} ASC"
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Email.DISPLAY_NAME_PRIMARY)
            val addrIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Email.ADDRESS)
            while (cursor.moveToNext() && byName.size < limit * 2) {
                val name = cursor.getString(nameIdx)?.trim().orEmpty().ifBlank { "Unnamed" }
                val email = cursor.getString(addrIdx)?.trim().orEmpty()
                val acc = byName.getOrPut(name) { ContactAccumulator(name) }
                if (email.isNotBlank()) acc.emails.add(email)
            }
        }

        // 2. Phones
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?",
            arrayOf(likeArg, likeArg),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC"
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
            val numIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && byName.size < limit * 2) {
                val name = cursor.getString(nameIdx)?.trim().orEmpty().ifBlank { "Unnamed" }
                val phone = cursor.getString(numIdx)?.trim().orEmpty()
                val acc = byName.getOrPut(name) { ContactAccumulator(name) }
                if (phone.isNotBlank()) acc.phones.add(phone)
            }
        }

        val contactsArr = JSONArray()
        byName.values.take(limit).forEach { acc ->
            contactsArr.put(
                JSONObject().apply {
                    put("name", acc.name)
                    if (acc.emails.isNotEmpty()) put("emails", JSONArray(acc.emails.toList()))
                    if (acc.phones.isNotEmpty()) put("phones", JSONArray(acc.phones.toList()))
                }
            )
        }

        return JSONObject().apply {
            put("count", contactsArr.length())
            put("contacts", contactsArr)
        }
    }

    companion object {
        private const val TAG = "DeviceIntegrationTools"
        val TOOL_NAMES = setOf("get_calendar_events", "create_calendar_event", "search_contacts")

        const val TOOL_SYSTEM_GUIDANCE =
            "ON-DEVICE CALENDAR & CONTACTS: You have direct access to the user's phone calendars (synced Google Calendar, Outlook/M365, and local calendars) and Contacts. " +
                "Use get_calendar_events for schedule/meeting checks, create_calendar_event to add reminders/events when asked, and search_contacts to look up a person's email or phone number."

        fun parseDateTimeMs(raw: String): Long? {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return null

            val normalized = if (trimmed.endsWith("Z", ignoreCase = true)) {
                trimmed.dropLast(1) + "+00:00"
            } else {
                trimmed
            }

            val zonedFormats = listOf(
                "yyyy-MM-dd'T'HH:mm:ssXXX",
                "yyyy-MM-dd'T'HH:mmXXX"
            )
            for (pattern in zonedFormats) {
                runCatching {
                    val sdf = SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
                    return sdf.parse(normalized)?.time
                }
            }

            val localFormats = listOf(
                "yyyy-MM-dd'T'HH:mm:ss",
                "yyyy-MM-dd'T'HH:mm",
                "yyyy-MM-dd HH:mm:ss",
                "yyyy-MM-dd HH:mm"
            )
            for (pattern in localFormats) {
                runCatching {
                    val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                        isLenient = false
                        timeZone = TimeZone.getDefault()
                    }
                    return sdf.parse(normalized)?.time
                }
            }

            // Date-only fallback -> 9:00 AM local time
            runCatching {
                val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getDefault()
                }
                val date = sdf.parse(normalized)
                if (date != null) {
                    val cal = Calendar.getInstance().apply {
                        time = date
                        set(Calendar.HOUR_OF_DAY, 9)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    return cal.timeInMillis
                }
            }
            return null
        }
    }
}
