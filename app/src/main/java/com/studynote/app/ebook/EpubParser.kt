package com.studynote.app.ebook

import android.net.Uri
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

sealed interface Block {
    data class Heading(val text: String, val level: Int) : Block
    data class Para(val text: String) : Block
    /** path: 풀어 둔 그림 파일, src: EPUB 안의 경로 (위치 표시용) */
    data class Image(val path: String, val src: String = "") : Block
}

private val ANCHOR_WS = Regex("[ \\t\\n\\u000B\\f\\r]+")

/** 블록 앞부분. 웹 리더(reader.js 의 anchorOf)와 같은 규칙: 번호가 기기마다 어긋날 때 같은 문단을 찾는 기준 */
fun Block.anchor(): String = when (this) {
    is Block.Image -> "img:" + src.substringAfterLast('/')
    is Block.Heading -> text.replace(ANCHOR_WS, " ").take(40)
    is Block.Para -> text.replace(ANCHOR_WS, " ").take(40)
}

/** 위치 번호의 블록 앞부분이 다르면 근처(±300)에서 같은 앞부분을 찾는다 */
fun List<Block>.resolve(position: Int, anchor: String): Int {
    if (isEmpty()) return 0
    val i = position.coerceIn(0, size - 1)
    if (anchor.isEmpty() || this[i].anchor() == anchor) return i
    for (d in 1..300) {
        if (i - d >= 0 && this[i - d].anchor() == anchor) return i - d
        if (i + d < size && this[i + d].anchor() == anchor) return i + d
    }
    return i
}

/** 블록 내용 (코멘트·책갈피 미리보기) */
fun Block.preview(max: Int = 60): String {
    val t = when (this) { is Block.Image -> "그림"; is Block.Heading -> text; is Block.Para -> text }.replace(Regex("\\s+"), " ").trim()
    return if (t.length > max) t.take(max) + "…" else t
}

data class Chapter(val title: String, val startIndex: Int)

data class EpubContent(
    val title: String,
    val language: String,
    val blocks: List<Block>,
    val chapters: List<Chapter>,
)

/**
 * EPUB(2/3)을 읽어 문단/제목/이미지 블록 목록으로 바꾼다 (ebookreader 앱의 EpubParser 와 같은 규칙).
 * 그래서 같은 책이면 두 앱의 블록 번호가 같다.
 */
object EpubParser {

    data class Meta(val title: String?, val author: String?, val language: String?, val cover: ByteArray?)

    private class Item(val id: String, val path: String, val mediaType: String, val properties: String)

    private class Pkg(
        val doc: Document,
        val items: Map<String, Item>,
        val spine: List<String>,
    ) {
        private val metadata: Element? = doc.allElements.firstOrNull { it.local() == "metadata" }
        fun dc(name: String): String? =
            (metadata ?: doc).allElements.firstOrNull { it.local() == name }?.text()?.trim()?.ifBlank { null }
    }

    fun readMeta(file: File): Meta = ZipFile(file).use { zip ->
        val pkg = readPackage(zip)
        val coverItem = findCover(pkg)
        val cover = coverItem?.let { item ->
            zip.getEntry(item.path)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
        }
        Meta(pkg.dc("title"), pkg.dc("creator"), pkg.dc("language"), cover)
    }

    fun parse(file: File, imageDir: File): EpubContent = ZipFile(file).use { zip ->
        val pkg = readPackage(zip)
        val toc = readToc(zip, pkg)
        val blocks = ArrayList<Block>()
        val chapters = ArrayList<Chapter>()

        for (idref in pkg.spine) {
            val item = pkg.items[idref] ?: continue
            if (!item.mediaType.contains("html") && !item.path.endsWith("html", true)) continue
            val entry = zip.getEntry(item.path) ?: continue
            val isXhtml = item.mediaType.contains("xhtml") || item.path.endsWith(".xhtml", true)
            val html = zip.getInputStream(entry).use {
                if (isXhtml) xml(it) else Jsoup.parse(it, "UTF-8", "")
            }
            val body = html.allElements.firstOrNull { it.local() == "body" } ?: html
            val start = blocks.size
            Walker(zip, item.path.substringBeforeLast('/', ""), imageDir, blocks).visit(body)
            if (blocks.size > start) {
                val firstHeading = (start until blocks.size).asSequence()
                    .map { blocks[it] }.filterIsInstance<Block.Heading>().firstOrNull()?.text
                val title = toc[item.path]
                    ?: firstHeading
                    ?: html.allElements.firstOrNull { it.local() == "title" }?.text()?.trim()?.ifBlank { null }
                    ?: "섹션 ${chapters.size + 1}"
                chapters += Chapter(title.take(80), start)
            }
        }
        EpubContent(pkg.dc("title") ?: "", pkg.dc("language") ?: "", blocks, chapters)
    }

    // ---------- package / toc ----------

    private fun xml(input: InputStream): Document = Jsoup.parse(input, "UTF-8", "", Parser.xmlParser())

    private fun readPackage(zip: ZipFile): Pkg {
        val container = zip.getEntry("META-INF/container.xml")
            ?: throw IOException("EPUB 파일이 아닙니다 (container.xml 없음)")
        val cdoc = zip.getInputStream(container).use { xml(it) }
        val opfPath = cdoc.allElements.firstOrNull { it.local() == "rootfile" }
            ?.attr("full-path")?.takeIf { it.isNotBlank() }
            ?: throw IOException("EPUB OPF 경로를 찾을 수 없습니다")
        val opfEntry = zip.getEntry(opfPath) ?: throw IOException("EPUB OPF 파일이 없습니다")
        val doc = zip.getInputStream(opfEntry).use { xml(it) }
        val base = opfPath.substringBeforeLast('/', "")
        val items = doc.allElements.filter { it.local() == "item" }.associate {
            it.attr("id") to Item(it.attr("id"), resolve(base, it.attr("href")), it.attr("media-type"), it.attr("properties"))
        }
        val spine = doc.allElements.filter { it.local() == "itemref" }.map { it.attr("idref") }
        return Pkg(doc, items, spine)
    }

    private fun findCover(pkg: Pkg): Item? {
        val images = pkg.items.values.filter { it.mediaType.startsWith("image/") && !it.mediaType.contains("svg") }
        images.firstOrNull { it.properties.contains("cover-image") }?.let { return it }
        pkg.doc.allElements.firstOrNull { it.local() == "meta" && it.attr("name") == "cover" }
            ?.attr("content")?.let { pkg.items[it] }?.takeIf { it.mediaType.startsWith("image/") }?.let { return it }
        images.firstOrNull { it.id.contains("cover", true) || it.path.contains("cover", true) }?.let { return it }
        return images.firstOrNull()
    }

    /** 파일 경로 → 목차 제목 */
    private fun readToc(zip: ZipFile, pkg: Pkg): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        runCatching {
            pkg.items.values.firstOrNull { it.properties.split(' ').contains("nav") }?.let { nav ->
                val doc = zip.getInputStream(zip.getEntry(nav.path)).use { Jsoup.parse(it, "UTF-8", "") }
                val navEl = doc.select("nav").firstOrNull { it.attr("epub:type") == "toc" } ?: doc.selectFirst("nav")
                val dir = nav.path.substringBeforeLast('/', "")
                navEl?.select("a[href]")?.forEach { a ->
                    val label = a.text().trim()
                    if (label.isNotEmpty()) map.putIfAbsent(resolve(dir, a.attr("href")), label)
                }
            }
        }
        if (map.isEmpty()) runCatching {
            pkg.items.values.firstOrNull { it.mediaType == "application/x-dtbncx+xml" }?.let { ncx ->
                val doc = zip.getInputStream(zip.getEntry(ncx.path)).use { xml(it) }
                val dir = ncx.path.substringBeforeLast('/', "")
                doc.allElements.filter { it.local() == "navpoint" }.forEach { np ->
                    val label = np.allElements.firstOrNull { it.local() == "text" }?.text()?.trim().orEmpty()
                    val src = np.allElements.firstOrNull { it.local() == "content" }?.attr("src").orEmpty()
                    if (label.isNotEmpty() && src.isNotEmpty()) map.putIfAbsent(resolve(dir, src), label)
                }
            }
        }
        return map
    }

    // ---------- html → blocks ----------

    private val SKIP = setOf("script", "style", "head", "title", "noscript")
    private val BLOCK = setOf(
        "p", "div", "section", "article", "blockquote", "li", "ul", "ol", "table", "tr", "td", "th",
        "tbody", "thead", "pre", "figure", "figcaption", "header", "footer", "aside", "main", "body",
        "dl", "dt", "dd", "center", "hr", "nav", "address",
    )
    private val HEADING = Regex("h[1-6]")

    private class Walker(
        val zip: ZipFile,
        val docDir: String,
        val imageDir: File,
        val out: MutableList<Block>,
    ) {
        private val sb = StringBuilder()
        private var heading = 0

        fun visit(node: Node) {
            when (node) {
                is TextNode -> sb.append(node.text())
                is Element -> {
                    val tag = node.normalName().substringAfter(':')
                    when {
                        tag in SKIP -> Unit
                        tag == "br" -> sb.append('\n')
                        tag == "img" || tag == "image" -> {
                            flush()
                            val src = node.attr("src").ifEmpty { node.attr("xlink:href") }.ifEmpty { node.attr("href") }
                            image(src)
                        }
                        HEADING.matches(tag) -> {
                            flush()
                            val prev = heading
                            heading = tag[1].digitToInt()
                            node.childNodes().forEach(::visit)
                            flush()
                            heading = prev
                        }
                        tag in BLOCK -> {
                            flush()
                            node.childNodes().forEach(::visit)
                            flush()
                        }
                        else -> node.childNodes().forEach(::visit)
                    }
                }
            }
        }

        private fun flush() {
            val text = sb.toString()
                .replace('\u00A0', ' ')
                .lines()
                .map { it.replace(Regex("[ \\t]+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            sb.setLength(0)
            if (text.isNotEmpty()) {
                out += if (heading > 0) Block.Heading(text, heading) else Block.Para(text)
            }
        }

        private fun image(src: String) {
            if (src.isBlank() || src.startsWith("data:")) return
            val path = resolve(docDir, src)
            if (path.endsWith(".svg", true)) return
            val entry = zip.getEntry(path) ?: return
            val ext = path.substringAfterLast('.', "img")
            val outFile = File(imageDir, "${path.hashCode().toUInt()}.$ext")
            if (!outFile.exists()) {
                runCatching {
                    zip.getInputStream(entry).use { i -> outFile.outputStream().use { i.copyTo(it) } }
                }.onFailure { outFile.delete(); return }
            }
            val last = out.lastOrNull()
            if (last !is Block.Image || last.path != outFile.absolutePath) {
                out += Block.Image(outFile.absolutePath, path)
            }
        }
    }

    // ---------- helpers ----------

    private fun Element.local(): String = tagName().substringAfter(':').lowercase()

    internal fun resolve(base: String, href: String): String {
        val clean = Uri.decode(href.substringBefore('#').substringBefore('?'))
        val joined = if (clean.startsWith("/") || base.isEmpty()) clean else "$base/$clean"
        val parts = ArrayDeque<String>()
        joined.split('/').forEach {
            when (it) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(it)
            }
        }
        return parts.joinToString("/")
    }
}
