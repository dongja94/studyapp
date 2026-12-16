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
