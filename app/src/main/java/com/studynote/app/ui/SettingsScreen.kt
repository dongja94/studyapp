package com.studynote.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.studynote.app.ai.AiProviders
import com.studynote.app.ai.AiSend
import com.studynote.app.ai.ConnectorPrompts
import com.studynote.app.ai.PushRegistrar
import com.studynote.app.ai.ServerSyncWorker
import com.studynote.app.ai.SsoLogin
import com.studynote.app.ai.StudyServer
import com.studynote.app.ai.Transcriber
import kotlinx.coroutines.launch
import com.studynote.app.settings.AppSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val settings = remember { AppSettings(ctx) }
    var blockAi by remember { mutableStateOf(settings.blockAiDuringClass) }
    var autoQueue by remember { mutableStateOf(settings.autoQueueAi) }
    var autoRecord by remember { mutableStateOf(settings.autoRecord) }
    var penOnly by remember { mutableStateOf(settings.penOnly) }
    var burst by remember { mutableFloatStateOf(settings.burstCount.toFloat()) }
    var keepOrig by remember { mutableStateOf(settings.keepOriginalPhoto) }
    val sttSupported = remember { Transcriber(ctx).isSupported() }
    // 키·로그인·쓰는 AI 가 바뀌면 올려서 '자동 정리 AI' 목록을 다시 만든다
    var rev by remember { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("설정") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 720.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("AI 연결", style = MaterialTheme.typography.titleLarge)
            Text(
                "AI 를 두 가지 방식으로 쓸 수 있습니다. 둘 다 설정해 두면 기능(수업 정리·문제 더 만들기·교재 질문)마다 고를 수 있습니다.\n" +
                    "• AI 앱 커넥터: 내 Claude·ChatGPT·Gemini 구독으로 (API 요금 없음). 노트를 스터디노트 서버에 올리면 그 AI 가 정리해 저장합니다.\n" +
                    "• API 키: 내 Claude·GPT·Gemini API 키로 앱이 바로 부릅니다 (사용한 만큼 요금).",
                style = MaterialTheme.typography.bodyMedium,
            )
            SummaryViaCard(settings, rev)
            ConnectorSettings(settings) { rev++ }
            ApiKeysCard(settings) { rev++ }

            HorizontalDivider()
            Text("수업 중 AI 사용 제한", style = MaterialTheme.typography.titleLarge)
            ToggleRow("시간표상 수업 시간에는 AI 처리하지 않기", blockAi) { blockAi = it; settings.blockAiDuringClass = it }
            ToggleRow("수업 종료 시 AI 정리 자동 예약 (Wi-Fi 연결 시 실행)", autoQueue) { autoQueue = it; settings.autoQueueAi = it }
            Text("AI 정리는 항상 Wi-Fi(비종량제 네트워크)에서만 실행되며, 녹음·필기 중에는 실행되지 않습니다.",
                style = MaterialTheme.typography.bodySmall)
            Text(
                if (sttSupported) "음성 전사: 사용 가능 (기기 음성인식). 갤럭시 설정 > 일반 > 음성 인식에서 한국어 오프라인 언어팩을 받아두면 더 정확합니다."
                else "음성 전사: 이 기기는 지원하지 않습니다 (Android 13 이상 필요). 필기·사진만으로 정리합니다.",
                style = MaterialTheme.typography.bodySmall,
                color = if (sttSupported) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
            )

            HorizontalDivider()
            Text("필기 · 녹음", style = MaterialTheme.typography.titleLarge)
            ToggleRow("S펜으로만 필기 (손바닥 터치 무시, 손가락 스와이프로 페이지 넘김)", penOnly) { penOnly = it; settings.penOnly = it }
            ToggleRow("오늘 수업 노트를 열면 자동으로 녹음 시작", autoRecord) { autoRecord = it; settings.autoRecord = it }

            HorizontalDivider()
            Text("칠판 촬영", style = MaterialTheme.typography.titleLarge)
            Text("기본 촬영은 사진 1장입니다. '칠판 복원 (여러 장)' 모드의 연속 촬영 장수: ${burst.toInt()}장 (많을수록 가려진 글씨 복원이 잘 되지만 오래 걸립니다)")
            Slider(burst, { burst = it; settings.burstCount = it.toInt() }, valueRange = 2f..8f, steps = 5)
            ToggleRow("사람 제거 전 원본 사진도 보관", keepOrig) { keepOrig = it; settings.keepOriginalPhoto = it }
        }
    }
}

/** 수업이 끝나면 자동으로 정리할 AI (한 목록에 API 와 AI 앱 커넥터) */
@Composable
private fun SummaryViaCard(settings: AppSettings, rev: Int) {
    val ctx = LocalContext.current
    val choices = remember(rev) { aiChoices(settings, appLabel = "앱 (구독 · 커넥터, 서버에 올림)") }
    var via by remember { mutableStateOf(settings.summaryVia) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("수업 정리에 쓸 AI", style = MaterialTheme.typography.titleMedium)
            AiPickerField(choices, via.takeIf { v -> choices.any { it.value == v } }, onSelect = {
                via = it; settings.summaryVia = it
            })
            Text(
                when {
                    choices.isEmpty() -> "아래에서 AI 앱 커넥터를 연결하거나 API 키를 넣으면 고를 수 있습니다."
                    choices.none { it.value == via } -> "지금 설정(${via})은 쓸 수 없습니다 — 키가 없거나 로그인이 필요합니다. 위에서 다시 고르세요."
                    via.startsWith("ai:") -> "수업을 마치면 노트가 Wi-Fi 에서 스터디노트 서버에 올라갑니다. 수업 상세의 \"요청 보내기\" 로 그 AI 에 정리를 부탁하면 앱이 결과를 가져옵니다."
                    else -> "수업을 마치면 Wi-Fi 에서 이 API 로 바로 정리합니다. 수업 상세에서 다른 AI 로 다시 정리할 수도 있습니다."
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** AI API 키: 회사마다 키·모델. 키는 기기 Keystore 로 암호화해 이 기기에만 */
@Composable
private fun ApiKeysCard(settings: AppSettings, onChange: () -> Unit) {
    val ctx = LocalContext.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("AI API 키 (선택)", style = MaterialTheme.typography.titleMedium)
            Text("키는 이 기기에만 암호화해 저장하고 서버로 보내지 않습니다. 사용한 만큼 각 회사에 요금이 나옵니다. 가격은 토큰 100만 개당 입력 / 출력.",
                style = MaterialTheme.typography.bodySmall)
            AiProviders.API.forEach { ai ->
                var open by remember { mutableStateOf(false) }
                var hasKey by remember { mutableStateOf(settings.apiKeyOf(ai.key).isNotBlank()) }
                var key by remember { mutableStateOf("") }
                var model by remember { mutableStateOf(settings.modelOf(ai.key)) }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${ai.icon} ${ai.name}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    if (hasKey) Text("키 있음 · ${model}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                }
                if (open) {
                    OutlinedTextField(
                        key, { key = it }, label = { Text(if (hasKey) "새 키로 바꾸기 (${ai.keyHint})" else "${ai.name} API 키 (${ai.keyHint})") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                    )
                    Text("모델", style = MaterialTheme.typography.labelLarge)
                    ai.models.forEach { m ->
                        Row(Modifier.fillMaxWidth().clickable { model = m.id; settings.setModel(ai.key, m.id); onChange() }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(model == m.id, { model = m.id; settings.setModel(ai.key, m.id); onChange() })
                            Column(Modifier.weight(1f)) {
                                Text(m.label, style = MaterialTheme.typography.bodyMedium)
                                Text("${m.id} · ${m.price}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(enabled = key.isNotBlank(), onClick = {
                            settings.setApiKey(ai.key, key); key = ""; hasKey = true; onChange()
                            Toast.makeText(ctx, "${ai.name} 키를 저장했습니다", Toast.LENGTH_SHORT).show()
                        }) { Text("저장") }
                        if (hasKey) TextButton(onClick = { settings.setApiKey(ai.key, ""); hasKey = false; onChange() }) { Text("키 지우기") }
                        TextButton(onClick = { AiSend.open(ctx, ai.keyUrl) }) { Text("키 받기 (${ai.vendor})") }
                    }
                }
            }
        }
    }
}

/** 스터디노트 서버 로그인(Begent 계정) + 쓰는 AI 앱(커넥터) + 커넥터 로그인 계정 */
@Composable
private fun ConnectorSettings(settings: AppSettings, onChange: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var server by remember { mutableStateOf(settings.serverUrl) }
    var loggedIn by remember { mutableStateOf(settings.serverLoggedIn) }
    var enabled by remember { mutableStateOf(settings.enabledAis) }
    var connected by remember { mutableStateOf(settings.connectedAis) }
    val sso by SsoLogin.state.collectAsState()
    LaunchedEffect(sso) {
        when (val st = sso) {
            is SsoLogin.State.Done -> { loggedIn = true; Toast.makeText(ctx, "${st.username} 님, 로그인했습니다", Toast.LENGTH_SHORT).show() }
            else -> loggedIn = settings.serverLoggedIn
        }
        onChange()
    }
    val mcpUrl = "${server.trim().trimEnd('/')}/mcp"
    // AI 커넥터 로그인 계정 (관리 계정)
    var manager by remember { mutableStateOf(settings.connectorManager) }   // 관리 계정들 (쉼표)
    var managerInput by remember { mutableStateOf(settings.connectorManager) }
    var myId by remember { mutableStateOf(settings.serverUsername) }
    var members by remember { mutableStateOf<List<String>>(emptyList()) }
    var delMsg by remember { mutableStateOf<String?>(null) }
    var delBusy by remember { mutableStateOf(false) }
    fun applyDelegation(d: StudyServer.Delegation) {
        manager = d.managers.joinToString(", "); managerInput = manager; myId = d.username; members = d.members
    }
    fun refreshAis() {
        scope.launch {
            runCatching { StudyServer(settings).syncConnectedAis() }.onSuccess { fresh ->
                enabled = settings.enabledAis; connected = settings.connectedAis; onChange()
                if (fresh.isNotEmpty()) Toast.makeText(ctx, "연결된 AI 를 켰습니다: ${fresh.joinToString { AiProviders.connector(it)?.name ?: it }}", Toast.LENGTH_SHORT).show()
            }
        }
    }
    // 푸시로 'AI 정리 도착' 알림을 띄우려면 알림 권한 (Android 13+)
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(loggedIn) {
        if (loggedIn && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (loggedIn) {
            runCatching { StudyServer(settings).delegation() }.onSuccess { applyDelegation(it) }
            refreshAis()
        }
    }
    fun saveManager(names: String) {
        delBusy = true; delMsg = null
        val list = names.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        scope.launch {
            runCatching { StudyServer(settings).setManagers(list) }
                .onSuccess { applyDelegation(it); refreshAis(); Toast.makeText(ctx, if (list.isEmpty()) "내 계정으로 연결합니다" else "저장했습니다", Toast.LENGTH_SHORT).show() }
                .onFailure { delMsg = it.message ?: "저장하지 못했습니다" }
            delBusy = false
        }
    }
    val request = ConnectorPrompts.summarize(manager, myId)

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("AI 앱 커넥터 (구독으로, API 요금 없음)", style = MaterialTheme.typography.titleMedium)
            Text("스터디노트 서버", style = MaterialTheme.typography.titleSmall)
            if (loggedIn) {
                Text("${settings.serverUser} 님 (Begent 계정)으로 로그인됨 · ${settings.serverUrl}")
                if (myId.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("내 ID: ", style = MaterialTheme.typography.bodyMedium)
                    Text(myId, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                    TextButton(onClick = { clipboard.setText(AnnotatedString(myId)); Toast.makeText(ctx, "복사했습니다", Toast.LENGTH_SHORT).show() }) { Text("복사") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { ServerSyncWorker.syncNow(ctx); refreshAis(); Toast.makeText(ctx, "서버의 정리와 연결을 확인합니다", Toast.LENGTH_SHORT).show() }) { Text("지금 확인") }
                    TextButton(onClick = { SsoLogin.openAccount(ctx) }) { Text("Begent 계정 관리") }
                    TextButton(onClick = {
                        scope.launch { PushRegistrar.unregister(ctx); StudyServer(settings).logout(); loggedIn = false; onChange() }
                    }) { Text("로그아웃") }
                }
            } else {
                OutlinedTextField(server, { server = it }, label = { Text("서버 주소") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Begent 통합 계정으로 로그인합니다. 계정이 없으면 로그인 화면에서 가입할 수 있습니다.", style = MaterialTheme.typography.bodySmall)
                when (val st = sso) {
                    is SsoLogin.State.Failed -> Text(st.message, color = MaterialTheme.colorScheme.error)
                    SsoLogin.State.Working -> Text("로그인 확인 중…", color = MaterialTheme.colorScheme.secondary)
                    else -> {}
                }
                Button(enabled = sso != SsoLogin.State.Working, onClick = { settings.serverUrl = server; SsoLogin.start(ctx) }) {
                    Text("Begent 계정으로 로그인")
                }
            }

            HorizontalDivider()
            Text("쓰는 AI", style = MaterialTheme.typography.titleSmall)
            Text(
                "켠 AI 가 기능마다 고르는 목록에 나옵니다. 커넥터 등록은 그 AI 에서 처음 한 번만 하면 됩니다" +
                    (if (manager.isNotBlank()) " ($manager 계정으로 로그인해 등록)." else ".") + " 등록하면 '연결됨' 으로 바뀌고 자동으로 켜집니다.",
                style = MaterialTheme.typography.bodySmall,
            )
            AiProviders.CONNECTOR.forEach { ai ->
                var open by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(ai.key in enabled, { on ->
                        settings.enabledAis = if (on) enabled + ai.key else enabled - ai.key
                        enabled = settings.enabledAis; onChange()
                    })
                    Text("${ai.icon} ${ai.name}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).clickable { open = !open })
                    Text(
                        if (ai.key in connected) "연결됨" else "연결 안 됨",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (ai.key in connected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline,
                    )
                    IconButton(onClick = { open = !open }) { Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, "연결 방법") }
                }
                if (open) Column(Modifier.padding(start = 48.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(ai.summary, style = MaterialTheme.typography.bodySmall)
                    ai.limits.forEach { Text("· $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline) }
                    Text(ai.steps.mapIndexed { i, st -> "${i + 1}. $st" }.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(mcpUrl, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                        TextButton(onClick = { clipboard.setText(AnnotatedString(mcpUrl)); Toast.makeText(ctx, "커넥터 주소를 복사했습니다", Toast.LENGTH_SHORT).show() }) { Text("주소 복사") }
                        TextButton(onClick = { AiSend.open(ctx, ai.setupUrl) }) { Text("${ai.name} 열기") }
                    }
                }
            }

            if (loggedIn) {
                HorizontalDivider()
                Text("AI 커넥터 로그인 계정", style = MaterialTheme.typography.titleSmall)
                Text(
                    "비워 두면 AI 커넥터에 내 계정으로 로그인합니다. 다른 계정(선생님·학원·보호자·AI 구독이 있는 가족 등)의 ID 를 적으면, " +
                        "그 계정으로 연결한 AI 에 요청할 때 내 ID 를 함께 보내 그 AI 가 내 노트를 읽고 정리를 저장합니다. 여러 계정은 쉼표로 (최대 10개, 예: academy, mom).",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        managerInput, { managerInput = it }, label = { Text("커넥터 로그인 계정 ID (선택, 쉼표로 여러 개)") },
                        placeholder = { Text("비우면 내 계정") }, singleLine = true, modifier = Modifier.weight(1f),
                    )
                    Button(enabled = !delBusy && managerInput.trim() != manager, onClick = { saveManager(managerInput) }) { Text("저장") }
                    if (manager.isNotBlank()) TextButton(enabled = !delBusy, onClick = { saveManager("") }) { Text("비우기") }
                }
                delMsg?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (manager.isNotBlank()) Text(
                    "$manager 계정으로 연결한 AI 가 내 노트를 정리할 수 있습니다. 요청을 보낼 때 내 ID 가 자동으로 붙습니다.",
                    color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall,
                )
                if (members.isNotEmpty()) Text(
                    "내 계정을 커넥터 로그인 계정으로 정한 사람: ${members.joinToString(", ")}\n" +
                        "내 AI 에서 \"사용자 ID 'kim' 의 노트 정리해 줘\" 처럼 ID 를 알려 주면 그 사람의 노트를 정리합니다.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("AI 에 보낼 요청 문구 (수업 상세의 \"요청 보내기\" 가 이 글을 AI 앱으로 보냅니다)", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(request, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { clipboard.setText(AnnotatedString(request)); Toast.makeText(ctx, "복사했습니다", Toast.LENGTH_SHORT).show() }) { Text("복사") }
                }
                Text("서버 웹(${server.trim().trimEnd('/')})에서 올린 노트와 정리, 연결된 AI 를 볼 수 있습니다.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value, onChange)
    }
}
