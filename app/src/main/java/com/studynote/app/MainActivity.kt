package com.studynote.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.studynote.app.ai.SummaryNotifier
import com.studynote.app.ui.StudyNoteApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { StudyNoteApp() }
    }

    override fun onPause() {
        super.onPause()
        SummaryNotifier.foreground = false
    }

    /** 앱이 화면에 있으면 'AI 정리 도착' 알림은 띄우지 않는다 (화면이 바로 바뀜). 갱신은 푸시와 갱신 버튼으로 */
    override fun onResume() {
        super.onResume()
        SummaryNotifier.foreground = true
    }
}
