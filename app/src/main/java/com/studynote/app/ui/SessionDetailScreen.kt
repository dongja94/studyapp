package com.studynote.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.studynote.app.ai.AiPolicy
import com.studynote.app.ai.AiChoice
import com.studynote.app.ai.AiProviders
import com.studynote.app.ai.AiScheduler
import com.studynote.app.ai.ConnectorPrompts
import com.studynote.app.ai.StudyServer
import com.studynote.app.ai.Via
import com.studynote.app.ai.ServerSyncWorker
import com.studynote.app.settings.AppSettings
import com.studynote.app.ai.Transcriber
import com.studynote.app.ai.objects
import com.studynote.app.ai.strings
import com.studynote.app.data.AiStatus
import com.studynote.app.data.BoardPhoto
import com.studynote.app.data.NotePage
import com.studynote.app.data.QuizQuestion
import com.studynote.app.data.Repo
import com.studynote.app.note.InkCodec
import com.studynote.app.note.InkRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionDetailScreen(sessionId: Long, onBack: () -> Unit, openNote: (Int) -> Unit, openReview: () -> Unit) {
    val ctx = LocalContext.current
    val repo = remember { Repo(ctx) }
    val scope = rememberCoroutineScope()
    val session by remember { repo.db.sessions().observe(sessionId) }.collectAsState(null)
    val pages by remember { repo.db.pages().observeForSession(sessionId) }.collectAsState(emptyList())
    val photos by remember { repo.db.media().observePhotos(sessionId) }.collectAsState(emptyList())
    val recordings by remember { repo.db.media().observeRecordings(sessionId) }.collectAsState(emptyList())
    val result by remember { repo.db.study().observeResult(sessionId) }.collectAsState(null)
    val questions by remember { repo.db.study().observeQuestions(sessionId) }.collectAsState(emptyList())
    val cards by remember { repo.db.study().observeCards(sessionId) }.collectAsState(emptyList())
    val bookRefs by remember { repo.db.ebooks().observeRefs(sessionId) }.collectAsState(emptyList())
    val books by remember(session?.subject) {
        session?.subject?.let { repo.db.ebooks().observeForSubject(it) } ?: kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(emptyList())
    var tab by remember { mutableIntStateOf(0) }
    var blockReason by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val player = remember { SessionAudioPlayer() }
    DisposableEffect(Unit) { onDispose { player.release() } }
    LaunchedEffect(Unit) { while (true) { blockReason = AiPolicy.blockReason(ctx); delay(15_000) } }
    val settings = remember { AppSettings(ctx) }
    val loggedIn = remember { settings.serverLoggedIn }
    val send = rememberAiSender()
    // 이 수업을 마지막으로 어느 AI 로 정리했는지 ("api:<p>" | "ai:<k>")
    var via by remember { mutableStateOf(settings.sessionVia(sessionId)) }
    // 커넥터: 화면을 열 때 서버에 새 정리가 있는지 확인
    LaunchedEffect(Unit) { if (loggedIn) runCatching { ServerSyncWorker.sync(ctx) } }
    val syncNow: () -> Unit = {
        scope.launch {
            val msg = try {
                val n = ServerSyncWorker.sync(ctx)
                if (n > 0) "AI 의 정리를 가져왔습니다" else "아직 새 정리가 없습니다. AI 에 정리를 요청하세요"
            } catch (e: Exception) { "서버에 연결하지 못했습니다: ${e.message}" }
            android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    // 정리 요청: 어느 AI 로 할지 (하나뿐이면 묻지 않음)
    var pickLecture by remember { mutableStateOf(false) }
    val lectureChoices = remember(pickLecture) { aiChoices(settings, appLabel = "앱에 부탁 (구독 · 서버에 올림)") }
    fun requestLecture(v: String) {
        rememberPick(settings, v); via = v
        scope.launch { AiScheduler.enqueueLecture(ctx, sessionId, v) }
    }
    // 커넥터: 정리 요청 글을 AI 앱으로 (쓰는 AI 가 여럿이면 고름)
    var pickSend by remember { mutableStateOf(false) }
    val sendChoices = remember(pickSend) { aiChoices(settings, api = false, appLabel = "에 요청 보내기") }
    fun sendSummary(k: String) { settings.provider = k; send(k, ConnectorPrompts.summarize(settings)) }

    val json = remember(result) { result?.let { runCatching { JSONObject(it.resultJson) }.getOrNull() } }
    val s = session ?: return

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(s.subject, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(s.title, style = MaterialTheme.typography.titleLarge)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
                actions = {
                    Text(LocalDate.ofEpochDay(s.dateEpochDay).format(DateTimeFormatter.ofPattern("yyyy.M.d (E)")))
                    Spacer(Modifier.width(12.dp))
                    FilledTonalButton(onClick = { openNote(pages.lastIndex.coerceAtLeast(0)) }) {
                        Icon(Icons.Default.Edit, null); Spacer(Modifier.width(4.dp)); Text("필기 이어서")
                    }
                    if (cards.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(onClick = openReview) {
                            Icon(Icons.Default.School, null); Spacer(Modifier.width(4.dp)); Text("복습 카드 ${cards.size}")
                        }
                    }
                    RefreshAiButton()
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "삭제") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            AiStatusBar(
                s.aiStatus, s.aiError, blockReason, hasResult = result != null, via = via, loggedIn = loggedIn, onSync = syncNow,
                onSend = { sendChoices.singleOrNull()?.let { sendSummary(it.key) } ?: run { pickSend = true } },
            ) {
                val cs = aiChoices(settings, appLabel = "앱에 부탁 (구독 · 서버에 올림)")
                cs.singleOrNull()?.let { requestLecture(it.value) } ?: run { pickLecture = true }
            }
            val tabs = listOf("AI 정리", "필기 ${pages.size}", "칠판 ${photos.size}", "녹음 · 전사", "문제 ${questions.size}")
            TabRow(selectedTabIndex = tab) {
                tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> SummaryTab(json)
                    1 -> PagesTab(pages, json, openNote, bookRefs, books.associate { it.id to it.title })
                    2 -> PhotosTab(photos, json, onDelete = { p -> scope.launch { repo.db.media().deletePhoto(p) } })
                    3 -> TranscriptTab(result?.transcript.orEmpty(), recordings.sumOf { it.durationMs }) { ms ->
                        player.playAt(ms, recordings)
                    }
                    4 -> QuizTab(questions, enabled = result != null,
                        onAnswer = { q, ok -> scope.launch { repo.db.study().updateQuestion(q.copy(lastResult = ok)) } },
                        quizChoices = aiChoices(settings, connector = result?.model?.contains("커넥터") == true, appLabel = "앱에 부탁 (구독 · 커넥터)"),
                        onMore = { count, diff, v ->
                            rememberPick(settings, v)
                            pickedAi(v)?.let { k ->
                                // 서버에 요청을 남기고, 그 AI 앱에 문제를 더해 달라고 보낸다
                                scope.launch {
                                    try {
                                        StudyServer(settings).requestMoreQuiz(sessionId, count, diff)
                                        send(k, ConnectorPrompts.moreQuiz(settings, s.subject, s.title, LocalDate.ofEpochDay(s.dateEpochDay).toString(), count, diff))
                                    } catch (e: Exception) {
                                        android.widget.Toast.makeText(ctx, "서버에 요청하지 못했습니다: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                                    }
                                }
                            } ?: AiScheduler.enqueueMoreQuiz(ctx, sessionId, count, diff, v)
                        },
                        blockReason = blockReason)
                }
            }
        }
    }

    if (pickLecture) AiChoiceDialog(
        "어느 AI 로 정리할까요?", lectureChoices,
        note = "API 는 Wi-Fi 에서 바로 정리하고, AI 앱은 노트를 서버에 올린 뒤 그 AI 에 요청을 보내 정리합니다.",
        onPick = { pickLecture = false; requestLecture(it) }, onDismiss = { pickLecture = false },
    )
    if (pickSend) AiChoiceDialog(
        "어느 AI 에 요청할까요?", sendChoices,
        onPick = { pickSend = false; sendSummary(it.substringAfter(':')) }, onDismiss = { pickSend = false },
    )

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("노트 삭제") },
            text = { Text("필기, 녹음, 사진, AI 정리 결과가 모두 삭제됩니다.") },
            confirmButton = {
                Button(onClick = { confirmDelete = false; scope.launch { repo.deleteSession(sessionId); onBack() } }) { Text("삭제") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun AiStatusBar(
    status: String, error: String?, blockReason: String?, hasResult: Boolean,
    via: String, loggedIn: Boolean, onSync: () -> Unit, onSend: () -> Unit, onRequest: () -> Unit,
) {
    val ctx = LocalContext.current
    val settings = remember { AppSettings(ctx) }
    val connector = via.startsWith("ai:") && loggedIn
    val aiName = (if (connector) AiProviders.connector(via.substringAfter(':'))?.name else Via.api(via)?.let { AiProviders.api(it)?.name }) ?: "AI"
    val (bg, text) = when (status) {
        AiStatus.PROCESSING -> MaterialTheme.colorScheme.primaryContainer to
            if (connector) "녹음을 전사하고 노트를 스터디노트 서버에 올리는 중…" else "${aiName}가 수업을 정리하고 있습니다… (녹음 전사 → 요약 → 문제 출제)"
        AiStatus.QUEUED -> MaterialTheme.colorScheme.secondaryContainer to
            "${if (connector) "서버에 올리기 예약됨 ($aiName 가 정리)" else "$aiName 정리 예약됨"} · ${error ?: blockReason ?: "곧 처리됩니다"}"
        AiStatus.WAITING -> MaterialTheme.colorScheme.secondaryContainer to
            "노트를 서버에 올렸습니다 · ${ServerSyncWorker.waitingMessage(settings)}"
        AiStatus.ERROR -> MaterialTheme.colorScheme.errorContainer to "AI 정리 실패: ${error ?: "알 수 없는 오류"}"
        AiStatus.DONE -> MaterialTheme.colorScheme.tertiaryContainer to "AI 정리 완료"
        else -> MaterialTheme.colorScheme.surfaceVariant to "아직 AI 정리를 하지 않았습니다. 수업 중에는 AI를 사용하지 않고, Wi-Fi 연결 시 처리합니다."
    }
    Row(Modifier.fillMaxWidth().background(bg).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (status == AiStatus.PROCESSING) { CircularProgressIndicator(Modifier.height(20.dp).width(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
        Icon(Icons.Default.AutoAwesome, null)
        Spacer(Modifier.width(8.dp))
        Text(text, Modifier.weight(1f))
        if (loggedIn && status == AiStatus.WAITING) {
            FilledTonalButton(onClick = onSend) { Text("AI 에 요청 보내기") }
            Spacer(Modifier.width(4.dp))
        }
        if (loggedIn && (status == AiStatus.WAITING || (connector && status == AiStatus.DONE))) {
            TextButton(onClick = onSync) { Text("결과 확인") }
        }
        if (status != AiStatus.PROCESSING && status != AiStatus.QUEUED) {
            Button(onClick = onRequest) {
                Text(when {
                    status == AiStatus.WAITING -> "다시 올리기"
                    else -> if (hasResult) "다시 정리" else "AI 정리 요청"
                })
            }
        }
    }
}

@Composable
private fun SummaryTab(json: JSONObject?) {
    if (json == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("AI 정리 결과가 여기에 표시됩니다.\n요약 · 핵심 개념 · 용어 · 복습 계획")
        }
        return
    }
    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1.4f).verticalScroll(rememberScrollState())) {
            Text(json.optString("title"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            MarkdownText(json.optString("summary"))
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Section("핵심 개념") {
                json.optJSONArray("keyPoints").objects().forEachIndexed { i, kp ->
                    Text("${i + 1}. ${kp.optString("point")}", fontWeight = FontWeight.SemiBold)
                    Text(kp.optString("detail"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
                }
            }
            val terms = json.optJSONArray("terms").objects()
            if (terms.isNotEmpty()) Section("용어 정리") {
                terms.forEach { t ->
                    Text(t.optString("term"), fontWeight = FontWeight.SemiBold)
                    Text(t.optString("definition"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp, bottom = 6.dp))
                }
            }
            val bookNotes = json.optJSONArray("bookNotes").objects()
            if (bookNotes.isNotEmpty()) Section("교재에서 표기한 부분") {
                bookNotes.forEach { b ->
                    Text("“${b.optString("quote")}”", fontWeight = FontWeight.SemiBold)
                    if (bookNotes.map { it.optString("book") }.distinct().size > 1)
                        Text(b.optString("book"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(start = 12.dp))
                    Text(b.optString("note"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp, bottom = 6.dp))
                }
            }
            Section("복습 계획") { MarkdownText(json.optString("reviewTips")) }
            val unclear = json.optJSONArray("unclearParts").strings()
            if (unclear.isNotEmpty()) Section("선생님께 확인할 부분") { unclear.forEach { Text("• $it") } }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
private fun PagesTab(
    pages: List<NotePage>, json: JSONObject?, openNote: (Int) -> Unit,
    bookRefs: List<com.studynote.app.data.NoteBookRef>, bookTitles: Map<Long, String>,
) {
    val notes = remember(json) { json?.optJSONArray("pageNotes").objects().associate { it.optInt("page") to it.optString("text") } }
    LazyVerticalGrid(GridCells.Adaptive(340.dp), Modifier.fillMaxSize().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(pages, key = { _, p -> p.id }) { i, p ->
            val thumb by produceState<Bitmap?>(null, p.updatedAt) {
                value = withContext(Dispatchers.Default) {
                    InkRenderer.renderPage(InkCodec.decode(p.strokesJson), p.width, p.height, 600, typedText = p.typedText)
                }
            }
            Card(Modifier.clickable { openNote(i) }) {
                Column(Modifier.padding(8.dp)) {
                    Text("${i + 1}페이지" + (p.firstAudioMs?.let { " · 녹음 ${Transcriber.mmss(it)}~" } ?: ""),
                        style = MaterialTheme.typography.labelLarge)
                    Box(Modifier.fillMaxWidth().aspectRatio(if (p.width > 0 && p.height > 0) p.width.toFloat() / p.height else 4f / 3f)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
                    }
                    com.studynote.app.data.describeBookRefs(bookRefs.filter { it.pageId == p.id }, bookTitles).forEach {
                        Text("교재 $it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                    notes?.get(i + 1)?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(6.dp))
                        Text("AI 판독", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                        MarkdownText(it)
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotosTab(photos: List<BoardPhoto>, json: JSONObject?, onDelete: (BoardPhoto) -> Unit) {
    val notes = remember(json) { json?.optJSONArray("boardNotes").objects().associate { it.optInt("photo") to it.optString("text") } }
    var full by remember { mutableStateOf<BoardPhoto?>(null) }
    if (photos.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("필기 화면의 '칠판' 버튼으로 칠판을 촬영하세요") }
        return
    }
    LazyVerticalGrid(GridCells.Adaptive(360.dp), Modifier.fillMaxSize().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(photos, key = { _, p -> p.id }) { i, p ->
            val bmp by produceState<Bitmap?>(null, p.path) {
                value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(p.path, BitmapFactory.Options().apply { inSampleSize = 4 }) }
            }
            Card(Modifier.clickable { full = p }) {
                Column(Modifier.padding(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("사진 ${i + 1}" + (p.audioMs?.let { " · 녹음 ${Transcriber.mmss(it)}" } ?: "") +
                            if (p.peopleRemoved) " · 사람 제거됨" else "", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onDelete(p) }) { Icon(Icons.Default.Delete, "삭제") }
                    }
                    bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().aspectRatio(it.width.toFloat() / it.height)) }
                    notes?.get(i + 1)?.takeIf { it.isNotBlank() }?.let {
                        Text("AI 판독", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                        MarkdownText(it)
                    }
                }
            }
        }
    }
    full?.let { p ->
        val bmp by produceState<Bitmap?>(null, p.path) { value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(p.path) } }
        AlertDialog(
            onDismissRequest = { full = null },
            confirmButton = { TextButton(onClick = { full = null }) { Text("닫기") } },
            text = { bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit) } },
        )
    }
}

@Composable
private fun TranscriptTab(transcript: String, totalMs: Long, playAt: (Long) -> Unit) {
    val lines = remember(transcript) {
        transcript.lines().filter { it.isNotBlank() }.map { l ->
            val m = Regex("^\\[(\\d+):(\\d{2})] (.*)$").find(l)
            if (m != null) (m.groupValues[1].toLong() * 60 + m.groupValues[2].toLong()) * 1000 to m.groupValues[3] else -1L to l
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("녹음 총 ${formatDuration(totalMs)}", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(12.dp))
            if (totalMs > 0) OutlinedButton(onClick = { playAt(0) }) { Icon(Icons.Default.PlayArrow, null); Text("처음부터 재생") }
        }
        Spacer(Modifier.height(8.dp))
        if (lines.isEmpty()) {
            Text(
                if (totalMs > 0) "AI 정리 시 녹음이 텍스트로 변환됩니다. (Android 13 이상, 기기 음성인식 사용)"
                else "녹음이 없습니다", color = MaterialTheme.colorScheme.outline,
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(lines) { (ms, text) ->
                Row(Modifier.fillMaxWidth().clickable(enabled = ms >= 0) { playAt(ms + 3000) }) {
                    Text(if (ms >= 0) Transcriber.mmss(ms) else "", color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.width(64.dp), fontWeight = FontWeight.SemiBold)
                    Text(text)
                }
            }
        }
    }
}

@Composable
private fun QuizTab(
    questions: List<QuizQuestion>,
    enabled: Boolean,
    onAnswer: (QuizQuestion, Boolean) -> Unit,
    quizChoices: List<AiChoice>,
    onMore: (Int, String, String) -> Unit,
    blockReason: String?,
) {
    val ctx = LocalContext.current
    val settings = remember { AppSettings(ctx) }
    var requestedVia by remember { mutableStateOf("") }
    var showMore by remember { mutableStateOf(false) }
    var requested by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                val answered = questions.count { it.lastResult != null }
                val correct = questions.count { it.lastResult == true }
                Text("푼 문제 $answered / ${questions.size} · 정답 $correct", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Button(enabled = enabled, onClick = { showMore = true }) { Icon(Icons.Default.AutoAwesome, null); Spacer(Modifier.width(4.dp)); Text("문제 더 만들기") }
            }
            if (requested) Text(
                if (requestedVia.startsWith("ai:")) "서버에 요청을 남기고 AI 앱에 보냈습니다. 그 AI 가 문제를 더하면 앱으로 돌아왔을 때 가져옵니다."
                else "새 문제 출제를 예약했습니다. ${blockReason ?: "곧 추가됩니다."}",
                color = MaterialTheme.colorScheme.secondary,
            )
            if (!enabled) Text("AI 정리가 끝나면 문제가 출제됩니다.", color = MaterialTheme.colorScheme.outline)
        }
        itemsIndexed(questions, key = { _, q -> q.id }) { i, q -> QuizCard(i + 1, q, onAnswer) }
        item { Spacer(Modifier.height(24.dp)) }
    }
    if (showMore) {
        var count by remember { mutableIntStateOf(5) }
        var diff by remember { mutableStateOf("보통") }
        var pick by remember { mutableStateOf(defaultChoice(settings, quizChoices)) }
        AlertDialog(
            onDismissRequest = { showMore = false },
            title = { Text("문제 더 만들기") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(5, 10).forEach { c -> FilterChip(count == c, { count = c }, label = { Text("${c}문제") }) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("쉬움", "보통", "어려움").forEach { d -> FilterChip(diff == d, { diff = d }, label = { Text(d) }) }
                    }
                    Text("만들 AI", style = MaterialTheme.typography.labelLarge)
                    AiPickerField(quizChoices, pick, { pick = it })
                    Text(
                        when {
                            quizChoices.isEmpty() -> "설정에서 AI API 키를 넣으세요 (커넥터로 정리한 수업은 AI 앱에도 부탁할 수 있습니다)."
                            pick?.startsWith("ai:") == true -> "서버에 요청을 남기고 그 AI 앱에 보냅니다. AI 가 커넥터로 문제를 더합니다."
                            else -> "Wi-Fi에 연결되어 있고 수업 시간이 아닐 때 처리됩니다."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                Button(enabled = pick != null, onClick = { pick?.let { onMore(count, diff, it); requestedVia = it }; requested = true; showMore = false }) { Text("요청") }
            },
            dismissButton = { TextButton(onClick = { showMore = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun QuizCard(no: Int, q: QuizQuestion, onAnswer: (QuizQuestion, Boolean) -> Unit) {
    val choices = remember(q.choicesJson) { JSONArray(q.choicesJson).strings() }
    var picked by remember(q.id) { mutableIntStateOf(-1) }
    var revealed by remember(q.id) { mutableStateOf(false) }
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row {
                Text("Q$no. ", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text(q.question, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(q.difficulty, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                q.lastResult?.let { Text(if (it) "  ✔" else "  ✘", color = if (it) Color(0xFF2E7D32) else Color(0xFFC62828)) }
            }
            Spacer(Modifier.height(8.dp))
            if (q.type == "multiple_choice" && choices.isNotEmpty()) {
                choices.forEachIndexed { i, c ->
                    val bg = when {
                        !revealed -> Color.Transparent
                        i == q.answerIndex -> Color(0x332E7D32)
                        i == picked -> Color(0x33C62828)
                        else -> Color.Transparent
                    }
                    Row(
                        Modifier.fillMaxWidth().background(bg, RoundedCornerShape(8.dp))
                            .clickable(enabled = !revealed) {
                                picked = i; revealed = true; onAnswer(q, i == q.answerIndex)
                            }.padding(8.dp)
                    ) { Text("${"①②③④⑤⑥".getOrElse(i) { '•' }} $c") }
                }
            } else if (!revealed) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { revealed = true }) { Text("정답 보기") }
                }
            }
            if (revealed) {
                Spacer(Modifier.height(8.dp))
                Text("정답: ${q.answer}", fontWeight = FontWeight.Bold, color = Color(0xFF2E7D32))
                Text(q.explanation, style = MaterialTheme.typography.bodyMedium)
                if (q.type != "multiple_choice") Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    OutlinedButton(onClick = { onAnswer(q, true) }) { Text("맞혔어요") }
                    OutlinedButton(onClick = { onAnswer(q, false) }) { Text("틀렸어요") }
                }
                TextButton(onClick = { revealed = false; picked = -1 }) { Text("다시 풀기") }
            }
        }
    }
}
