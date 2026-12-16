package com.studynote.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

class StudyApp : Application() {
    companion object {
        /** 화면 수명과 무관하게 끝까지 실행돼야 하는 저장 작업용 */
        val appScope = CoroutineScope(SupervisorJob())
    }
}
