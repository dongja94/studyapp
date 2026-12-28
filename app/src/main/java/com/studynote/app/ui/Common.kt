package com.studynote.app.ui

import android.media.MediaPlayer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.studynote.app.data.AiStatus
import com.studynote.app.data.Recording

fun aiStatusLabel(status: String): String = when (status) {
    AiStatus.QUEUED -> "AI 대기"
    AiStatus.PROCESSING -> "AI 정리 중"
    AiStatus.DONE -> "AI 정리됨"
    AiStatus.ERROR -> "AI 오류"
    AiStatus.WAITING -> "Claude 정리 대기"
    else -> "정리 전"
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

/** **굵게** 만 처리하는 인라인 마크다운 */
private fun inline(text: String): AnnotatedString = buildAnnotatedString {
    var rest = text
    while (true) {
        val a = rest.indexOf("**")
        val b = if (a >= 0) rest.indexOf("**", a + 2) else -1
        if (a < 0 || b < 0) { append(rest); break }
        append(rest.substring(0, a))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(rest.substring(a + 2, b)) }
        rest = rest.substring(b + 2)
    }
}

/** AI 요약용 간단한 마크다운 렌더러 (#, ##, ###, -, *, 1., **굵게**) */
@Composable
fun MarkdownText(md: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        md.lines().forEach { raw ->
            val line = raw.trimEnd()
            val t = line.trimStart()
            val indent = (line.length - t.length) / 2
            when {
                t.isEmpty() -> Spacer(Modifier.padding(3.dp))
                t.startsWith("### ") -> Text(inline(t.removePrefix("### ")), style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp))
                t.startsWith("## ") -> Text(inline(t.removePrefix("## ")), style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                t.startsWith("# ") -> Text(inline(t.removePrefix("# ")), style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                t.startsWith("- ") || t.startsWith("* ") -> Row(Modifier.padding(start = (8 + indent * 16).dp, top = 2.dp)) {
                    Text("•")
                    Spacer(Modifier.width(8.dp))
                    Text(inline(t.substring(2)), style = MaterialTheme.typography.bodyLarge)
                }
                Regex("^\\d+[.)] .*").matches(t) -> Row(Modifier.padding(start = (8 + indent * 16).dp, top = 2.dp)) {
                    Text(t.substringBefore(' '))
                    Spacer(Modifier.width(6.dp))
                    Text(inline(t.substringAfter(' ')), style = MaterialTheme.typography.bodyLarge)
                }
                else -> Text(inline(t), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

/** 수업 타임라인(여러 녹음 파일을 이어 붙인 것) 기준으로 재생 */
class SessionAudioPlayer {
    private var player: MediaPlayer? = null
    private var current: Recording? = null
    var onStateChanged: (Boolean) -> Unit = {}

    val isPlaying get() = player?.isPlaying == true

    fun positionMs(): Long {
        val p = player ?: return 0
        return (current?.offsetMs ?: 0) + p.currentPosition
    }

    fun playAt(timelineMs: Long, recordings: List<Recording>) {
        val rec = recordings.lastOrNull { it.offsetMs <= timelineMs } ?: recordings.firstOrNull() ?: return
        val within = (timelineMs - rec.offsetMs).coerceIn(0, rec.durationMs)
        if (current?.id != rec.id || player == null) {
            release()
            player = MediaPlayer().apply {
                setDataSource(rec.path)
                prepare()
                setOnCompletionListener {
                    // 다음 녹음 파일로 이어서 재생
                    val next = recordings.firstOrNull { it.offsetMs > rec.offsetMs }
                    if (next != null) playAt(next.offsetMs, recordings) else onStateChanged(false)
                }
            }
            current = rec
        }
        // 필기 시작 3초 전부터 재생해서 맥락을 들을 수 있게
        player?.seekTo((within - 3000).coerceAtLeast(0).toInt())
        player?.start()
        onStateChanged(true)
    }

    fun pause() { player?.pause(); onStateChanged(false) }

    fun release() {
        player?.release(); player = null; current = null
    }
}
