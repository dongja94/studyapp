package com.studynote.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.studynote.app.data.Flashcard
import com.studynote.app.data.Repo
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 복습 카드. sessionId < 0 이면 오늘 복습할 모든 카드, 아니면 해당 수업의 모든 카드.
 * 알았어요 → 다음 상자(1→3→7→14→30일 뒤), 모르겠어요 → 내일 다시.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(sessionId: Long, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val repo = remember { Repo(ctx) }
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now().toEpochDay() }
    val source by remember {
        if (sessionId < 0) repo.db.study().observeDueCards(today) else repo.db.study().observeCards(sessionId)
    }.collectAsState(null)

    // 복습 시작 시점의 카드 목록을 고정 (채점하면서 목록이 바뀌지 않도록)
    var deck by remember { mutableStateOf<List<Flashcard>?>(null) }
    if (deck == null && source != null) deck = source
    var pos by remember { mutableIntStateOf(0) }
    var flipped by remember { mutableStateOf(false) }
    var known by remember { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (sessionId < 0) "오늘의 복습" else "수업 복습 카드") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
            )
        },
    ) { pad ->
        val cards = deck ?: emptyList()
        Column(
            Modifier.padding(pad).fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (cards.isEmpty()) {
                Text("복습할 카드가 없습니다", style = MaterialTheme.typography.titleLarge)
                return@Column
            }
            if (pos >= cards.size) {
                Text("복습 완료! 🎉", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(8.dp))
                Text("${cards.size}장 중 ${known}장을 알고 있었어요. 모르는 카드는 내일 다시 나옵니다.")
                Spacer(Modifier.height(16.dp))
                Button(onClick = onBack) { Text("돌아가기") }
                return@Column
            }
            LinearProgressIndicator(progress = { pos / cards.size.toFloat() }, modifier = Modifier.fillMaxWidth().widthIn(max = 800.dp))
            Text("${pos + 1} / ${cards.size} · ${cards[pos].subject}", modifier = Modifier.padding(8.dp))
            val card = cards[pos]
            Card(
                Modifier.widthIn(max = 800.dp).fillMaxWidth().weight(1f).padding(vertical = 16.dp).clickable { flipped = !flipped },
                colors = CardDefaults.cardColors(
                    containerColor = if (flipped) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                ),
            ) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    AnimatedContent(flipped, label = "flip") { f ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (f) "답" else "질문", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.height(12.dp))
                            Text(if (f) card.back else card.front, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                            if (!f) {
                                Spacer(Modifier.height(24.dp))
                                Text("눌러서 답 보기", color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                fun grade(ok: Boolean) {
                    scope.launch { repo.gradeCard(card, ok) }
                    if (ok) known++
                    pos++; flipped = false
                }
                OutlinedButton(onClick = { grade(false) }, modifier = Modifier.height(56.dp)) { Text("모르겠어요 (내일 다시)") }
                Button(
                    onClick = { grade(true) }, modifier = Modifier.height(56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                ) { Text("알았어요") }
            }
        }
    }
}
