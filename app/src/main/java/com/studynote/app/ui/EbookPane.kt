package com.studynote.app.ui

import android.content.Context
import com.studynote.app.ebook.MarkReflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.studynote.app.StudyApp
import com.studynote.app.data.AppDatabase
import com.studynote.app.data.Ebook
import com.studynote.app.data.EbookFormat
import com.studynote.app.data.Flashcard
import com.studynote.app.ebook.Block
import com.studynote.app.ebook.EbookMarks
import com.studynote.app.ebook.EbookStore
import com.studynote.app.ebook.EpubContent
import com.studynote.app.ebook.EpubParser
import com.studynote.app.ebook.MarkPen
import com.studynote.app.ebook.Speaker
import com.studynote.app.ebook.TranslatorService
import com.studynote.app.ebook.anchor
import com.studynote.app.ebook.markable
import com.studynote.app.ebook.resolve
import com.studynote.app.ebook.sentenceAround
import com.studynote.app.ebook.wordRangeAt
import com.studynote.app.note.Tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import kotlin.math.roundToInt

private val PANE_BG = Color(0xFFFBFAF7)
private val TRANS_BG = Color(0xFFEAF3EE)
private val WORD_HL = Color(0x66F2B84B)

private sealed interface Trans {
    data object Loading : Trans
    data class Done(val text: String) : Trans
    data class Error(val message: String) : Trans
}

/** 교재 화면 가운데 보이는 위치 (노트 페이지에 기록) */
data class BookSpot(val ebookId: Long, val unit: Int, val anchor: String, val label: String)

/** 기록된 교재 위치로 이동 요청. nonce 가 바뀔 때마다 다시 이동한다 */
data class BookJump(val ebookId: Long, val unit: Int, val anchor: String, val nonce: Int)

/** 화면 가운데에 걸친 항목 (PDF 처럼 항목이 크면 첫 항목보다 정확하다) */
private fun LazyListState.centerItem(): Int {
    val li = layoutInfo
    val c = (li.viewportStartOffset + li.viewportEndOffset) / 2
    return li.visibleItemsInfo.firstOrNull { it.offset <= c && it.offset + it.size > c }?.index ?: firstVisibleItemIndex
}

/** 보이는 위치가 바뀌면 알린다 (0.5초 머문 곳만) */
@Composable
private fun ReportSpot(bookId: Long, state: LazyListState, onSpot: (BookSpot?) -> Unit, spot: (Int) -> BookSpot?) {
    val cb by rememberUpdatedState(onSpot)
    val mk by rememberUpdatedState(spot)
    LaunchedEffect(bookId) {
        snapshotFlow { state.centerItem() }.collectLatest { i -> delay(500); cb(mk(i)) }
    }
}

/** 노트에서 펜 표기에 쓰는 지금 도구 (필기 도구 줄과 같은 펜·색·굵기) */
data class NotePen(val tool: Tool, val argb: Int, val width: Float, val penOnly: Boolean)

/**
 * 필기 화면 옆에 펼치는 교재 ebook.
 *  - S펜으로 교재 위에 바로 표기 (필기 도구의 펜/형광펜/지우개와 색·굵기를 그대로 씀)
 *  - 손가락: 스크롤, 단어 탭 → 뜻, 길게 누르기 → 문단 메뉴 (해석·단어·노트에 옮겨 쓰기)
 */
@Composable
fun EbookPane(
    subject: String,
    sessionId: Long,
    pen: NotePen,
    onQuote: (String) -> Unit,
    onManage: () -> Unit,
    onCycleWidth: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onSpot: (BookSpot?) -> Unit = {},
    jump: BookJump? = null,
) {
    val ctx = LocalContext.current
    val dao = remember { AppDatabase.get(ctx).ebooks() }
    val prefs = remember { ctx.getSharedPreferences("ebook_pane", Context.MODE_PRIVATE) }
    val books by remember(subject) { dao.observeForSubject(subject) }.collectAsState(null)
    var selectedId by remember(subject) { mutableLongStateOf(prefs.getLong("last_$subject", -1L)) }
    var markOn by remember { mutableStateOf(prefs.getBoolean("markOn", true)) }
    // 손가락 표기: 'S펜으로만 필기'를 끈 경우에만 쓰고, 기본은 꺼짐(손가락 = 스크롤). 켜면 손가락으로 그리고 스크롤은 안 된다
    var fingerMark by remember { mutableStateOf(prefs.getBoolean("fingerMark", false)) }
    val list = books
    val book = list?.firstOrNull { it.id == selectedId } ?: list?.firstOrNull()
    // 기록된 위치가 다른 교재면 그 교재로 바꾼다
    LaunchedEffect(jump?.nonce) {
        jump?.let { j -> if (j.ebookId != selectedId) { selectedId = j.ebookId; prefs.edit().putLong("last_$subject", j.ebookId).apply() } }
    }
    val spotCb by rememberUpdatedState(onSpot)
    DisposableEffect(Unit) { onDispose { spotCb(null) } }
    LaunchedEffect(list == null, book == null) { if (list != null && book == null) spotCb(null) }
    val bookJump = jump?.takeIf { it.ebookId == book?.id }

    val header: @Composable (@Composable RowScope.() -> Unit) -> Unit = { extra ->
        PaneHeader(
            book = book, books = list.orEmpty(),
            onSelect = { selectedId = it.id; prefs.edit().putLong("last_$subject", it.id).apply() },
            markOn = markOn,
            onMarkOn = { markOn = it; prefs.edit().putBoolean("markOn", it).apply() },
            fingerMark = if (pen.penOnly) null else fingerMark,
            onFingerMark = {
                fingerMark = it; prefs.edit().putBoolean("fingerMark", it).apply()
                Toast.makeText(
                    ctx, if (it) "손가락으로 교재에 표기합니다. 스크롤하려면 다시 끄세요" else "손가락으로 스크롤합니다 (S펜은 계속 표기)",
                    Toast.LENGTH_SHORT,
                ).show()
            },
            extra = extra, onManage = onManage, onCycleWidth = onCycleWidth, onClose = onClose,
        )
    }

    Surface(modifier, color = PANE_BG, shadowElevation = 2.dp) {
        Column(Modifier.fillMaxSize()) {
            when {
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                book == null -> {
                    header {}
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("$subject 교재가 없습니다", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = onManage) { Text("교재 ebook 등록") }
                    }
                }
                else -> key(book.id) {
                    val markPen = { hlFactor: Float ->
                        MarkPen(
                            enabled = markOn, fingerDraws = !pen.penOnly && fingerMark, tool = pen.tool, color = pen.argb,
                            width = if (pen.tool == Tool.HIGHLIGHTER) pen.width * hlFactor else pen.width,
                        )
                    }
                    if (book.format == EbookFormat.PDF) PdfPane(book, sessionId, markPen(4f), header, onSpot, bookJump, onQuote)
                    else EpubPane(book, subject, sessionId, markPen(8f), onQuote, header, onSpot, bookJump)
                }
            }
        }
    }
}

@Composable
private fun PaneHeader(
    book: Ebook?,
    books: List<Ebook>,
    onSelect: (Ebook) -> Unit,
    markOn: Boolean,
    /** null = 손가락 표기 버튼 숨김 ('S펜으로만 필기' 켜짐) */
    fingerMark: Boolean?,
    onFingerMark: (Boolean) -> Unit,
    onMarkOn: (Boolean) -> Unit,
    extra: @Composable RowScope.() -> Unit,
    onManage: () -> Unit,
    onCycleWidth: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        var pick by remember { mutableStateOf(false) }
        Box(Modifier.weight(1f)) {
            Row(
                Modifier.clickable(enabled = books.size > 1) { pick = true }.padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    book?.title ?: "교재", style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                if (books.size > 1) Icon(Icons.Default.ArrowDropDown, "교재 바꾸기")
            }
            DropdownMenu(expanded = pick, onDismissRequest = { pick = false }) {
                books.forEach { b ->
                    DropdownMenuItem(
                        text = { Text(b.title, fontWeight = if (b.id == book?.id) FontWeight.Bold else FontWeight.Normal) },
                        onClick = { pick = false; onSelect(b) },
                    )
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            extra()
            if (book != null && fingerMark != null && markOn) FilledTonalIconToggleButton(checked = fingerMark, onCheckedChange = onFingerMark) {
                Icon(Icons.Default.TouchApp, if (fingerMark) "손가락 표기 켜짐 (스크롤 안 됨)" else "손가락 표기 꺼짐 (손가락 = 스크롤)")
            }
            if (book != null) FilledTonalIconToggleButton(checked = markOn, onCheckedChange = onMarkOn) {
                Icon(Icons.Default.Draw, if (markOn) "S펜 표기 켜짐" else "S펜 표기 꺼짐")
            }
            IconButton(onClick = onCycleWidth) { Icon(Icons.Default.SwapHoriz, "교재 폭 바꾸기") }
            IconButton(onClick = onManage) { Icon(Icons.AutoMirrored.Filled.LibraryBooks, "교재 관리") }
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "교재 닫기") }
        }
    }
    HorizontalDivider()
}

/** 읽던 위치를 1초 뒤·닫을 때 저장 */
@Composable
private fun SavePosition(bookId: Long, state: LazyListState) {
    val ctx = LocalContext.current
    val dao = remember { AppDatabase.get(ctx).ebooks() }
    LaunchedEffect(bookId) {
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }.collectLatest { (i, o) ->
            delay(1000); dao.savePosition(bookId, i, o)
        }
    }
    DisposableEffect(bookId) {
        onDispose {
            val i = state.firstVisibleItemIndex; val o = state.firstVisibleItemScrollOffset
            StudyApp.appScope.launch { dao.savePosition(bookId, i, o) }
        }
    }
}

// ───────────────────────── EPUB ─────────────────────────

@Composable
private fun EpubPane(
    book: Ebook,
    subject: String,
    sessionId: Long,
    pen: MarkPen,
    onQuote: (String) -> Unit,
    header: @Composable (@Composable RowScope.() -> Unit) -> Unit,
    onSpot: (BookSpot?) -> Unit,
    jump: BookJump?,
) {
    val ctx = LocalContext.current
    val result by produceState<Result<EpubContent>?>(null, book.id) {
        value = withContext(Dispatchers.IO) {
            runCatching { EpubParser.parse(File(book.path), EbookStore(ctx).imageDir(book.id)) }
        }
    }
    val r = result
    val content = r?.getOrNull()
    when {
        r == null -> { header {}; Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        content == null || content.blocks.isEmpty() -> {
            header {}
            Text(
                "교재를 열 수 없습니다\n${r.exceptionOrNull()?.message ?: "표시할 내용이 없습니다"}",
                color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(24.dp),
            )
        }
        else -> EpubBody(book, content, subject, sessionId, pen, onQuote, header, onSpot, jump)
    }
}

@Composable
private fun EpubBody(
    book: Ebook,
    content: EpubContent,
    subject: String,
    sessionId: Long,
    pen: MarkPen,
    onQuote: (String) -> Unit,
    header: @Composable (@Composable RowScope.() -> Unit) -> Unit,
    onSpot: (BookSpot?) -> Unit,
    jump: BookJump?,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dao = remember { AppDatabase.get(ctx).ebooks() }
    val blocks = content.blocks
    val language = book.language.ifBlank { content.language }
    val original = book.isOriginal

    val marks = remember(book.id, sessionId) { EbookMarks(book.id, sessionId, dao) }
    LaunchedEffect(book.id) { marks.load { u, a -> blocks.resolve(u, a) } }
    val listState = rememberLazyListState(book.lastPosition.coerceIn(0, blocks.size - 1), book.lastOffset)
    SavePosition(book.id, listState)
    ReportSpot(book.id, listState, onSpot) { i ->
        val ch = content.chapters.lastOrNull { it.startIndex <= i }?.title?.takeIf { it.isNotBlank() }
        val pct = if (blocks.size <= 1) 100 else i * 100 / (blocks.size - 1)
        BookSpot(book.id, i, blocks[i].anchor(), listOfNotNull(ch?.take(30), "$pct%").joinToString(" · "))
    }
    LaunchedEffect(jump?.nonce) { jump?.let { listState.scrollToItem(blocks.resolve(it.unit, it.anchor)) } }

    var translateAll by remember { mutableStateOf(false) }
    val opened = remember { mutableStateMapOf<Int, Boolean>() }
    val translations = remember { mutableStateMapOf<Int, Trans>() }
    var menuAt by remember { mutableStateOf<Int?>(null) }
    var asking by remember { mutableStateOf<AskContext?>(null) }
    val textOf = { k: Int -> when (val b = blocks.getOrNull(k)) { is Block.Para -> b.text; is Block.Heading -> b.text; else -> "" } }
    /** [i] 문단에 대해 묻기. null 이면 지금 화면에 보이는 부분 */
    fun ask(i: Int?) {
        val center = i ?: listState.centerItem()
        val chapter = content.chapters.lastOrNull { it.startIndex <= center }?.title.orEmpty()
        val pct = if (blocks.size <= 1) 100 else center * 100 / (blocks.size - 1)
        val where = listOf(chapter.take(40), "$pct%").filter { it.isNotBlank() }.joinToString(" · ")
        fun join(r: IntRange) = r.filter { it in blocks.indices }.map(textOf).filter { it.isNotBlank() }.joinToString("\n\n")
        scope.launch {
            val img = (blocks.getOrNull(center) as? Block.Image)?.let { withContext(Dispatchers.IO) { decodeScaled(it.path, 1400) } }
            asking = if (i != null) AskContext(
                book.title, book.author, where, passage = textOf(i), before = join(i - 3 until i).takeLast(3000),
                after = join(i + 1..i + 2).take(2000), image = img, original = original, focused = true,
            ) else {
                val vis = listState.layoutInfo.visibleItemsInfo.map { it.index }
                val r = (vis.minOrNull() ?: center)..(vis.maxOrNull() ?: center)
                AskContext(
                    book.title, book.author, where, passage = join(r).take(6000), before = join(r.first - 2 until r.first).takeLast(2000),
                    after = join(r.last + 1..r.last + 1).take(1500), image = img, original = original, focused = false,
                )
            }
        }
    }
    var wordsFor by remember { mutableStateOf<Int?>(null) }
    var word by remember { mutableStateOf<Triple<Int, IntRange, String>?>(null) } // 블록, 범위, 문장
    var lookup by remember { mutableStateOf<Pair<String, String>?>(null) }        // 단어, 문장
    val downloading by TranslatorService.downloading.collectAsState()
    val speaker = remember(language) { Speaker(ctx, language) }
    DisposableEffect(speaker) { onDispose { speaker.shutdown() } }

    fun translate(i: Int) {
        val text = (blocks.getOrNull(i) as? Block.Para)?.text ?: (blocks.getOrNull(i) as? Block.Heading)?.text ?: return
        translations[i] = Trans.Loading
        scope.launch {
            translations[i] = try { Trans.Done(TranslatorService.translate(text, language)) } catch (e: Exception) { Trans.Error(e.message ?: "번역 실패") }
        }
    }

    // 글자 크기 = 문단 폭 × fontScale (폭에 비례해야 화면 크기가 바뀌어도 줄바꿈과 표기 위치가 그대로)
    val denom = (1f / book.fontScale).roundToInt()
    val widthRef = remember { floatArrayOf(0f) }            // 지금 문단 폭(px). 표기 옮기기에 쓴다
    val measurer = rememberTextMeasurer(cacheSize = 0)
    var reflowing by remember { mutableStateOf(false) }
    fun changeFont(newDenom: Int) {
        val oldScale = book.fontScale
        val newScale = 1f / newDenom.coerceIn(18, 48)
        if (newScale == oldScale || reflowing) return
        val w = widthRef[0]
        scope.launch {
            // 표기가 있는 문단은 옛 글자 배치에서 새 글자 배치로 표기를 옮긴다 (그림 표기는 글자 크기와 무관)
            if (!marks.isEmpty && w > 0f) {
                reflowing = true
                val todo = marks.strokes.toMap().filterValues { it.isNotEmpty() }
                val moved = withContext(Dispatchers.Default) {
                    todo.mapNotNull { (unit, list) ->
                        val b = blocks.getOrNull(unit) ?: return@mapNotNull null
                        val text = (b as? Block.Para)?.text ?: (b as? Block.Heading)?.text ?: return@mapNotNull null
                        val c = Constraints(minWidth = w.toInt(), maxWidth = w.toInt())
                        fun layout(scale: Float) = measurer.measure(
                            AnnotatedString(text), bookTextStyle(b, with(density) { (w * scale).toSp() }), constraints = c,
                        )
                        runCatching { unit to MarkReflow.reflow(list, layout(oldScale), layout(newScale), w, newScale / oldScale) }.getOrNull()
                    }
                }
                moved.forEach { (unit, list) -> marks.set(unit, blocks[unit].anchor(), list, record = false) }
                marks.flushNow()
                reflowing = false
            }
            dao.update(book.copy(fontScale = newScale))
        }
    }

    header {
        if (content.chapters.size > 1) {
            var toc by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { toc = true }) { Icon(Icons.AutoMirrored.Filled.List, "목차") }
                DropdownMenu(expanded = toc, onDismissRequest = { toc = false }, modifier = Modifier.heightIn(max = 480.dp)) {
                    val cur = listState.firstVisibleItemIndex
                    val curCh = content.chapters.indexOfLast { it.startIndex <= cur }
                    content.chapters.forEachIndexed { k, ch ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    ch.title, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 320.dp),
                                    fontWeight = if (k == curCh) FontWeight.Bold else FontWeight.Normal,
                                )
                            },
                            onClick = { toc = false; scope.launch { listState.scrollToItem(ch.startIndex) } },
                        )
                    }
                }
            }
        }
        IconButton(onClick = { ask(null) }) { Icon(Icons.Default.QuestionAnswer, "지금 보는 부분에 대해 AI에게 질문") }
        if (original) FilledTonalIconToggleButton(checked = translateAll, onCheckedChange = { translateAll = it }) {
            Icon(Icons.Default.Translate, if (translateAll) "모든 문단 해석 숨기기" else "모든 문단 해석 보기")
        }
        if (reflowing) CircularProgressIndicator(Modifier.padding(horizontal = 8.dp).size(18.dp), strokeWidth = 2.dp)
        IconButton(enabled = !reflowing, onClick = { changeFont(denom + 3) }) { Icon(Icons.Default.TextDecrease, "글자 작게") }
        IconButton(enabled = !reflowing, onClick = { changeFont(denom - 3) }) { Icon(Icons.Default.TextIncrease, "글자 크게") }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val padH = 18.dp
        val blockWidthPx = with(density) { (maxWidth - padH * 2).toPx() }.coerceAtLeast(100f)
        widthRef[0] = blockWidthPx
        val fontSp = with(density) { (blockWidthPx * book.fontScale).toSp() }
        fun styleFor(b: Block): TextStyle = bookTextStyle(b, fontSp)
        val paraGapPx = blockWidthPx * book.fontScale * 0.8f
        val paraGap = with(density) { paraGapPx.toDp() }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = padH, end = padH, top = 12.dp, bottom = 48.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(blocks) { i, block ->
                val strokes = marks.strokes[i].orEmpty()
                val onStrokes = { l: List<com.studynote.app.note.Stroke> -> marks.set(i, block.anchor(), l) }
                when (block) {
                    is Block.Image -> Box {
                        BookImage(
                            block.path, Modifier.padding(vertical = paraGap / 2),
                        ) { m -> m.markable(strokes, pen, onStrokes, onLongPress = { menuAt = i }) }
                        DropdownMenu(expanded = menuAt == i, onDismissRequest = { menuAt = null }) {
                            DropdownMenuItem(text = { Text("이 그림에 대해 AI에게 질문") }, onClick = { menuAt = null; ask(i) })
                            if (strokes.isNotEmpty()) DropdownMenuItem(
                                text = { Text("이 그림 표기 지우기", color = MaterialTheme.colorScheme.error) },
                                onClick = { menuAt = null; marks.set(i, block.anchor(), emptyList()) },
                            )
                        }
                    }
                    is Block.Para, is Block.Heading -> {
                        val text = if (block is Block.Para) block.text else (block as Block.Heading).text
                        Column(Modifier.padding(top = if (block is Block.Heading) paraGap else 0.dp, bottom = paraGap)) {
                            Box {
                                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                                val sel = word?.takeIf { it.first == i }?.second
                                val annotated = remember(text, sel) {
                                    buildAnnotatedString {
                                        append(text)
                                        if (sel != null && sel.last < text.length) addStyle(SpanStyle(background = WORD_HL), sel.first, sel.last + 1)
                                    }
                                }
                                Text(
                                    annotated, style = styleFor(block), onTextLayout = { layout = it },
                                    modifier = Modifier.fillMaxWidth().markable(
                                        strokes, pen, onStrokes,
                                        onTap = if (!original) null else { pos ->
                                            layout?.let { l ->
                                                val off = l.getOffsetForPosition(pos)
                                                val line = l.getLineForOffset(off)
                                                val inLine = pos.x <= l.getLineRight(line) + 12f && pos.x >= l.getLineLeft(line) - 12f
                                                val range = if (inLine) wordRangeAt(text, off) else null
                                                if (range != null) {
                                                    val sentence = sentenceAround(text, range)
                                                    word = Triple(i, range, sentence)
                                                    lookup = text.substring(range.first, range.last + 1) to sentence
                                                }
                                            }
                                        },
                                        onLongPress = { menuAt = i },
                                    ),
                                )
                                DropdownMenu(expanded = menuAt == i, onDismissRequest = { menuAt = null }) {
                                    if (original && !translateAll) DropdownMenuItem(
                                        text = { Text(if (opened[i] == true) "해석 숨기기" else "해석 보기") },
                                        onClick = { menuAt = null; if (opened[i] == true) opened.remove(i) else opened[i] = true },
                                    )
                                    if (original) DropdownMenuItem(text = { Text("이 문단의 단어 보기") }, onClick = { menuAt = null; wordsFor = i })
                                    DropdownMenuItem(text = { Text("AI에게 질문") }, onClick = { menuAt = null; ask(i) })
                                    DropdownMenuItem(text = { Text("노트에 옮겨 쓰기") }, onClick = { menuAt = null; onQuote(text) })
                                    (translations[i] as? Trans.Done)?.let { t ->
                                        DropdownMenuItem(text = { Text("해석을 노트에 옮겨 쓰기") }, onClick = { menuAt = null; onQuote(t.text) })
                                    }
                                    if (strokes.isNotEmpty()) DropdownMenuItem(
                                        text = { Text("이 문단 표기 지우기", color = MaterialTheme.colorScheme.error) },
                                        onClick = { menuAt = null; marks.set(i, block.anchor(), emptyList()) },
                                    )
                                }
                            }
                            if (original && (translateAll || opened[i] == true)) {
                                LaunchedEffect(i) { if (translations[i] == null) translate(i) }
                                TranslationBox(translations[i] ?: Trans.Loading, fontSp.value) { translate(i) }
                            }
                        }
                    }
                }
            }
        }

        // 진행률 / 번역 모델 상태
        val progress by remember(blocks.size) {
            derivedStateOf { if (blocks.size <= 1) 100 else listState.firstVisibleItemIndex * 100 / (blocks.size - 1) }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (downloading) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
                Spacer(Modifier.width(6.dp))
                Text("번역 모델 내려받는 중 (최초 1회)", fontSize = 11.sp, color = Color.Gray)
            }
            Spacer(Modifier.weight(1f))
            Surface(color = PANE_BG.copy(alpha = 0.9f), shape = RoundedCornerShape(10.dp)) {
                Text("$progress%", fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
    }

    lookup?.let { (w, sentence) ->
        EbookWordSheet(
            word = w, sentence = sentence, language = language, speaker = speaker,
            onSaveCard = { front, back ->
                StudyApp.appScope.launch {
                    AppDatabase.get(ctx).study().insertCards(
                        listOf(Flashcard(sessionId = sessionId, subject = subject, front = front, back = back, dueEpochDay = LocalDate.now().toEpochDay() + 1))
                    )
                }
                Toast.makeText(ctx, "복습 카드에 추가했습니다 (내일 복습)", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { lookup = null; word = null; speaker.stop() },
        )
    }
    asking?.let { a -> BookAskSheet(a, onQuote = onQuote, onDismiss = { asking = null }) }
    wordsFor?.let { i ->
        val text = (blocks.getOrNull(i) as? Block.Para)?.text ?: (blocks.getOrNull(i) as? Block.Heading)?.text.orEmpty()
        ParagraphWordsSheet(
            text = text, language = language,
            onWord = { w -> wordsFor = null; lookup = w to sentenceAroundWord(text, w) },
            onDismiss = { wordsFor = null },
        )
    }
}

/** 교재 문단·제목 글자 모양. 표기 옮기기(MarkReflow)도 같은 모양으로 재야 하므로 한곳에 둔다 */
private fun bookTextStyle(b: Block, fontSp: TextUnit): TextStyle {
    val body = TextStyle(fontSize = fontSp, lineHeight = fontSp * 1.6f, fontFamily = FontFamily.Serif, color = Color(0xFF1F1F1F))
    if (b !is Block.Heading) return body
    val s = when (b.level) { 1 -> 1.45f; 2 -> 1.3f; 3 -> 1.18f; else -> 1.08f }
    return body.copy(fontSize = fontSp * s, lineHeight = fontSp * s * 1.3f, fontWeight = FontWeight.Bold)
}

/** 단어 목록에서 고른 단어가 들어 있는 문장 */
private fun sentenceAroundWord(text: String, w: String): String {
    val idx = text.indexOf(w, ignoreCase = true)
    return if (idx < 0) "" else sentenceAround(text, idx until idx + w.length)
}

@Composable
private fun TranslationBox(state: Trans, fontSize: Float, onRetry: () -> Unit) {
    Surface(color = TRANS_BG, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            when (state) {
                Trans.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("해석 중…", color = Color.Gray, fontSize = (fontSize * 0.85f).sp)
                }
                is Trans.Done -> Text(state.text, fontSize = (fontSize * 0.88f).sp, lineHeight = (fontSize * 0.88f * 1.55f).sp, color = Color(0xFF26443A))
                is Trans.Error -> Text(
                    "${state.message} · 눌러서 다시 시도", color = MaterialTheme.colorScheme.error, fontSize = 13.sp,
                    modifier = Modifier.clickable(onClick = onRetry),
                )
            }
        }
    }
}

/** EPUB 안의 그림 (폭에 맞춰 줄여 읽음) */
@Composable
private fun BookImage(path: String, modifier: Modifier, mark: (Modifier) -> Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val maxPx = constraints.maxWidth.coerceAtLeast(1)
        val bmp by produceState<Bitmap?>(null, path, maxPx) {
            value = withContext(Dispatchers.IO) { decodeScaled(path, maxPx) }
        }
        val b = bmp
        if (b == null) Box(Modifier.fillMaxWidth().height(160.dp).background(Color(0x11000000)))
        else Image(
            b.asImageBitmap(), null, contentScale = ContentScale.FillWidth,
            modifier = mark(Modifier.fillMaxWidth().aspectRatio(b.width / b.height.toFloat().coerceAtLeast(1f))),
        )
    }
}

private fun decodeScaled(path: String, maxW: Int): Bitmap? = runCatching {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, o)
    var sample = 1
    while (o.outWidth / (sample * 2) >= maxW) sample *= 2
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

// ───────────────────────── PDF ─────────────────────────

/** PdfRenderer 는 한 번에 한 쪽만 열 수 있으므로 Mutex 로 차례를 지킨다 (ebookreader 의 PdfDoc) */
private class PdfDoc(file: File) {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(pfd)
    private val mutex = Mutex()
    private var closed = false
    val pageCount: Int = renderer.pageCount

    suspend fun render(index: Int, width: Int): Bitmap? = mutex.withLock {
        if (closed) return@withLock null
        withContext(Dispatchers.IO) {
            renderer.openPage(index).use { page ->
                val h = (width * page.height / page.width.toFloat()).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }

    suspend fun close() = mutex.withLock {
        if (!closed) { closed = true; renderer.close(); pfd.close() }
    }
}

@Composable
private fun PdfPane(
    book: Ebook, sessionId: Long, pen: MarkPen, header: @Composable (@Composable RowScope.() -> Unit) -> Unit,
    onSpot: (BookSpot?) -> Unit, jump: BookJump?, onQuote: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val dao = remember { AppDatabase.get(ctx).ebooks() }
    val doc = remember(book.id) { runCatching { PdfDoc(File(book.path)) }.getOrNull() }
    DisposableEffect(doc) { onDispose { if (doc != null) StudyApp.appScope.launch { runCatching { doc.close() } } } }
    val pages = doc?.pageCount ?: 0
    val marks = remember(book.id, sessionId) { EbookMarks(book.id, sessionId, dao) }
    LaunchedEffect(book.id) { marks.load { u, _ -> u } }
    val listState = rememberLazyListState(book.lastPosition.coerceIn(0, (pages - 1).coerceAtLeast(0)), book.lastOffset)
    SavePosition(book.id, listState)
    ReportSpot(book.id, listState, onSpot) { i -> if (i < pages) BookSpot(book.id, i, "", "${i + 1}쪽") else null }
    LaunchedEffect(jump?.nonce) { jump?.let { if (pages > 0) listState.scrollToItem(it.unit.coerceIn(0, pages - 1)) } }
    var menuAt by remember { mutableStateOf<Int?>(null) }
    var asking by remember { mutableStateOf<AskContext?>(null) }
    val askScope = rememberCoroutineScope()
    /** [page] 쪽 그림을 보내 묻는다 (PDF 는 글자를 꺼내지 않으므로 그림으로) */
    fun ask(page: Int) {
        val d = doc ?: return
        askScope.launch {
            val img = runCatching { d.render(page, 1400) }.getOrNull()
            if (img == null) { Toast.makeText(ctx, "이 쪽을 그리지 못했습니다", Toast.LENGTH_SHORT).show(); return@launch }
            asking = AskContext(book.title, book.author, "${page + 1}쪽", passage = "", image = img, focused = false)
        }
    }

    header {
        if (pages > 0) IconButton(onClick = { ask(listState.centerItem()) }) { Icon(Icons.Default.QuestionAnswer, "지금 보는 쪽에 대해 AI에게 질문") }
        if (pages > 0) Text(
            "${listState.firstVisibleItemIndex + 1} / $pages", style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
    if (doc == null) {
        Text("PDF 를 열 수 없습니다", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(24.dp))
        return
    }
    asking?.let { a -> BookAskSheet(a, onQuote = onQuote, onDismiss = { asking = null }) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFFE6E6E6))) {
        val pad = 8.dp
        val widthPx = with(LocalDensity.current) { (maxWidth - pad * 2).toPx() }.roundToInt().coerceIn(200, 2000)
        LazyColumn(
            state = listState, contentPadding = PaddingValues(pad), verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(pages) { i ->
                val bmp by produceState<Bitmap?>(null, i, widthPx) { value = runCatching { doc.render(i, widthPx) }.getOrNull() }
                val strokes = marks.strokes[i].orEmpty()
                Box {
                    val b = bmp
                    if (b == null) Box(Modifier.fillMaxWidth().aspectRatio(1f / 1.414f).background(Color.White))
                    else Image(
                        b.asImageBitmap(), "${i + 1}쪽", contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth().aspectRatio(b.width / b.height.toFloat())
                            .markable(strokes, pen, { marks.set(i, "", it) }, onLongPress = { menuAt = i }),
                    )
                    Text(
                        "${i + 1}", fontSize = 11.sp, color = Color.Gray,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                    )
                    DropdownMenu(expanded = menuAt == i, onDismissRequest = { menuAt = null }) {
                        DropdownMenuItem(text = { Text("이 쪽에 대해 AI에게 질문") }, onClick = { menuAt = null; ask(i) })
                        DropdownMenuItem(
                            text = { Text(if (strokes.isEmpty()) "이 쪽에 표기가 없습니다" else "이 쪽 표기 지우기") },
                            enabled = strokes.isNotEmpty(),
                            onClick = { menuAt = null; marks.set(i, "", emptyList()) },
                        )
                    }
                }
            }
        }
    }
}
