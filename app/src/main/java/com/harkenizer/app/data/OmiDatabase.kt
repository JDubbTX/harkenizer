package com.harkenizer.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [TranscriptEntity::class, DigestEntity::class, TodoItemEntity::class],
    version = 6,
    exportSchema = false
)
abstract class OmiDatabase : RoomDatabase() {
    abstract fun transcriptDao(): TranscriptDao
    abstract fun digestDao(): DigestDao
    abstract fun todoDao(): TodoDao

    companion object {
        @Volatile
        private var INSTANCE: OmiDatabase? = null

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transcripts ADD COLUMN speakerSegmentsJson TEXT")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS digests (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        periodType TEXT NOT NULL,
                        periodKey TEXT NOT NULL,
                        periodLabel TEXT NOT NULL,
                        title TEXT NOT NULL,
                        summary TEXT NOT NULL,
                        highlightsJson TEXT NOT NULL,
                        todoItemsJson TEXT NOT NULL,
                        recordingCount INTEGER NOT NULL,
                        generatedAtMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_digests_periodType_periodKey ON digests (periodType, periodKey)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS todo_items (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        text TEXT NOT NULL,
                        isDone INTEGER NOT NULL,
                        sourceType TEXT NOT NULL,
                        sourceLabel TEXT NOT NULL,
                        createdAtMs INTEGER NOT NULL,
                        completedAtMs INTEGER
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE todo_items ADD COLUMN sourceTranscriptId INTEGER")
                db.execSQL("ALTER TABLE todo_items ADD COLUMN sourceTranscriptTitle TEXT")
            }
        }

        fun getInstance(context: Context): OmiDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    OmiDatabase::class.java,
                    "harkenizer.db"
                )
                    .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
