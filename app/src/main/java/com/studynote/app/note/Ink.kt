package com.studynote.app.note

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.json.JSONArray
import org.json.JSONObject

enum class Tool { PEN, HIGHLIGHTER, ERASER, TEXT, LISTEN }

enum class PaperStyle { PLAIN, LINED, GRID }

class Stroke(
    val color: Int,
    val width: Float,
    val highlighter: Boolean,
    /** x, y, pressure 가 순서대로 반복 */
    val points: FloatArray,
    /** 이 획을 쓰기 시작한 순간의 녹음 타임라인 위치(ms). 녹음 중이 아니면 -1 */
    val audioMs: Long,
) {
    val pointCount get() = points.size / 3

    fun toJson(): JSONObject = JSONObject().apply {
        put("c", color)
        put("w", width.toDouble())
        put("h", highlighter)
        put("a", audioMs)
        val arr = JSONArray()
        // 소수점 1자리로 저장해 용량 절약
        for (v in points) arr.put(Math.round(v * 10f) / 10.0)
        put("p", arr)
    }

    /** 지우개용: 점 (x,y) 반경 r 안에 이 획이 지나가는지 */
    fun hits(x: Float, y: Float, r: Float): Boolean {
        val r2 = r * r
        var i = 0
        while (i < points.size) {
            val dx = points[i] - x
            val dy = points[i + 1] - y
            if (dx * dx + dy * dy <= r2) return true
            i += 3
        }
        return false
    }

    /**
     * 지우개용: 지우개가 (ax,ay)→(bx,by) 로 지나간 경로가 이 획의 어느 선분과든 r 이내로 가까운지.
     * 점만 검사하면 점 간격이 넓은 획(빠르게 그은 직선)을 놓치므로 선분 대 선분 거리로 판정한다.
     */
    fun hitsSegment(ax: Float, ay: Float, bx: Float, by: Float, r: Float): Boolean {
        val pts = points
        if (pts.size < 3) return false
        val pad = r + width
        // 빠른 사전 판정: 경계 상자
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var i = 0
        while (i < pts.size) {
            minX = minOf(minX, pts[i]); maxX = maxOf(maxX, pts[i]); minY = minOf(minY, pts[i + 1]); maxY = maxOf(maxY, pts[i + 1]); i += 3
        }
        if (maxOf(ax, bx) < minX - pad || minOf(ax, bx) > maxX + pad || maxOf(ay, by) < minY - pad || minOf(ay, by) > maxY + pad) return false
        val r2 = pad * pad
        if (pts.size == 3) return segDist2(pts[0], pts[1], ax, ay, bx, by) <= r2
        i = 3
        while (i < pts.size) {
            if (segSegDist2(pts[i - 3], pts[i - 2], pts[i], pts[i + 1], ax, ay, bx, by) <= r2) return true
            i += 3
        }
        return false
    }

    companion object {
        /** 점 (px,py) 와 선분 (ax,ay)-(bx,by) 사이 거리의 제곱 */
        fun segDist2(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
            val cx = ax + t * dx - px; val cy = ay + t * dy - py
            return cx * cx + cy * cy
        }

        /** 두 선분 사이 최소 거리의 제곱 (교차하면 0) */
        fun segSegDist2(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, x4: Float, y4: Float): Float {
            fun cross(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float) = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
            val d1 = cross(x3, y3, x4, y4, x1, y1); val d2 = cross(x3, y3, x4, y4, x2, y2)
            val d3 = cross(x1, y1, x2, y2, x3, y3); val d4 = cross(x1, y1, x2, y2, x4, y4)
            if (((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))) return 0f
            return minOf(
                minOf(segDist2(x1, y1, x3, y3, x4, y4), segDist2(x2, y2, x3, y3, x4, y4)),
                minOf(segDist2(x3, y3, x1, y1, x2, y2), segDist2(x4, y4, x1, y1, x2, y2)),
            )
        }

        fun fromJson(o: JSONObject): Stroke {
            val arr = o.getJSONArray("p")
            val pts = FloatArray(arr.length()) { arr.getDouble(it).toFloat() }
            return Stroke(
                color = o.getInt("c"),
                width = o.getDouble("w").toFloat(),
                highlighter = o.optBoolean("h", false),
                points = pts,
                audioMs = o.optLong("a", -1),
            )
        }
    }
}

object InkCodec {
    fun encode(strokes: List<Stroke>): String =
        JSONArray().apply { strokes.forEach { put(it.toJson()) } }.toString()

    fun decode(json: String): MutableList<Stroke> = runCatching {
        val arr = JSONArray(json)
        MutableList(arr.length()) { Stroke.fromJson(arr.getJSONObject(it)) }
    }.getOrElse { mutableListOf() }
}

/**
 * 키보드 텍스트 레이어 규격 (페이지 논리 좌표 기준).
 * 화면 편집기(PageTextView)와 이미지 렌더링(renderPage)이 같은 값을 써서 펜 첨삭 위치가 어긋나지 않게 한다.
 * 줄 간격은 줄 노트 선 간격(48)과 같아서 글자가 줄 위에 앉는다.
 */
object TextLayer {
    const val TEXT_SIZE = 28f
    const val LINE_H = 48f
    const val PAD_X = 36f
    const val COLOR = 0xFF1A1A1A.toInt()

    fun paint(scale: Float = 1f) = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TEXT_SIZE * scale
        color = COLOR
    }

    /** 첫 줄 글자의 바닥이 첫 번째 줄 선 바로 위(8px)에 오도록 하는 위쪽 여백 */
    fun padTop(scale: Float = 1f): Float {
        val fm = paint(scale).fontMetrics
        return (LINE_H * scale - 8f * scale) - (-fm.top)
    }

    /** EditText.setLineHeight 와 같은 방식: 글꼴 높이와의 차이만큼 줄 간격 추가 */
    fun extraSpacing(scale: Float = 1f): Float =
        LINE_H * scale - paint(scale).getFontMetricsInt(null)

    fun layout(text: CharSequence, widthPx: Int, scale: Float): android.text.StaticLayout =
        android.text.StaticLayout.Builder.obtain(text, 0, text.length, paint(scale), widthPx.coerceAtLeast(1))
            .setLineSpacing(extraSpacing(scale), 1f)
            .setIncludePad(true)
            .build()

    fun draw(canvas: Canvas, text: String, pageW: Float, scale: Float) {
        if (text.isEmpty()) return
        val l = layout(text, ((pageW - 2 * PAD_X) * scale).toInt(), scale)
        canvas.save()
        canvas.translate(PAD_X * scale, padTop(scale))
        l.draw(canvas)
        canvas.restore()
    }
}

/**
 * 페이지에 실제로 내용이 있는 범위.
 * 화면이 페이지보다 넓거나 길면 종이를 화면 끝까지 늘려 보여 주고 거기에도 쓸 수 있으므로,
 * 저장된 페이지 크기(w, h)보다 바깥에 쓴 펜/텍스트까지 포함한다.
 */
object PageBounds {
    fun content(strokes: List<Stroke>, w: Int, h: Int, typedText: String): Pair<Int, Int> {
        var cw = w.toFloat(); var ch = h.toFloat()
        strokes.forEach { s ->
            val pad = s.width * (if (s.highlighter) 1f else 2f)
            var i = 0
            while (i + 1 < s.points.size) {
                cw = maxOf(cw, s.points[i] + pad); ch = maxOf(ch, s.points[i + 1] + pad)
                i += 3
            }
        }
        if (typedText.isNotEmpty() && w > 0) {
            val l = TextLayer.layout(typedText, (w - 2 * TextLayer.PAD_X).toInt(), 1f)
            ch = maxOf(ch, TextLayer.padTop(1f) + l.height + TextLayer.LINE_H / 2)
        }
        return kotlin.math.ceil(cw).toInt() to kotlin.math.ceil(ch).toInt()
    }
}

/** 획 그리기 / 페이지 이미지 렌더링 (화면, 썸네일, AI 전송용 공통) */
object InkRenderer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    fun drawStroke(canvas: Canvas, s: Stroke, scale: Float = 1f, p: Paint = paint) {
        p.color = s.color
        if (s.highlighter) {
            p.alpha = 90
            p.strokeCap = Paint.Cap.SQUARE
        } else {
            p.strokeCap = Paint.Cap.ROUND
        }
        val pts = s.points
        if (pts.size < 3) return
        if (pts.size == 3) {
            p.style = Paint.Style.FILL
            canvas.drawCircle(pts[0] * scale, pts[1] * scale, s.width * scale / 2f, p)
            p.style = Paint.Style.STROKE
            return
        }
        var i = 3
        while (i < pts.size) {
            val pressure = if (s.highlighter) 1f else (0.45f + pts[i + 2] * 0.9f).coerceIn(0.35f, 1.4f)
            p.strokeWidth = s.width * pressure * scale
            canvas.drawLine(pts[i - 3] * scale, pts[i - 2] * scale, pts[i] * scale, pts[i + 1] * scale, p)
            i += 3
        }
    }

    fun drawPaper(canvas: Canvas, w: Float, h: Float, style: PaperStyle, scale: Float = 1f) {
        canvas.drawColor(Color.WHITE)
        if (style == PaperStyle.PLAIN) return
        val gp = Paint().apply { color = 0xFFDDE3EA.toInt(); strokeWidth = 1f }
        val step = 48f * scale
        var y = step
        while (y < h) { canvas.drawLine(0f, y, w, y, gp); y += step }
        if (style == PaperStyle.GRID) {
            var x = step
            while (x < w) { canvas.drawLine(x, 0f, x, h, gp); x += step }
        }
    }

    /**
     * 페이지 전체를 비트맵으로 렌더링. maxEdge 로 긴 변 크기를 제한한다
     * (Claude 비전 입력은 긴 변 ~1568px 이하가 효율적).
     */
    fun renderPage(
        strokes: List<Stroke>, width: Int, height: Int, maxEdge: Int,
        style: PaperStyle = PaperStyle.PLAIN, typedText: String = "",
    ): Bitmap {
        val textW = if (width > 0) width else 1600
        val (w0, h0) = PageBounds.content(strokes, textW, if (height > 0) height else 1200, typedText)
        val scale = minOf(1f, maxEdge.toFloat() / maxOf(w0, h0))
        val bw = (w0 * scale).toInt().coerceAtLeast(1)
        val bh = (h0 * scale).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        drawPaper(c, bw.toFloat(), bh.toFloat(), style, scale)
        TextLayer.draw(c, typedText, textW.toFloat(), scale)   // 키보드 텍스트 (펜 필기 아래)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
        strokes.forEach { drawStroke(c, it, scale, p) }
        return bmp
    }
}
