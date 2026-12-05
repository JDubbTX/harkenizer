package com.harkenizer.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TranscriptDao {
    @Query("SELECT * FROM transcripts ORDER BY timestampMs DESC")
    fun observeAll(): Flow<List<TranscriptEntity>>

    @Query(
        """
        SELECT * FROM transcripts
        WHERE transcript LIKE '%' || :query || '%'
           OR title LIKE '%' || :query || '%'
           OR summary LIKE '%' || :query || '%'
           OR category LIKE '%' || :query || '%'
           OR tagsJson LIKE '%' || :query || '%'
        ORDER BY timestampMs DESC
        """
    )
    fun search(query: String): Flow<List<TranscriptEntity>>

    @Query("SELECT * FROM transcripts ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 5): List<TranscriptEntity>

    @Query(
        """
        SELECT * FROM transcripts
        WHERE transcript LIKE '%' || :query || '%'
           OR title LIKE '%' || :query || '%'
           OR summary LIKE '%' || :query || '%'
           OR category LIKE '%' || :query || '%'
           OR tagsJson LIKE '%' || :query || '%'
           OR keyPointsJson LIKE '%' || :query || '%'
           OR actionItemsJson LIKE '%' || :query || '%'
        ORDER BY timestampMs DESC
        LIMIT :limit
        """
    )
    suspend fun searchNow(query: String, limit: Int = 8): List<TranscriptEntity>

    @Query(
        """
        SELECT * FROM transcripts
        WHERE (:starredOnly = 0 OR isStarred = 1)
          AND (:category IS NULL OR LOWER(category) = LOWER(:category))
        ORDER BY timestampMs DESC
        LIMIT :limit
        """
    )
    suspend fun getFilteredNow(
        limit: Int = 10,
        category: String? = null,
        starredOnly: Boolean = false
    ): List<TranscriptEntity>

    @Query("SELECT * FROM transcripts WHERE id = :id")
    suspend fun getById(id: Long): TranscriptEntity?

    @Query(
        """
        SELECT * FROM transcripts
        WHERE isLowSubstance = 1
          AND isStarred = 0
          AND timestampMs < :cutoffMs
        """
    )
    suspend fun getExpiredLowSubstance(cutoffMs: Long): List<TranscriptEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: TranscriptEntity): Long

    @Query(
        """
        UPDATE transcripts
        SET transcript = :transcript,
            title = :title,
            summary = :summary,
            keyPointsJson = :keyPointsJson,
            actionItemsJson = :actionItemsJson,
            category = :category,
            tagsJson = :tagsJson,
            isLowSubstance = :isLowSubstance,
            speakerSegmentsJson = :speakerSegmentsJson,
            summaryStatus = :status,
            errorMessage = :errorMessage
        WHERE id = :id
        """
    )
    suspend fun updateSummary(
        id: Long,
        transcript: String,
        title: String?,
        summary: String?,
        keyPointsJson: String?,
        actionItemsJson: String?,
        category: String,
        tagsJson: String?,
        isLowSubstance: Boolean,
        speakerSegmentsJson: String?,
        status: String,
        errorMessage: String?
    )

    @Query(
        """
        UPDATE transcripts
        SET transcript = :transcript,
            speakerSegmentsJson = :speakerSegmentsJson
        WHERE id = :id
        """
    )
    suspend fun updateTranscriptAndSpeakers(
        id: Long,
        transcript: String,
        speakerSegmentsJson: String?
    )

    @Query("UPDATE transcripts SET isStarred = :starred WHERE id = :id")
    suspend fun setStarred(id: Long, starred: Boolean)

    @Query(
        """
        UPDATE transcripts
        SET category = :category,
            tagsJson = :tagsJson,
            isLowSubstance = :isLowSubstance
        WHERE id = :id
        """
    )
    suspend fun updateOrganization(
        id: Long,
        category: String,
        tagsJson: String,
        isLowSubstance: Boolean
    )

    @Query("UPDATE transcripts SET summaryStatus = :status, errorMessage = :errorMessage WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, errorMessage: String? = null)

    @Query("DELETE FROM transcripts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM transcripts WHERE timestampMs >= :startMs AND timestampMs < :endMs ORDER BY timestampMs ASC")
    suspend fun getInRange(startMs: Long, endMs: Long): List<TranscriptEntity>

    @Query("SELECT * FROM transcripts WHERE summaryStatus IN ('QUEUED', 'PENDING') ORDER BY timestampMs ASC LIMIT :limit")
    suspend fun getQueuedForSummary(limit: Int = 20): List<TranscriptEntity>

    @Query("SELECT COUNT(*) FROM transcripts WHERE summaryStatus IN ('QUEUED', 'PENDING')")
    fun observeQueuedCount(): Flow<Int>

    @Query("DELETE FROM transcripts")
    suspend fun deleteAll()
}
