package com.studynote.app.ebook

import android.graphics.Paint
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import com.studynote.app.note.InkRenderer
import com.studynote.app.note.Stroke
import com.studynote.app.note.Tool

/** 블록/쪽의 폭을 이 값으로 둔 좌표에 표기를 저장한다 */
const val MARK_UNITS = 1000f

/**
 * 지금 교재에 표기할 펜. [tool] 이 PEN/HIGHLIGHTER/ERASER 가 아니면(키보드·듣기) 그리지 않는다.
 * [width] 는 MARK_UNITS 단위.
 */
data class MarkPen(
    val enabled: Boolean,
    val fingerDraws: Boolean,
    val tool: Tool,
    val color: Int,
    val width: Float,
) {
    val canDraw get() = enabled && (tool == Tool.PEN || tool == Tool.HIGHLIGHTER || tool == Tool.ERASER)
}

private class Live {
    var tick by mutableIntStateOf(0)
    var points: FloatArray = FloatArray(0)
    var n = 0
    var color = 0
    var width = 0f
    var highlighter = false
    var eraserAt: Offset? = null

    fun start(color: Int, width: Float, highlighter: Boolean) {
        points = FloatArray(384); n = 0
        this.color = color; this.width = width; this.highlighter = highlighter
    }

    fun add(x: Float, y: Float, p: Float) {
        if (n >= 3) {
            val dx = points[n - 3] - x; val dy = points[n - 2] - y
            if (dx * dx + dy * dy < 0.3f) return
        }
        if (n + 3 > points.size) points = points.copyOf(points.size * 2)
        points[n++] = x; points[n++] = y; points[n++] = if (p <= 0f) 0.5f else p
        tick++
    }

    fun stroke(): Stroke? = if (n == 0) null else Stroke(color, width, highlighter, points.copyOf(n), -1L)

    fun clear() { n = 0; eraserAt = null; tick++ }
}

/**
 * 교재 블록(문단·그림·PDF 쪽) 위에 펜 표기를 그리고 받는다.
 *  - S펜(또는 손가락 필기를 허용했을 때 손가락)으로 그리면 [onStrokesChange] 로 새 획 목록을 알린다.
 *  - 지우개 도구, S펜 뒤쪽, S펜 버튼을 누른 채 그으면 지나간 획을 지운다.
 *  - 그리지 않는 터치는 [onTap]/[onLongPress] 로 넘기고, 끌면 바깥 목록이 스크롤된다.
 */
fun Modifier.markable(
    strokes: List<Stroke>,
    pen: MarkPen,
    onStrokesChange: (List<Stroke>) -> Unit,
    onTap: ((Offset) -> Unit)? = null,
    onLongPress: ((Offset) -> Unit)? = null,
): Modifier = composed {
    val current = rememberUpdatedState(strokes)
    val penNow = rememberUpdatedState(pen)
    val change = rememberUpdatedState(onStrokesChange)
    val tap = rememberUpdatedState(onTap)
    val longPress = rememberUpdatedState(onLongPress)
    val live = remember { Live() }
    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    }
    val eraserPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x55888888; strokeWidth = 2f }
    }

    this
        .drawWithContent {
            drawContent()
            val s = size.width / MARK_UNITS
            @Suppress("UNUSED_VARIABLE") val t = live.tick // 그리는 중인 획이 바뀌면 다시 그림
            drawIntoCanvas { c ->
                val canvas = c.nativeCanvas
                current.value.forEach { InkRenderer.drawStroke(canvas, it, s, paint) }
                live.stroke()?.let { InkRenderer.drawStroke(canvas, it, s, paint) }
                live.eraserAt?.let { canvas.drawCircle(it.x, it.y, ERASER_RADIUS_PX, eraserPaint) }
            }
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val p = penNow.value
                val stylus = down.type == PointerType.Stylus || down.type == PointerType.Eraser
                if (p.canDraw && (stylus || p.fingerDraws)) {
                    drawGesture(down, p, live, current::value) { change.value(it) }
                } else if (tap.value != null || longPress.value != null) {
                    tapGesture(down, { tap.value?.invoke(it) }, longPress.value)
                }
            }
        }
}

private const val ERASER_RADIUS_PX = 26f

private suspend fun AwaitPointerEventScope.drawGesture(
    down: PointerInputChange,
    pen: MarkPen,
    live: Live,
    strokes: () -> List<Stroke>,
    commit: (List<Stroke>) -> Unit,
) {
    val scale = (size.width / MARK_UNITS).coerceAtLeast(0.01f)
    var erasing = pen.tool == Tool.ERASER || down.type == PointerType.Eraser || currentEvent.buttons.isSecondaryPressed
    var last = down.position
    // 지우는 동안에는 이 목록에서 지워 가며 알린다 (바깥 상태는 다음 화면 갱신 때에야 바뀌므로)
    var working = strokes()
    down.consume()

    fun eraseTo(to: Offset) {
        val r = ERASER_RADIUS_PX / scale
        val hit = working.filter { it.hitsSegment(last.x / scale, last.y / scale, to.x / scale, to.y / scale, r) }
        last = to
        live.eraserAt = to; live.tick++
        if (hit.isNotEmpty()) {
            working = working - hit.toSet()
            commit(working)
        }
    }

    if (erasing) eraseTo(down.position)
    else {
        live.start(pen.color, pen.width, pen.tool == Tool.HIGHLIGHTER)
        live.add(down.position.x / scale, down.position.y / scale, down.pressure)
    }
    while (true) {
        val ev = awaitPointerEvent()
        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
        // 쓰는 도중에 S펜 버튼이 눌리면(갤럭시에서 흔함) 그은 선은 버리고 지우개로
        if (!erasing && ev.buttons.isSecondaryPressed) {
            erasing = true; live.clear(); last = ch.previousPosition
        }
        if (erasing) {
            ch.historical.forEach { eraseTo(it.position) }
            eraseTo(ch.position)
        } else {
            ch.historical.forEach { live.add(it.position.x / scale, it.position.y / scale, ch.pressure) }
            live.add(ch.position.x / scale, ch.position.y / scale, ch.pressure)
        }
        ch.consume()
        if (!ch.pressed) break
    }
    if (!erasing) live.stroke()?.let { commit(strokes() + it) }
    live.clear()
}

private suspend fun AwaitPointerEventScope.tapGesture(
    down: PointerInputChange,
    onTap: (Offset) -> Unit,
    onLongPress: ((Offset) -> Unit)?,
) {
    var up: PointerInputChange? = null
    val finished = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        up = waitForUpOrCancellation()
    }
    if (finished == null) {
        // 길게 누름: 손을 뗄 때까지의 이벤트는 다른 곳(스크롤 등)으로 넘기지 않는다
        if (onLongPress == null) return
        onLongPress(down.position)
        while (true) {
            val ev = awaitPointerEvent()
            ev.changes.forEach { it.consume() }
            if (ev.changes.none { it.pressed }) break
        }
    } else {
        up?.let { it.consume(); onTap(it.position) }
    }
}
