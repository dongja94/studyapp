package com.studynote.app.ui

import android.widget.Toast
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.studynote.app.ai.Transcriber
import com.studynote.app.settings.AppSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val settings = remember { AppSettings(ctx) }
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
private fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value, onChange)
    }
}
