package com.studynote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import com.studynote.app.ai.Timetable
import com.studynote.app.data.AppDatabase
import com.studynote.app.data.TimetableSlot
import kotlinx.coroutines.launch

private val PALETTE = listOf(
    0xFF3F51B5, 0xFFE53935, 0xFF43A047, 0xFFFB8C00, 0xFF8E24AA,
    0xFF00ACC1, 0xFF6D4C41, 0xFFD81B60, 0xFF546E7A, 0xFFC0CA33,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimetableScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { AppDatabase.get(ctx).timetable() }
    val ebookDao = remember { AppDatabase.get(ctx).ebooks() }
    var shelfFor by remember { mutableStateOf<String?>(null) }
    val slots by dao.observeAll().collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<TimetableSlot?>(null) }
    var showWeekend by remember { mutableStateOf(false) }
    var lastDay by remember { mutableStateOf(1) } // 마지막으로 추가한 요일 (연속 입력 편하게)
    val days = if (showWeekend || slots.any { it.dayOfWeek >= 6 }) 7 else 5

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("시간표") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
                actions = {
                    Text("주말", style = MaterialTheme.typography.labelLarge)
                    Switch(showWeekend, { showWeekend = it }, Modifier.padding(horizontal = 8.dp))
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                val start = nextFreeStart(slots, lastDay)
                editing = TimetableSlot(dayOfWeek = lastDay, startMinute = start, endMinute = start + CLASS_MINUTES, subject = "")
            }) { Icon(Icons.Default.Add, "수업 추가") }
        },
    ) { pad ->
        val startMin = minOf(8 * 60, slots.minOfOrNull { it.startMinute } ?: (8 * 60)) / 60 * 60
        val endMin = maxOf(18 * 60, slots.maxOfOrNull { it.endMinute } ?: (18 * 60))
        val dpPerMin = 1.3f
        Column(Modifier.padding(pad).fillMaxSize().padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 52.dp, bottom = 4.dp)) {
                for (d in 0 until days) {
                    Text(Timetable.DAY_NAMES[d], Modifier.weight(1f), fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                // 시간 눈금
                Box(Modifier.width(52.dp).height(((endMin - startMin) * dpPerMin).dp)) {
                    var h = startMin
                    while (h <= endMin) {
                        Text(Timetable.hhmm(h), style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.offset(y = ((h - startMin) * dpPerMin).dp))
                        h += 60
                    }
                }
                for (d in 1..days) {
                    Box(
                        Modifier.weight(1f).height(((endMin - startMin) * dpPerMin).dp)
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        slots.filter { it.dayOfWeek == d }.forEach { s ->
                            Column(
                                Modifier
                                    .offset(y = ((s.startMinute - startMin) * dpPerMin).dp)
                                    .height(((s.endMinute - s.startMinute) * dpPerMin).dp)
                                    .fillMaxWidth()
                                    .padding(2.dp)
                                    .background(Color(s.colorArgb).copy(alpha = 0.85f), RoundedCornerShape(6.dp))
                                    .clickable { editing = s }
                                    .padding(6.dp)
                            ) {
                                Text(s.subject, color = Color.White, fontWeight = FontWeight.Bold)
                                Text("${Timetable.hhmm(s.startMinute)}-${Timetable.hhmm(s.endMinute)}",
                                    color = Color.White, style = MaterialTheme.typography.labelSmall)
                                if (s.room.isNotBlank()) Text(s.room, color = Color.White, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { slot ->
        SlotDialog(
            slot = slot,
            nextFree = { day -> nextFreeStart(slots, day) },
            onDismiss = { editing = null },
            onSave = { s ->
                scope.launch {
                    dao.upsert(s)
                    // 과목 이름을 고치면(다른 칸이 옛 이름을 쓰지 않을 때) 등록한 교재도 새 이름으로 옮긴다
                    if (slot.id != 0L && slot.subject.isNotBlank() && slot.subject != s.subject &&
                        slots.none { it.id != slot.id && it.subject == slot.subject }
                    ) ebookDao.renameSubject(slot.subject, s.subject)
                }
                if (slot.id == 0L) lastDay = s.dayOfWeek
                editing = null
            },
            onBooks = { subject -> shelfFor = subject },
            onDelete = if (slot.id != 0L) ({ scope.launch { dao.delete(slot) }; editing = null }) else null,
        )
    }
    shelfFor?.let { subject -> EbookShelfDialog(subject = subject, onDismiss = { shelfFor = null }) }
}

/** 수업 1교시 길이 (시작 시간을 바꾸면 종료 시간 = 시작 + 50분) */
private const val CLASS_MINUTES = 50
/** 쉬는 시간: 앞 수업이 끝나고 다음 수업 시작까지 */
private const val BREAK_MINUTES = 10
private const val LAST_START = 23 * 60 + 59 - CLASS_MINUTES

/** 그 요일에 이미 있는 수업과 겹치지 않는 첫 시작 시간 (9:00부터, 앞 수업 종료 + 쉬는 시간 10분) */
private fun nextFreeStart(slots: List<TimetableSlot>, day: Int): Int {
    val daySlots = slots.filter { it.dayOfWeek == day }
    var t = 9 * 60
    var moved = true
    while (moved && t <= LAST_START) {
        moved = false
        for (s in daySlots) if (t < s.endMinute && t + CLASS_MINUTES > s.startMinute) {
            t = s.endMinute + BREAK_MINUTES; moved = true
        }
    }
    return t.coerceAtMost(LAST_START)
}

private fun parseTime(t: String): Int? {
    val m = Regex("^(\\d{1,2}):?(\\d{2})$").find(t.trim()) ?: return null
    val h = m.groupValues[1].toInt(); val mm = m.groupValues[2].toInt()
    return if (h in 0..23 && mm in 0..59) h * 60 + mm else null
}

@Composable
private fun SlotDialog(
    slot: TimetableSlot,
    nextFree: (Int) -> Int,
    onDismiss: () -> Unit,
    onSave: (TimetableSlot) -> Unit,
    onBooks: (String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var subject by remember { mutableStateOf(slot.subject) }
    var room by remember { mutableStateOf(slot.room) }
    var day by remember { mutableStateOf(slot.dayOfWeek) }
    var start by remember { mutableStateOf(Timetable.hhmm(slot.startMinute)) }
    var end by remember { mutableStateOf(Timetable.hhmm(slot.endMinute)) }
    var color by remember { mutableStateOf(slot.colorArgb) }
    val isNew = slot.id == 0L
    // 새 수업은 50분, 기존 수업을 고칠 때는 원래 수업 길이를 유지
    val length = if (isNew) CLASS_MINUTES else (slot.endMinute - slot.startMinute).coerceAtLeast(1)
    val s = parseTime(start); val e = parseTime(end)
    val valid = subject.isNotBlank() && s != null && e != null && e > s

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (slot.id == 0L) "수업 추가" else "수업 수정") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(subject, { subject = it }, label = { Text("과목") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Timetable.DAY_NAMES.forEachIndexed { i, n ->
                        FilterChip(selected = day == i + 1, onClick = {
                            day = i + 1
                            // 새 수업: 고른 요일에서 비어 있는 다음 시간으로 시작 시간 자동 설정
                            if (isNew) nextFree(day).let { st -> start = Timetable.hhmm(st); end = Timetable.hhmm(st + CLASS_MINUTES) }
                        }, label = { Text(n) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(start, {
                        start = it
                        parseTime(it)?.let { st -> end = Timetable.hhmm((st + length).coerceAtMost(23 * 60 + 59)) }
                    }, label = { Text("시작 (09:00)") }, singleLine = true,
                        modifier = Modifier.weight(1f), isError = s == null)
                    OutlinedTextField(end, { end = it }, label = { Text("종료 (09:50)") }, singleLine = true,
                        modifier = Modifier.weight(1f), isError = e == null || (s != null && e <= s))
                }
                OutlinedTextField(room, { room = it }, label = { Text("강의실 (선택)") }, singleLine = true)
                // 교재는 과목 이름으로 묶인다 (같은 과목의 모든 시간·노트에서 함께 봄)
                OutlinedButton(enabled = subject.isNotBlank(), onClick = { onBooks(subject.trim()) }) {
                    Icon(Icons.Default.AutoStories, null); Spacer(Modifier.width(6.dp)); Text("교재 ebook 등록·관리")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    PALETTE.forEach { c ->
                        Box(
                            Modifier.size(if (c == color) 30.dp else 24.dp).background(Color(c), CircleShape)
                                .clickable { color = c }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = valid, onClick = {
                onSave(slot.copy(subject = subject.trim(), room = room.trim(), dayOfWeek = day,
                    startMinute = s!!, endMinute = e!!, colorArgb = color))
            }) { Text("저장") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("삭제", color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onDismiss) { Text("취소") }
            }
        },
    )
}
