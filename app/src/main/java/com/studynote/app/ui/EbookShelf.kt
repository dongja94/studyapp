package com.studynote.app.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.studynote.app.StudyApp
import com.studynote.app.data.AppDatabase
import com.studynote.app.data.Ebook
import com.studynote.app.data.EbookFormat
import com.studynote.app.ebook.EbookStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 과목(수업)의 교재 ebook 등록·관리 */
@Composable
fun EbookShelfDialog(subject: String, onDismiss: () -> Unit, onAdded: (Ebook) -> Unit = {}) {
    val ctx = LocalContext.current
    val dao = remember { AppDatabase.get(ctx).ebooks() }
    val store = remember { EbookStore(ctx) }
    val scope = rememberCoroutineScope()
    val books by remember(subject) { dao.observeForSubject(subject) }.collectAsState(emptyList())
    var importing by remember { mutableStateOf(0) }
    var deleting by remember { mutableStateOf<Ebook?>(null) }
    var showGuide by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            importing++
            // 대화상자를 닫아도 가져오기는 끝까지
            StudyApp.appScope.launch(Dispatchers.Main) {
                try {
                    onAdded(store.import(uri, subject))
                } catch (e: Exception) {
                    Toast.makeText(ctx, e.message ?: "등록하지 못했습니다", Toast.LENGTH_LONG).show()
                } finally {
                    importing--
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$subject 교재") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "EPUB·PDF 교재를 등록하면 이 과목의 모든 노트에서 필기 화면 옆에 펼쳐 보고 S펜으로 표기할 수 있습니다. " +
                        "원서(EPUB)는 문단 해석과 단어 뜻을 볼 수 있습니다.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { showGuide = true }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Icon(Icons.Default.Videocam, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("종이 교재로 ebook 만드는 법")
                }
                if (books.isEmpty() && importing == 0) {
                    Text("등록된 교재가 없습니다", modifier = Modifier.padding(vertical = 16.dp))
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(books, key = { it.id }) { b ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (b.format == EbookFormat.PDF) Icons.Default.PictureAsPdf else Icons.Default.AutoStories, null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    listOfNotNull(b.author.ifBlank { null }, b.format, b.language.ifBlank { null }).joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            if (b.format == EbookFormat.EPUB) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("원서", style = MaterialTheme.typography.labelSmall)
                                    Switch(
                                        checked = b.isOriginal,
                                        onCheckedChange = { on -> scope.launch { dao.update(b.copy(isOriginal = on)) } },
                                    )
                                }
                            }
                            IconButton(onClick = { deleting = b }) { Icon(Icons.Default.Delete, "삭제") }
                        }
                        HorizontalDivider()
                    }
                }
                if (importing > 0) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("가져오는 중…")
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) { Text("닫기") }
                Button(onClick = {
                    picker.launch(arrayOf("application/epub+zip", "application/pdf", "application/octet-stream"))
                }) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(4.dp)); Text("교재 등록")
                }
            }
        },
    )

    if (showGuide) MakeEbookGuideDialog(onDismiss = { showGuide = false })

    deleting?.let { b ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("교재를 삭제할까요?") },
            text = { Text("‘${b.title}’ 파일과 이 교재에 한 펜 표기가 모두 지워집니다.") },
            confirmButton = {
                TextButton(onClick = { deleting = null; scope.launch { store.delete(b) } }) {
                    Text("삭제", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("취소") } },
        )
    }
}

/** 종이 교재를 동영상으로 찍어 AI 로 ebook 을 만드는 방법과 저작권 안내 */
@Composable
private fun MakeEbookGuideDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("종이 교재로 ebook 만들기") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                Text("1. 교재를 한 쪽씩 넘기면서 동영상으로 찍습니다.", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "   밝은 곳에서, 쪽마다 잠깐 멈춰 글자가 또렷하게 보이도록 찍으면 결과가 좋습니다.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(6.dp))
                Text("2. 동영상 파일을 PC 로 옮깁니다.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.size(6.dp))
                Text(
                    "3. Claude 데스크톱이나 Antigravity 에 파일 위치를 알려 주고 ebook 을 만들어 달라고 합니다.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "   예) \"D:\\교재\\수학.mp4 는 책을 한 쪽씩 넘기며 찍은 동영상이야. 이걸로 EPUB ebook 을 만들어 줘.\"",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(6.dp))
                Text("4. 만들어진 EPUB·PDF 를 이 화면의 \"교재 등록\" 으로 등록합니다.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.size(14.dp))
                Text(
                    "저작권 안내",
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.size(4.dp))
                Text(
                    "• 내가 가지고 있는 책을 나 혼자 공부하려고 ebook 으로 만드는 것만 저작권법상 문제가 없습니다 " +
                        "(사적 이용을 위한 복제, 저작권법 제30조).\n" +
                        "• 만든 ebook 을 다른 사람에게 주거나, 공유하거나, 인터넷에 올리거나, 파는 것은 저작권법 위반입니다.\n" +
                        "• 빌린 책이나 내 것이 아닌 책으로 만들지 마세요.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("확인") } },
    )
}
