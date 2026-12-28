package com.studynote.app.ebook

import android.content.Context
import android.speech.tts.TextToSpeech
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.io.IOException
import java.util.Locale

/**
 * Google ML Kit 온디바이스 번역 (원서 언어 → 한국어). ebookreader 앱의 TranslatorService 를 여러 원문 언어로 넓힌 것.
 * 언어마다 처음 한 번 약 30MB 모델을 내려받고, 그 뒤로는 오프라인으로 번역한다 (무료, API 키 없음).
 */
object TranslatorService {
    private val clients = HashMap<String, Translator>()
    private val ready = HashSet<String>()
    private val lock = Mutex()
    private val _downloading = MutableStateFlow(false)
    /** 번역 모델을 내려받는 중 (최초 1회) */
    val downloading: StateFlow<Boolean> = _downloading.asStateFlow()
    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 2000
    }

    /** EPUB 언어 태그(en, en-US, ja …) → ML Kit 언어 코드. 모르는 언어·빈 값이면 영어 */
    fun sourceOf(languageTag: String): String =
        languageTag.takeIf { it.isNotBlank() }?.let { TranslateLanguage.fromLanguageTag(it.substringBefore('-').lowercase()) }
            ?: TranslateLanguage.ENGLISH

    private suspend fun client(source: String): Translator = lock.withLock {
        val c = clients.getOrPut(source) {
            Translation.getClient(
                TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(TranslateLanguage.KOREAN).build()
            )
        }
        if (source !in ready) {
            _downloading.value = true
            try {
                c.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
                ready += source
            } catch (e: Exception) {
                throw IOException("번역 모델을 내려받지 못했습니다. 인터넷 연결을 확인하세요.", e)
            } finally {
                _downloading.value = false
            }
        }
        c
    }

    suspend fun translate(text: String, languageTag: String = "en"): String {
        val source = sourceOf(languageTag)
        if (source == TranslateLanguage.KOREAN) return text
        val key = "$source|$text"
        synchronized(cache) { cache[key] }?.let { return it }
        val out = client(source).translate(text).await()
        synchronized(cache) { cache[key] = out }
        return out
    }
}

/** 단어·문장 발음 (안드로이드 TTS) */
class Speaker(context: Context, languageTag: String) : TextToSpeech.OnInitListener {
    private val locale = languageTag.takeIf { it.isNotBlank() }?.let { Locale.forLanguageTag(it) } ?: Locale.US
    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = if (locale.language == "en" && locale.country.isEmpty()) Locale.US else locale
            tts.setSpeechRate(0.9f)
            ready = true
        }
    }

    fun speak(text: String) {
        if (ready) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "utt")
    }

    fun stop() {
        if (ready) tts.stop()
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}
