package com.studynote.app.note

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/**
 * S펜 필기용 캔버스.
 *  - 펜 압력 반영, 형광펜, 획 지우개, 실행취소/다시실행
 *  - S펜 사이드 버튼을 누른 채 쓰거나 펜 뒤쪽(지우개 툴)을 쓰면 지우개
 *  - penOnly 모드에서는 손가락/손바닥 터치를 무시 (팜 리젝션)
 *  - 각 획에 "녹음 타임라인 위치"를 기록해, 나중에 획을 누르면 그 시점 녹음을 재생할 수 있다
 */
@SuppressLint("ViewConstructor")
class InkView(context: Context) : View(context) {

    var tool: Tool = Tool.PEN
    var penColor: Int = Color.BLACK
    var penWidth: Float = 4f
    var penOnly: Boolean = true
    /** 이 페이지의 키보드 텍스트 (배율 계산 시 텍스트가 차지하는 높이 포함) */
    var typedText: () -> String = { "" }
    /** 페이지 위치/배율이 정해지거나 바뀔 때 (아래쪽 종이·텍스트 레이어를 맞추기 위해) */
    var onPageLayout: (scale: Float, pageW: Int, pageH: Int) -> Unit = { _, _, _ -> }

    /** 현재 녹음 타임라인 위치(ms). 녹음 중이 아니면 -1 */
    var audioClock: () -> Long = { -1L }
    var onStrokesChanged: (List<Stroke>) -> Unit = {}
    var onPageSizeKnown: (Int, Int) -> Unit = { _, _ -> }
    var onStrokeTapped: (Stroke) -> Unit = {}

    private var strokes: MutableList<Stroke> = mutableListOf()
    private var pageW = 0
    private var pageH = 0

    private sealed interface Action
    private class Added(val s: Stroke) : Action
    private class Removed(val list: List<Stroke>) : Action
    private val undoStack = ArrayDeque<Action>()
    private val redoStack = ArrayDeque<Action>()

    private var cache: Bitmap? = null
    private var current: FloatArrayBuilder? = null
    private var currentAudioMs = -1L
    private var erasingNow = false
    private val erased = mutableListOf<Stroke>()
    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND
    }
    private val eraserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0x55888888; strokeWidth = 2f
    }
    private var eraserX = -1f
    private var eraserY = -1f

    fun setPage(json: String, w: Int, h: Int) {
        strokes = InkCodec.decode(json)
        pageW = w; pageH = h
        undoStack.clear(); redoStack.clear()
        current = null
        if ((pageW == 0 || pageH == 0) && width > 0) {
            pageW = width; pageH = height
            onPageSizeKnown(pageW, pageH)
        }
        updateScale()
        rebuildCache()
    }

    fun strokes(): List<Stroke> = strokes.toList()

    fun canUndo() = undoStack.isNotEmpty()
    fun canRedo() = redoStack.isNotEmpty()

    private fun pushUndo(a: Action) {
        undoStack.addLast(a)
        if (undoStack.size > 200) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undoAction() {
        val a = undoStack.removeLastOrNull() ?: return
        when (a) {
            is Added -> strokes.remove(a.s)
            is Removed -> strokes.addAll(a.list)
        }
        redoStack.addLast(a)
        changed()
    }

    fun redoAction() {
        val a = redoStack.removeLastOrNull() ?: return
        when (a) {
            is Added -> strokes.add(a.s)
            is Removed -> strokes.removeAll(a.list.toSet())
        }
        undoStack.addLast(a)
        changed()
    }

    fun clearPage() {
        if (strokes.isEmpty()) return
        val all = strokes.toList()
        strokes.clear()
        pushUndo(Removed(all))
        changed()
    }

    private fun changed() {
        rebuildCache()
        onStrokesChanged(strokes.toList())
    }

    /**
     * 화면 배율: 이 페이지의 내용 전체가 보이는 가장 큰 배율.
     * 남는 공간은 종이를 늘려 채운다(거기에도 필기/입력 가능). 필기 도중에는 바뀌지 않도록 페이지 전환·화면 크기 변경 때만 계산.
     */
    private var scaleToView = 1f

    private fun updateScale() {
        scaleToView = if (pageW <= 0 || pageH <= 0 || width == 0 || height == 0) 1f else {
            val (cw, ch) = PageBounds.content(strokes, pageW, pageH, typedText())
            minOf(width.toFloat() / cw, height.toFloat() / ch)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        if (pageW == 0 || pageH == 0) {
            pageW = w; pageH = h
            onPageSizeKnown(w, h)
        }
        updateScale()
        rebuildCache()
    }

    private fun rebuildCache() {
        if (width <= 0 || height <= 0) return
        val bmp = cache?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { cache?.recycle(); cache = it }
        val c = Canvas(bmp)
        // 잉크 레이어는 투명: 아래의 종이·키보드 텍스트 레이어가 비쳐 보인다
        c.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        val s = scaleToView
        onPageLayout(s, pageW, pageH)
        strokes.forEach { InkRenderer.drawStroke(c, it, s, drawPaint) }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        cache?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        current?.let { b ->
            val s = Stroke(penColor, penWidth, tool == Tool.HIGHLIGHTER, b.toArray(), currentAudioMs)
            InkRenderer.drawStroke(canvas, s, scaleToView, drawPaint)
        }
        if (erasingNow && eraserX >= 0) canvas.drawCircle(eraserX, eraserY, ERASER_RADIUS_PX, eraserPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        // 텍스트 입력 모드: 터치를 아래 텍스트 레이어로 넘긴다
        if (tool == Tool.TEXT) return false
        val toolType = e.getToolType(0)
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
        if (penOnly && !isStylus) {             // 손바닥/손가락으로는 필기하지 않음
            handleFingerSwipe(e)                // 대신 한 손가락 좌우 스와이프로 페이지 넘김
            return true
        }
        if (e.pointerCount > 1) { cancelCurrent(); return true }

        // 삼성 S펜은 사이드 버튼을 누른 채 터치하면 전용 액션(211/212/213)을 보내는 기기가 있다
        val raw = e.actionMasked
        val samsungButton = raw == SPEN_DOWN || raw == SPEN_UP || raw == SPEN_MOVE
        val action = when (raw) {
            SPEN_DOWN -> MotionEvent.ACTION_DOWN
            SPEN_UP -> MotionEvent.ACTION_UP
            SPEN_MOVE -> MotionEvent.ACTION_MOVE
            else -> raw
        }
        val buttonPressed = samsungButton || toolType == MotionEvent.TOOL_TYPE_ERASER ||
            (e.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY or MotionEvent.BUTTON_SECONDARY)) != 0
        val eraseMode = tool == Tool.ERASER || buttonPressed
        val s = scaleToView

        if (tool == Tool.LISTEN) {
            if (action == MotionEvent.ACTION_UP) {
                val x = e.x / s; val y = e.y / s
                strokes.lastOrNull { it.audioMs >= 0 && it.hits(x, y, 24f / s) }?.let(onStrokeTapped)
            }
            return true
        }

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (eraseMode) startErasing(e.x, e.y)
                else {
                    currentAudioMs = audioClock()
                    current = FloatArrayBuilder().also { it.add(e.x / s, e.y / s, e.pressure) }
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                // 쓰는 도중에 버튼 신호가 들어오면(갤럭시에서 흔함) 그은 선은 버리고 지우개로 전환
                if (!erasingNow && eraseMode) {
                    current = null
                    startErasing(if (e.historySize > 0) e.getHistoricalX(0) else e.x, if (e.historySize > 0) e.getHistoricalY(0) else e.y)
                }
                if (erasingNow) {
                    for (h in 0 until e.historySize) eraseTo(e.getHistoricalX(h), e.getHistoricalY(h))
                    eraseTo(e.x, e.y)
                } else current?.let { b ->
                    for (h in 0 until e.historySize) {
                        b.add(e.getHistoricalX(h) / s, e.getHistoricalY(h) / s, e.getHistoricalPressure(h))
                    }
                    b.add(e.x / s, e.y / s, e.pressure)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                if (erasingNow) {
                    eraseTo(e.x, e.y)
                    finishErasing()
                } else current?.let { b ->
                    b.add(e.x / s, e.y / s, e.pressure)
                    val stroke = Stroke(penColor, penWidth, tool == Tool.HIGHLIGHTER, b.toArray(), currentAudioMs)
                    current = null
                    strokes.add(stroke)
                    pushUndo(Added(stroke))
                    // 전체 다시 그리지 않고 캐시에 새 획만 추가
                    cache?.let { InkRenderer.drawStroke(Canvas(it), stroke, s, drawPaint) }
                    invalidate()
                    onStrokesChanged(strokes.toList())
                }
            }
            MotionEvent.ACTION_CANCEL -> cancelCurrent()
        }
        return true
    }

    /** 손가락 스와이프: -1 = 이전 페이지, +1 = 다음 페이지 */
    var onSwipe: (Int) -> Unit = {}
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var swipeStartT = 0L
    private var swipeValid = false

    private fun handleFingerSwipe(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeStartX = e.x; swipeStartY = e.y; swipeStartT = e.eventTime; swipeValid = true
            }
            MotionEvent.ACTION_POINTER_DOWN -> swipeValid = false   // 여러 손가락(손바닥)은 무시
            MotionEvent.ACTION_UP -> {
                val dx = e.x - swipeStartX
                val dy = e.y - swipeStartY
                val fast = e.eventTime - swipeStartT < 600
                if (swipeValid && fast && kotlin.math.abs(dx) > width * 0.25f && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 2) {
                    onSwipe(if (dx < 0) 1 else -1)
                }
                swipeValid = false
            }
        }
    }

    private fun cancelCurrent() {
        current = null
        if (erasingNow) finishErasing()
        invalidate()
    }

    private fun startErasing(vx: Float, vy: Float) {
        erasingNow = true
        erased.clear()
        eraserX = vx; eraserY = vy
        eraseSegment(vx, vy, vx, vy)
    }

    /** 이전 지우개 위치에서 (vx,vy)까지 지나간 경로 전체를 지운다 (빠르게 문질러도 빠짐없이) */
    private fun eraseTo(vx: Float, vy: Float) {
        val fromX = if (eraserX >= 0) eraserX else vx
        val fromY = if (eraserX >= 0) eraserY else vy
        eraserX = vx; eraserY = vy
        eraseSegment(fromX, fromY, vx, vy)
    }

    private fun eraseSegment(x1: Float, y1: Float, x2: Float, y2: Float) {
        val s = scaleToView
        val r = ERASER_RADIUS_PX / s
        val hit = strokes.filter { it.hitsSegment(x1 / s, y1 / s, x2 / s, y2 / s, r) }
        if (hit.isNotEmpty()) {
            strokes.removeAll(hit.toSet())
            erased.addAll(hit)
            rebuildCache()
        }
    }

    private fun finishErasing() {
        erasingNow = false
        eraserX = -1f
        if (erased.isNotEmpty()) { pushUndo(Removed(erased.toList())); erased.clear(); changed() }
        invalidate()
    }

    private class FloatArrayBuilder {
        private var data = FloatArray(384)
        private var n = 0
        fun add(x: Float, y: Float, p: Float) {
            if (n >= 3) { // 너무 가까운 점은 생략
                val dx = data[n - 3] - x; val dy = data[n - 2] - y
                if (dx * dx + dy * dy < 0.8f) return
            }
            if (n + 3 > data.size) data = data.copyOf(data.size * 2)
            data[n++] = x; data[n++] = y; data[n++] = if (p <= 0f) 0.5f else p
        }
        fun toArray() = data.copyOf(n)
    }

    companion object {
        const val ERASER_RADIUS_PX = 30f
        // 삼성 S펜 사이드 버튼 누른 채 터치할 때의 전용 액션 코드
        private const val SPEN_DOWN = 211
        private const val SPEN_UP = 212
        private const val SPEN_MOVE = 213
    }
}
