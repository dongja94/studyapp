package com.studynote.app.ai

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.studynote.app.data.AppDatabase
import com.studynote.app.settings.AppSettings

/**
 * 커넥터 방식: 스터디노트 서버에서 AI(Claude·ChatGPT·Gemini)가 커넥터로 저장한 정리를 가져온다.
 * 언제: 서버의 푸시(FCM, PushService)를 받았을 때, 화면의 갱신 버튼, 로그인·노트를 올린 직후, 수업 상세를 열 때.
 * (주기적으로 묻지 않는다: 푸시가 안 오면 갱신 버튼으로)
 * 판 번호(version)가 앱이 가진 것보다 새로우면 받아서 정리·복습 카드·문제를 바꾼다.
 * (가져오기는 AI 처리가 아니라 작은 내려받기라서 Wi-Fi 가 아니어도 한다)
 */
class ServerSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val settings = AppSettings(applicationContext)
        if (!settings.serverLoggedIn) return Result.success()
        return try {
            sync(applicationContext)
            Result.success()
        } catch (e: ServerException) {
            if (e.status >= 500) Result.retry() else Result.success()
        } catch (e: java.io.IOException) {
            Result.retry()
        }
    }

    companion object {
        /** 새 정리를 받은 수업 수 */
        suspend fun sync(ctx: Context): Int {
            val settings = AppSettings(ctx)
            val server = StudyServer(settings)
            val db = AppDatabase.get(ctx)
            var got = 0
            val titles = mutableListOf<String>()
            for (n in server.notes()) {
                val sid = server.sessionIdOf(n.optString("clientId")) ?: continue
                if (db.sessions().get(sid) == null) continue
                val version = n.optInt("version")
                if (n.optBoolean("hasSummary") && version > settings.syncedVersion(sid)) {
                    val full = server.note(n.optString("clientId"))
                    val summary = full.optJSONObject("summary") ?: continue
                    LectureResults.apply(
                        ctx, sid, summary.toString(), LectureResults.cachedTranscript(ctx, sid),
                        "커넥터 (${full.optString("summarizedBy").ifBlank { "AI" }})",
                    )
                    settings.setSyncedVersion(sid, version)
                    got++
                    db.sessions().get(sid)?.let { titles += "${it.subject} · ${it.title}" }
                }
            }
            if (got > 0) SummaryNotifier.show(ctx, titles)
            return got
        }

        /** 정리를 기다릴 때 안내: 어느 계정의 어느 AI 에 요청하면 되는지 */
        fun waitingMessage(s: AppSettings): String {
            val ai = AiProviders.connector(s.provider)?.name ?: "AI"
            return if (s.connectorManagers.isNotEmpty()) "${s.connectorManagers.joinToString(" 또는 ")} 계정으로 연결한 $ai 에 정리를 요청하세요"
            else "$ai 에 정리를 요청하세요 (요청 보내기)"
        }

        private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** 예전 버전이 걸어 둔 15분 주기 확인을 지운다 (이제 푸시로 갱신) */
        fun cancelLegacyPeriodic(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork("server-sync")
        }

        /** 지금 한 번 확인 */
        fun syncNow(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<ServerSyncWorker>().setConstraints(constraints()).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("server-sync-now", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
