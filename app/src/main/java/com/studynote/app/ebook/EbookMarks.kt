package com.studynote.app.ebook

import androidx.compose.runtime.mutableStateMapOf
import com.studynote.app.StudyApp
import com.studynote.app.data.EbookDao
import com.studynote.app.data.EbookMark
import com.studynote.app.data.EbookMarkSession
import com.studynote.app.note.InkCodec
import com.studynote.app.note.Stroke
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 한 교재의 펜 표기 (블록/쪽 번호 → 획 목록).
 * 바꾸면 화면에는 바로 보이고, DB 에는 잠시 모았다가 저장한다. 저장은 화면을 닫아도 끝까지 한다.
 * [sessionId] : 지금 펼친 노트(수업). 표기한 곳을 이 수업에 기록해 AI 정리에 넣는다.
 */
class EbookMarks(private val ebookId: Long, private val sessionId: Long, private val dao: EbookDao) {
    val strokes = mutableStateMapOf<Int, List<Stroke>>()
    private val anchors = HashMap<Int, String>()
    private val pending = LinkedHashMap<Int, List<Stroke>>()
    /** 수업 기록 없이 저장할 블록 (글자 크기 변경으로 옮기기만 한 표기는 이번 수업에서 표기한 것이 아니다) */
    private val quiet = HashSet<Int>()
    private val lock = Mutex()
    private var scheduled = false

    val isEmpty get() = strokes.values.all { it.isEmpty() }

    /** [resolve] : 저장된 (번호, 앞부분) → 지금 책에서의 번호. 번호가 바뀐 표기는 새 번호로 옮겨 저장한다 */
    suspend fun load(resolve: (Int, String) -> Int) {
        val moved = ArrayList<Pair<EbookMark, Int>>()
        dao.marks(ebookId).forEach { m ->
            val unit = resolve(m.unit, m.anchor)
            if (unit != m.unit) moved += m to unit
            anchors[unit] = m.anchor
            strokes[unit] = (strokes[unit].orEmpty()) + InkCodec.decode(m.strokesJson)
        }
        if (moved.isNotEmpty()) StudyApp.appScope.launch {
            lock.withLock {
                moved.forEach { (m, unit) ->
                    dao.deleteMark(ebookId, m.unit)
                    dao.putMark(m.copy(unit = unit, strokesJson = InkCodec.encode(strokes[unit].orEmpty())))
                    dao.moveMarkedIn(ebookId, m.unit, unit)
                }
            }
        }
    }

    fun set(unit: Int, anchor: String, list: List<Stroke>, record: Boolean = true) {
        strokes[unit] = list
        anchors[unit] = anchor
        synchronized(pending) {
            // 아직 저장 안 된 진짜 표기가 있으면 그 기록은 살린다
            val pendingReal = pending.containsKey(unit) && unit !in quiet
            pending[unit] = list
            if (record) quiet.remove(unit) else if (!pendingReal) quiet.add(unit)
            if (scheduled) return
            scheduled = true
        }
        StudyApp.appScope.launch {
            delay(500)
            flush()
        }
    }

    /** 모아 둔 표기를 지금 저장 (글자 크기를 바꾸기 전에, 옮긴 표기가 먼저 저장되게) */
    suspend fun flushNow() = flush()

    private suspend fun flush() = lock.withLock {
        val skip = HashSet<Int>()
        val batch = synchronized(pending) {
            scheduled = false
            skip.addAll(quiet); quiet.clear()
            LinkedHashMap(pending).also { pending.clear() }
        }
        batch.forEach { (unit, list) ->
            if (list.isEmpty()) dao.deleteMark(ebookId, unit)
            else {
                dao.putMark(EbookMark(ebookId, unit, anchors[unit].orEmpty(), InkCodec.encode(list)))
                if (sessionId > 0 && unit !in skip) dao.markedIn(EbookMarkSession(ebookId, unit, sessionId))
            }
        }
    }
}
