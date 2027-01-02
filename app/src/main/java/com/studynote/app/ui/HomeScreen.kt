package com.studynote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.studynote.app.ai.AiPolicy
import com.studynote.app.ai.Timetable
import com.studynote.app.data.AiStatus
import com.studynote.app.data.Repo
import com.studynote.app.data.SessionWithCounts
import com.studynote.app.data.TimetableSlot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    openNote: (Long) -> Unit,
    openSession: (Long) -> Unit,
    openTimetable: () -> Unit,
    openSettings: () -> Unit,
    openReview: () -> Unit,
) {
    val ctx = LocalContext.current
    val repo = remember { Repo(ctx) }
    val scope = rememberCoroutineScope()
    val slots by repo.db.timetable().observeAll().collectAsState(emptyList())
    val sessions by repo.db.sessions().observeAllWithCounts().collectAsState(emptyList())
    val subjects by repo.db.sessions().observeSubjects().collectAsState(emptyList())
    val today = LocalDate.now().toEpochDay()
    val dueCards by remember(today) { repo.db.study().observeDueCards(today) }.collectAsState(emptyList())

    var now by remember { mutableStateOf(LocalDateTime.now()) }
    var aiBlock by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            aiBlock = AiPolicy.blockReason(ctx)
            delay(30_000)
        }
    }
    val current = Timetable.currentSlot(slots, now)
    val next = Timetable.nextSlot(slots, now)
    var filter by remember { mutableStateOf<String?>(null) }
    var showNew by remember { mutableStateOf(false) }

    fun startSlot(slot: TimetableSlot) = scope.launch { openNote(repo.openSessionForSlot(slot)) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("스터디노트", fontWeight = FontWeight.Bold) },
                actions = {
                    TextButton(onClick = openTimetable) {
                        Icon(Icons.Default.CalendarMonth, null); Spacer(Modifier.width(4.dp)); Text("시간표")
                    }
                    RefreshAiButton()   // 푸시가 안 왔을 때 AI 정리 가져오기
                    IconButton(onClick = openSettings) { Icon(Icons.Default.Settings, "설정") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showNew = true },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("새 노트") },
            )
        },
    ) { pad ->
        Row(Modifier.padding(pad).fillMaxSize()) {
            // 왼쪽: 지금 수업 / 오늘 시간표 / 복습
            Column(
                Modifier.width(360.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(now.format(DateTimeFormatter.ofPattern("M월 d일 (E) HH:mm")), style = MaterialTheme.typography.titleMedium)
                if (current != null) {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(current.colorArgb).copy(alpha = 0.15f))) {
                        Column(Modifier.padding(16.dp)) {
                            Text("지금 수업 중", style = MaterialTheme.typography.labelLarge)
                            Text(current.subject, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("${Timetable.hhmm(current.startMinute)} ~ ${Timetable.hhmm(current.endMinute)}  ${current.room}")
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = { startSlot(current) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.Edit, null); Spacer(Modifier.width(6.dp)); Text("필기 + 녹음 시작")
                            }
                        }
                    }
                } else {
                    Card {
                        Column(Modifier.padding(16.dp)) {
                            Text("지금은 수업 시간이 아닙니다", style = MaterialTheme.typography.titleSmall)
                            next?.let { Text("다음 수업: ${it.subject} ${Timetable.hhmm(it.startMinute)}") }
                            if (slots.isEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Text("시간표를 등록하면 수업 시간에 맞춰 노트가 자동으로 과목별 정리됩니다.",
                                    style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = openTimetable) { Text("시간표 등록하기") }
                            }
                        }
                    }
                }

                Card(Modifier.fillMaxWidth().clickable(enabled = dueCards.isNotEmpty(), onClick = openReview)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.School, null, tint = MaterialTheme.colorScheme.tertiary)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("오늘 복습할 카드 ${dueCards.size}장", style = MaterialTheme.typography.titleSmall)
                            Text(if (dueCards.isEmpty()) "복습 완료!" else "눌러서 복습 시작", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                val pending = sessions.count { it.aiStatus == AiStatus.QUEUED || it.aiStatus == AiStatus.PROCESSING }
                if (pending > 0) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Column(Modifier.padding(16.dp)) {
                            Text("AI 정리 대기 ${pending}개", style = MaterialTheme.typography.titleSmall)
                            Text(aiBlock ?: "곧 자동으로 처리됩니다", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                Text("오늘 시간표", style = MaterialTheme.typography.titleSmall)
                val todaySlots = slots.filter { it.dayOfWeek == now.dayOfWeek.value }
                if (todaySlots.isEmpty()) Text("오늘 등록된 수업이 없습니다", style = MaterialTheme.typography.bodySmall)
                todaySlots.forEach { s ->
                    Row(
                        Modifier.fillMaxWidth().clickable { startSlot(s) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).background(Color(s.colorArgb), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text("${Timetable.hhmm(s.startMinute)}  ${s.subject}",
                            fontWeight = if (s == current) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }

            // 오른쪽: 과목별 노트 목록
            Column(Modifier.weight(1f).fillMaxHeight().padding(end = 16.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 12.dp)) {
                    item { FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("전체") }) }
                    items(subjects) { s -> FilterChip(selected = filter == s, onClick = { filter = s }, label = { Text(s) }) }
                }
                val shown = sessions.filter { filter == null || it.subject == filter }
                if (shown.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("아직 노트가 없습니다. 수업 시간에 '필기 + 녹음 시작'을 눌러보세요.")
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(280.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(shown, key = { it.id }) { s ->
                        SessionCard(s, slots.firstOrNull { it.subject == s.subject }?.colorArgb, onClick = { openSession(s.id) })
                    }
                }
            }
        }
    }

    if (showNew) {
        var subject by remember { mutableStateOf(current?.subject ?: "") }
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("새 노트") },
            text = {
                Column {
                    OutlinedTextField(subject, { subject = it }, label = { Text("과목") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(subjects) { s -> AssistChip(onClick = { subject = s }, label = { Text(s) }) }
                    }
                }
            },
            confirmButton = {
                Button(enabled = subject.isNotBlank(), onClick = {
                    showNew = false
                    scope.launch {
                        val slot = current?.takeIf { it.subject == subject.trim() }
                        openNote(if (slot != null) repo.openSessionForSlot(slot) else repo.createSession(subject))
                    }
                }) { Text("만들기") }
            },
            dismissButton = { TextButton(onClick = { showNew = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun SessionCard(s: SessionWithCounts, color: Long?, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(12.dp)) {
        Row {
            Box(Modifier.width(6.dp).height(110.dp).background(Color(color ?: 0xFF9E9E9E)))
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.subject, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.weight(1f))
                    val c = when (s.aiStatus) {
                        AiStatus.DONE -> MaterialTheme.colorScheme.tertiary
                        AiStatus.ERROR -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.outline
                    }
                    Text(aiStatusLabel(s.aiStatus), style = MaterialTheme.typography.labelSmall, color = c)
                }
                Text(s.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(
                    "${LocalDate.ofEpochDay(s.dateEpochDay).format(DateTimeFormatter.ofPattern("yyyy.M.d"))} · " +
                        "필기 ${s.pageCount}p · 사진 ${s.photoCount} · 녹음 ${formatDuration(s.recordingMs)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
