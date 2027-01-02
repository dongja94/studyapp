package com.studynote.app.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.studynote.app.ai.AiChoice
import com.studynote.app.ai.AiProviders
import com.studynote.app.ai.AiSend
import com.studynote.app.ai.ServerSyncWorker
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.studynote.app.settings.AppSettings

/**
 * 한 목록에 두 방식을 같이: 키를 넣은 API("api:<p>", 앱 안에서 바로) + 쓰는 AI 앱("ai:<k>", 커넥터).
 * [connector]: 커넥터 선택지를 넣을지. [needsServer]: 커넥터가 서버의 노트를 읽어야 하는 기능이면 로그인했을 때만.
 * [appLabel]: 커넥터 선택지의 글 (예: "앱에 부탁").
 */
fun aiChoices(
    s: AppSettings, api: Boolean = true, connector: Boolean = true, needsServer: Boolean = true,
    appLabel: String = "앱에 부탁 (구독 · 커넥터)",
): List<AiChoice> = buildList {
    if (api) s.apiList.forEach { p ->
        val a = AiProviders.api(p)!!
        add(AiChoice("api:$p", "⚡ ${a.name} API (내 키로 바로)", s.modelOf(p)))
    }
    if (connector && (!needsServer || s.serverLoggedIn)) s.enabledAis.forEach { k ->
        val a = AiProviders.connector(k)!!
        add(AiChoice("ai:$k", "${a.icon} ${a.name} $appLabel"))
    }
}

/** 처음 고를 값: [preferred] 가 목록에 있으면 그것, 아니면 API 가 있으면 마지막 API, 아니면 마지막 커넥터 AI */
fun defaultChoice(s: AppSettings, choices: List<AiChoice>, preferred: String? = null): String? {
    if (preferred != null && choices.any { it.value == preferred }) return preferred
    return choices.firstOrNull { it.value == "api:${s.lastApi}" }?.value
        ?: choices.firstOrNull { it.value == "ai:${s.provider}" }?.value
        ?: choices.firstOrNull()?.value
}

/** 고른 것을 다음에 먼저 나오게 기억한다 */
fun rememberPick(s: AppSettings, value: String) {
    val k = value.substringAfter(':')
    if (value.startsWith("api:")) s.lastApi = k else if (value.startsWith("ai:")) s.provider = k
}

/** 드롭다운 한 칸 */
@Composable
fun AiPickerField(choices: List<AiChoice>, selected: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val cur = choices.firstOrNull { it.value == selected }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, enabled = choices.isNotEmpty()) {
            Text(cur?.label ?: "쓸 수 있는 AI 가 없습니다", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Default.ArrowDropDown, null)
        }
        DropdownMenu(open, { open = false }) {
            choices.forEach { c ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(c.label)
                            if (c.detail.isNotBlank()) Text(c.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }
                    },
                    onClick = { open = false; onSelect(c.value) },
                )
            }
        }
    }
}

/** 버튼 하나로 부탁할 때 고르는 창 (하나뿐이면 부르는 쪽에서 바로 쓴다) */
@Composable
fun AiChoiceDialog(title: String, choices: List<AiChoice>, note: String? = null, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                choices.forEach { c ->
                    OutlinedButton(onClick = { onPick(c.value) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(c.label)
                            if (c.detail.isNotBlank()) Text(c.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
                if (choices.isEmpty()) Text("설정에서 AI API 키를 넣거나, 스터디노트 서버에 로그인하고 AI 앱 커넥터를 연결하세요.")
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

/**
 * 고른 AI 앱·웹으로 요청 글을 보내는 함수를 돌려준다. 앱이 없고 주소로 질문을 채울 수 없는 AI(Gemini)면
 * "붙여넣기 하면 들어가요" 안내를 띄운다 (다음에 보지 않기).
 */
@Composable
fun rememberAiSender(): (k: String, prompt: String) -> Unit {
    val ctx = LocalContext.current
    var hint by remember { mutableStateOf<String?>(null) }
    hint?.let { k -> PasteHintDialog(ctx, k) { hint = null } }
    return remember {
        { k: String, prompt: String ->
            val o = AiSend.send(ctx, k, prompt)
            if (o == AiSend.Outcome.NEED_HINT) hint = k
            else Toast.makeText(ctx, AiSend.message(k, o), Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun PasteHintDialog(ctx: Context, k: String, onDone: () -> Unit) {
    val ai = AiProviders.connector(k) ?: return onDone()
    var skip by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("${ai.icon} ${ai.name} 에 요청 붙여넣기") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${ai.name} 는 스터디노트에서 요청을 바로 넣어 줄 수 없어서, 요청을 복사해 두었어요.")
                Text("1. 아래 \"${ai.name} 열기\" 를 눌러요.\n2. 입력창을 길게 눌러 \"붙여넣기\" 를 하면 요청이 들어가요.\n3. 보내기를 누르면 끝!")
                Row(Modifier.clickable { skip = !skip }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(skip, { skip = it }); Text("다음에 보지 않기")
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (skip) AppSettings(ctx).skipPasteHint(k)
                AiSend.openWeb(ctx, k, "")
                onDone()
            }) { Text("${ai.name} 열기") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("취소") } },
    )
}

/** 고른 값을 읽어 기억하고, API 면 p, 커넥터면 k 를 준다 */
fun pickedApi(value: String?) = value?.takeIf { it.startsWith("api:") }?.substringAfter(':')
fun pickedAi(value: String?) = value?.takeIf { it.startsWith("ai:") }?.substringAfter(':')

/**
 * 갱신 버튼: AI 가 커넥터로 저장한 정리·문제를 서버에서 지금 가져온다.
 * 보통은 서버의 푸시(FCM)로 바로 가져오므로, 푸시가 안 왔을 때 누른다. 스터디노트 서버에 로그인했을 때만 보인다.
 */
@Composable
fun RefreshAiButton() {
    val ctx = LocalContext.current
    if (!remember { AppSettings(ctx).serverLoggedIn }) return
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    IconButton(enabled = !busy, onClick = {
        busy = true
        scope.launch {
            val msg = try {
                val n = ServerSyncWorker.sync(ctx)
                if (n > 0) "AI 정리 ${n}개를 가져왔습니다" else "새로 온 AI 정리가 없습니다"
            } catch (e: Exception) { "서버에 연결하지 못했습니다: ${e.message}" }
            busy = false
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        }
    }) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Refresh, "AI 정리 갱신")
    }
}
