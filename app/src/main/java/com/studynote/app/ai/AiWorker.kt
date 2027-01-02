package com.studynote.app.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.UnauthorizedException
import com.studynote.app.R
import com.studynote.app.data.describeBookRefs
import com.studynote.app.data.AiStatus
import com.studynote.app.data.AppDatabase
import com.studynote.app.note.InkCodec
import com.studynote.app.note.InkRenderer
import com.studynote.app.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * Wi-Fi 연결 + 수업이 끝난 뒤에 실행되는 AI 처리 작업.
 *  1) 녹음 → 기기 내 음성인식으로 전사 (결과는 캐시해 재시도 시 재사용)
 *  2) 필기 페이지 렌더링 + 칠판 사진 + 교재 표기 + 전사본을 고른 AI(Claude·GPT·Gemini API)로 보내 정리
 *  3) 요약/핵심/용어/복습카드/퀴즈 저장
 * 커넥터 방식(via = "ai:<k>")이면 2) 대신 같은 자료를 스터디노트 서버에 올리고, 그 AI 가 커넥터로 정리하면 ServerSyncWorker 가 가져온다.
 * 어느 AI 로 할지는 inputData 의 via ("api:<p>" | "ai:<k>"), 없으면 설정의 자동 정리 AI.
 */
class AiWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val db = AppDatabase.get(ctx)
    private val settings = AppSettings(ctx)

    override suspend fun doWork(): Result {
        val sessionId = inputData.getLong("sessionId", -1)
        val kind = inputData.getString("kind") ?: AiScheduler.KIND_LECTURE
        if (sessionId < 0) return Result.failure()
        val via = inputData.getString("via") ?: settings.summaryVia

        // 수업 중(녹음/필기/시간표상 수업시간)이면 나중으로 미룬다
        // (Wi-Fi 조건은 WorkManager 제약으로 이미 보장됨)
        AiPolicy.blockReason(applicationContext, checkNetwork = false, via = via)?.let { reason ->
            if (kind == AiScheduler.KIND_LECTURE) db.sessions().setAiStatus(sessionId, AiStatus.QUEUED, reason)
            val delay = if (!AiPolicy.configured(settings, via)) 60L else AiPolicy.deferMinutes(applicationContext)
            AiScheduler.defer(applicationContext, inputData, delay)
            return Result.success()
        }

        fg(if (Via.connector(via) != null) "노트를 스터디노트 서버에 올리는 중…" else "수업 내용을 AI로 정리하는 중…")

        return try {
            when (kind) {
                AiScheduler.KIND_MORE_QUIZ -> moreQuiz(sessionId, via)
                else -> lecture(sessionId, via)
            }
            Result.success()
        } catch (e: AiHttpException) {
            // GPT·Gemini API: 429/5xx 는 잠시 뒤 다시, 나머지(키 오류 등)는 실패로 알린다
            if (e.temporary) retryOrFail(sessionId, kind, "${e.message}, 잠시 후 재시도합니다") else fail(sessionId, kind, e.message ?: "AI 오류")
        } catch (e: UnauthorizedException) {
            fail(sessionId, kind, "API 키가 올바르지 않습니다. 설정을 확인하세요.")
        } catch (e: PermissionDeniedException) {
            fail(sessionId, kind, "API 사용 권한이 없습니다: ${e.message}")
        } catch (e: BadRequestException) {
            fail(sessionId, kind, "요청 오류: ${e.message}")
        } catch (e: ServerException) {
            if (e.status >= 500 || e.status == 429) retryOrFail(sessionId, kind, "스터디노트 서버 오류(${e.status}), 잠시 후 다시 올립니다")
            else fail(sessionId, kind, e.message ?: "서버 오류")
        } catch (e: java.io.IOException) {
            retryOrFail(sessionId, kind, "네트워크 오류, Wi-Fi 연결 시 다시 올립니다")
        } catch (e: AiRefusedException) {
            fail(sessionId, kind, e.message ?: "거절됨")
        } catch (e: AnthropicServiceException) {
            // 429/5xx 등 일시적 오류 → 재시도
            retryOrFail(sessionId, kind, "AI 서버 오류(${e.statusCode()}), 잠시 후 재시도합니다")
        } catch (e: AnthropicIoException) {
            retryOrFail(sessionId, kind, "네트워크 오류, Wi-Fi 연결 시 재시도합니다")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e   // 사용자가 다시 요청해 작업이 교체된 경우
        } catch (e: Exception) {
            fail(sessionId, kind, e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun retryOrFail(sessionId: Long, kind: String, msg: String): Result =
        if (runAttemptCount < 5) {
            if (kind == AiScheduler.KIND_LECTURE) db.sessions().setAiStatus(sessionId, AiStatus.QUEUED, msg)
            Result.retry()
        } else fail(sessionId, kind, msg)

    private suspend fun fail(sessionId: Long, kind: String, msg: String): Result {
        if (kind == AiScheduler.KIND_LECTURE) db.sessions().setAiStatus(sessionId, AiStatus.ERROR, msg)
        return Result.failure()
    }

    private suspend fun lecture(sessionId: Long, via: String) {
        val session = db.sessions().get(sessionId) ?: return
        db.sessions().setAiStatus(sessionId, AiStatus.PROCESSING)

        // 1) 전사
        fg("녹음을 텍스트로 변환하는 중…")
        val transcript = transcriptFor(sessionId)

        // 2) 입력 구성
        fg("AI에게 보낼 자료를 준비하는 중…")
        val inputs = mutableListOf<LectureInput>()
        inputs += LectureInput.Text(
            "과목: ${session.subject}\n날짜: ${LocalDate.ofEpochDay(session.dateEpochDay)}\n수업 제목(학생 입력): ${session.title}"
        )
        val pages = db.pages().forSession(sessionId)
        val bookRefs = db.ebooks().refs(sessionId)
        val bookTitles = bookRefs.map { it.ebookId }.distinct().mapNotNull { id -> db.ebooks().get(id)?.let { id to it.title } }.toMap()
        var imageCount = 0
        withContext(Dispatchers.Default) {
            pages.forEachIndexed { i, p ->
                val strokes = InkCodec.decode(p.strokesJson)
                val typed = p.typedText.trim()
                if ((strokes.isEmpty() && typed.isEmpty()) || imageCount >= MAX_IMAGES) return@forEachIndexed
                val range = if (p.firstAudioMs != null && p.lastAudioMs != null)
                    "녹음 ${Transcriber.mmss(p.firstAudioMs)}~${Transcriber.mmss(p.lastAudioMs)} 구간에 작성"
                else "녹음 없이 작성"
                inputs += LectureInput.Text(buildString {
                    append("[필기 ${i + 1}페이지] $range")
                    describeBookRefs(bookRefs.filter { it.pageId == p.id }, bookTitles).takeIf { it.isNotEmpty() }?.let {
                        append("\n이 페이지를 쓰는 동안 펼쳐 보던 교재 위치: ${it.joinToString(" / ")}")
                    }
                    if (typed.isNotEmpty()) {
                        append("\n이 페이지에 키보드로 입력한 텍스트(정확한 원문):\n<typed>\n$typed\n</typed>")
                        if (strokes.isNotEmpty()) append("\n아래 이미지는 이 텍스트 위에 학생이 펜으로 첨삭·메모한 모습입니다. 밑줄·동그라미·화살표·추가 메모 등 펜 첨삭이 가리키는 부분을 강조점으로 반영하세요.")
                    }
                })
                inputs += LectureInput.Image(
                    InkRenderer.renderPage(strokes, p.width, p.height, ClaudeService.MAX_IMAGE_EDGE, typedText = p.typedText), png = true
                )
                imageCount++
            }
            db.media().photos(sessionId).forEachIndexed { i, ph ->
                if (imageCount >= MAX_IMAGES) return@forEachIndexed
                val bmp = loadScaled(File(ph.path), ClaudeService.MAX_IMAGE_EDGE) ?: return@forEachIndexed
                val at = ph.audioMs?.let { "녹음 ${Transcriber.mmss(it)} 시점 촬영" } ?: "촬영"
                val onPage = pages.indexOfFirst { it.id == ph.pageId }.takeIf { it >= 0 }?.let { " · 필기 ${it + 1}페이지를 쓰던 중" } ?: ""
                inputs += LectureInput.Text("[칠판 사진 ${i + 1}] $at$onPage")
                inputs += LectureInput.Image(bmp, png = false)
                imageCount++
            }
            // 이 수업 중 교재에 한 표기 (필기·사진 다음 순서, 남은 이미지 수 안에서)
            val book = EbookMarkInputs.build(applicationContext, sessionId, minOf(MAX_BOOK_IMAGES, MAX_IMAGES - imageCount))
            inputs += book.inputs
            imageCount += book.images
        }
        inputs += LectureInput.Text(
            if (transcript.isNotBlank()) "<transcript>\n$transcript\n</transcript>"
            else "(이 수업은 녹음 전사본이 없습니다. 필기와 칠판 사진만으로 정리하세요.)"
        )
        if (imageCount == 0 && transcript.isBlank()) {
            throw IllegalStateException("정리할 필기, 사진, 교재 표기, 녹음이 없습니다.")
        }

        // 3-a) 커넥터 방식: 서버에 올리고 그 AI 의 정리를 기다린다 (요청은 화면의 "○○ 에 요청 보내기")
        Via.connector(via)?.let { k ->
            settings.provider = k
            fg("노트를 스터디노트 서버에 올리는 중…")
            val note = StudyServer(settings).uploadNote(
                sessionId, session.subject, session.title, LocalDate.ofEpochDay(session.dateEpochDay).toString(), inputs,
            )
            if (note.optString("status") == "done" && note.optInt("version") <= settings.syncedVersion(sessionId)) {
                // 같은 내용을 다시 올렸고 정리도 이미 받았다
                db.sessions().setAiStatus(sessionId, AiStatus.DONE)
            } else {
                db.sessions().setAiStatus(sessionId, AiStatus.WAITING, null)   // 안내 문구는 화면이 설정(커넥터 로그인 계정)에 맞춰 만든다
                ServerSyncWorker.syncNow(applicationContext)
            }
            return
        }

        // 3-b) API 키 방식: 고른 AI 호출 후 저장
        val p = Via.api(via) ?: throw IllegalStateException("정리할 AI 를 고르세요 (설정)")
        fg("${AiProviders.api(p)?.name ?: "AI"}가 수업을 정리하는 중…")
        val json = withContext(Dispatchers.IO) { AiClients.of(settings, p).summarizeLecture(inputs) }
        LectureResults.apply(applicationContext, sessionId, json, transcript, settings.apiLabel(p))
    }

    private suspend fun moreQuiz(sessionId: Long, via: String) {
        if (Via.connector(via) != null) {
            // AI 가 list_notes 에서 요청을 보고 add_quiz 로 문제를 더하면 ServerSyncWorker 가 가져온다
            val count = inputData.getInt("count", 5)
            StudyServer(settings).requestMoreQuiz(sessionId, count, inputData.getString("difficulty") ?: "보통")
            return
        }
        val result = db.study().result(sessionId) ?: throw IllegalStateException("먼저 수업 정리를 완료하세요.")
        val existing = db.study().questions(sessionId).map { it.question }
        val count = inputData.getInt("count", 5)
        val difficulty = inputData.getString("difficulty") ?: "보통"
        val p = Via.api(via) ?: throw IllegalStateException("문제를 만들 AI 를 고르세요 (설정)")
        val json = withContext(Dispatchers.IO) {
            AiClients.of(settings, p).moreQuiz(result.resultJson, existing, count, difficulty)
        }
        db.study().insertQuestions(LectureResults.parseQuiz(sessionId, JSONObject(json).optJSONArray("quiz")))
    }

    /** 녹음 전체 전사 (캐시 파일이 있으면 재사용) */
    private suspend fun transcriptFor(sessionId: Long): String {
        val cache = File(applicationContext.filesDir, "transcripts/s$sessionId.txt")
        val recs = db.media().recordings(sessionId)
        if (recs.isEmpty()) return ""
        val key = recs.joinToString(",") { "${it.id}:${it.durationMs}" }
        if (cache.exists()) {
            val lines = cache.readText()
            if (lines.startsWith("#$key\n")) return lines.substringAfter('\n')
        }
        val t = Transcriber(applicationContext)
        if (!t.isSupported()) return ""
        val segments = recs.flatMap { r ->
            val f = File(r.path)
            if (f.exists()) t.transcribe(f, r.offsetMs) else emptyList()
        }
        val text = Transcriber.format(segments)
        cache.parentFile?.mkdirs()
        cache.writeText("#$key\n$text")
        return text
    }

    private fun loadScaled(f: File, maxEdge: Int): Bitmap? {
        if (!f.exists()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, opts)
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = maxEdge.toFloat() / maxOf(bmp.width, bmp.height)
        return if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
        else bmp
    }

    private suspend fun fg(text: String) { runCatching { setForeground(foregroundInfo(text)) } }

    private fun foregroundInfo(text: String): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("ai", "AI 정리", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(applicationContext, "ai")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("스터디노트 AI 정리")
            .setContentText(text)
            .setOngoing(true)
            .setProgress(0, 0, true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(2002, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(2002, n)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo("AI 정리 준비 중…")

    companion object {
        private const val MAX_IMAGES = 90
        private const val MAX_BOOK_IMAGES = 30
    }
}

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else List(length()) { getJSONObject(it) }

fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else List(length()) { optString(it) }
