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

    fun set(unit: Int, anchor: String, list: List<Stroke>) {
        strokes[unit] = list
        anchors[unit] = anchor
        synchronized(pending) {
            pending[unit] = list
            if (scheduled) return
            scheduled = true
        }
        StudyApp.appScope.launch {
            delay(500)
            flush()
        }
    }

    private suspend fun flush() = lock.withLock {
        val batch = synchronized(pending) {
            scheduled = false
            LinkedHashMap(pending).also { pending.clear() }
        }
        batch.forEach { (unit, list) ->
            if (list.isEmpty()) dao.deleteMark(ebookId, unit)
            else {
                dao.putMark(EbookMark(ebookId, unit, anchors[unit].orEmpty(), InkCodec.encode(list)))
                if (sessionId > 0) dao.markedIn(EbookMarkSession(ebookId, unit, sessionId))
            }
        }
    }
}
