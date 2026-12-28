package com.studynote.app

import android.app.Application
import com.studynote.app.ai.ServerSyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

class StudyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Claude 커넥터 방식이면 서버의 정리를 주기적으로 가져온다
        ServerSyncWorker.schedulePeriodic(this)
    }

    companion object {
        /** 화면 수명과 무관하게 끝까지 실행돼야 하는 저장 작업용 */
        val appScope = CoroutineScope(SupervisorJob())
    }
}
