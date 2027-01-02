package com.studynote.app.ai

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.studynote.app.StudyApp
import com.studynote.app.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * 앱 푸시(FCM) 수신. AI 가 커넥터(MCP)로 정리(type=summary)나 문제(type=quiz)를 저장하면 서버(server/push.js)가 보낸다.
 * 받으면 바로 서버에서 가져오고, 앱이 화면에 없으면 ServerSyncWorker 가 알림을 띄운다.
 */
class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = PushRegistrar.register(applicationContext, token)

    override fun onMessageReceived(message: RemoteMessage) {
        Log.d("PushService", "push ${message.data["type"]} ${message.data["note"]}")
        if (!AppSettings(applicationContext).serverLoggedIn) return
        ServerSyncWorker.syncNow(applicationContext)
    }
}

/**
 * FCM 기기 토큰을 스터디노트 서버에 등록한다. 서버는 토큰을 로그인 세션에 묶어 두므로 로그아웃하면 서버에서 함께 지워진다.
 * google-services.json 없이 빌드하면 Firebase 가 초기화되지 않아 아무것도 하지 않는다.
 */
object PushRegistrar {
    fun available(ctx: Context) = FirebaseApp.getApps(ctx).isNotEmpty()

    /** 로그인·앱 시작·토큰 갱신 때 부른다. 같은 (로그인, 토큰) 이면 다시 보내지 않는다 */
    fun register(ctx: Context, newToken: String? = null) {
        val app = ctx.applicationContext
        if (!available(app)) return
        StudyApp.appScope.launch(Dispatchers.IO) {
            runCatching {
                val settings = AppSettings(app)
                if (!settings.serverLoggedIn) return@launch
                val token = newToken ?: FirebaseMessaging.getInstance().token.await()
                val key = "${settings.serverToken.hashCode()}:$token"
                if (settings.pushRegistered == key) return@launch
                StudyServer(settings).registerPush(token)
                settings.pushRegistered = key
            }.onFailure { Log.w("PushRegistrar", "푸시 토큰 등록 실패: ${it.message}") }
        }
    }

    /** 로그아웃 전에: 이 기기 토큰을 서버에서 지운다 (세션을 지우면 서버도 함께 지우지만 먼저 알린다) */
    suspend fun unregister(ctx: Context) {
        val app = ctx.applicationContext
        if (!available(app)) return
        runCatching {
            StudyServer(AppSettings(app)).unregisterPush(FirebaseMessaging.getInstance().token.await())
        }
        AppSettings(app).pushRegistered = ""
    }
}
