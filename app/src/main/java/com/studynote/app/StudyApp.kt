package com.studynote.app

import android.app.Application
import com.studynote.app.ai.PushRegistrar
import com.studynote.app.ai.ServerSyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

class StudyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // AI 커넥터가 저장한 정리는 푸시로 알려 온다 (예전의 15분 주기 확인은 지운다)
        ServerSyncWorker.cancelLegacyPeriodic(this)
        // AI 가 커넥터로 정리를 저장하면 서버가 푸시로 알린다 (google-services.json 이 있을 때)
        PushRegistrar.register(this)
    }

    companion object {
        /** 화면 수명과 무관하게 끝까지 실행돼야 하는 저장 작업용 */
        val appScope = CoroutineScope(SupervisorJob())
    }
}
