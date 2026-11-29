package com.harkenizer.app.integrations

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Direct REST API connectors for Microsoft 365 (Graph) and Google (Gmail, Calendar, Tasks)
 * used by Gemini Live voice sessions and one-tap TODO cloud sync.
 */
class DirectCloudTools(
    private val repository: DirectIntegrationsRepository,
    private val oAuthManager: DirectOAuthManager
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun handlesTool(name: String): Boolean = name in ALL_TOOL_NAMES

    suspend fun buildFunctionDeclarations(): List<JSONObject> {
        val state = repository.getState()
        val decls = mutableListOf<JSONObject>()

        if (state.m365.enabled && state.m365.isSignedIn) {
            decls.addAll(buildM365Declarations())
        }
        if (state.google.enabled && state.google.isSignedIn) {
            decls.addAll(buildGoogleDeclarations())
        }
        return decls
    }

    suspend fun executeTool(name: String, args: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        try {
            when (name) {
                "m365_search_emails" -> searchM365Emails(args)
                "m365_draft_email" -> draftM365Email(args)
                "m365_get_calendar_events" -> getM365CalendarEvents(args)
                "m365_create_todo_task" -> createM365TodoTask(args)
                "google_search_emails" -> searchGoogleEmails(args)
                "google_draft_email" -> draftGoogleEmail(args)
                "google_get_calendar_events" -> getGoogleCalendarEvents(args)
                "google_create_task" -> createGoogleTask(args)
                else -> JSONObject().put("error", "Unknown direct cloud tool: $name")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Direct cloud tool '$name' failed", e)
            JSONObject().put("error", e.message ?: "Direct cloud tool error")
        }
    }

    suspend fun syncTodoToM365(title: String, notes: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val res = createM365TodoTask(
                JSONObject().put("title", title).put("notes", notes)
            )
            if (res.has("error")) throw IllegalStateException(res.optString("error"))
            "Synced to Microsoft To Do"
        }
    }

    suspend fun syncTodoToGoogleTasks(title: String, notes: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val res = createGoogleTask(
                JSONObject().put("title", title).put("notes", notes)
            )
            if (res.has("error")) throw IllegalStateException(res.optString("error"))
            "Synced to Google Tasks"
        }
    }

    // --- Microsoft Graph implementations ---

    private suspend fun searchM365Emails(args: JSONObject): JSONObject {
        val token = oAuthManager.getValidM365AccessToken().getOrElse {
            return JSONObject().put("error", it.message ?: "M365 auth required")
        }
        val query = args.optString("query").trim()
        val limit = args.optInt("limit", 8).coerceIn(1, 20)
        val url = if (query.isNotBlank()) {
            val encoded = URLEncoder.encode("\"$query\"", "UTF-8")
            "https://graph.microsoft.com/v1.0/me/messages?\$search=$encoded&\$top=$limit&\$select=subject,from,receivedDateTime,bodyPreview"
        } else {
            "https://graph.microsoft.com/v1.0/me/messages?\$top=$limit&\$orderby=receivedDateTime%20desc&\$select=subject,from,receivedDateTime,bodyPreview"
        }

        val json = executeBearerGet(url, token)
        val arr = json.optJSONArray("value") ?: JSONArray()
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val msg = arr.optJSONObject(i) ?: continue
            val fromObj = msg.optJSONObject("from")?.optJSONObject("emailAddress")
            out.put(
                JSONObject().apply {
                    put("subject", msg.optString("subject"))
                    put("from", fromObj?.optString("name").orEmpty().ifBlank { fromObj?.optString("address").orEmpty() })
                    put("receivedDateTime", msg.optString("receivedDateTime"))
                    put("snippet", msg.optString("bodyPreview").take(260))
                }
            )
        }
        return JSONObject().put("count", out.length()).put("emails", out)
    }

    private suspend fun draftM365Email(args: JSONObject): JSONObject {
        val token = oAuthManager.getValidM365AccessToken().getOrElse {
            return JSONObject().put("error", it.message ?: "M365 auth required")
        }
        val to = args.optString("to").trim()
        val subject = args.optString("subject").trim()
        val body = args.optString("body").trim()
        val payload = JSONObject().apply {
            put("subject", subject)
            put("body", JSONObject().put("contentType", "Text").put("content", body))
            if (to.isNotBlank()) {
                put(
                    "toRecipients",
                    JSONArray().put(
                        JSONObject().put("emailAddress", JSONObject().put("address", to))
                    )
                )
            }
        }
        val created = executeBearerPost("https://graph.microsoft.com/v1.0/me/messages", token, payload)
        return JSONObject()
            .put("draftCreated", true)
            .put("id", created.optString("id"))
            .put("subject", created.optString("subject"))
    }

    private suspend fun getM365CalendarEvents(args: JSONObject): JSONObject {
        val token = oAuthManager.getValidM365AccessToken().getOrElse {
            return JSONObject().put("error", it.message ?: "M365 auth required")
        }
        val daysAhead = args.optInt("daysAhead", 7).coerceIn(1, 30)
        val daysBack = args.optInt("daysBack", 0).coerceIn(0, 14)

        val isoUtc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val startCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            add(Calendar.DAY_OF_YEAR, -daysBack)
        }
        val endCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            add(Calendar.DAY_OF_YEAR, daysAhead)
        }
        val startStr = URLEncoder.encode(isoUtc.format(Date(startCal.timeInMillis)), "UTF-8")
        val endStr = URLEncoder.encode(isoUtc.format(Date(endCal.timeInMillis)), "UTF-8")

        val url = "https://graph.microsoft.com/v1.0/me/calendarView?startDateTime=$startStr&endDateTime=$endStr&\$top=25&\$orderby=start/dateTime&\$select=subject,start,end,location"
        val json = executeBearerGet(
            url = url,
            token = token,
            extraHeaders = mapOf("Prefer" to "outlook.timezone=\"${TimeZone.getDefault().id}\"")
        )
        val arr = json.optJSONArray("value") ?: JSONArray()
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val ev = arr.optJSONObject(i) ?: continue
            out.put(
                JSONObject().apply {
                    put("subject", ev.optString("subject"))
                    put("start", ev.optJSONObject("start")?.optString("dateTime").orEmpty())
                    put("end", ev.optJSONObject("end")?.optString("dateTime").orEmpty())
                    put("location", ev.optJSONObject("location")?.optString("displayName").orEmpty())
                }
            )
        }
        return JSONObject().put("timezone", TimeZone.getDefault().id).put("count", out.length()).put("events", out)
    }

    private suspend fun createM365TodoTask(args: JSONObject): JSONObject {
        val token = oAuthManager.getValidM365AccessToken().getOrElse {
            return JSONObject().put("error", it.message ?: "M365 auth required")
        }
        val title = args.optString("title").trim()
        val notes = args.optString("notes").trim()
        if (title.isBlank()) return JSONObject().put("error", "Task title is required")

        val listsJson = executeBearerGet("https://graph.microsoft.com/v1.0/me/todo/lists", token)
        val lists = listsJson.optJSONArray("value") ?: JSONArray()
        var targetListId = ""
        for (i in 0 until lists.length()) {
            val entry = lists.optJSONObject(i) ?: continue
            if (targetListId.isBlank()) targetListId = entry.optString("id")
            if (entry.optString("wellknownListName") == "defaultList") {
                targetListId = entry.optString("id")
                break
            }
        }
        if (targetListId.isBlank()) {
            return JSONObject().put("error", "No Microsoft To Do list found for this account")
        }

        val body = JSONObject().put("title", title).apply {
            if (notes.isNotBlank()) {
                put("body", JSONObject().put("content", notes).put("contentType", "text"))
            }
        }
        val created = executeBearerPost(
            "https://graph.microsoft.com/v1.0/me/todo/lists/$targetListId/tasks",
            token,
            body
        )
        return JSONObject().put("created", true).put("id", created.optString("id")).put("title", title)
    }

    // --- Google REST API implementations ---

    private suspend fun searchGoogleEmails(args: JSONObject): JSONObject {
        val token = oAuthManager.getValidGoogleAccessToken().getOrElse {
            return JSONObject().put("error", it.message ?: "Google auth required")
        }
        val query = args.optString("query").trim()
        val limit = args.optInt("limit", 8).coerceIn(1, 15)
        val qParam = if (query.isNotBlank()) "&q=${URLEncoder.encode(query, "UTF-8")}" else ""
        val listJson = executeBearerGet(
            "https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=$limit$qParam",
            token
        )
        val msgs = listJson.optJSONArray("messages") ?: JSONArray()
        val out = JSONArray()
        for (i in 0 until msgs.length()) {
            val id = msgs.optJSONObject(i)?.optString("id").orEmpty()
            if (id.isBlank()) continue
            val detail = executeBearerGet(
                "https://gmail.googleapis.com/gmail/v1/users/me/messages/$id?format=metadata&metadataHeaders=Subject&metadataHeaders=From&metadataHeaders=Date",
                token
            )
            val headers = detail.optJSONObject("payload")?.optJSONArray("headers") ?: JSONArray()
            var subject = ""
            var from = ""
            var date = ""
            for (h in 0 until headers.length()) {
                val hdr = headers.optJSONObject(h) ?: continue
                when (hdr.optString("name")) {
                    "Subject" -> subject = hdr.optString("value")
                    "From" -> from = hdr.optString("value")
                    "Date" -> date = hdr.optString("value")
                }
            }
            out.put(
                JSONObject().apply {
                    put("subject", subject)
                    put("from", from)
                    put("date", date)
                    put("snippet", detail.optString("snippet"))
                }
            )
        }
        return JSONObject().put("count", out.length()).put("emails", out)
    }

    private suspend fun draftGoogleEmail(args: JSONObject): JSONObject {
        val token = oAuthManager.getValidGoogleAccessToken().getOrElse {
            return JSONObject().put("error", it.message ?: "Google auth required")
        }
        val to = args.optString("to").trim()
        val subject = args.optString("subject").trim()
        val body = args.optString("body").trim()
        val rawEncoded = buildRawRfc2822Email(to, subject, body)
        val payload = JSONObject().put("message", JSONObject().put("raw", rawEncoded))
        val created = executeBearerPost(
            "https://gmail.googleapis.com/gmail/v1/users/me/drafts",
            token,
            payload
        )
        return JSONObject().put("draftCreated", true).put("id", created.optString("id"))
    }

    private suspend fun getGoogleCalendarEvents(args: JSONObject): JSONObject {
        val token = oAuthManager.getValidGoogleAccessToken().getOrElse {
            return JSONObject().put("error", it.message ?: "Google auth required")
        }
        val daysAhead = args.optInt("daysAhead", 7).coerceIn(1, 30)
        val daysBack = args.optInt("daysBack", 0).coerceIn(0, 14)

        val isoUtc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val startCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            add(Calendar.DAY_OF_YEAR, -daysBack)
        }
        val endCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            add(Calendar.DAY_OF_YEAR, daysAhead)
        }
        val tMin = URLEncoder.encode(isoUtc.format(Date(startCal.timeInMillis)), "UTF-8")
        val tMax = URLEncoder.encode(isoUtc.format(Date(endCal.timeInMillis)), "UTF-8")
        val url = "https://www.googleapis.com/calendar/v3/calendars/primary/events?timeMin=$tMin&timeMax=$tMax&singleEvents=true&orderBy=startTime&maxResults=25"

        val json = executeBearerGet(url, token)
        val items = json.optJSONArray("items") ?: JSONArray()
        val out = JSONArray()
        for (i in 0 until items.length()) {
            val ev = items.optJSONObject(i) ?: continue
            val startObj = ev.optJSONObject("start")
            val endObj = ev.optJSONObject("end")
            out.put(
                JSONObject().apply {
                    put("summary", ev.optString("summary"))
                    put("start", startObj?.optString("dateTime")?.ifBlank { startObj.optString("date") }.orEmpty())
                    put("end", endObj?.optString("dateTime")?.ifBlank { endObj.optString("date") }.orEmpty())
                    put("location", ev.optString("location"))
                }
            )
        }
        return JSONObject().put("count", out.length()).put("events", out)
    }

    private suspend fun createGoogleTask(args: JSONObject): JSONObject {
        val token = oAuthManager.getValidGoogleAccessToken().getOrElse {
            return JSONObject().put("error", it.message ?: "Google auth required")
        }
        val title = args.optString("title").trim()
        val notes = args.optString("notes").trim()
        if (title.isBlank()) return JSONObject().put("error", "Task title is required")

        val body = JSONObject().put("title", title).apply {
            if (notes.isNotBlank()) put("notes", notes)
        }
        val created = executeBearerPost(
            "https://tasks.googleapis.com/tasks/v1/lists/@default/tasks",
            token,
            body
        )
        return JSONObject().put("created", true).put("id", created.optString("id")).put("title", title)
    }

    private fun executeBearerGet(
        url: String,
        token: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): JSONObject {
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        client.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
            if (!resp.isSuccessful) {
                val msg = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: "HTTP ${resp.code}"
                throw IllegalStateException(msg)
            }
            return json
        }
    }

    private fun executeBearerPost(
        url: String,
        token: String,
        payload: JSONObject
    ): JSONObject {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
            if (!resp.isSuccessful) {
                val msg = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: "HTTP ${resp.code}"
                throw IllegalStateException(msg)
            }
            return json
        }
    }

    private fun buildM365Declarations(): List<JSONObject> = listOf(
        fnDecl(
            name = "m365_search_emails",
            description = "Search the user's Microsoft 365 / Outlook emails by keyword or list recent inbox messages.",
            props = JSONObject()
                .put("query", strProp("Keyword, sender, or subject to search (blank for latest inbox emails)"))
                .put("limit", intProp("Maximum emails to return (default 8)"))
        ),
        fnDecl(
            name = "m365_draft_email",
            description = "Create an Outlook / Microsoft 365 email draft (does NOT send automatically).",
            props = JSONObject()
                .put("to", strProp("Recipient email address (optional)"))
                .put("subject", strProp("Email subject line"))
                .put("body", strProp("Plain text email body")),
            required = listOf("subject", "body")
        ),
        fnDecl(
            name = "m365_get_calendar_events",
            description = "Read upcoming or recent Microsoft 365 / Outlook calendar events.",
            props = JSONObject()
                .put("daysAhead", intProp("Days ahead to inspect (default 7)"))
                .put("daysBack", intProp("Days back to inspect (default 0)"))
        ),
        fnDecl(
            name = "m365_create_todo_task",
            description = "Create a new task in Microsoft To Do.",
            props = JSONObject()
                .put("title", strProp("Task title"))
                .put("notes", strProp("Optional notes")),
            required = listOf("title")
        )
    )

    private fun buildGoogleDeclarations(): List<JSONObject> = listOf(
        fnDecl(
            name = "google_search_emails",
            description = "Search the user's Gmail inbox using Gmail search syntax or keyword.",
            props = JSONObject()
                .put("query", strProp("Gmail search query or keyword (blank for recent messages)"))
                .put("limit", intProp("Maximum messages to return (default 8)"))
        ),
        fnDecl(
            name = "google_draft_email",
            description = "Create a Gmail draft (does NOT send automatically).",
            props = JSONObject()
                .put("to", strProp("Recipient email address (optional)"))
                .put("subject", strProp("Email subject line"))
                .put("body", strProp("Plain text email body")),
            required = listOf("subject", "body")
        ),
        fnDecl(
            name = "google_get_calendar_events",
            description = "Read upcoming or recent events from the user's primary Google Calendar.",
            props = JSONObject()
                .put("daysAhead", intProp("Days ahead to inspect (default 7)"))
                .put("daysBack", intProp("Days back to inspect (default 0)"))
        ),
        fnDecl(
            name = "google_create_task",
            description = "Create a new task in Google Tasks.",
            props = JSONObject()
                .put("title", strProp("Task title"))
                .put("notes", strProp("Optional notes")),
            required = listOf("title")
        )
    )

    private fun fnDecl(
        name: String,
        description: String,
        props: JSONObject,
        required: List<String> = emptyList()
    ): JSONObject = JSONObject().apply {
        put("name", name)
        put("description", description)
        put(
            "parameters",
            JSONObject().apply {
                put("type", "OBJECT")
                put("properties", props)
                if (required.isNotEmpty()) put("required", JSONArray(required))
            }
        )
    }

    private fun strProp(desc: String): JSONObject =
        JSONObject().put("type", "STRING").put("description", desc)

    private fun intProp(desc: String): JSONObject =
        JSONObject().put("type", "INTEGER").put("description", desc)

    companion object {
        private const val TAG = "DirectCloudTools"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        val ALL_TOOL_NAMES = setOf(
            "m365_search_emails",
            "m365_draft_email",
            "m365_get_calendar_events",
            "m365_create_todo_task",
            "google_search_emails",
            "google_draft_email",
            "google_get_calendar_events",
            "google_create_task"
        )

        const val TOOL_SYSTEM_GUIDANCE =
            "DIRECT CLOUD INTEGRATIONS (MICROSOFT 365 & GOOGLE): Use m365_* or google_* tools directly when the user asks to search emails, draft an email (never send without confirmation), check calendar events, or save a task to Microsoft To Do / Google Tasks."

        fun buildRawRfc2822Email(to: String, subject: String, body: String): String {
            val rfc = buildString {
                if (to.isNotBlank()) append("To: ").append(to.trim()).append("\r\n")
                append("Subject: ").append(subject.trim()).append("\r\n")
                append("Content-Type: text/plain; charset=UTF-8\r\n\r\n")
                append(body.trim())
            }
            return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(rfc.toByteArray(StandardCharsets.UTF_8))
        }
    }
}
