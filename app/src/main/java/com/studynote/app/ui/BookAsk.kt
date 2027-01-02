package com.studynote.app.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.studynote.app.ai.AiClients
import com.studynote.app.ai.AiProviders
import com.studynote.app.ai.LectureInput
import com.studynote.app.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 교재에서 무엇에 대해 묻는지.
 * [passage] 고른 문단(또는 지금 보이는 부분), [before]/[after] 앞뒤 문맥, [image] 그림 블록이나 PDF 쪽 그림.
 */
data class AskContext(
    val bookTitle: String,
    val author: String,
    val where: String,
    val passage: String,
    val before: String = "",
    val after: String = "",
    val image: Bitmap? = null,
    val original: Boolean = false,
    /** 고른 문단 하나인가 (아니면 지금 보이는 부분) */
    val focused: Boolean = true,
)

private const val ASK_SYSTEM = """당신은 학생이 공부하고 있는 교재의 내용을 설명해 주는 친절한 튜터입니다.
- 학생이 고른 교재 부분(<passage>)과 앞뒤 문맥을 근거로, 학생의 질문에 정확하고 이해하기 쉽게 한국어로 답하세요.
- 교재에 없는 배경지식을 더할 때는 교재 내용과 구분해서 말하세요. 확실하지 않으면 추측이라고 밝히세요.
- 외국어 원서면 필요한 부분은 원문을 짧게 인용하고 한국어로 해석해 주세요. 어려운 단어·문법도 짚어 주세요.
- 너무 길지 않게, 핵심부터. 필요하면 짧은 소제목·글머리표를 쓰고, 수식은 LaTeX 대신 x^2, √2 같은 일반 텍스트로 쓰세요.
- 그림이 함께 오면 그림 속 글·도표도 읽고 답하세요."""

private data class Turn(val user: Boolean, val text: String)

private fun contextText(c: AskContext) = buildString {
    append("[교재] ${c.bookTitle}")
    if (c.author.isNotBlank()) append(" (${c.author})")
    if (c.where.isNotBlank()) append("\n[위치] ${c.where}")
    if (c.original) append("\n[외국어 원서]")
    if (c.before.isNotBlank()) append("\n<before>\n${c.before}\n</before>")
    if (c.passage.isNotBlank()) {
        append(if (c.focused) "\n<passage note=\"학생이 고른 부분\">\n" else "\n<passage note=\"학생이 지금 보고 있는 부분\">\n")
        append(c.passage).append("\n</passage>")
    }
    if (c.after.isNotBlank()) append("\n<after>\n${c.after}\n</after>")
    if (c.image != null) append("\n(그림: 학생이 보고 있는 교재 그림/쪽)")
    append("\n\n학생의 질문:\n")
}

/**
 * AI 앱(Claude·ChatGPT·Gemini)에 넘길 첫 메시지. 교재는 서버에 없어서 커넥터로 읽을 수 없으니 교재 부분을 글에 직접 넣는다
 * (주소 길이 때문에 문맥은 줄인다. 그림은 넘길 수 없다)
 */
private fun aiAppPrompt(c: AskContext, question: String) = buildString {
    append("교재 \"${c.bookTitle}\"")
    if (c.where.isNotBlank()) append(" (${c.where})")
    append(" 의 다음 부분에 대해 질문이 있어. 한국어로 쉽게 설명해 줘.\n\n")
    append(c.passage.take(2500)).append("\n\n질문: ").append(question)
}

private val SUGGESTIONS = listOf("쉽게 설명해 줘", "핵심만 요약해 줘", "예를 들어 설명해 줘", "시험에 나올 만한 내용은?")

/** 교재 내용에 대해 AI 에게 묻는 창. 답은 노트에 옮겨 쓸 수 있다 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookAskSheet(ctx: AskContext, onQuote: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    // 한 목록에: 키를 넣은 API(여기서 바로 답) + 쓰는 AI 앱(교재 부분과 질문을 넣어 그 앱으로)
    val choices = remember { aiChoices(settings, needsServer = false, appLabel = "앱에서 묻기 (구독)") }
    var pick by remember { mutableStateOf(defaultChoice(settings, choices)) }
    val appAi = pickedAi(pick)?.let { AiProviders.connector(it) }   // AI 앱으로 넘기는 중이면 그 AI
    val sendToApp = rememberAiSender()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val turns = remember { mutableStateListOf<Turn>() }
    var streaming by remember { mutableStateOf<String?>(null) }   // 받는 중인 답
    var error by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val listState = rememberLazyListState()
    val suggestions = remember(ctx.original) { (if (ctx.original) listOf("해석하고 어려운 단어·문법을 설명해 줘") else emptyList()) + SUGGESTIONS }

    fun send(q: String) {
        val question = q.trim()
        if (question.isEmpty() || streaming != null) return
        val v = pick ?: return
        rememberPick(settings, v)
        pickedAi(v)?.let { k -> sendToApp(k, aiAppPrompt(ctx, question)); return }
        val p = pickedApi(v) ?: return
        input = ""; error = null
        turns += Turn(true, question)
        val history = turns.map { it.user to it.text }
        val contextInputs = buildList {
            ctx.image?.let { add(LectureInput.Image(it, png = false)) }
            add(LectureInput.Text(contextText(ctx)))
        }
        streaming = ""
        job = scope.launch {
            val sb = StringBuilder()
            // 조각이 올 때마다 화면을 다시 그리지 않고 0.08초마다 모아서 보여 준다
            val ticker = launch { while (true) { delay(80); synchronized(sb) { streaming = sb.toString() } } }
            try {
                val answer = withContext(Dispatchers.IO) {
                    val me = coroutineContext
                    AiClients.of(settings, p).chat(ASK_SYSTEM, contextInputs, history) { piece ->
                        me.ensureActive()   // "멈춤" → 받던 스트림을 끊는다
                        synchronized(sb) { sb.append(piece) }
                    }
                }
                turns += Turn(false, answer.ifBlank { "(답이 비어 있습니다)" })
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) error = e.message ?: "질문하지 못했습니다"
                val partial = synchronized(sb) { sb.toString() }
                if (partial.isNotBlank()) turns += Turn(false, partial + "\n\n(중간에 멈춤)")
                else if (turns.lastOrNull()?.user == true) { input = turns.removeAt(turns.lastIndex).text }
            } finally {
                ticker.cancel(); streaming = null
            }
        }
    }

    LaunchedEffect(turns.size, streaming?.length) {
        val n = turns.size + (if (streaming != null) 1 else 0)
        if (n > 0) listState.animateScrollToItem(n)   // 맨 아래(문맥 카드 다음 = 마지막 대화)로
    }

    ModalBottomSheet(onDismissRequest = { job?.cancel(); onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("교재에 대해 AI에게 질문", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (turns.isEmpty() && streaming == null) AiPickerField(choices, pick, { pick = it })
                else Text(choices.firstOrNull { it.value == pick }?.label.orEmpty(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
            Spacer(Modifier.size(8.dp))
            LazyColumn(state = listState, modifier = Modifier.weight(1f, fill = false).heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    // 무엇에 대해 묻는지
                    Column(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(10.dp)).padding(10.dp)
                    ) {
                        Text(
                            listOf(ctx.bookTitle, ctx.where, if (ctx.focused) "고른 부분" else "지금 보는 부분").filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                        )
                        ctx.image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 160.dp).padding(top = 6.dp), contentScale = ContentScale.Fit) }
                        if (ctx.passage.isNotBlank()) Text(
                            ctx.passage, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        if (appAi != null) Text(
                            "질문을 보내면 ${appAi.name} 가 열리고, 교재 부분과 질문이 들어간 채로 시작합니다" +
                                (if (ctx.image != null) " (그림은 함께 보낼 수 없어요)" else "") + ". 설정에서 API 키를 넣으면 여기서 바로 답을 받습니다.",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                itemsIndexed(turns) { i, t ->
                    if (t.user) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                            Text(
                                t.text, color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    } else {
                        Column {
                            MarkdownText(t.text)
                            val q = turns.getOrNull(i - 1)?.takeIf { it.user }?.text.orEmpty()
                            Row {
                                TextButton(onClick = {
                                    onQuote("Q. $q\n" + t.text)
                                    Toast.makeText(context, "노트에 옮겨 썼습니다", Toast.LENGTH_SHORT).show()
                                }) { Text("노트에 옮겨 쓰기") }
                                TextButton(onClick = {
                                    clipboard.setText(AnnotatedString(t.text))
                                    Toast.makeText(context, "복사했습니다", Toast.LENGTH_SHORT).show()
                                }) { Text("복사") }
                            }
                        }
                    }
                }
                streaming?.let { s ->
                    item {
                        if (s.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("생각하는 중…", color = MaterialTheme.colorScheme.outline)
                        } else MarkdownText(s)
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
            if (turns.isEmpty() && streaming == null) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    suggestions.forEach { s -> AssistChip(onClick = { send(s) }, label = { Text(s) }) }
                }
            }
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    input, { input = it }, modifier = Modifier.weight(1f), maxLines = 4,
                    placeholder = { Text(if (turns.isEmpty()) "궁금한 것을 적으세요" else "이어서 질문하기") },
                )
                if (streaming != null) TextButton(onClick = { job?.cancel() }) { Text("멈춤") }
                else if (appAi != null) Button(onClick = { send(input) }, enabled = input.isNotBlank(), modifier = Modifier.padding(start = 8.dp)) { Text("${appAi.name} 에 묻기") }
                else IconButton(onClick = { send(input) }, enabled = input.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "질문 보내기") }
            }
        }
    }
}
