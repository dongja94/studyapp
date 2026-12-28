package com.studynote.app.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TimetableDao {
    @Query("SELECT * FROM timetable_slots ORDER BY dayOfWeek, startMinute")
    fun observeAll(): Flow<List<TimetableSlot>>

    @Query("SELECT * FROM timetable_slots ORDER BY dayOfWeek, startMinute")
    suspend fun all(): List<TimetableSlot>

    @Query("SELECT * FROM timetable_slots WHERE id = :id")
    suspend fun get(id: Long): TimetableSlot?

    @Upsert
    suspend fun upsert(slot: TimetableSlot): Long

    @Delete
    suspend fun delete(slot: TimetableSlot)
}

data class SessionWithCounts(
    val id: Long,
    val subject: String,
    val title: String,
    val dateEpochDay: Long,
    val startedAt: Long,
    val aiStatus: String,
    val pageCount: Int,
    val photoCount: Int,
    val recordingMs: Long,
)

@Dao
interface SessionDao {
    @Insert
    suspend fun insert(s: Session): Long

    @Update
    suspend fun update(s: Session)

    @Delete
    suspend fun delete(s: Session)

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun get(id: Long): Session?

    @Query("SELECT * FROM sessions WHERE id = :id")
    fun observe(id: Long): Flow<Session?>

    @Query("SELECT * FROM sessions WHERE slotId = :slotId AND dateEpochDay = :day LIMIT 1")
    suspend fun findForSlot(slotId: Long, day: Long): Session?

    @Query("SELECT DISTINCT subject FROM sessions UNION SELECT DISTINCT subject FROM timetable_slots ORDER BY 1")
    fun observeSubjects(): Flow<List<String>>

    @Query(
        """SELECT s.id, s.subject, s.title, s.dateEpochDay, s.startedAt, s.aiStatus,
           (SELECT COUNT(*) FROM pages p WHERE p.sessionId = s.id) AS pageCount,
           (SELECT COUNT(*) FROM photos f WHERE f.sessionId = s.id) AS photoCount,
           (SELECT IFNULL(SUM(r.durationMs),0) FROM recordings r WHERE r.sessionId = s.id) AS recordingMs
           FROM sessions s ORDER BY s.startedAt DESC"""
    )
    fun observeAllWithCounts(): Flow<List<SessionWithCounts>>

    @Query("UPDATE sessions SET aiStatus = :status, aiError = :error WHERE id = :id")
    suspend fun setAiStatus(id: Long, status: String, error: String? = null)

    @Query("SELECT * FROM sessions WHERE aiStatus = :status")
    suspend fun withStatus(status: String): List<Session>
}

@Dao
interface PageDao {
    @Query("SELECT * FROM pages WHERE sessionId = :sessionId ORDER BY pageIndex")
    suspend fun forSession(sessionId: Long): List<NotePage>

    @Query("SELECT * FROM pages WHERE sessionId = :sessionId ORDER BY pageIndex")
    fun observeForSession(sessionId: Long): Flow<List<NotePage>>

    @Insert
    suspend fun insert(p: NotePage): Long

    @Update
    suspend fun update(p: NotePage)

    @Delete
    suspend fun delete(p: NotePage)
}

@Dao
interface MediaDao {
    @Insert
    suspend fun insertRecording(r: Recording): Long

    @Query("SELECT * FROM recordings WHERE sessionId = :sessionId ORDER BY offsetMs")
    suspend fun recordings(sessionId: Long): List<Recording>

    @Query("SELECT * FROM recordings WHERE sessionId = :sessionId ORDER BY offsetMs")
    fun observeRecordings(sessionId: Long): Flow<List<Recording>>

    @Insert
    suspend fun insertPhoto(p: BoardPhoto): Long

    @Delete
    suspend fun deletePhoto(p: BoardPhoto)

    @Query("SELECT * FROM photos WHERE sessionId = :sessionId ORDER BY takenAt")
    suspend fun photos(sessionId: Long): List<BoardPhoto>

    @Query("SELECT * FROM photos WHERE sessionId = :sessionId ORDER BY takenAt")
    fun observePhotos(sessionId: Long): Flow<List<BoardPhoto>>
}

@Dao
interface StudyDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putResult(r: AiResult)

    @Query("SELECT * FROM ai_results WHERE sessionId = :sessionId")
    fun observeResult(sessionId: Long): Flow<AiResult?>

    @Query("SELECT * FROM ai_results WHERE sessionId = :sessionId")
    suspend fun result(sessionId: Long): AiResult?

    @Insert
    suspend fun insertCards(cards: List<Flashcard>)

    @Query("DELETE FROM flashcards WHERE sessionId = :sessionId")
    suspend fun deleteCards(sessionId: Long)

    @Update
    suspend fun updateCard(card: Flashcard)

    @Query("SELECT * FROM flashcards WHERE dueEpochDay <= :today ORDER BY dueEpochDay, box")
    fun observeDueCards(today: Long): Flow<List<Flashcard>>

    @Query("SELECT * FROM flashcards WHERE sessionId = :sessionId ORDER BY id")
    fun observeCards(sessionId: Long): Flow<List<Flashcard>>

    @Insert
    suspend fun insertQuestions(q: List<QuizQuestion>)

    @Update
    suspend fun updateQuestion(q: QuizQuestion)

    @Query("DELETE FROM quiz_questions WHERE sessionId = :sessionId")
    suspend fun deleteQuestions(sessionId: Long)

    @Query("SELECT * FROM quiz_questions WHERE sessionId = :sessionId ORDER BY id")
    fun observeQuestions(sessionId: Long): Flow<List<QuizQuestion>>

    @Query("SELECT * FROM quiz_questions WHERE sessionId = :sessionId ORDER BY id")
    suspend fun questions(sessionId: Long): List<QuizQuestion>
}

@Dao
interface EbookDao {
    @Query("SELECT * FROM ebooks WHERE subject = :subject ORDER BY addedAt")
    fun observeForSubject(subject: String): Flow<List<Ebook>>

    @Query("SELECT * FROM ebooks WHERE id = :id")
    suspend fun get(id: Long): Ebook?

    @Insert
    suspend fun insert(e: Ebook): Long

    @Update
    suspend fun update(e: Ebook)

    @Delete
    suspend fun delete(e: Ebook)

    @Query("UPDATE ebooks SET lastPosition = :position, lastOffset = :offset WHERE id = :id")
    suspend fun savePosition(id: Long, position: Int, offset: Int)

    @Query("UPDATE ebooks SET subject = :to WHERE subject = :from")
    suspend fun renameSubject(from: String, to: String)

    @Query("SELECT * FROM ebook_marks WHERE ebookId = :ebookId")
    suspend fun marks(ebookId: Long): List<EbookMark>

    @Upsert
    suspend fun putMark(m: EbookMark)

    @Query("DELETE FROM ebook_marks WHERE ebookId = :ebookId AND unit = :unit")
    suspend fun deleteMark(ebookId: Long, unit: Int)

    /** 이 수업에서 표기한 블록/쪽 기록 (이미 있으면 시각만 갱신) */
    @Upsert
    suspend fun markedIn(m: EbookMarkSession)

    /** 블록 번호가 바뀌어 표기를 옮길 때 수업 기록도 함께 옮긴다 */
    @Query("UPDATE OR REPLACE ebook_mark_sessions SET unit = :to WHERE ebookId = :ebookId AND unit = :from")
    suspend fun moveMarkedIn(ebookId: Long, from: Int, to: Int)

    @Query("SELECT * FROM ebook_mark_sessions WHERE sessionId = :sessionId ORDER BY ebookId, unit")
    suspend fun markedInSession(sessionId: Long): List<EbookMarkSession>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addRef(r: NoteBookRef)

    @Query("SELECT * FROM note_book_refs WHERE sessionId = :sessionId ORDER BY at")
    fun observeRefs(sessionId: Long): Flow<List<NoteBookRef>>

    @Query("SELECT * FROM note_book_refs WHERE sessionId = :sessionId ORDER BY at")
    suspend fun refs(sessionId: Long): List<NoteBookRef>

    @Query("DELETE FROM ebook_mark_sessions WHERE sessionId = :sessionId")
    suspend fun forgetSession(sessionId: Long)
}
