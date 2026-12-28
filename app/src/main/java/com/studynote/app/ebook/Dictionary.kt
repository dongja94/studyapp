package com.studynote.app.ebook

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Sense(val definition: String, val example: String?)
data class PartOfSpeech(val name: String, val senses: List<Sense>, val synonyms: List<String>)
data class WordInfo(val word: String, val phonetic: String?, val parts: List<PartOfSpeech>)

/** 무료 영영사전 (https://dictionaryapi.dev) + 간단한 원형 추정 */
object DictionaryService {
    private val cache = HashMap<String, WordInfo?>()

    suspend fun lookup(raw: String): WordInfo? {
        val word = normalize(raw)
        if (word.isEmpty()) return null
        synchronized(cache) { if (cache.containsKey(word)) return cache[word] }
        var result: WordInfo? = null
        for (candidate in candidates(word)) {
            result = fetch(candidate)
            if (result != null) break
        }
        synchronized(cache) { cache[word] = result }
        return result
    }

    fun normalize(raw: String): String = raw
        .replace('’', '\'')
        .trim { !it.isLetter() }
        .removeSuffix("'s")
        .lowercase()

    /** 굴절형 → 원형 후보 (running → run, studies → study, ...) */
    internal fun candidates(w: String): List<String> {
        val list = LinkedHashSet<String>()
        list += w
        fun stem(suffix: String, vararg replacements: String) {
            if (w.length > suffix.length + 2 && w.endsWith(suffix)) {
                val base = w.dropLast(suffix.length)
                replacements.forEach { list += base + it }
                if (base.length >= 3 && base[base.length - 1] == base[base.length - 2]) list += base.dropLast(1)
            }
        }
        stem("ies", "y")
        stem("ied", "y")
        stem("es", "")
        stem("s", "")
        stem("ing", "", "e")
        stem("ed", "", "e")
        stem("ly", "")
        stem("er", "", "e")
        stem("est", "", "e")
        if (w.contains('-')) list += w.split('-').filter { it.length > 1 }
        return list.take(6)
    }

    private suspend fun fetch(word: String): WordInfo? {
        val url = "https://api.dictionaryapi.dev/api/v2/entries/en/" + URLEncoder.encode(word, "UTF-8").replace("+", "%20")
        val (code, body) = httpGet(url)
        if (code == 404) return null
        if (code !in 200..299) throw IOException("사전 서버 오류 (HTTP $code)")
        return withContext(Dispatchers.Default) { parse(body) }
    }

    private fun parse(json: String): WordInfo? {
        val arr = JSONArray(json)
        if (arr.length() == 0) return null
        val first = arr.getJSONObject(0)
        var phonetic: String? = first.optString("phonetic").ifBlank { null }
        val parts = LinkedHashMap<String, Pair<MutableList<Sense>, MutableSet<String>>>()
        for (i in 0 until arr.length()) {
            val entry = arr.getJSONObject(i)
            if (phonetic == null) {
                val ps = entry.optJSONArray("phonetics")
                for (j in 0 until (ps?.length() ?: 0)) {
                    val t = ps!!.getJSONObject(j).optString("text")
                    if (t.isNotBlank()) { phonetic = t; break }
                }
            }
            val meanings = entry.optJSONArray("meanings") ?: continue
            for (m in 0 until meanings.length()) {
                val mo = meanings.getJSONObject(m)
                val pos = mo.optString("partOfSpeech")
                val (senses, syns) = parts.getOrPut(pos) { mutableListOf<Sense>() to linkedSetOf() }
                val defs = mo.optJSONArray("definitions")
                for (d in 0 until (defs?.length() ?: 0)) {
                    val dobj = defs!!.getJSONObject(d)
                    senses += Sense(dobj.optString("definition"), dobj.optString("example").ifBlank { null })
                }
                val s = mo.optJSONArray("synonyms")
                for (k in 0 until (s?.length() ?: 0)) syns += s!!.getString(k)
            }
        }
        return WordInfo(
            word = first.optString("word"),
            phonetic = phonetic,
            parts = parts.map { (k, v) -> PartOfSpeech(k, v.first.take(4), v.second.take(6).toList()) },
        )
    }
}

private suspend fun httpGet(url: String): Pair<Int, String> = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("Accept", "application/json")
        val code = c.responseCode
        val body = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } ?: ""
        code to body
    } finally {
        c.disconnect()
    }
}
