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
        Ebook::class, EbookMark::class, EbookMarkSession::class, NoteBookRef::class,
    ],
    version = 6,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun timetable(): TimetableDao
    abstract fun sessions(): SessionDao
    abstract fun pages(): PageDao
    abstract fun media(): MediaDao
    abstract fun study(): StudyDao
    abstract fun ebooks(): EbookDao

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

        /** v4: 수업별 교재 ebook + 교재 위 펜 표기 */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ebooks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`subject` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT NOT NULL, `format` TEXT NOT NULL, " +
                        "`path` TEXT NOT NULL, `language` TEXT NOT NULL, `isOriginal` INTEGER NOT NULL, `fontScale` REAL NOT NULL, " +
                        "`lastPosition` INTEGER NOT NULL, `lastOffset` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ebooks_subject` ON `ebooks` (`subject`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ebook_marks` (`ebookId` INTEGER NOT NULL, `unit` INTEGER NOT NULL, " +
                        "`anchor` TEXT NOT NULL, `strokesJson` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`ebookId`, `unit`), " +
                        "FOREIGN KEY(`ebookId`) REFERENCES `ebooks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
            }
        }

        /** v5: 교재 표기를 어느 수업에서 했는지 (AI 정리에 넣을 부분을 고르는 데 씀) */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ebook_mark_sessions` (`ebookId` INTEGER NOT NULL, `unit` INTEGER NOT NULL, " +
                        "`sessionId` INTEGER NOT NULL, `markedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`ebookId`, `unit`, `sessionId`), " +
                        "FOREIGN KEY(`ebookId`) REFERENCES `ebooks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ebook_mark_sessions_sessionId` ON `ebook_mark_sessions` (`sessionId`)")
            }
        }

        /** v6: 노트 페이지를 쓰는 동안 펼쳐 보던 교재 위치 */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `note_book_refs` (`pageId` INTEGER NOT NULL, `ebookId` INTEGER NOT NULL, " +
                        "`unit` INTEGER NOT NULL, `sessionId` INTEGER NOT NULL, `anchor` TEXT NOT NULL, `label` TEXT NOT NULL, " +
                        "`at` INTEGER NOT NULL, PRIMARY KEY(`pageId`, `ebookId`, `unit`), " +
                        "FOREIGN KEY(`pageId`) REFERENCES `pages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`ebookId`) REFERENCES `ebooks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_book_refs_sessionId` ON `note_book_refs` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_book_refs_ebookId` ON `note_book_refs` (`ebookId`)")
            }
        }

        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "studynote.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .build().also { instance = it }
        }
    }
}
