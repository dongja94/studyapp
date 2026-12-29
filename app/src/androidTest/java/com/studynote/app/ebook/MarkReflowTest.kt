package com.studynote.app.ebook

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.studynote.app.note.Stroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 글자 크기를 바꿀 때 표기가 같은 글자를 따라가는지 (실제 Android 글자 배치로) */
@RunWith(AndroidJUnit4::class)
class MarkReflowTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val density = Density(ctx)
    private val measurer = TextMeasurer(createFontFamilyResolver(ctx), density, LayoutDirection.Ltr, 0)
    private val text = "The derivative measures how a function changes as its input changes. " +
        "Integration is the inverse operation of differentiation, and together they form calculus."
    private val w = 900

    private fun layout(fontPx: Float): TextLayoutResult = with(density) {
        val fs = fontPx.toSp()
        measurer.measure(
            AnnotatedString(text),
            TextStyle(fontSize = fs, lineHeight = fs * 1.6f, fontFamily = FontFamily.Serif),
            constraints = Constraints(minWidth = w, maxWidth = w),
        )
    }

    private fun wordBox(l: TextLayoutResult, word: String): Pair<Rect, Rect> {
        val i = text.indexOf(word)
        return l.getBoundingBox(i) to l.getBoundingBox(i + word.length - 1)
    }

    /** 단어 밑에 밑줄 획 (MARK_UNITS 단위) */
    private fun underline(l: TextLayoutResult, word: String): Stroke {
        val (a, b) = wordBox(l, word)
        val s = w / MARK_UNITS
        val y = a.bottom - 2f
        val pts = ArrayList<Float>()
        var x = a.left
        while (x <= b.right) { pts += x / s; pts += y / s; pts += 0.5f; x += 6f }
        return Stroke(0xFF0000FF.toInt(), 3f, false, pts.toFloatArray(), -1L)
    }

    private fun check(word: String, from: Float, to: Float) {
        val old = layout(from); val new = layout(to)
        val st = underline(old, word)
        val out = MarkReflow.reflow(listOf(st), old, new, w.toFloat(), to / from)
        val s = w / MARK_UNITS
        val (a, b) = wordBox(new, word)
        // 같은 줄에 있는 단어면 한 획으로, 점들이 새 단어 상자 가로 범위 안 + 그 줄 아래쪽 근처에
        val sameLine = new.getLineForOffset(text.indexOf(word)) == new.getLineForOffset(text.indexOf(word) + word.length - 1)
        if (sameLine) assertEquals("한 획 유지 ($word)", 1, out.size)
        out.forEach { o ->
            for (i in 0 until o.pointCount) {
                val x = o.points[i * 3] * s; val y = o.points[i * 3 + 1] * s
                val line = new.getLineForVerticalPosition(y)
                val lineOk = line == new.getLineForOffset(text.indexOf(word)) || line == new.getLineForOffset(text.indexOf(word) + word.length - 1)
                assertTrue("$word 점($x,$y)이 단어 줄에 있어야 함", lineOk)
                if (sameLine) assertTrue("$word 점 x=$x 가 ${a.left}..${b.right} 안", x >= a.left - 8f && x <= b.right + 8f)
            }
            assertEquals("굵기 비율", 3f * to / from, o.width, 0.01f)
        }
    }

    @Test fun bigger() { listOf("derivative", "inverse", "calculus", "changes.").forEach { check(it, 30f, 45f) } }
    @Test fun smaller() { listOf("derivative", "inverse", "calculus", "Integration").forEach { check(it, 45f, 27f) } }
    @Test fun roundTrip() {
        val a = layout(30f); val b = layout(45f)
        val st = underline(a, "operation")
        val back = MarkReflow.reflow(MarkReflow.reflow(listOf(st), a, b, w.toFloat(), 1.5f), b, a, w.toFloat(), 1f / 1.5f)
        val s = w / MARK_UNITS
        val (l, r) = wordBox(a, "operation")
        back.forEach { o -> for (i in 0 until o.pointCount) assertTrue(o.points[i * 3] * s in (l.left - 8f)..(r.right + 8f)) }
    }
}
