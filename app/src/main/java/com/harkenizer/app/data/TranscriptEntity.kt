package com.harkenizer.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.harkenizer.app.voice.SpeakerSegment
import org.json.JSONArray

object SummaryStatus {
    const val QUEUED = "QUEUED"
    const val PENDING = "PENDING"
    const val SUMMARIZING = "SUMMARIZING"
    const val RETRYING = "RETRYING"
    const val DONE = "DONE"
    const val ERROR = "ERROR"
    const val NO_API_KEY = "NO_API_KEY"
}

object TranscriptSource {
    const val PHONE_MIC = "PHONE_MIC"
    const val PENDANT = "PENDANT"
    const val GEMINI_LIVE = "GEMINI_LIVE"
    const val IMPORTED = "IMPORTED"
}

object DefaultCategories {
    val ALL = listOf(
        "Work",
        "Personal",
        "Meeting",
        "Ideas",
        "Tasks",
        "Learning",
        "Health",
        "Finance",
        "Small Talk",
        "Other"
    )
}

@Entity(tableName = "transcripts")
data class TranscriptEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val timestampMs: Long = System.currentTimeMillis(),
    val transcript: String,
    val title: String? = null,
    val summary: String? = null,
    val keyPointsJson: String? = null,
    val actionItemsJson: String? = null,
    val summaryStatus: String = SummaryStatus.PENDING,
    val errorMessage: String? = null,
    val durationSeconds: Int = 0,
    val source: String = TranscriptSource.PENDANT,
    val audioFilePath: String? = null,
    val category: String = "Uncategorized",
    val tagsJson: String? = null,
    val isStarred: Boolean = false,
    val isLowSubstance: Boolean = false,
    val speakerSegmentsJson: String? = null
) {
    fun keyPoints(): List<String> = parseJsonStringArray(keyPointsJson)
    fun actionItems(): List<String> = parseJsonStringArray(actionItemsJson)
    fun tags(): List<String> = parseJsonStringArray(tagsJson)
    fun speakerSegments(): List<SpeakerSegment> = SpeakerSegment.listFromJson(speakerSegmentsJson)

    private fun parseJsonStringArray(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { idx -> arr.optString(idx) }.filter { it.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
