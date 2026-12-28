package com.studynote.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** 시간표의 한 칸 (예: 월요일 09:00~09:50 수학). dayOfWeek: 1=월 … 7=일 */
@Entity(tableName = "timetable_slots")
data class TimetableSlot(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dayOfWeek: Int,
    val startMinute: Int,
    val endMinute: Int,
    val subject: String,
    val room: String = "",
    val colorArgb: Long = 0xFF3F51B5,
)

/** AI 처리 상태 */
object AiStatus {
    const val NONE = "NONE"             // 아직 요청 안 함
    const val QUEUED = "QUEUED"         // Wi-Fi/수업 종료 대기
    const val PROCESSING = "PROCESSING"
    const val DONE = "DONE"
    const val ERROR = "ERROR"
    const val WAITING = "WAITING"       // 서버에 올림, Claude 커넥터의 정리를 기다림
}

/** 한 번의 수업 = 한 권의 노트 (여러 페이지 + 녹음 + 사진) */
@Entity(tableName = "sessions", indices = [Index("subject"), Index("dateEpochDay")])
data class Session(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val slotId: Long?,
    val subject: String,
    val title: String,
    val dateEpochDay: Long,
    val startedAt: Long,
    val endedAt: Long? = null,
    val aiStatus: String = AiStatus.NONE,
    val aiError: String? = null,
)

@Entity(
    tableName = "pages",
    foreignKeys = [ForeignKey(Session::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class NotePage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val pageIndex: Int,
    val strokesJson: String = "[]",
    /** 키보드로 입력한 텍스트 (펜 필기 아래 레이어) */
    @ColumnInfo(defaultValue = "") val typedText: String = "",
    val width: Int = 0,
    val height: Int = 0,
    /** 이 페이지에 필기한 시점의 녹음 타임라인 범위(ms). 녹음이 없으면 null */
    val firstAudioMs: Long? = null,
    val lastAudioMs: Long? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

/** 녹음 파일. 한 수업에 여러 번 녹음할 수 있고, offsetMs 로 수업 전체 타임라인에 이어 붙인다 */
@Entity(
    tableName = "recordings",
    foreignKeys = [ForeignKey(Session::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class Recording(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val path: String,
    val offsetMs: Long,
    val durationMs: Long,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "photos",
    foreignKeys = [ForeignKey(Session::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class BoardPhoto(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val path: String,
    val audioMs: Long?,
    val peopleRemoved: Boolean,
    val takenAt: Long = System.currentTimeMillis(),
    /** 촬영할 때 보고 있던 필기 페이지 (해당 페이지 하단/오른쪽에 표시). v3 이전 사진은 null */
    val pageId: Long? = null,
)

/** AI 정리 결과 (요약/핵심/용어/복습계획 등 JSON) */
@Entity(
    tableName = "ai_results",
    foreignKeys = [ForeignKey(Session::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
)
data class AiResult(
    @PrimaryKey val sessionId: Long,
    val resultJson: String,
    val transcript: String,
    val model: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/** 복습 카드 (라이트너 상자 방식 간격 반복) */
@Entity(
    tableName = "flashcards",
    foreignKeys = [ForeignKey(Session::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId"), Index("dueEpochDay")],
)
data class Flashcard(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val subject: String,
    val front: String,
    val back: String,
    val box: Int = 1,
    val dueEpochDay: Long,
)

@Entity(
    tableName = "quiz_questions",
    foreignKeys = [ForeignKey(Session::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class QuizQuestion(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    /** "multiple_choice" | "short_answer" */
    val type: String,
    val question: String,
    val choicesJson: String = "[]",
    val answerIndex: Int = -1,
    val answer: String,
    val explanation: String,
    val difficulty: String = "보통",
    val lastResult: Boolean? = null,
)

/** 수업(과목)에 등록한 교재 ebook. 같은 과목의 모든 노트에서 함께 본다 */
@Entity(tableName = "ebooks", indices = [Index("subject")])
data class Ebook(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val subject: String,
    val title: String,
    val author: String = "",
    /** EbookFormat.EPUB | EbookFormat.PDF */
    val format: String,
    val path: String,
    /** 책의 언어 (EPUB dc:language, 예: en). 원서 해석 때 번역 원문 언어로 쓴다 */
    val language: String = "",
    /** 원서: 문단 해석·단어 뜻 기능을 켠다 */
    val isOriginal: Boolean = false,
    /** 글자 크기 = 보기 폭 × fontScale. 폭에 비례하므로 화면 크기가 바뀌어도 줄바꿈과 펜 표기 위치가 같다 */
    val fontScale: Float = 1f / 30f,
    val lastPosition: Int = 0,
    val lastOffset: Int = 0,
    val addedAt: Long = System.currentTimeMillis(),
)

object EbookFormat {
    const val EPUB = "EPUB"
    const val PDF = "PDF"
}

/**
 * 교재 위에 펜으로 한 표기. unit = EPUB 블록(문단) 번호 또는 PDF 쪽 번호.
 * 좌표는 그 블록/쪽의 폭을 1000 으로 둔 단위라서 보기 크기와 상관없이 같은 곳에 그려진다.
 */
@Entity(
    tableName = "ebook_marks",
    primaryKeys = ["ebookId", "unit"],
    foreignKeys = [ForeignKey(Ebook::class, ["id"], ["ebookId"], onDelete = ForeignKey.CASCADE)],
)
data class EbookMark(
    val ebookId: Long,
    val unit: Int,
    /** EPUB 블록 앞부분 (책을 다시 읽어 번호가 어긋나도 같은 문단을 찾는 기준). PDF 는 "" */
    val anchor: String,
    val strokesJson: String,
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * 어느 수업(노트)을 하면서 교재의 어느 블록/쪽에 표기했는지.
 * 표기는 교재에 쌓이므로, AI 정리 때 이 수업에서 손댄 곳만 골라 보내는 데 쓴다.
 */
@Entity(
    tableName = "ebook_mark_sessions",
    primaryKeys = ["ebookId", "unit", "sessionId"],
    foreignKeys = [ForeignKey(Ebook::class, ["id"], ["ebookId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class EbookMarkSession(
    val ebookId: Long,
    val unit: Int,
    val sessionId: Long,
    val markedAt: Long = System.currentTimeMillis(),
)

/**
 * 노트 페이지를 쓰는 동안 펼쳐 보던 교재 위치. 필기·키보드 입력을 할 때 교재 화면 가운데 있던 블록/쪽을 기록한다.
 * unit = EPUB 블록 번호 또는 PDF 쪽 번호, label = 사람이 읽는 위치 (예: "3장 제목 · 24%", "12쪽")
 */
@Entity(
    tableName = "note_book_refs",
    primaryKeys = ["pageId", "ebookId", "unit"],
    foreignKeys = [
        ForeignKey(NotePage::class, ["id"], ["pageId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Ebook::class, ["id"], ["ebookId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("sessionId"), Index("ebookId")],
)
data class NoteBookRef(
    val pageId: Long,
    val ebookId: Long,
    val unit: Int,
    val sessionId: Long,
    /** EPUB 블록 앞부분 (번호가 어긋나도 같은 문단을 찾는 기준). PDF 는 "" */
    val anchor: String,
    val label: String,
    val at: Long = System.currentTimeMillis(),
)
