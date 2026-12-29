package com.studynote.app.ebook

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextLayoutResult
import com.studynote.app.note.Stroke

/**
 * 글자 크기를 바꿀 때 문단의 펜 표기를 새 줄바꿈에 맞게 옮긴다.
 * 각 점을 "가장 가까운 글자 + 그 글자 상자에서 떨어진 거리(글자 크기 비율)" 로 바꾼 뒤,
 * 새 배치에서 같은 글자의 상자에 같은 비율로 다시 놓는다. 그래서 밑줄·형광펜·동그라미가 같은 글자를 따라가고 크기도 함께 커지거나 작아진다.
 * 줄바꿈이 달라져 이어지던 점이 다른 줄로 갈라지면 그 자리에서 획을 나눈다.
 *
 * [old]/[new] 는 같은 폭 [widthPx] 에서 옛 글자 크기·새 글자 크기로 잰 배치, [ratio] = 새 글자 크기 / 옛 글자 크기.
 * 표기 좌표는 블록 폭을 MARK_UNITS 로 둔 단위다.
 */
object MarkReflow {
    fun reflow(strokes: List<Stroke>, old: TextLayoutResult, new: TextLayoutResult, widthPx: Float, ratio: Float): List<Stroke> {
        val len = old.layoutInput.text.length
        if (len == 0 || new.layoutInput.text.length != len || widthPx <= 0f) return strokes
        val s = widthPx / MARK_UNITS
        val out = ArrayList<Stroke>(strokes.size)
        for (st in strokes) {
            val pts = st.points
            var cur = FloatArray(pts.size)
            var n = 0
            var prevShift = Int.MIN_VALUE
            fun cut() {
                if (n > 0) out += Stroke(st.color, st.width * ratio, st.highlighter, cur.copyOf(n), st.audioMs)
                cur = FloatArray(pts.size); n = 0
            }
            var i = 0
            while (i + 2 < pts.size) {
                val px = pts[i] * s; val py = pts[i + 1] * s; val pr = pts[i + 2]
                val c = old.getOffsetForPosition(Offset(px, py)).coerceIn(0, len - 1)
                val bo = old.getBoundingBox(c)
                val bn = new.getBoundingBox(c)
                // 옛 배치와 새 배치에서 이 글자의 줄 번호 차이. 이어진 점끼리 이 차이가 다르면 줄바꿈이 갈라진 것
                val shift = new.getLineForOffset(c) - old.getLineForOffset(c)
                if (prevShift != Int.MIN_VALUE && shift != prevShift) cut()
                prevShift = shift
                val nx = (bn.left + (px - bo.left) * ratio).coerceIn(0f, widthPx)
                val ny = (bn.top + (py - bo.top) * ratio).coerceAtLeast(0f)
                cur[n++] = nx / s; cur[n++] = ny / s; cur[n++] = pr
                i += 3
            }
            cut()
        }
        return out
    }
}
