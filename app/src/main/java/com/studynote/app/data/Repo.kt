package com.studynote.app.data

import android.content.Context
import com.studynote.app.StudyApp
import com.studynote.app.ai.AiScheduler
import com.studynote.app.ai.StudyServer
import com.studynote.app.audio.RecordingController
import com.studynote.app.settings.AppSettings
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 노트/수업 관련 공통 동작 */
class Repo(private val ctx: Context) {
    val db = AppDatabase.get(ctx)

    /** 시간표 칸에 해당하는 오늘 수업 노트를 열거나 새로 만든다 */
    suspend fun openSessionForSlot(slot: TimetableSlot): Long {
        val today = LocalDate.now().toEpochDay()
        db.sessions().findForSlot(slot.id, today)?.let { return it.id }
        return createSession(slot.subject, slot.id)
    }

    suspend fun createSession(subject: String, slotId: Long? = null): Long {
        val today = LocalDate.now()
        val title = "$subject ${today.format(DateTimeFormatter.ofPattern("M월 d일"))} 수업"
        val id = db.sessions().insert(
            Session(slotId = slotId, subject = subject.trim(), title = title,
                dateEpochDay = today.toEpochDay(), startedAt = System.currentTimeMillis())
        )
        db.pages().insert(NotePage(sessionId = id, pageIndex = 0))
        return id
    }

    suspend fun addPage(sessionId: Long): Int {
        val pages = db.pages().forSession(sessionId)
        val idx = (pages.maxOfOrNull { it.pageIndex } ?: -1) + 1
        val last = pages.lastOrNull()
        db.pages().insert(NotePage(sessionId = sessionId, pageIndex = idx, width = last?.width ?: 0, height = last?.height ?: 0))
        return pages.size // 새 페이지의 위치(0-based)
    }

    /** 수업 타임라인에서 다음 녹음이 시작될 위치 = 지금까지 녹음 길이 합 */
    suspend fun nextRecordingOffset(sessionId: Long): Long =
        db.media().recordings(sessionId).sumOf { it.durationMs }

    /** 수업 종료: 녹음 정지 + (설정 시) AI 정리 예약 */
    suspend fun endSession(sessionId: Long) {
        if (RecordingController.state.value.sessionId == sessionId) RecordingController.stop(ctx)
        val s = db.sessions().get(sessionId) ?: return
        db.sessions().update(s.copy(endedAt = System.currentTimeMillis()))
        if (AppSettings(ctx).autoQueueAi && s.aiStatus != AiStatus.DONE) {
            AiScheduler.enqueueLecture(ctx, sessionId)
        }
    }

    suspend fun deleteSession(sessionId: Long) {
        val s = db.sessions().get(sessionId) ?: return
        db.media().recordings(sessionId).forEach { File(it.path).delete() }
        db.media().photos(sessionId).forEach { File(it.path).delete() }
        File(ctx.filesDir, "transcripts/s$sessionId.txt").delete()
        db.ebooks().forgetSession(sessionId)   // 교재 표기 자체는 교재에 남는다
        // Claude 커넥터 방식으로 올린 노트도 서버에서 지운다 (실패해도 앱에서는 지움)
        val settings = AppSettings(ctx)
        if (settings.serverLoggedIn) StudyApp.appScope.launch { runCatching { StudyServer(settings).deleteNote(sessionId) } }
        db.sessions().delete(s)
    }

    /** 라이트너 상자: 맞히면 다음 상자(간격 증가), 틀리면 1번 상자 */
    suspend fun gradeCard(card: Flashcard, known: Boolean) {
        val today = LocalDate.now().toEpochDay()
        val box = if (known) (card.box + 1).coerceAtMost(INTERVALS.size) else 1
        db.study().updateCard(card.copy(box = box, dueEpochDay = today + INTERVALS[box - 1]))
    }

    companion object {
        /** 상자별 다음 복습까지 일수 */
        val INTERVALS = listOf(1L, 3L, 7L, 14L, 30L)
    }
}

/**
 * 노트 페이지에 기록된 교재 위치를 교재별 한 줄로 ("교재: 12쪽, 13쪽" / 많으면 "교재: 12쪽 ~ 20쪽 (6곳)").
 * titles 는 교재 id → 제목. 제목을 모르는(지운) 교재는 뺀다.
 */
fun describeBookRefs(refs: List<NoteBookRef>, titles: Map<Long, String>): List<String> =
    refs.groupBy { it.ebookId }.mapNotNull { (id, list) ->
        val title = titles[id] ?: return@mapNotNull null
        val labels = list.sortedBy { it.unit }.map { it.label }.distinct()
        val where = if (labels.size <= 3) labels.joinToString(", ") else "${labels.first()} ~ ${labels.last()} (${labels.size}곳)"
        "$title: $where"
    }
