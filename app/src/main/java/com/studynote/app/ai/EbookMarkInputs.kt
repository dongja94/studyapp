package com.studynote.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.studynote.app.data.AppDatabase
import com.studynote.app.data.Ebook
import com.studynote.app.data.EbookFormat
import com.studynote.app.data.EbookMark
import com.studynote.app.ebook.Block
import com.studynote.app.ebook.EbookStore
import com.studynote.app.ebook.EpubParser
import com.studynote.app.ebook.MARK_UNITS
import com.studynote.app.ebook.resolve
import com.studynote.app.note.InkCodec
import com.studynote.app.note.InkRenderer
import com.studynote.app.note.Stroke
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 이 수업을 하며 교재에 펜으로 표기한 곳을 AI 입력으로 만든다.
 *  - EPUB: 표기한 문단을 교재 화면과 같은 비율(폭 1000, 글자 = 폭 × fontScale)로 다시 그리고 그 위에 획을 얹는다.
 *    여러 문단을 한 장에 모으고, 정확한 원문도 텍스트로 함께 보낸다.
 *  - PDF: 표기한 쪽을 그려 그 위에 획을 얹는다.
 */
object EbookMarkInputs {
    private val W = MARK_UNITS.toInt()             // 표기 좌표의 폭 = 1000
    private const val SHEET_MAX_H = 1500           // 한 장에 모을 높이 (Claude 권장 긴 변 1568 이하)
    private const val GAP = 40
    private const val MAX_TEXT = 1500              // 문단 원문을 보낼 때 최대 글자 수

    class Result(val inputs: List<LectureInput>, val images: Int)

    suspend fun build(ctx: Context, sessionId: Long, maxImages: Int): Result {
        val dao = AppDatabase.get(ctx).ebooks()
        val inputs = ArrayList<LectureInput>()
        var images = 0
        val touched = dao.markedInSession(sessionId).groupBy { it.ebookId }
        for ((ebookId, rows) in touched) {
            if (images >= maxImages) break
            val book = dao.get(ebookId) ?: continue
            val marks = dao.marks(ebookId).associateBy { it.unit }
            val units = rows.map { it.unit }.distinct().sorted()
                .mapNotNull { u -> marks[u]?.takeIf { InkCodec.decode(it.strokesJson).isNotEmpty() } }
            if (units.isEmpty()) continue
            val part = ArrayList<LectureInput>()   // 도중에 실패하면 이 교재 몫은 버린다
            val added = runCatching {
                if (book.format == EbookFormat.PDF) pdf(book, units, maxImages - images, part)
                else epub(ctx, book, units, maxImages - images, part)
            }.onSuccess { inputs += part }.getOrElse { e ->
                inputs += LectureInput.Text("[교재 '${book.title}'] 표기를 불러오지 못했습니다: ${e.message ?: e.javaClass.simpleName}")
                0
            }
            images += added
        }
        return Result(inputs, images)
    }

    private fun header(book: Ebook) = buildString {
        append("[교재 표기: '${book.title}'")
        if (book.author.isNotBlank()) append(" · ${book.author}")
        append("] 학생이 이 수업 중에 교재 위에 펜으로 밑줄·형광펜·메모를 한 부분입니다.")
        if (book.isOriginal) append(" 외국어 원서이므로 표기한 문장·단어의 뜻을 한국어로 풀어 주세요.")
    }

    // ───────────── PDF ─────────────

    private fun pdf(book: Ebook, marks: List<EbookMark>, budget: Int, out: MutableList<LectureInput>): Int {
        var n = 0
        ParcelFileDescriptor.open(File(book.path), ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                for (m in marks) {
                    if (n >= budget) break
                    if (m.unit !in 0 until r.pageCount) continue
                    val bmp = r.openPage(m.unit).use { page ->
                        val h = (W * page.height / page.width.toFloat()).roundToInt().coerceAtLeast(1)
                        Bitmap.createBitmap(W, h, Bitmap.Config.ARGB_8888).also {
                            it.eraseColor(Color.WHITE)
                            page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    }
                    drawInk(Canvas(bmp), InkCodec.decode(m.strokesJson))
                    out += LectureInput.Text(if (n == 0) "${header(book)}\n[${m.unit + 1}쪽]" else "[교재 '${book.title}' ${m.unit + 1}쪽]")
                    out += LectureInput.Image(fit(bmp), png = true)
                    n++
                }
            }
        }
        return n
    }

    // ───────────── EPUB ─────────────

    private class Piece(val label: String, val text: String?, val height: Int, val draw: (Canvas) -> Unit)

    private fun epub(ctx: Context, book: Ebook, marks: List<EbookMark>, budget: Int, out: MutableList<LectureInput>): Int {
        val content = EpubParser.parse(File(book.path), EbookStore(ctx).imageDir(book.id))
        val blocks = content.blocks
        val chapterOf = { i: Int -> content.chapters.lastOrNull { it.startIndex <= i }?.title.orEmpty() }
        val font = W * book.fontScale

        val pieces = marks.mapNotNull { m ->
            val i = blocks.resolve(m.unit, m.anchor)
            val block = blocks.getOrNull(i) ?: return@mapNotNull null
            val strokes = InkCodec.decode(m.strokesJson)
            val ch = chapterOf(i).takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
            when (block) {
                is Block.Image -> {
                    val img = decode(block.path) ?: return@mapNotNull null
                    val h = (W * img.height / img.width.toFloat()).roundToInt().coerceAtLeast(1)
                    Piece("[그림$ch]", null, h) { c ->
                        c.drawBitmap(img, null, android.graphics.Rect(0, 0, W, h), Paint(Paint.FILTER_BITMAP_FLAG))
                        drawInk(c, strokes)
                    }
                }
                is Block.Para, is Block.Heading -> {
                    val text = if (block is Block.Para) block.text else (block as Block.Heading).text
                    val tl = TextBlock(text, font, (block as? Block.Heading)?.level)
                    Piece("[문단$ch]", text, tl.height) { c -> tl.draw(c); drawInk(c, strokes) }
                }
            }
        }

        // 위에서부터 차례로 한 장(높이 SHEET_MAX_H)에 모은다. 한 문단이 더 길면 그 문단만 한 장으로 줄여 넣는다.
        val sheets = ArrayList<MutableList<Piece>>()
        var used = 0
        for (p in pieces) {
            if (sheets.isEmpty() || used + GAP + p.height > SHEET_MAX_H) { sheets += mutableListOf(p); used = p.height }
            else { sheets.last() += p; used += GAP + p.height }
        }

        var n = 0
        for ((k, sheet) in sheets.withIndex()) {
            if (n >= budget) break
            val h = sheet.sumOf { it.height } + GAP * (sheet.size + 1)
            val bmp = Bitmap.createBitmap(W + GAP * 2, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(Color.WHITE)
            val sep = Paint().apply { color = 0xFFDDDDDD.toInt(); strokeWidth = 2f }
            var y = GAP.toFloat()
            sheet.forEachIndexed { j, p ->
                if (j > 0) c.drawLine(GAP.toFloat(), y - GAP / 2f, (W + GAP).toFloat(), y - GAP / 2f, sep)
                c.save(); c.translate(GAP.toFloat(), y); c.clipRect(0, -GAP / 2, W, p.height + GAP / 2); p.draw(c); c.restore()
                y += p.height + GAP
            }
            out += LectureInput.Text(buildString {
                if (k == 0) appendLine(header(book))
                append("[교재 '${book.title}' 표기 ${k + 1}/${sheets.size}] 아래 이미지는 위에서부터 다음 부분입니다 (원문은 정확한 텍스트):")
                sheet.forEach { p ->
                    append("\n${p.label}")
                    p.text?.let { t -> append("\n<book_text>\n${if (t.length > MAX_TEXT) t.take(MAX_TEXT) + "…" else t}\n</book_text>") }
                }
            })
            out += LectureInput.Image(fit(bmp), png = true)
            n++
        }
        return n
    }

    /**
     * 교재 화면(Compose Text)과 같은 줄바꿈·줄 간격으로 문단을 그린다.
     * 본문 줄 높이 = 글자 × 1.6, 제목 = 글자 × 배율 × 1.3, 첫 줄 위·끝 줄 아래 여백은 잘라 낸다(Compose 기본값).
     */
    private class TextBlock(text: String, font: Float, headingLevel: Int?) {
        private val layout: StaticLayout
        private val lineH: Float
        private val firstBaseline: Float
        private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1F1F1F.toInt() }
        val height: Int

        init {
            val s = when (headingLevel) { null -> 1f; 1 -> 1.45f; 2 -> 1.3f; 3 -> 1.18f; else -> 1.08f }
            paint.textSize = font * s
            paint.typeface = Typeface.create(Typeface.SERIF, if (headingLevel != null) Typeface.BOLD else Typeface.NORMAL)
            lineH = paint.textSize * (if (headingLevel != null) 1.3f else 1.6f)
            layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, W)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .build()
            val fm = paint.fontMetrics
            val glyph = fm.descent - fm.ascent
            val extra = (lineH - glyph).coerceAtLeast(0f)
            firstBaseline = -fm.ascent
            height = ceil(layout.lineCount * lineH - extra).toInt().coerceAtLeast(1)
        }

        fun draw(c: Canvas) {
            for (line in 0 until layout.lineCount) {
                val start = layout.getLineStart(line)
                val end = layout.getLineVisibleEnd(line)
                if (end > start) c.drawText(layout.text, start, end, layout.getLineLeft(line), firstBaseline + line * lineH, paint)
            }
        }
    }

    private fun drawInk(c: Canvas, strokes: List<Stroke>) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
        strokes.forEach { InkRenderer.drawStroke(c, it, 1f, p) }
    }

    private fun decode(path: String): Bitmap? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= W) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    private fun fit(bmp: Bitmap): Bitmap {
        val scale = ClaudeService.MAX_IMAGE_EDGE.toFloat() / maxOf(bmp.width, bmp.height)
        return if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
        else bmp
    }
}
