package com.studynote.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.mlkit.nl.translate.TranslateLanguage
import com.studynote.app.ebook.DictionaryService
import com.studynote.app.ebook.Speaker
import com.studynote.app.ebook.TranslatorService
import com.studynote.app.ebook.WordInfo
import com.studynote.app.ebook.keyWords
import kotlinx.coroutines.launch

private sealed interface Res<out T> {
    data object Loading : Res<Nothing>
    data class Ok<T>(val value: T) : Res<T>
    data class Err(val message: String) : Res<Nothing>
}

/** 원서 단어 뜻: 한국어 뜻 + (영어면) 영영 사전·발음 + 문장 해석. 복습 카드로 저장할 수 있다 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EbookWordSheet(
    word: String,
    sentence: String,
    language: String,
    speaker: Speaker,
    onSaveCard: (front: String, back: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val english = remember(language) { TranslatorService.sourceOf(language) == TranslateLanguage.ENGLISH }
    val normalized = remember(word) { if (english) DictionaryService.normalize(word) else word.trim().lowercase() }
    val downloading by TranslatorService.downloading.collectAsState()

    val dict by produceState<Res<WordInfo?>>(Res.Loading, normalized) {
        value = if (!english) Res.Ok(null) else try {
            Res.Ok(DictionaryService.lookup(normalized))
        } catch (e: Exception) {
            Res.Err("사전을 불러오지 못했습니다 (인터넷 연결 확인)")
        }
    }
    val korean by produceState<Res<String>>(Res.Loading, normalized) {
        value = try { Res.Ok(TranslatorService.translate(normalized, language)) } catch (e: Exception) { Res.Err(e.message ?: "번역 실패") }
    }
    var sentenceKo by remember(sentence) { mutableStateOf<Res<String>?>(null) }
    var saved by remember(word) { mutableStateOf(false) }

    val d = dict
    val info = (d as? Res.Ok)?.value
    val headword = info?.word?.ifBlank { null } ?: normalized

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp).padding(bottom = 32.dp).navigationBarsPadding(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(headword, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    info?.phonetic?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                IconButton(onClick = { speaker.speak(headword) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "발음 듣기") }
                val k = korean
                FilledTonalButton(
                    enabled = !saved && k is Res.Ok,
                    onClick = {
                        val meaning = (k as Res.Ok).value
                        val firstDef = info?.parts?.firstOrNull()?.let { p -> p.senses.firstOrNull()?.let { "(${p.name}) ${it.definition}" } }
                        val back = buildString {
                            append(meaning)
                            firstDef?.let { append("\n").append(it) }
                            if (sentence.isNotBlank()) append("\n\n“").append(sentence).append("”")
                        }
                        onSaveCard(headword, back)
                        saved = true
                    },
                ) {
                    Icon(Icons.Default.Style, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
                    Text(if (saved) "저장됨" else "복습 카드로")
                }
            }

            Label("한국어 뜻")
            when (val k = korean) {
                Res.Loading -> Loading(if (downloading) "번역 모델 내려받는 중… (최초 1회, 약 30MB)" else "번역 중…")
                is Res.Ok -> Text(k.value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                is Res.Err -> Text(k.message, color = MaterialTheme.colorScheme.error)
            }

            if (english) {
                Label("영영 사전")
                when (d) {
                    Res.Loading -> Loading("사전 검색 중…")
                    is Res.Err -> Text(d.message, color = MaterialTheme.colorScheme.error)
                    is Res.Ok -> if (info == null || info.parts.isEmpty()) {
                        Text("사전에서 찾을 수 없는 단어입니다.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else info.parts.forEach { pos ->
                        Text(
                            pos.name, style = MaterialTheme.typography.labelLarge, fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                        )
                        pos.senses.forEachIndexed { i, s ->
                            Text("${i + 1}. ${s.definition}", style = MaterialTheme.typography.bodyMedium)
                            s.example?.let {
                                Text(
                                    "“$it”", style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 14.dp, bottom = 4.dp),
                                )
                            }
                        }
                        if (pos.synonyms.isNotEmpty()) Text(
                            "유의어: " + pos.synonyms.joinToString(", "), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (sentence.isNotBlank()) {
                Label("문장")
                Text(sentence, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { speaker.speak(sentence) }) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("듣기")
                    }
                    TextButton(enabled = sentenceKo == null, onClick = {
                        sentenceKo = Res.Loading
                        scope.launch {
                            sentenceKo = try { Res.Ok(TranslatorService.translate(sentence, language)) } catch (e: Exception) { Res.Err(e.message ?: "번역 실패") }
                        }
                    }) {
                        Icon(Icons.Default.Translate, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("문장 해석")
                    }
                }
                when (val s = sentenceKo) {
                    null -> Unit
                    Res.Loading -> Loading("번역 중…")
                    is Res.Ok -> Text(s.value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    is Res.Err -> Text(s.message, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

/** 문단의 주요 단어와 한국어 뜻 목록. 단어를 누르면 자세한 뜻([onWord]) */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParagraphWordsSheet(text: String, language: String, onWord: (String) -> Unit, onDismiss: () -> Unit) {
    val words = remember(text) { keyWords(text) }
    val meanings = remember(text) { mutableStateMapOf<String, String>() }
    var error by remember(text) { mutableStateOf<String?>(null) }
    LaunchedEffect(text) {
        for (w in words) {
            try { meanings[w] = TranslatorService.translate(w, language) } catch (e: Exception) { error = e.message; break }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text("이 문단의 단어", style = MaterialTheme.typography.titleMedium)
            Text(
                "단어를 누르면 자세한 뜻과 예문을 봅니다", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(8.dp))
            if (words.isEmpty()) Text("뜻을 볼 단어가 없습니다", color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn {
                items(words) { w ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onWord(w) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(w, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(180.dp))
                        val m = meanings[w]
                        if (m == null && error == null) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        else Text(m ?: "", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    HorizontalDivider(Modifier.padding(top = 14.dp, bottom = 8.dp))
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun Loading(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
