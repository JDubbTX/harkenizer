package com.harkenizer.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray

@Entity(
    tableName = "digests",
    indices = [Index(value = ["periodType", "periodKey"], unique = true)]
)
data class DigestEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val periodType: String,
    val periodKey: String,
    val periodLabel: String,
    val title: String,
    val summary: String,
    val highlightsJson: String = "[]",
    val todoItemsJson: String = "[]",
    val recordingCount: Int = 0,
    val generatedAtMs: Long = System.currentTimeMillis()
) {
    fun highlights(): List<String> = parseStringArray(highlightsJson)
    fun todoItems(): List<String> = parseStringArray(todoItemsJson)

    private fun parseStringArray(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { idx -> arr.optString(idx) }.filter { it.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

@Entity(tableName = "todo_items")
data class TodoItemEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val text: String,
    val isDone: Boolean = false,
    val sourceType: String = TodoSourceType.MANUAL,
    val sourceLabel: String = "Manual",
    val sourceTranscriptId: Long? = null,
    val sourceTranscriptTitle: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val completedAtMs: Long? = null
)

@Dao
interface DigestDao {
    @Query("SELECT * FROM digests ORDER BY periodKey DESC, generatedAtMs DESC")
    fun observeAll(): Flow<List<DigestEntity>>

    @Query("SELECT * FROM digests WHERE periodType = :periodType AND periodKey = :periodKey LIMIT 1")
    suspend fun getByPeriod(periodType: String, periodKey: String): DigestEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DigestEntity): Long

    @Query("DELETE FROM digests WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface TodoDao {
    @Query("SELECT * FROM todo_items ORDER BY isDone ASC, createdAtMs DESC")
    fun observeAll(): Flow<List<TodoItemEntity>>

    @Query("SELECT * FROM todo_items")
    suspend fun getAllNow(): List<TodoItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: TodoItemEntity): Long

    @Query("UPDATE todo_items SET isDone = :isDone, completedAtMs = :completedAtMs WHERE id = :id")
    suspend fun setDone(id: Long, isDone: Boolean, completedAtMs: Long?)

    @Query("DELETE FROM todo_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM todo_items WHERE isDone = 1")
    suspend fun deleteCompleted()
}
