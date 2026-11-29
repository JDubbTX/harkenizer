package com.harkenizer.app.gemini

import android.util.Log
import com.harkenizer.app.data.TranscriptDao
import com.harkenizer.app.data.TranscriptEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Provides on-the-fly database lookup tools for Gemini Live 2-way voice conversations
 * so Gemini can search, list, and read full recorded transcripts, summaries, categories,
 * tags, starred notes, and action items mid-conversation.
 */
class RecordingMemoryTools(private val dao: TranscriptDao) {

    fun buildToolsJsonArray(): JSONArray {
        val declarations = JSONArray().apply {
            // 1. search_recordings
            put(
                JSONObject().apply {
                    put("name", "search_recordings")
                    put(
                        "description",
                        "Search the user's saved Omi pendant recordings, imported audio, transcripts, summaries, categories, tags, and action items by keyword or topic."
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
                                            put("description", "Keyword, person name, topic, or tag to search for")
                                        }
                                    )
                                    put(
                                        "limit",
                                        JSONObject().apply {
                                            put("type", "INTEGER")
                                            put("description", "Maximum number of matching recordings to return (default 6)")
                                        }
                                    )
                                }
                            )
                            put("required", JSONArray().put("query"))
                        }
                    )
                }
            )

            // 2. list_recent_recordings
            put(
                JSONObject().apply {
                    put("name", "list_recent_recordings")
                    put(
                        "description",
                        "List the user's most recent recorded conversations and notes, optionally filtered by category or starred favorites."
                    )
                    put(
                        "parameters",
                        JSONObject().apply {
                            put("type", "OBJECT")
                            put(
                                "properties",
                                JSONObject().apply {
                                    put(
                                        "limit",
                                        JSONObject().apply {
                                            put("type", "INTEGER")
                                            put("description", "Number of recent recordings to return (default 8, max 20)")
                                        }
                                    )
                                    put(
                                        "category",
                                        JSONObject().apply {
                                            put("type", "STRING")
                                            put("description", "Optional category filter such as Work, Personal, Meeting, Tasks, Ideas, Health, Finance")
                                        }
                                    )
                                    put(
                                        "starredOnly",
                                        JSONObject().apply {
                                            put("type", "BOOLEAN")
                                            put("description", "If true, return only starred/favorite recordings")
                                        }
                                    )
                                }
                            )
                        }
                    )
                }
            )

            // 3. get_recording_transcript
            put(
                JSONObject().apply {
                    put("name", "get_recording_transcript")
                    put(
                        "description",
                        "Retrieve the complete, full speaker-diarized transcript and all details for a specific recording by its ID."
                    )
                    put(
                        "parameters",
                        JSONObject().apply {
                            put("type", "OBJECT")
                            put(
                                "properties",
                                JSONObject().apply {
                                    put(
                                        "recordingId",
                                        JSONObject().apply {
                                            put("type", "INTEGER")
                                            put("description", "The numeric ID of the recording returned by search_recordings or list_recent_recordings")
                                        }
                                    )
                                }
                            )
                            put("required", JSONArray().put("recordingId"))
                        }
                    )
                }
            )

            // 4. get_action_items
            put(
                JSONObject().apply {
                    put("name", "get_action_items")
                    put(
                        "description",
                        "Get all recent action items, tasks, and follow-ups extracted from the user's recorded conversations."
                    )
                    put(
                        "parameters",
                        JSONObject().apply {
                            put("type", "OBJECT")
                            put(
                                "properties",
                                JSONObject().apply {
                                    put(
                                        "limit",
                                        JSONObject().apply {
                                            put("type", "INTEGER")
                                            put("description", "How many recent recordings to scan for action items (default 15)")
                                        }
                                    )
                                }
                            )
                        }
                    )
                }
            )
        }

        return JSONArray().put(
            JSONObject().put("functionDeclarations", declarations)
        )
    }

    suspend fun executeTool(name: String, args: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        Log.i(TAG, "Executing Gemini Live tool: $name args=$args")
        try {
            when (name) {
                "search_recordings" -> {
                    val query = args.optString("query").trim()
                    val limit = args.optInt("limit", 6).coerceIn(1, 15)
                    val items = if (query.isBlank()) {
                        dao.getRecent(limit)
                    } else {
                        dao.searchNow(query, limit)
                    }
                    JSONObject().apply {
                        put("query", query)
                        put("count", items.size)
                        put("recordings", itemsToJsonArray(items, includeFullTranscript = false))
                    }
                }
                "list_recent_recordings" -> {
                    val limit = args.optInt("limit", 8).coerceIn(1, 20)
                    val category = args.optString("category").trim().takeIf { it.isNotBlank() }
                    val starredOnly = args.optBoolean("starredOnly", false)
                    val items = dao.getFilteredNow(
                        limit = limit,
                        category = category,
                        starredOnly = starredOnly
                    )
                    JSONObject().apply {
                        put("count", items.size)
                        put("recordings", itemsToJsonArray(items, includeFullTranscript = false))
                    }
                }
                "get_recording_transcript" -> {
                    val id = args.optLong("recordingId", -1L)
                    val item = if (id > 0L) dao.getById(id) else null
                    if (item == null) {
                        JSONObject().put("error", "Recording #$id was not found.")
                    } else {
                        itemToJson(item, includeFullTranscript = true)
                    }
                }
                "get_action_items" -> {
                    val limit = args.optInt("limit", 15).coerceIn(1, 30)
                    val recent = dao.getRecent(limit)
                    val tasksArr = JSONArray()
                    for (item in recent) {
                        val actions = item.actionItems()
                        if (actions.isNotEmpty()) {
                            tasksArr.put(
                                JSONObject().apply {
                                    put("recordingId", item.id)
                                    put("dateTime", formatTime(item.timestampMs))
                                    put("title", item.title ?: "Captured Note")
                                    put("category", item.category)
                                    put("actionItems", JSONArray(actions))
                                }
                            )
                        }
                    }
                    JSONObject().apply {
                        put("recordingsWithActionItems", tasksArr.length())
                        put("items", tasksArr)
                    }
                }
                else -> JSONObject().put("error", "Unknown tool: $name")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Tool execution failed for $name", e)
            JSONObject().put("error", e.message ?: "Database query failed")
        }
    }

    private fun itemsToJsonArray(items: List<TranscriptEntity>, includeFullTranscript: Boolean): JSONArray {
        val arr = JSONArray()
        items.forEach { arr.put(itemToJson(it, includeFullTranscript)) }
        return arr
    }

    private fun itemToJson(item: TranscriptEntity, includeFullTranscript: Boolean): JSONObject {
        return JSONObject().apply {
            put("recordingId", item.id)
            put("dateTime", formatTime(item.timestampMs))
            put("source", item.source)
            put("title", item.title ?: "Captured Note")
            put("category", item.category)
            put("tags", JSONArray(item.tags()))
            put("isStarred", item.isStarred)
            put("durationSeconds", item.durationSeconds)
            item.summary?.let { put("summary", it) }
            val kp = item.keyPoints()
            if (kp.isNotEmpty()) put("keyPoints", JSONArray(kp))
            val ai = item.actionItems()
            if (ai.isNotEmpty()) put("actionItems", JSONArray(ai))
            if (includeFullTranscript) {
                put("transcript", item.transcript)
            } else {
                put("transcriptExcerpt", item.transcript.take(600))
            }
        }
    }

    private fun formatTime(timestampMs: Long): String {
        return SimpleDateFormat("EEE, MMM d yyyy h:mm a", Locale.getDefault()).format(Date(timestampMs))
    }

    companion object {
        private const val TAG = "RecordingMemoryTools"
        const val TOOL_SYSTEM_GUIDANCE =
            "You have live access to the user's Harkenizer recorded conversations, transcripts, summaries, categories, tags, starred favorites, and action items via tools " +
                "(search_recordings, list_recent_recordings, get_recording_transcript, get_action_items). " +
                "Whenever the user asks about something they recorded, talked about earlier, people, tasks, or notes, ALWAYS call the appropriate tool on the fly to look up the real data before answering."
    }
}
