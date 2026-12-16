package com.studynote.app.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.studynote.app.MainActivity
import com.studynote.app.R
import com.studynote.app.StudyApp
import com.studynote.app.data.AppDatabase
import com.studynote.app.data.Recording
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

data class RecState(
    val sessionId: Long = -1,
    val recording: Boolean = false,
    val paused: Boolean = false,
    /** 이번 녹음이 수업 타임라인에서 시작되는 위치 */
    val offsetMs: Long = 0,
)

/** UI ↔ 녹음 서비스 연결용 싱글턴 */
object RecordingController {
    private val _state = MutableStateFlow(RecState())
    val state: StateFlow<RecState> = _state

    @Volatile internal var recorder: WavRecorder? = null

    val isRecording get() = _state.value.recording

    /** 수업 타임라인 기준 현재 녹음 위치(ms). 녹음 중이 아니면 -1 */
    fun timelineMs(sessionId: Long): Long {
        val s = _state.value
        val r = recorder ?: return -1
        return if (s.recording && s.sessionId == sessionId) s.offsetMs + r.elapsedMs else -1
    }

    fun level(): Float = recorder?.level ?: 0f

    internal fun set(s: RecState) { _state.value = s }

    fun start(ctx: Context, sessionId: Long, offsetMs: Long) {
        val i = Intent(ctx, RecordingService::class.java)
            .setAction(RecordingService.ACTION_START)
            .putExtra("sessionId", sessionId).putExtra("offsetMs", offsetMs)
        ContextCompat.startForegroundService(ctx, i)
    }

    fun togglePause() {
        val r = recorder ?: return
        r.paused = !r.paused
        _state.value = _state.value.copy(paused = r.paused)
    }

    fun stop(ctx: Context) {
        if (!isRecording) return
        ctx.startService(Intent(ctx, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
    }
}

class RecordingService : Service() {
    private var file: File? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent.getLongExtra("sessionId", -1), intent.getLongExtra("offsetMs", 0))
            ACTION_STOP -> stopRecording()
        }
        return START_NOT_STICKY
    }

    private fun start(sessionId: Long, offsetMs: Long) {
        if (RecordingController.isRecording) return
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
        )
        val f = File(filesDir, "audio/s${sessionId}_${System.currentTimeMillis()}.wav")
        val rec = WavRecorder(f)
        try {
            rec.start()
        } catch (t: Throwable) {
            stopSelf(); return
        }
        file = f
        RecordingController.recorder = rec
        RecordingController.set(RecState(sessionId, recording = true, paused = false, offsetMs = offsetMs))
    }

    private fun stopRecording() {
        val rec = RecordingController.recorder
        val st = RecordingController.state.value
        val f = file
        if (rec != null && f != null) {
            val duration = rec.stop()
            if (duration > 500) {
                StudyApp.appScope.launch(Dispatchers.IO) {
                    AppDatabase.get(applicationContext).media().insertRecording(
                        Recording(sessionId = st.sessionId, path = f.absolutePath, offsetMs = st.offsetMs, durationMs = duration)
                    )
                }
            } else f.delete()
        }
        RecordingController.recorder = null
        RecordingController.set(RecState())
        file = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (RecordingController.isRecording) stopRecording()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "수업 녹음", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("수업 녹음 중")
            .setContentText("스터디노트가 수업을 녹음하고 있습니다")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        private const val CHANNEL = "recording"
        private const val NOTIF_ID = 1001
    }
}
