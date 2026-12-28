package com.studynote.app.ai

import android.content.Context
import com.studynote.app.data.AiResult
import com.studynote.app.data.AiStatus
import com.studynote.app.data.AppDatabase
import com.studynote.app.data.Flashcard
import com.studynote.app.data.QuizQuestion
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * 수업 정리 결과(JSON)를 앱에 저장한다: 정리, 복습 카드, 문제, 제목.
 * API 키 방식(AiWorker)과 Claude 커넥터 방식(ServerSyncWorker)이 같이 쓴다.
 */
object LectureResults {
    suspend fun apply(ctx: Context, sessionId: Long, json: String, transcript: String, model: String) {
        val db = AppDatabase.get(ctx)
        val session = db.sessions().get(sessionId) ?: return
        val root = JSONObject(json)
        db.study().putResult(AiResult(sessionId, json, transcript, model))
        val today = LocalDate.now().toEpochDay()
        db.study().deleteCards(sessionId)
        db.study().insertCards(root.optJSONArray("flashcards").objects().map {
            Flashcard(sessionId = sessionId, subject = session.subject, front = it.getString("front"),
                back = it.getString("back"), box = 1, dueEpochDay = today + 1)
        })
        db.study().deleteQuestions(sessionId)
        db.study().insertQuestions(parseQuiz(sessionId, root.optJSONArray("quiz")))
        val aiTitle = root.optString("title")
        val updated = db.sessions().get(sessionId)!!
        db.sessions().update(
            updated.copy(
                title = if (aiTitle.isNotBlank() && updated.title.startsWith(updated.subject)) aiTitle else updated.title,
                aiStatus = AiStatus.DONE, aiError = null,
            )
        )
    }

    fun parseQuiz(sessionId: Long, arr: JSONArray?): List<QuizQuestion> = arr.objects().map {
        QuizQuestion(
            sessionId = sessionId,
            type = it.optString("type", "short_answer"),
            question = it.getString("question"),
            choicesJson = (it.optJSONArray("choices") ?: JSONArray()).toString(),
            answerIndex = it.optInt("answerIndex", -1),
            answer = it.optString("answer"),
            explanation = it.optString("explanation"),
            difficulty = it.optString("difficulty", "보통"),
        )
    }

    /** AiWorker 가 만들어 둔 전사본 캐시 (없으면 "") */
    fun cachedTranscript(ctx: Context, sessionId: Long): String {
        val f = File(ctx.filesDir, "transcripts/s$sessionId.txt")
        return if (f.exists()) f.readText().substringAfter('\n', "") else ""
    }
}
