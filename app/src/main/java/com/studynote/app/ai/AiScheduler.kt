package com.studynote.app.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.studynote.app.audio.RecordingController
import com.studynote.app.data.AiStatus
import com.studynote.app.data.AppDatabase
import com.studynote.app.data.TimetableSlot
import com.studynote.app.settings.AppSettings
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/** 지금 필기 화면이 열려 있는 수업 (수업 중 판단용) */
object ActiveClass {
    @Volatile var openNoteSessionId: Long? = null
}

object Timetable {
    fun minuteOfDay(now: LocalDateTime = LocalDateTime.now()) = now.hour * 60 + now.minute

    /** 지금 진행 중인 시간표 칸 */
    fun currentSlot(slots: List<TimetableSlot>, now: LocalDateTime = LocalDateTime.now()): TimetableSlot? {
        val dow = now.dayOfWeek.value
        val m = minuteOfDay(now)
        return slots.firstOrNull { it.dayOfWeek == dow && m >= it.startMinute && m < it.endMinute }
    }

    /** 오늘 다음 수업 */
    fun nextSlot(slots: List<TimetableSlot>, now: LocalDateTime = LocalDateTime.now()): TimetableSlot? {
        val dow = now.dayOfWeek.value
        val m = minuteOfDay(now)
        return slots.filter { it.dayOfWeek == dow && it.startMinute > m }.minByOrNull { it.startMinute }
    }

    fun hhmm(minute: Int) = "%02d:%02d".format(minute / 60, minute % 60)
    val DAY_NAMES = listOf("월", "화", "수", "목", "금", "토", "일")
}

/**
 * AI 사용 정책: 수업 중에는 AI 를 쓰지 않고, Wi-Fi(비종량제 네트워크)에서만 처리한다.
 */
object AiPolicy {
    fun isOnWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** 고른 AI(via)에 필요한 설정이 되어 있는지 (그 회사 API 키, 또는 커넥터면 서버 로그인) */
    fun configured(settings: AppSettings, via: String = settings.summaryVia) =
        if (Via.connector(via) != null) settings.serverLoggedIn
        else Via.api(via)?.let { settings.apiKeyOf(it).isNotBlank() } ?: false

    /** AI 처리를 지금 할 수 없는 이유. null 이면 가능 */
    suspend fun blockReason(ctx: Context, checkNetwork: Boolean = true, via: String? = null): String? {
        val settings = AppSettings(ctx)
        val v = via ?: settings.summaryVia
        if (!configured(settings, v)) {
            return if (Via.connector(v) != null) "설정에서 스터디노트 서버에 로그인하세요 (AI 커넥터 방식)"
            else "설정에서 ${Via.api(v)?.let { AiProviders.api(it)?.name } ?: "AI"} API 키를 입력하세요"
        }
        if (RecordingController.isRecording) return "녹음 중에는 AI 처리를 하지 않습니다"
        if (ActiveClass.openNoteSessionId != null) return "필기 중에는 AI 처리를 하지 않습니다"
        if (settings.blockAiDuringClass) {
            val slot = Timetable.currentSlot(AppDatabase.get(ctx).timetable().all())
            if (slot != null) return "수업 시간입니다 (${slot.subject}, ${Timetable.hhmm(slot.endMinute)} 종료 후 처리)"
        }
        if (checkNetwork && !isOnWifi(ctx)) return "Wi-Fi 연결 시 자동으로 처리됩니다"
        return null
    }

    /** 수업 중이라 미룰 때 다시 시도할 때까지의 시간(분): 시간표상 수업이 끝나는 시각 + 2분, 그 외 10분 */
    suspend fun deferMinutes(ctx: Context): Long {
        val slot = Timetable.currentSlot(AppDatabase.get(ctx).timetable().all())
        return if (slot != null && AppSettings(ctx).blockAiDuringClass) {
            (slot.endMinute - Timetable.minuteOfDay() + 2).toLong().coerceAtLeast(1)
        } else 10
    }
}

object AiScheduler {
    const val KIND_LECTURE = "lecture"
    const val KIND_MORE_QUIZ = "more_quiz"

    private fun constraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)   // Wi-Fi 에서만
        .setRequiresBatteryNotLow(true)
        .build()

    /** 수업 정리 예약. 조건(Wi-Fi, 수업 끝남)이 맞으면 WorkManager 가 자동 실행 */
    /** [via]: "api:<p>" | "ai:<k>". 없으면 설정의 자동 정리 AI */
    suspend fun enqueueLecture(ctx: Context, sessionId: Long, via: String? = null) {
        AppDatabase.get(ctx).sessions().setAiStatus(sessionId, AiStatus.QUEUED)
        AppSettings(ctx).let { it.setSessionVia(sessionId, via ?: it.summaryVia) }
        val req = OneTimeWorkRequestBuilder<AiWorker>()
            .setConstraints(constraints())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .setInputData(workDataOf("kind" to KIND_LECTURE, "sessionId" to sessionId, "via" to via))
            .addTag("ai")
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("ai-lecture-$sessionId", ExistingWorkPolicy.REPLACE, req)
    }

    fun enqueueMoreQuiz(ctx: Context, sessionId: Long, count: Int, difficulty: String, via: String? = null) {
        val req = OneTimeWorkRequestBuilder<AiWorker>()
            .setConstraints(constraints())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .setInputData(
                workDataOf("kind" to KIND_MORE_QUIZ, "sessionId" to sessionId, "count" to count, "difficulty" to difficulty, "via" to via)
            )
            .addTag("ai")
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("ai-quiz-$sessionId", ExistingWorkPolicy.KEEP, req)
    }

    /**
     * 수업 중이라 실행하지 못한 작업을 [delayMinutes] 뒤로 다시 예약.
     * 지금 실행 중인 작업 뒤에 이어 붙이므로(APPEND_OR_REPLACE) 현재 작업이 끝난 다음에 대기가 시작된다.
     */
    fun defer(ctx: Context, input: androidx.work.Data, delayMinutes: Long) {
        val kind = input.getString("kind") ?: KIND_LECTURE
        val sessionId = input.getLong("sessionId", -1)
        val req = OneTimeWorkRequestBuilder<AiWorker>()
            .setConstraints(constraints())
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .setInputData(input)
            .addTag("ai")
            .build()
        val name = if (kind == KIND_MORE_QUIZ) "ai-quiz-$sessionId" else "ai-lecture-$sessionId"
        WorkManager.getInstance(ctx).enqueueUniqueWork(name, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }
}
