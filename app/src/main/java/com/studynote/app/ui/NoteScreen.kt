package com.studynote.app.ui

import android.Manifest
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Constraints
import com.studynote.app.ai.Transcriber
import com.studynote.app.data.BoardPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoFixNormal
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.foundation.layout.widthIn
import com.studynote.app.data.NoteBookRef
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.studynote.app.StudyApp
import com.studynote.app.ai.ActiveClass
import com.studynote.app.audio.RecordingController
import com.studynote.app.data.NotePage
import com.studynote.app.data.Recording
import com.studynote.app.data.Repo
import com.studynote.app.data.Session
import com.studynote.app.note.InkCodec
import com.studynote.app.note.PageView
import com.studynote.app.note.PaperStyle
import com.studynote.app.note.Stroke
import com.studynote.app.note.Tool
import com.studynote.app.settings.AppSettings
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

private val PEN_COLORS = listOf(Color.Black, Color(0xFF1E40AF), Color(0xFFDC2626), Color(0xFF15803D), Color(0xFF7C3AED))
private val HIGHLIGHT_COLORS = listOf(Color(0xFFFFEB3B), Color(0xFF80DEEA), Color(0xFFA5D6A7), Color(0xFFF8BBD0))
private val WIDTHS = listOf(2.5f to "가늘게", 4f to "보통", 7f to "굵게")

@Composable
fun NoteScreen(
    sessionId: Long,
    initialPage: Int,
    onBack: () -> Unit,
    openCamera: (pageId: Long?) -> Unit,
    onEnded: () -> Unit,
) {
    val ctx = LocalContext.current
    val repo = remember { Repo(ctx) }
    val settings = remember { AppSettings(ctx) }
    val scope = rememberCoroutineScope()

    var session by remember { mutableStateOf<Session?>(null) }
    var pages by remember { mutableStateOf<List<NotePage>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }
    var tool by remember { mutableStateOf(Tool.PEN) }
    var color by remember { mutableStateOf(PEN_COLORS[0]) }
    var hlColor by remember { mutableStateOf(HIGHLIGHT_COLORS[0]) }
    var width by remember { mutableFloatStateOf(4f) }
    var paper by remember { mutableStateOf(PaperStyle.LINED) }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<BoardPhoto?>(null) }
    val rec by RecordingController.state.collectAsState()
    val recordings by remember { repo.db.media().observeRecordings(sessionId) }.collectAsState(emptyList())
    val photos by remember { repo.db.media().observePhotos(sessionId) }.collectAsState(emptyList())
    var elapsed by remember { mutableLongStateOf(0L) }
    var level by remember { mutableFloatStateOf(0f) }
    // 교재 ebook (과목에 등록한 EPUB/PDF 를 필기 옆에 펼쳐 봄)
    val panePrefs = remember { ctx.getSharedPreferences("ebook_pane", android.content.Context.MODE_PRIVATE) }
    // 과목에 교재가 있으면 기본으로 펼친다. 그 과목에서 닫으면 다음에도 닫힌 채로 시작
    val subjectKey = session?.subject
    var bookOn by remember(subjectKey) { mutableStateOf(subjectKey != null && panePrefs.getBoolean("open_$subjectKey", true)) }
    var paneRatio by remember { mutableFloatStateOf(panePrefs.getFloat("ratio", 0.5f)) }
    var shelfOpen by remember { mutableStateOf(false) }
    val subjectBooks by remember(session?.subject) {
        session?.subject?.let { repo.db.ebooks().observeForSubject(it) } ?: flowOf(emptyList())
    }.collectAsState(emptyList())
    fun setBookOn(on: Boolean) {
        bookOn = on
        subjectKey?.let { panePrefs.edit().putBoolean("open_$it", on).apply() }
    }
    // 노트를 쓰는 동안 보던 교재 위치 (페이지별 기록)
    var bookSpot by remember { mutableStateOf<BookSpot?>(null) }
    var bookJump by remember { mutableStateOf<BookJump?>(null) }
    val bookRefs by remember { repo.db.ebooks().observeRefs(sessionId) }.collectAsState(emptyList())
    val recordedRefs = remember { mutableSetOf<Triple<Long, Long, Int>>() }
    val player = remember { SessionAudioPlayer() }
    var playing by remember { mutableStateOf(false) }
    player.onStateChanged = { playing = it }

    val recordingHere = rec.recording && rec.sessionId == sessionId
    val recordingElsewhere = rec.recording && rec.sessionId != sessionId

    // 페이지 = 종이 + 키보드 텍스트 + 펜 필기 3겹
    val pageView = remember {
        PageView(ctx).apply {
            ink.penOnly = settings.penOnly
            ink.audioClock = { RecordingController.timelineMs(sessionId) }
        }
    }
    val inkView = pageView.ink
    // 키보드로 입력한 시점의 녹음 위치 (페이지별, 이번 화면에서)
    val textAudio = remember { mutableMapOf<Long, Pair<Long, Long>>() }

    fun currentPage() = pages.getOrNull(index)

    /** 필기·입력할 때: 지금 페이지에 교재 화면 가운데 위치를 기록 (같은 곳은 한 번만) */
    fun recordBookSpot() {
        val page = currentPage() ?: return
        val spot = bookSpot ?: return
        if (!recordedRefs.add(Triple(page.id, spot.ebookId, spot.unit))) return
        StudyApp.appScope.launch {
            repo.db.ebooks().addRef(NoteBookRef(page.id, spot.ebookId, spot.unit, sessionId, spot.anchor, spot.label))
        }
    }

    /** 현재 페이지의 펜 필기 + 키보드 텍스트를 저장 */
    fun persistCurrent(w: Int? = null, h: Int? = null) {
        val page = currentPage() ?: return
        val strokes = inkView.strokes()
        val typed = pageView.text.text.toString()
        val audio = strokes.map { it.audioMs }.filter { it >= 0 }.toMutableList()
        textAudio[page.id]?.let { audio += it.first; audio += it.second }
        if (typed.isNotBlank()) { page.firstAudioMs?.let { audio += it }; page.lastAudioMs?.let { audio += it } }
        val updated = page.copy(
            strokesJson = InkCodec.encode(strokes), typedText = typed,
            width = w ?: page.width.takeIf { it > 0 } ?: inkView.width,
            height = h ?: page.height.takeIf { it > 0 } ?: inkView.height,
            firstAudioMs = audio.minOrNull(), lastAudioMs = audio.maxOrNull(),
            updatedAt = System.currentTimeMillis(),
        )
        pages = pages.map { if (it.id == page.id) updated else it }
        StudyApp.appScope.launch { repo.db.pages().update(updated) }
    }

    // 페이지 저장 (디바운스)
    var saveJob by remember { mutableStateOf<Job?>(null) }
    fun saveSoon() {
        saveJob?.cancel()
        saveJob = scope.launch { delay(800); persistCurrent() }
    }

    fun saveNow() {
        saveJob?.cancel()
        persistCurrent()
    }

    fun showPage(i: Int) {
        val p = pages.getOrNull(i) ?: return
        index = i
        pageView.text.setPageText(p.typedText)
        inkView.setPage(p.strokesJson, p.width, p.height)
        canUndo = false; canRedo = false
    }

    fun goTo(i: Int) {
        if (i == index || i !in pages.indices) return
        saveNow(); showPage(i)
    }

    fun newPage() {
        saveNow()
        scope.launch {
            repo.addPage(sessionId)
            pages = repo.db.pages().forSession(sessionId)
            showPage(pages.lastIndex)
        }
    }

    // 녹음 권한
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true) {
            scope.launch { RecordingController.start(ctx, sessionId, repo.nextRecordingOffset(sessionId)) }
        } else Toast.makeText(ctx, "녹음하려면 마이크 권한이 필요합니다", Toast.LENGTH_LONG).show()
    }
    fun startRecording() {
        player.pause()
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            scope.launch { RecordingController.start(ctx, sessionId, repo.nextRecordingOffset(sessionId)) }
        } else permLauncher.launch(perms.toTypedArray())
    }

    // 최초 로드
    LaunchedEffect(sessionId) {
        session = repo.db.sessions().get(sessionId)
        pages = repo.db.pages().forSession(sessionId)
        if (pages.isEmpty()) { repo.addPage(sessionId); pages = repo.db.pages().forSession(sessionId) }
        showPage(if (initialPage in pages.indices) initialPage else pages.lastIndex)
        val s = session
        if (s != null && settings.autoRecord && s.endedAt == null &&
            s.dateEpochDay == LocalDate.now().toEpochDay() && !RecordingController.isRecording
        ) startRecording()
    }

    // 수업 중 표시 + 화면 꺼짐 방지
    // 키보드가 올라와도 페이지 크기는 그대로 두고 화면만 밀어 올림 (펜 첨삭 위치 유지)
    DisposableEffect(Unit) {
        val window = (ctx as? android.app.Activity)?.window
        val old = window?.attributes?.softInputMode
        window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        onDispose { if (old != null) window.setSoftInputMode(old) }
    }

    DisposableEffect(sessionId) {
        ActiveClass.openNoteSessionId = sessionId
        pageView.keepScreenOn = true
        onDispose {
            saveNow()
            player.release()
            if (ActiveClass.openNoteSessionId == sessionId) ActiveClass.openNoteSessionId = null
        }
    }

    // 녹음 시간/레벨 표시
    LaunchedEffect(recordingHere) {
        while (recordingHere) {
            elapsed = RecordingController.timelineMs(sessionId).coerceAtLeast(0)
            level = RecordingController.level()
            delay(200)
        }
    }

    inkView.tool = tool
    // 텍스트 도구일 때만 키보드 입력 레이어 활성화 (키보드 표시), 다른 도구로 바꾸면 키보드 숨김
    LaunchedEffect(tool) { pageView.setTextMode(tool == Tool.TEXT) }
    inkView.penColor = (if (tool == Tool.HIGHLIGHTER) hlColor else color).toArgb()
    inkView.penWidth = if (tool == Tool.HIGHLIGHTER) width * 4f else width
    pageView.paper = paper
    inkView.onStrokesChanged = {
        canUndo = inkView.canUndo(); canRedo = inkView.canRedo()
        recordBookSpot()
        saveSoon()
    }
    pageView.text.onTextEdited = {
        val ms = RecordingController.timelineMs(sessionId)
        val id = currentPage()?.id
        if (ms >= 0 && id != null) {
            val r = textAudio[id]
            textAudio[id] = if (r == null) ms to ms else minOf(r.first, ms) to maxOf(r.second, ms)
        }
        recordBookSpot()
        saveSoon()
    }
    pageView.text.onOverflow = {
        Toast.makeText(ctx, "페이지가 가득 찼습니다. '다음 장'으로 넘겨서 계속 입력하세요", Toast.LENGTH_SHORT).show()
    }
    inkView.onPageSizeKnown = { w, h ->
        currentPage()?.let { p -> if (p.width == 0) persistCurrent(w, h) }
    }
    inkView.onSwipe = { dir -> goTo(index + dir) }
    inkView.onStrokeTapped = { s: Stroke ->
        if (recordings.isEmpty()) Toast.makeText(ctx, "녹음이 없습니다", Toast.LENGTH_SHORT).show()
        else player.playAt(s.audioMs, recordings)
    }

    BackHandler { saveNow(); onBack() }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        // ── 1행: 제목 / 페이지 / 카메라 / 녹음 / 종료
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { saveNow(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") }
            Column(Modifier.weight(1f)) {
                Text(session?.subject ?: "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(session?.title ?: "", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // 페이지 이동
            IconButton(onClick = { goTo(index - 1) }, enabled = index > 0) { Icon(Icons.AutoMirrored.Filled.NavigateBefore, "이전 페이지") }
            Text("${index + 1} / ${pages.size}", style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { goTo(index + 1) }, enabled = index < pages.lastIndex) { Icon(Icons.AutoMirrored.Filled.NavigateNext, "다음 페이지") }
            // 이 페이지를 쓸 때 보던 교재 위치 → 누르면 교재를 그곳으로
            val pageRefs = bookRefs.filter { it.pageId == currentPage()?.id }
            if (pageRefs.isNotEmpty() && subjectBooks.isNotEmpty()) {
                var refMenu by remember { mutableStateOf(false) }
                fun open(r: NoteBookRef) {
                    setBookOn(true)
                    bookJump = BookJump(r.ebookId, r.unit, r.anchor, (bookJump?.nonce ?: 0) + 1)
                }
                Box {
                    AssistChip(
                        onClick = { if (pageRefs.size == 1) open(pageRefs[0]) else refMenu = true },
                        leadingIcon = { Icon(Icons.Default.Bookmark, null, Modifier.size(16.dp)) },
                        label = {
                            Text(
                                pageRefs.last().label + if (pageRefs.size > 1) " 외 ${pageRefs.size - 1}" else "",
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp),
                            )
                        },
                    )
                    DropdownMenu(expanded = refMenu, onDismissRequest = { refMenu = false }) {
                        Text(
                            "이 페이지를 쓸 때 본 교재", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                        pageRefs.forEach { r ->
                            val title = subjectBooks.firstOrNull { it.id == r.ebookId }?.title.orEmpty()
                            DropdownMenuItem(
                                text = { Text(if (subjectBooks.size > 1) "$title · ${r.label}" else r.label) },
                                onClick = { refMenu = false; open(r) },
                            )
                        }
                    }
                }
            }
            FilledTonalButton(onClick = { newPage() }) {
                Icon(Icons.Default.NoteAdd, null); Spacer(Modifier.width(4.dp)); Text("다음 장")
            }
            Spacer(Modifier.width(8.dp))
            FilterChip(
                selected = bookOn && subjectBooks.isNotEmpty(),
                onClick = { if (subjectBooks.isEmpty()) shelfOpen = true else setBookOn(!bookOn) },
                leadingIcon = { Icon(Icons.Default.AutoStories, null) },
                label = { Text(if (subjectBooks.isEmpty()) "교재 등록" else "교재") },
            )
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = { saveNow(); openCamera(currentPage()?.id) }) {
                Icon(Icons.Default.CameraAlt, null); Spacer(Modifier.width(4.dp)); Text("칠판 ${photos.size}")
            }
            Spacer(Modifier.width(8.dp))
            // 녹음
            if (recordingHere) {
                Surface(color = Color(0xFFFFEBEE), shape = CircleShape) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FiberManualRecord, null, tint = if (rec.paused) Color.Gray else Color.Red,
                            modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(formatDuration(elapsed), fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(6.dp))
                        LinearProgressIndicator(progress = { (level * 3f).coerceIn(0f, 1f) }, modifier = Modifier.width(40.dp))
                        IconButton(onClick = { RecordingController.togglePause() }) {
                            Icon(if (rec.paused) Icons.Default.PlayArrow else Icons.Default.Pause, if (rec.paused) "재개" else "일시정지")
                        }
                        IconButton(onClick = { RecordingController.stop(ctx) }) { Icon(Icons.Default.Stop, "녹음 정지") }
                    }
                }
            } else {
                Button(
                    onClick = { startRecording() },
                    enabled = !recordingElsewhere,
                ) {
                    Icon(Icons.Default.FiberManualRecord, null, tint = Color(0xFFFF8A80)); Spacer(Modifier.width(4.dp))
                    Text(if (recordingElsewhere) "다른 노트 녹음 중" else if (recordings.isEmpty()) "녹음" else "이어서 녹음")
                }
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { confirmEnd = true }) { Text("수업 종료") }
        }
        HorizontalDivider()
        // ── 2행: 필기 도구
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ToolToggle(tool == Tool.PEN, { tool = Tool.PEN }) { Icon(Icons.Default.Create, "펜") }
            ToolToggle(tool == Tool.HIGHLIGHTER, { tool = Tool.HIGHLIGHTER }) { Icon(Icons.Default.BorderColor, "형광펜") }
            ToolToggle(tool == Tool.ERASER, { tool = Tool.ERASER }) { Icon(Icons.Default.AutoFixNormal, "지우개") }
            ToolToggle(tool == Tool.TEXT, {
                tool = if (tool == Tool.TEXT) Tool.PEN else Tool.TEXT
            }) { Icon(Icons.Default.Keyboard, "키보드로 입력") }
            ToolToggle(tool == Tool.LISTEN, {
                tool = if (tool == Tool.LISTEN) Tool.PEN else Tool.LISTEN
                if (tool == Tool.LISTEN) Toast.makeText(ctx, "필기를 누르면 그때의 녹음을 들려줍니다", Toast.LENGTH_SHORT).show()
                else player.pause()
            }) { Icon(Icons.Default.Headphones, "필기 시점 녹음 듣기") }
            if (playing) IconButton(onClick = { player.pause() }) { Icon(Icons.Default.Pause, "재생 정지") }
            VerticalDivider(Modifier.height(28.dp).padding(horizontal = 4.dp))
            val palette = if (tool == Tool.HIGHLIGHTER) HIGHLIGHT_COLORS else PEN_COLORS
            palette.forEach { c ->
                val selected = if (tool == Tool.HIGHLIGHTER) c == hlColor else c == color
                Box(
                    Modifier.size(32.dp).padding(3.dp)
                        .border(if (selected) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, CircleShape)
                        .padding(3.dp).background(c, CircleShape)
                        .clickable {
                            if (tool == Tool.HIGHLIGHTER) hlColor = c else { color = c; if (tool != Tool.PEN) tool = Tool.PEN }
                        }
                )
            }
            VerticalDivider(Modifier.height(28.dp).padding(horizontal = 4.dp))
            WIDTHS.forEach { (w, label) ->
                ToolToggle(width == w, { width = w }) {
                    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size((w * 2.2f).dp).background(Color.DarkGray, CircleShape))
                    }
                }
            }
            VerticalDivider(Modifier.height(28.dp).padding(horizontal = 4.dp))
            IconButton(onClick = {
                paper = PaperStyle.entries[(paper.ordinal + 1) % PaperStyle.entries.size]
            }) { Icon(Icons.Default.GridOn, "용지 스타일") }
            IconButton(onClick = { inkView.undoAction(); canUndo = inkView.canUndo(); canRedo = inkView.canRedo() }, enabled = canUndo) {
                Icon(Icons.AutoMirrored.Filled.Undo, "실행 취소")
            }
            IconButton(onClick = { inkView.redoAction(); canUndo = inkView.canUndo(); canRedo = inkView.canRedo() }, enabled = canRedo) {
                Icon(Icons.AutoMirrored.Filled.Redo, "다시 실행")
            }
            Spacer(Modifier.width(12.dp))
            Text(
                if (tool == Tool.TEXT) "키보드로 입력 중 · 펜 도구로 바꾸면 입력한 글 위에 바로 첨삭할 수 있습니다"
                else if (settings.penOnly) "S펜으로 필기 · 손가락 좌우 스와이프로 페이지 이동 · S펜 버튼 누르고 쓰면 지우개"
                else "S펜 버튼 누르고 쓰면 지우개",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline,
            )
        }
        // ── 필기 영역 + 칠판 사진 (세로 모드: 아래, 가로 모드: 오른쪽)
        val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val pageId = currentPage()?.id
        val pagePhotos = photos.filter { it.pageId == pageId || (it.pageId == null && index == 0) }
        val showStrip = photos.isNotEmpty()
        val showBook = bookOn && subjectBooks.isNotEmpty()
        val subject = session?.subject.orEmpty()
        Layout(
            content = {
                AndroidView(factory = { pageView })
                if (showStrip) BoardStrip(
                    photos = pagePhotos, vertical = landscape,
                    onOpen = { viewing = it },
                    onCapture = { saveNow(); openCamera(currentPage()?.id) },
                )
                if (showBook) EbookPane(
                    subject = subject, sessionId = sessionId,
                    pen = NotePen(tool, inkView.penColor, width, settings.penOnly),
                    onQuote = { quote ->
                        // 교재 문단(또는 해석)을 이 페이지의 키보드 텍스트 끝에 붙인다. 넘치면 PageTextView 가 되돌리고 알려 준다
                        val et = pageView.text
                        val cur = et.text.toString()
                        et.append((if (cur.isEmpty() || cur.endsWith("\n")) "" else "\n") + quote.trim() + "\n")
                    },
                    onManage = { shelfOpen = true },
                    onCycleWidth = {
                        paneRatio = when { paneRatio < 0.45f -> 0.5f; paneRatio < 0.55f -> 0.6f; else -> 0.4f }
                        panePrefs.edit().putFloat("ratio", paneRatio).apply()
                    },
                    onClose = { setBookOn(false) },
                    onSpot = { bookSpot = it },
                    jump = bookJump,
                )
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) { ms, c ->
            // 가로: [교재 | 필기 | 칠판], 세로: 교재 위 / 필기 / 칠판 아래
            val stripSize = if (!showStrip) 0 else if (landscape) 240.dp.roundToPx() else 168.dp.roundToPx()
            val paneSize = if (!showBook) 0 else ((if (landscape) c.maxWidth else c.maxHeight) * paneRatio).toInt()
            val pw = if (landscape) c.maxWidth - stripSize - paneSize else c.maxWidth
            val ph = if (landscape) c.maxHeight else c.maxHeight - stripSize - paneSize
            val page = ms[0].measure(Constraints.fixed(pw.coerceAtLeast(1), ph.coerceAtLeast(1)))
            val strip = if (showStrip) ms[1].measure(
                if (landscape) Constraints.fixed(stripSize, c.maxHeight) else Constraints.fixed(c.maxWidth, stripSize)
            ) else null
            val pane = if (showBook) ms[if (showStrip) 2 else 1].measure(
                if (landscape) Constraints.fixed(paneSize, c.maxHeight) else Constraints.fixed(c.maxWidth, paneSize)
            ) else null
            layout(c.maxWidth, c.maxHeight) {
                pane?.place(0, 0)
                if (landscape) {
                    page.place(paneSize, 0)
                    strip?.place(paneSize + pw, 0)
                } else {
                    page.place(0, paneSize)
                    strip?.place(0, paneSize + ph)
                }
            }
        }
    }

    viewing?.let { p ->
        val bmp by produceState<Bitmap?>(null, p.path) { value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(p.path) } }
        AlertDialog(
            onDismissRequest = { viewing = null },
            confirmButton = { TextButton(onClick = { viewing = null }) { Text("닫기") } },
            dismissButton = {
                TextButton(onClick = {
                    viewing = null
                    StudyApp.appScope.launch { repo.db.media().deletePhoto(p) }
                }) { Text("삭제", color = MaterialTheme.colorScheme.error) }
            },
            text = { bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit) } },
        )
    }

    if (shelfOpen && session != null) {
        EbookShelfDialog(
            subject = session!!.subject,
            onDismiss = { shelfOpen = false },
            onAdded = { setBookOn(true) },
        )
    }

    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text("수업을 마칠까요?") },
            text = {
                Text(
                    "녹음을 멈추고 노트를 저장합니다.\n" +
                        if (settings.autoQueueAi) "AI 정리는 수업 시간이 끝나고 Wi-Fi에 연결되면 자동으로 진행됩니다." else ""
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmEnd = false
                    saveNow()
                    scope.launch { repo.endSession(sessionId); onEnded() }
                }) { Text("수업 종료") }
            },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text("계속 필기") } },
        )
    }
}

@Composable
private fun ToolToggle(checked: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    FilledTonalIconToggleButton(checked = checked, onCheckedChange = { onClick() }, content = content)
}

/** 현재 페이지에서 찍은 칠판 사진 모음 (세로 모드: 페이지 아래 가로 줄, 가로 모드: 페이지 오른쪽 세로 줄) */
@Composable
private fun BoardStrip(photos: List<BoardPhoto>, vertical: Boolean, onOpen: (BoardPhoto) -> Unit, onCapture: () -> Unit) {
    val bg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    val gap = Arrangement.spacedBy(8.dp)
    val title: @Composable () -> Unit = {
        Text("이 페이지의 칠판 사진 ${photos.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
    }
    val addTile: @Composable (Modifier) -> Unit = { m ->
        Box(
            m.clip(RoundedCornerShape(8.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                .clickable(onClick = onCapture),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.CameraAlt, null, tint = MaterialTheme.colorScheme.outline)
                Text("칠판 촬영", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
    if (vertical) {
        Column(Modifier.fillMaxSize().background(bg).padding(8.dp)) {
            title(); Spacer(Modifier.height(6.dp))
            LazyColumn(verticalArrangement = gap) {
                items(photos, key = { it.id }) { p -> PhotoThumb(p, Modifier.fillMaxWidth().aspectRatio(4f / 3f)) { onOpen(p) } }
                item { addTile(Modifier.fillMaxWidth().height(72.dp)) }
            }
        }
    } else {
        Column(Modifier.fillMaxSize().background(bg).padding(horizontal = 8.dp, vertical = 6.dp)) {
            title(); Spacer(Modifier.height(4.dp))
            LazyRow(horizontalArrangement = gap, modifier = Modifier.weight(1f)) {
                items(photos, key = { it.id }) { p -> PhotoThumb(p, Modifier.fillMaxHeight().aspectRatio(4f / 3f)) { onOpen(p) } }
                item { addTile(Modifier.fillMaxHeight().width(96.dp)) }
            }
        }
    }
}

@Composable
private fun PhotoThumb(p: BoardPhoto, modifier: Modifier, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, p.path) { value = withContext(Dispatchers.IO) { decodeThumb(p.path, 480) } }
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFF263238)).clickable(onClick = onClick)) {
        bmp?.let { Image(it.asImageBitmap(), "칠판 사진", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        p.audioMs?.let {
            Text(
                Transcriber.mmss(it), color = Color.White, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            )
        }
    }
}

private fun decodeThumb(path: String, maxEdge: Int): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, o)
    var sample = 1
    while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxEdge) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}
