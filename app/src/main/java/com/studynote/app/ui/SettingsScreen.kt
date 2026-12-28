package com.studynote.app.ui

import android.widget.Toast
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
    var mode by remember { mutableStateOf(settings.aiMode) }
    var apiKey by remember { mutableStateOf(settings.apiKey) }
    var model by remember { mutableStateOf(settings.model) }
    var blockAi by remember { mutableStateOf(settings.blockAiDuringClass) }
    var autoQueue by remember { mutableStateOf(settings.autoQueueAi) }
    var autoRecord by remember { mutableStateOf(settings.autoRecord) }
    var penOnly by remember { mutableStateOf(settings.penOnly) }
    var burst by remember { mutableFloatStateOf(settings.burstCount.toFloat()) }
    var keepOrig by remember { mutableStateOf(settings.keepOriginalPhoto) }
    val sttSupported = remember { Transcriber(ctx).isSupported() }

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
            Text("AI (Claude)", style = MaterialTheme.typography.titleLarge)
            Text("수업 정리 방식을 고르세요.", style = MaterialTheme.typography.bodyMedium)
            ModeRow(
                "API 키", "기기에서 바로 Claude API 를 부릅니다. API 사용료가 듭니다.",
                mode == AppSettings.MODE_API,
            ) { mode = AppSettings.MODE_API; settings.aiMode = mode; ServerSyncWorker.schedulePeriodic(ctx) }
            ModeRow(
                "Claude 커넥터", "노트를 스터디노트 서버에 올리고, claude.ai 에서 커넥터로 정리하면 앱이 가져옵니다. API 키가 필요 없습니다.",
                mode == AppSettings.MODE_CONNECTOR,
            ) { mode = AppSettings.MODE_CONNECTOR; settings.aiMode = mode; ServerSyncWorker.schedulePeriodic(ctx) }

            if (mode == AppSettings.MODE_API) {
                OutlinedTextField(
                    apiKey, { apiKey = it }, label = { Text("Claude API 키 (sk-ant-…)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                )
                Text("console.anthropic.com 에서 발급한 API 키를 입력하세요. 키는 기기 Keystore로 암호화되어 저장됩니다.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(model, { model = it }, label = { Text("모델") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(onClick = {
                    settings.apiKey = apiKey; settings.model = model
                    Toast.makeText(ctx, "저장했습니다", Toast.LENGTH_SHORT).show()
                }) { Text("저장") }
            } else {
                ConnectorSettings(settings)
            }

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

@Composable
private fun ModeRow(title: String, desc: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 스터디노트 서버 로그인(Begent 계정) + Claude 에 커넥터 등록 안내 */
@Composable
private fun ConnectorSettings(settings: AppSettings) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var server by remember { mutableStateOf(settings.serverUrl) }
    var loggedIn by remember { mutableStateOf(settings.serverLoggedIn) }
    val sso by SsoLogin.state.collectAsState()
    LaunchedEffect(sso) {
        when (val st = sso) {
            is SsoLogin.State.Done -> { loggedIn = true; Toast.makeText(ctx, "${st.username} 님, 로그인했습니다", Toast.LENGTH_SHORT).show() }
            else -> loggedIn = settings.serverLoggedIn
        }
    }
    val mcpUrl = "${server.trim().trimEnd('/')}/mcp"
    // Claude 커넥터 로그인 계정 (관리 계정)
    var manager by remember { mutableStateOf(settings.connectorManager) }
    var managerInput by remember { mutableStateOf(settings.connectorManager) }
    var myId by remember { mutableStateOf(settings.serverUsername) }
    var members by remember { mutableStateOf<List<String>>(emptyList()) }
    var delMsg by remember { mutableStateOf<String?>(null) }
    var delBusy by remember { mutableStateOf(false) }
    fun applyDelegation(d: StudyServer.Delegation) {
        manager = d.manager.orEmpty(); managerInput = manager; myId = d.username; members = d.members
    }
    LaunchedEffect(loggedIn) {
        if (loggedIn) runCatching { StudyServer(settings).delegation() }.onSuccess { applyDelegation(it) }
    }
    fun saveManager(name: String) {
        delBusy = true; delMsg = null
        scope.launch {
            runCatching { StudyServer(settings).setManager(name) }
                .onSuccess { applyDelegation(it); Toast.makeText(ctx, if (name.isBlank()) "내 계정으로 연결합니다" else "저장했습니다", Toast.LENGTH_SHORT).show() }
                .onFailure { delMsg = it.message ?: "저장하지 못했습니다" }
            delBusy = false
        }
    }
    val request = ServerSyncWorker.requestText(manager, myId)

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("스터디노트 서버", style = MaterialTheme.typography.titleMedium)
            if (loggedIn) {
                Text("${settings.serverUser} 님 (Begent 계정)으로 로그인됨 · ${settings.serverUrl}")
                if (myId.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("내 ID: ", style = MaterialTheme.typography.bodyMedium)
                    Text(myId, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                    TextButton(onClick = { clipboard.setText(AnnotatedString(myId)); Toast.makeText(ctx, "복사했습니다", Toast.LENGTH_SHORT).show() }) { Text("복사") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { ServerSyncWorker.syncNow(ctx); Toast.makeText(ctx, "서버의 정리를 확인합니다", Toast.LENGTH_SHORT).show() }) { Text("지금 정리 가져오기") }
                    TextButton(onClick = { SsoLogin.openAccount(ctx) }) { Text("Begent 계정 관리") }
                    TextButton(onClick = {
                        scope.launch { StudyServer(settings).logout(); loggedIn = false; ServerSyncWorker.schedulePeriodic(ctx) }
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
            if (loggedIn) {
                HorizontalDivider()
                Text("Claude 커넥터 로그인 계정", style = MaterialTheme.typography.titleSmall)
                Text(
                    "비워 두면 Claude 커넥터에 내 계정으로 로그인합니다. 다른 계정(선생님·보호자·Claude 구독이 있는 가족 등)의 ID 를 적으면, " +
                        "그 계정으로 로그인한 Claude 에 내 ID 를 알려 주며 요청할 때 그 Claude 가 내 노트를 읽고 정리를 저장합니다.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        managerInput, { managerInput = it.trim() }, label = { Text("커넥터 로그인 계정 ID (선택)") },
                        placeholder = { Text("비우면 내 계정") }, singleLine = true, modifier = Modifier.weight(1f),
                    )
                    Button(enabled = !delBusy && managerInput != manager, onClick = { saveManager(managerInput) }) { Text("저장") }
                    if (manager.isNotBlank()) TextButton(enabled = !delBusy, onClick = { saveManager("") }) { Text("비우기") }
                }
                delMsg?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (manager.isNotBlank()) Text(
                    "$manager 계정의 Claude 가 내 노트를 정리합니다. 커넥터 등록은 그 계정에서 한 번만 하면 됩니다.",
                    color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall,
                )
                if (members.isNotEmpty()) Text(
                    "내 계정을 커넥터 로그인 계정으로 정한 사람: ${members.joinToString(", ")}\n" +
                        "내 Claude 에서 \"사용자 ID 'kim' 의 노트 정리해 줘\" 처럼 ID 를 알려 주면 그 사람의 노트를 정리합니다.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Claude 에 보낼 요청 문구", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(request, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { clipboard.setText(AnnotatedString(request)); Toast.makeText(ctx, "복사했습니다", Toast.LENGTH_SHORT).show() }) { Text("복사") }
                }
            }
            HorizontalDivider()
            Text(if (manager.isNotBlank()) "Claude 에 커넥터 등록 ($manager 계정에서 처음 한 번)" else "Claude 에 커넥터 등록 (처음 한 번)", style = MaterialTheme.typography.titleSmall)
            Text(
                "1. claude.ai → 설정 → 커넥터 → 커스텀 커넥터 추가\n" +
                    "2. 이름 \"스터디노트\", 주소에 아래 URL 을 넣고 추가 → 연결 → " +
                    (if (manager.isNotBlank()) "$manager 의 Begent 계정으로 로그인·허용\n" else "Begent 계정으로 로그인·허용\n") +
                    "3. 수업을 마치면 노트가 Wi-Fi 에서 서버로 올라갑니다. Claude 에 위의 요청 문구로 요청하면\n" +
                    "   Claude 가 정리를 저장하고, 앱이 자동으로 가져와 AI 정리 화면에 보여 줍니다.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(mcpUrl, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                TextButton(onClick = { clipboard.setText(AnnotatedString(mcpUrl)); Toast.makeText(ctx, "복사했습니다", Toast.LENGTH_SHORT).show() }) { Text("복사") }
            }
            Text("서버 웹(${server.trim().trimEnd('/')})에서 올린 노트와 정리, 연결된 Claude 를 볼 수 있습니다.", style = MaterialTheme.typography.bodySmall)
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
