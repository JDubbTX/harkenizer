package com.harkenizer.app.voice

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A saved person's voice profile backed by a short 16kHz mono .wav reference clip.
 */
data class VoiceProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val audioFilePath: String,
    val durationSeconds: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("audioFilePath", audioFilePath)
        put("durationSeconds", durationSeconds)
        put("createdAtMs", createdAtMs)
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): VoiceProfile? {
            val id = obj.optString("id").trim()
            val name = obj.optString("name").trim()
            val path = obj.optString("audioFilePath").trim()
            if (id.isEmpty() || name.isEmpty() || path.isEmpty()) return null
            return VoiceProfile(
                id = id,
                name = name,
                audioFilePath = path,
                durationSeconds = obj.optInt("durationSeconds", 0),
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
            )
        }
    }
}

/**
 * A clean timestamp range inside a recording where a single speaker is talking.
 * Returned by Gemini during audio diarization so users can turn unrecognized speakers
 * into permanent Voice Profiles with one tap.
 */
data class SpeakerSegment(
    val label: String,
    val startSec: Double,
    val endSec: Double
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("label", label)
        put("startSec", startSec)
        put("endSec", endSec)
    }

    companion object {
        fun fromJson(obj: JSONObject): SpeakerSegment? {
            val label = obj.optString("label").trim()
            val start = obj.optDouble("startSec", -1.0)
            val end = obj.optDouble("endSec", -1.0)
            if (label.isEmpty() || start < 0.0 || end <= start) return null
            return SpeakerSegment(label = label, startSec = start, endSec = end)
        }

        fun listFromJson(raw: String?): List<SpeakerSegment> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx ->
                    arr.optJSONObject(idx)?.let { fromJson(it) }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

        fun listToJson(list: List<SpeakerSegment>): String {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }
    }
}
