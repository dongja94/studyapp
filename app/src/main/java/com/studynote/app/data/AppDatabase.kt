package com.studynote.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        TimetableSlot::class, Session::class, NotePage::class, Recording::class,
        BoardPhoto::class, AiResult::class, Flashcard::class, QuizQuestion::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun timetable(): TimetableDao
    abstract fun sessions(): SessionDao
    abstract fun pages(): PageDao
    abstract fun media(): MediaDao
    abstract fun study(): StudyDao

    companion object {
        /** v2: 페이지에 키보드 텍스트 레이어 추가 (기존 노트 유지) */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pages ADD COLUMN typedText TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v3: 칠판 사진에 촬영 당시 페이지 연결 */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE photos ADD COLUMN pageId INTEGER")
            }
        }

        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "studynote.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build().also { instance = it }
        }
    }
}
