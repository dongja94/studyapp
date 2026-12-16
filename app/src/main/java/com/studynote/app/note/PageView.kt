package com.studynote.app.note

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout

/**
 * 한 페이지 = 3개 레이어
 *   1) PaperView    : 회색 바탕 + 종이(줄/모눈)
 *   2) PageTextView : 키보드로 입력한 텍스트
 *   3) InkView      : S펜 필기 (투명) → 텍스트 위에 펜으로 첨삭
 * 텍스트 도구(Tool.TEXT)일 때만 터치가 텍스트 레이어로 내려가고, 나머지 도구는 잉크 레이어가 받는다.
 */
@SuppressLint("ViewConstructor")
class PageView(context: Context) : FrameLayout(context) {
    private val paperView = PaperView(context)
    val text = PageTextView(context)
    val ink = InkView(context)

    var paper: PaperStyle
        get() = paperView.style
        set(value) { if (paperView.style != value) { paperView.style = value; paperView.invalidate() } }

    init {
        addView(paperView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(text, LayoutParams(0, 0))
        addView(ink, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        ink.typedText = { text.text.toString() }
        // 종이는 화면(사진 영역 제외) 전체를 채우고, 텍스트는 페이지 폭으로 줄바꿈하되 화면 아래 끝까지 입력 가능
        ink.onPageLayout = { s, pw, _ ->
            val visH = (ink.height / s).toInt()
            if (paperView.setLayout(s, pw, visH)) post { text.applyLayout(s, pw, visH) }
        }
    }

    // 화면 왼쪽/오른쪽 가장자리에서 펜을 그어도 '뒤로 가기' 제스처가 되지 않도록 제외 영역 지정
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val edge = (40 * resources.displayMetrics.density).toInt()
        systemGestureExclusionRects = listOf(
            android.graphics.Rect(0, 0, edge, height),
            android.graphics.Rect(width - edge, 0, width, height),
        )
    }

    /** 텍스트 입력 모드 전환 */
    fun setTextMode(on: Boolean) {
        text.setEditable(on)
    }
}

/** 종이 레이어 */
class PaperView(context: Context) : View(context) {
    var style = PaperStyle.LINED
    private var scale = 1f
    private var pageW = 0
    private var pageH = 0

    /** 바뀌었으면 true */
    fun setLayout(s: Float, pw: Int, ph: Int): Boolean {
        if (s == scale && pw == pageW && ph == pageH) return false
        scale = s; pageW = pw; pageH = ph
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        // 종이를 보이는 영역 전체에 그린다 (빈 회색 여백 없음)
        InkRenderer.drawPaper(canvas, width.toFloat(), height.toFloat(), style, scale)
    }
}

/**
 * 키보드 텍스트 레이어. 페이지 크기에 고정되며 스크롤하지 않는다
 * (스크롤되면 위에 쓴 펜 첨삭과 위치가 어긋나므로). 페이지가 가득 차면 입력을 막는다.
 */
@SuppressLint("ViewConstructor")
class PageTextView(context: Context) : EditText(context) {
    var onTextEdited: (String) -> Unit = {}
    var onOverflow: () -> Unit = {}
    private var suppress = false
    private var lastGood = ""
    private var scaleNow = 1f

    init {
        background = null
        gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN // 태블릿 가로 모드에서 전체화면 입력창 방지
        setHorizontallyScrolling(false)
        isVerticalScrollBarEnabled = false
        setTextColor(TextLayer.COLOR)
        setHint("")
        setEditable(false)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (suppress) return
                post { checkOverflowAndNotify() }
            }
        })
    }

    private fun checkOverflowAndNotify() {
        val l = layout ?: return
        val used = paddingTop + l.height
        if (height > 0 && used > height) {
            // 페이지를 넘치면 직전 상태로 되돌림
            suppress = true
            setText(lastGood)
            setSelection(lastGood.length)
            suppress = false
            onOverflow()
            return
        }
        val now = text.toString()
        if (now != lastGood) {
            lastGood = now
            onTextEdited(now)
        }
    }

    /** 페이지를 바꿀 때: 콜백 없이 내용 교체 */
    fun setPageText(value: String) {
        suppress = true
        setText(value)
        lastGood = value
        suppress = false
    }

    fun applyLayout(s: Float, pw: Int, ph: Int) {
        scaleNow = s
        val lp = layoutParams as FrameLayout.LayoutParams
        lp.width = (pw * s).toInt(); lp.height = (ph * s).toInt()
        layoutParams = lp
        setTextSize(TypedValue.COMPLEX_UNIT_PX, TextLayer.TEXT_SIZE * s)
        setLineSpacing(TextLayer.extraSpacing(s), 1f)
        val px = (TextLayer.PAD_X * s).toInt()
        setPadding(px, TextLayer.padTop(s).toInt(), px, 0)
    }

    fun setEditable(on: Boolean) {
        isFocusable = on
        isFocusableInTouchMode = on
        isCursorVisible = on
        val imm = context.getSystemService(InputMethodManager::class.java)
        if (on) {
            requestFocus()
            setSelection(text.length)
            post { imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT) }
        } else {
            imm.hideSoftInputFromWindow(windowToken, 0)
            clearFocus()
        }
    }

    // 텍스트 레이어는 절대 스크롤하지 않는다 (펜 첨삭 위치 고정)
    override fun scrollTo(x: Int, y: Int) = super.scrollTo(0, 0)
}
