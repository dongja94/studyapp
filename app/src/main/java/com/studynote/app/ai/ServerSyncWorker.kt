package com.studynote.app.ai

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.studynote.app.data.AppDatabase
import com.studynote.app.settings.AppSettings
import java.util.concurrent.TimeUnit

/**
 * Claude 커넥터 방식: 스터디노트 서버에서 Claude 가 저장한 정리를 가져온다.
 * 판 번호(version)가 앱이 가진 것보다 새로우면 받아서 정리·복습 카드·문제를 바꾼다.
 * (가져오기는 AI 처리가 아니라 작은 내려받기라서 Wi-Fi 가 아니어도 한다)
 */
class ServerSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val settings = AppSettings(applicationContext)
        if (!settings.connectorMode || !settings.serverLoggedIn) return Result.success()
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
            for (n in server.notes()) {
                val sid = server.sessionIdOf(n.optString("clientId")) ?: continue
                if (db.sessions().get(sid) == null) continue
                val version = n.optInt("version")
                if (n.optBoolean("hasSummary") && version > settings.syncedVersion(sid)) {
                    val full = server.note(n.optString("clientId"))
                    val summary = full.optJSONObject("summary") ?: continue
                    LectureResults.apply(
                        ctx, sid, summary.toString(), LectureResults.cachedTranscript(ctx, sid),
                        "Claude 커넥터 (${full.optString("summarizedBy").ifBlank { "Claude" }})",
                    )
                    settings.setSyncedVersion(sid, version)
                    got++
                }
            }
            return got
        }

        /**
         * Claude 에 보낼 요청 문구. 커넥터 로그인 계정(관리 계정)을 정했으면 내 ID 를 넣어
         * 그 계정의 Claude 가 MCP 도구에 user=내 ID 를 넘겨 내 노트를 찾게 한다.
         */
        fun requestText(s: AppSettings): String = requestText(s.connectorManager, s.serverUsername)

        fun requestText(manager: String, myId: String): String =
            if (manager.isNotBlank() && myId.isNotBlank())
                "스터디노트 커넥터에서 사용자 ID '$myId' 의 정리를 기다리는 노트를 모두 정리해 줘."
            else "스터디노트에서 대기 중인 노트 정리해 줘"

        fun waitingMessage(s: AppSettings): String =
            if (s.connectorManager.isNotBlank()) "${s.connectorManager} 계정의 Claude 에서 \"${requestText(s)}\" 라고 요청하세요"
            else "Claude 에서 \"${requestText(s)}\" 라고 요청하세요"

        private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** 15분마다 확인 (커넥터 방식으로 로그인했을 때) */
        fun schedulePeriodic(ctx: Context) {
            val s = AppSettings(ctx)
            val wm = WorkManager.getInstance(ctx)
            if (!s.connectorMode || !s.serverLoggedIn) { wm.cancelUniqueWork("server-sync"); return }
            val req = PeriodicWorkRequestBuilder<ServerSyncWorker>(15, TimeUnit.MINUTES).setConstraints(constraints()).build()
            wm.enqueueUniquePeriodicWork("server-sync", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        /** 지금 한 번 확인 */
        fun syncNow(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<ServerSyncWorker>().setConstraints(constraints()).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("server-sync-now", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
