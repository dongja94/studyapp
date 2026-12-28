package com.studynote.app.ebook

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.studynote.app.data.AppDatabase
import com.studynote.app.data.Ebook
import com.studynote.app.data.EbookFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** 교재 ebook 파일 보관 (앱 내부 저장소 files/ebooks) */
class EbookStore(private val ctx: Context) {
    private val dao = AppDatabase.get(ctx).ebooks()
    private val dir = File(ctx.filesDir, "ebooks").apply { mkdirs() }

    /** EPUB 그림을 풀어 두는 폴더 */
    fun imageDir(ebookId: Long): File = File(dir, "img_$ebookId").apply { mkdirs() }

    /** 고른 파일(EPUB/PDF)을 앱 안으로 복사하고 과목에 등록한다 */
    suspend fun import(uri: Uri, subject: String): Ebook = withContext(Dispatchers.IO) {
        val name = displayName(uri)
        val tmp = File(dir, "import_${UUID.randomUUID()}")
        try {
            (ctx.contentResolver.openInputStream(uri) ?: throw IOException("파일을 열 수 없습니다")).use { i ->
                tmp.outputStream().use { i.copyTo(it) }
            }
            val format = sniff(tmp) ?: throw IOException("EPUB 또는 PDF 파일만 등록할 수 있습니다")
            val file = File(dir, "${UUID.randomUUID()}.${format.lowercase()}")
            if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
            val fallbackTitle = name.substringBeforeLast('.').ifBlank { "교재" }
            val ebook = if (format == EbookFormat.EPUB) {
                val meta = runCatching { EpubParser.readMeta(file) }.getOrElse {
                    file.delete(); throw IOException("EPUB 파일을 읽을 수 없습니다: ${it.message}")
                }
                val lang = meta.language.orEmpty().trim()
                Ebook(
                    subject = subject, title = meta.title ?: fallbackTitle, author = meta.author.orEmpty(),
                    format = format, path = file.absolutePath, language = lang,
                    // 한국어가 아닌 언어로 표시된 책은 원서로 본다 (나중에 바꿀 수 있음)
                    isOriginal = lang.isNotEmpty() && !lang.lowercase().startsWith("ko"),
                )
            } else {
                Ebook(subject = subject, title = fallbackTitle, format = format, path = file.absolutePath)
            }
            ebook.copy(id = dao.insert(ebook))
        } finally {
            tmp.delete()
        }
    }

    suspend fun delete(ebook: Ebook) = withContext(Dispatchers.IO) {
        dao.delete(ebook) // 표기는 CASCADE 로 함께 지워진다
        File(ebook.path).delete()
        File(dir, "img_${ebook.id}").deleteRecursively()
    }

    private fun displayName(uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: ""

    /** 파일 앞부분으로 형식 판별 (EPUB = zip, PDF = %PDF) */
    private fun sniff(f: File): String? {
        val head = ByteArray(5)
        val n = f.inputStream().use { it.read(head) }
        if (n >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return EbookFormat.EPUB
        if (n >= 4 && String(head, 0, 4, Charsets.US_ASCII) == "%PDF") return EbookFormat.PDF
        return null
    }
}

// ---------- 원서 읽기 도우미 ----------

/** 탭한 위치의 단어 범위 (라틴 문자 기준) */
fun wordRangeAt(text: String, offset: Int): IntRange? {
    if (text.isEmpty()) return null
    var i = offset.coerceIn(0, text.length - 1)
    if (!text[i].isLetter()) {
        if (i > 0 && text[i - 1].isLetter()) i-- else return null
    }
    fun isWordChar(c: Char) = c.isLetter() || c == '\'' || c == '’' || c == '-'
    var s = i
    while (s > 0 && isWordChar(text[s - 1])) s--
    var e = i + 1
    while (e < text.length && isWordChar(text[e])) e++
    while (s < e && !text[s].isLetter()) s++
    while (e > s && !text[e - 1].isLetter()) e--
    return if (s < e) s until e else null
}

/** 단어가 들어 있는 문장 */
fun sentenceAround(text: String, range: IntRange): String {
    val enders = charArrayOf('.', '!', '?', '\n', '。')
    var start = range.first
    while (start > 0 && text[start - 1] !in enders) start--
    var end = range.last + 1
    while (end < text.length && text[end] !in enders) end++
    if (end < text.length) end++
    return text.substring(start, end).trim().let { if (it.length > 500) it.take(500) + "…" else it }
}

private val STOP_WORDS = """
    a an the and or but if then than so as at by for from in into of off on onto out over to up with without within
    is am are was were be been being have has had having do does did doing will would shall should can could may might must
    i me my mine we us our ours you your yours he him his she her hers it its they them their theirs this that these those
    there here what which who whom whose when where why how all any both each few more most other some such no nor not only
    own same too very just also again once about above after before below between through during under until while because
    said says say one two three like well even back still much many never always ever now upon yet shall let get got make made
""".trim().split(Regex("\\s+")).toSet()

/**
 * 문단에서 뜻을 볼 만한 단어 (짧은 기능어 제외, 처음 나온 순서, 최대 [max] 개).
 * 영어 등 띄어쓰기하는 원서용.
 */
fun keyWords(text: String, max: Int = 24): List<String> {
    val seen = LinkedHashSet<String>()
    Regex("[A-Za-zÀ-ÿ][A-Za-zÀ-ÿ'’-]*[A-Za-zÀ-ÿ]").findAll(text).forEach { m ->
        val w = m.value.replace('’', '\'').removeSuffix("'s").lowercase()
        if (w.length >= 4 && w !in STOP_WORDS) seen += w
    }
    return seen.take(max)
}
