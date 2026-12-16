package com.studynote.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.RandomAccessFile
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * 16kHz / mono / 16bit PCM WAV 로 녹음한다.
 * 음성 인식(전사)에 바로 넣을 수 있는 포맷이라 나중에 Wi-Fi 상태에서 변환 없이 처리 가능.
 * (용량: 약 1.9MB/분, 50분 수업 ≈ 96MB)
 */
class WavRecorder(private val file: File) {
    @Volatile private var running = false
    @Volatile var paused = false
    @Volatile var level = 0f            // 0..1, UI 레벨 미터용
        private set
    @Volatile private var dataBytes = 0L
    private var worker: Thread? = null
    private var record: AudioRecord? = null

    val elapsedMs: Long get() = dataBytes * 1000 / BYTES_PER_SEC

    @SuppressLint("MissingPermission")
    fun start() {
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val bufSize = maxOf(minBuf, SAMPLE_RATE) // 0.5초 버퍼
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, // 강의 음성에 적합 (AGC/노이즈 처리 최소)
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize
        )
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "마이크를 열 수 없습니다" }
        record = rec
        file.parentFile?.mkdirs()
        val raf = RandomAccessFile(file, "rw").apply { setLength(0); write(ByteArray(44)) }
        running = true
        rec.startRecording()
        worker = thread(name = "wav-recorder") {
            val buf = ShortArray(bufSize / 2)
            val bytes = ByteArray(buf.size * 2)
            try {
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    if (paused) { level = 0f; continue }
                    var peak = 0
                    for (i in 0 until n) {
                        val v = buf[i].toInt()
                        bytes[i * 2] = (v and 0xFF).toByte()
                        bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
                        peak = maxOf(peak, abs(v))
                    }
                    level = peak / 32768f
                    raf.write(bytes, 0, n * 2)
                    dataBytes += n * 2
                }
            } finally {
                writeHeader(raf, dataBytes)
                raf.close()
            }
        }
    }

    /** 녹음 종료. 녹음된 길이(ms) 반환 */
    fun stop(): Long {
        running = false
        runCatching { record?.stop() }
        worker?.join(3000)
        record?.release()
        record = null
        return elapsedMs
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val BYTES_PER_SEC = SAMPLE_RATE * 2L

        fun writeHeader(raf: RandomAccessFile, dataLen: Long) {
            fun le32(v: Long) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
            fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
            raf.seek(0)
            raf.write("RIFF".toByteArray()); raf.write(le32(36 + dataLen))
            raf.write("WAVE".toByteArray()); raf.write("fmt ".toByteArray())
            raf.write(le32(16)); raf.write(le16(1)); raf.write(le16(1))
            raf.write(le32(SAMPLE_RATE.toLong())); raf.write(le32(BYTES_PER_SEC))
            raf.write(le16(2)); raf.write(le16(16))
            raf.write("data".toByteArray()); raf.write(le32(dataLen))
        }
    }
}
