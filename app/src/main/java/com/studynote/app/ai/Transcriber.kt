package com.studynote.app.ai

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import kotlin.concurrent.thread
import kotlin.coroutines.resume

/** 전사 결과 한 구간: 수업 타임라인 기준 시작 시점(ms) + 텍스트 */
data class TranscriptSegment(val startMs: Long, val text: String)

/**
 * 녹음 파일(WAV)을 안드로이드 음성인식기로 텍스트로 바꾼다.
 * Android 13(API 33)+ 의 "오디오 파일 입력(EXTRA_AUDIO_SOURCE) + 분할 세션" 기능을 사용하며,
 * 가능하면 기기 내(on-device) 인식기를 써서 데이터 사용 없이 처리한다.
 * (갤럭시 탭: 설정 > 일반 > 음성 인식 > 한국어 오프라인 언어팩 설치 권장)
 */
class Transcriber(private val context: Context) {

    fun isSupported(): Boolean =
        Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isRecognitionAvailable(context)

    suspend fun transcribe(wav: File, offsetMs: Long, language: String = "ko-KR"): List<TranscriptSegment> {
        if (Build.VERSION.SDK_INT < 33) return emptyList()
        // 인식기가 응답하지 않는 경우를 대비한 제한 시간: 녹음 길이 x1.5 + 2분
        val audioMs = (wav.length() - 44).coerceAtLeast(0) * 1000 / (16000 * 2)
        val limit = audioMs * 3 / 2 + 120_000
        val preferOnDevice = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        val first = withTimeoutOrNull(limit) {
            withContext(Dispatchers.Main) { transcribe33(wav, offsetMs, language, onDevice = preferOnDevice) }
        }.orEmpty()
        if (first.isNotEmpty() || !preferOnDevice) return first
        // 기기 내 인식기가 파일 입력을 지원하지 않으면 기본 인식기로 재시도
        return withTimeoutOrNull(limit) {
            withContext(Dispatchers.Main) { transcribe33(wav, offsetMs, language, onDevice = false) }
        }.orEmpty()
    }

    @androidx.annotation.RequiresApi(33)
    private suspend fun transcribe33(wav: File, offsetMs: Long, language: String, onDevice: Boolean): List<TranscriptSegment> =
        suspendCancellableCoroutine { cont ->
            val recognizer = if (onDevice)
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else SpeechRecognizer.createSpeechRecognizer(context)

            val pipe = ParcelFileDescriptor.createPipe()
            val readSide = pipe[0]
            val writeSide = pipe[1]
            val segments = mutableListOf<TranscriptSegment>()
            val bytesFed = java.util.concurrent.atomic.AtomicLong(0)
            var segmentStart = 0L
            var finished = false

            fun finish() {
                if (finished) return
                finished = true
                runCatching { recognizer.destroy() }
                runCatching { readSide.close() }
                if (cont.isActive) cont.resume(segments.toList())
            }

            // 파이프에 PCM 데이터를 흘려 넣는 스레드 (WAV 헤더 44바이트 제외)
            thread(name = "stt-feeder") {
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(writeSide).use { out ->
                        FileInputStream(wav).use { input ->
                            input.skip(44)
                            val buf = ByteArray(8192)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                bytesFed.addAndGet(n.toLong())
                            }
                        }
                    }
                } catch (_: Exception) { /* 인식기가 먼저 종료한 경우 */ }
            }

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onSegmentResults(segmentResults: Bundle) {
                    val text = segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    // 파이프 버퍼(~64KB ≈ 2초)만큼 앞서 있으므로 보정
                    val nowMs = ((bytesFed.get() - 65536).coerceAtLeast(0) * 1000 / (16000 * 2))
                    if (text.isNotEmpty()) segments += TranscriptSegment(offsetMs + segmentStart, text)
                    segmentStart = nowMs
                }
                override fun onEndOfSegmentedSession() = finish()
                override fun onResults(results: Bundle) {
                    results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        ?.takeIf { it.isNotBlank() }?.let { segments += TranscriptSegment(offsetMs + segmentStart, it) }
                    finish()
                }
                override fun onError(error: Int) {
                    // 음성 없음/타임아웃 계열은 지금까지 결과로 마무리
                    finish()
                }
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readSide)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            }
            cont.invokeOnCancellation {
                // 타임아웃 등으로 취소되면 인식기 정리 (메인 스레드에서)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    runCatching { recognizer.destroy() }
                    runCatching { readSide.close() }
                }
            }
            recognizer.startListening(intent)
        }

    companion object {
        fun format(segments: List<TranscriptSegment>): String =
            segments.joinToString("\n") { "[${mmss(it.startMs)}] ${it.text}" }

        fun mmss(ms: Long): String {
            val s = ms / 1000
            return "%02d:%02d".format(s / 60, s % 60)
        }
    }
}
