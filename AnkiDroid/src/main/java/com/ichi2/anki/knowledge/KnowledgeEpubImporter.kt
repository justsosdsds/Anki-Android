// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.knowledge

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.File
import java.io.InputStream
import java.net.URI
import java.util.zip.ZipFile

/** Text-only EPUB import, bounded before decoding or storing in a CursorWindow. */
internal object KnowledgeEpubImporter {
    private const val MAX_ARCHIVE = 64L * 1024 * 1024
    private const val MAX_ENTRY = 2 * 1024 * 1024
    private const val MAX_TOTAL = 24L * 1024 * 1024
    private const val MAX_CHARS = 80_000
    private const val MAX_PARTS = 400
    private const val MAX_TEXT = 512 * 1024

    internal data class Part(val name: String, val format: String, val content: String)

    fun readText(input: InputStream): String =
        readBounded(input, MAX_TEXT).toString(Charsets.UTF_8)

    private fun readBounded(input: InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(out.size() + n <= limit) { "资料过大，请分章导入" }
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    fun read(input: InputStream, cache: File, bookName: String): List<Part> {
        val temp = File.createTempFile("knowledge-epub-", ".zip", cache)
        try {
            temp.outputStream().use { out ->
                val buffer = ByteArray(8192)
                var count = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    count += n
                    require(count <= MAX_ARCHIVE) { "EPUB 文件超过 64 MB" }
                    out.write(buffer, 0, n)
                }
            }
            return ZipFile(temp).use { zip ->
                require(zip.size() <= 10_000) { "EPUB 文件条目过多" }
                var unpacked = 0L
                fun entry(name: String): ByteArray {
                    val e = requireNotNull(zip.getEntry(name)) { "EPUB 缺少必要文件：$name" }
                    require(!e.isDirectory && e.size <= MAX_ENTRY) { "EPUB 单章或元数据过大" }
                    val bytes = zip.getInputStream(e).use { readBounded(it, MAX_ENTRY) }
                    unpacked += bytes.size
                    require(unpacked <= MAX_TOTAL) { "EPUB 解压正文过大" }
                    return bytes
                }
                fun xml(name: String) =
                    entry(name).inputStream().use { Jsoup.parse(it, null, "", Parser.xmlParser()) }

                fun elements(root: Element, tag: String) =
                    root.allElements.filter { it.tagName().substringAfter(':') == tag }

                val container = xml("META-INF/container.xml")
                val opf = elements(container, "rootfile").firstOrNull()?.attr("full-path").orEmpty()
                require(opf.isNotBlank()) { "EPUB 缺少书籍目录" }
                val packageDoc = xml(opf)
                val manifest = elements(packageDoc, "manifest").firstOrNull()
                    ?: error("EPUB 缺少 manifest")
                val spine = elements(packageDoc, "spine").firstOrNull()
                    ?: error("EPUB 缺少 spine")
                val items = elements(manifest, "item").associateBy { it.attr("id") }
                val parts = mutableListOf<Part>()
                var chapter = 0
                var totalChars = 0L
                for (ref in elements(spine, "itemref")) {
                    if (ref.attr("linear") == "no") continue
                    val item = items[ref.attr("idref")] ?: error("EPUB 目录引用无效")
                    val mime = item.attr("media-type")
                    if (mime != "application/xhtml+xml" && mime != "text/html") continue
                    val href = URI(item.attr("href"))
                    require(!href.isAbsolute && href.rawAuthority == null && !href.path.isNullOrBlank()) {
                        "EPUB 包含外部或无效正文路径"
                    }
                    val path = URI("epub", null, "/$opf", null).resolve(href).normalize().path
                    require(path.startsWith("/") && !path.split('/').contains("..")) { "EPUB 正文路径无效" }
                    val doc = entry(path.removePrefix("/")).inputStream().use { Jsoup.parse(it, null, "") }
                    val title = doc.selectFirst("h1, h2, h3")?.text()?.take(100)
                        ?.ifBlank { null } ?: "第 ${chapter + 1} 章"
                    val body = doc.body()
                    body.select("script, style, iframe, object, embed, svg, math, noscript, template").remove()
                    body.select("p, div, h1, h2, h3, h4, li, blockquote, pre, tr").forEach {
                        it.prependText("\n\n")
                    }
                    val content = body.wholeText().trim()
                    if (content.isBlank()) continue
                    totalChars += content.length
                    require(totalChars <= 4_000_000) { "EPUB 正文过长，请拆分电子书" }
                    chapter++
                    var start = 0
                    var part = 0
                    while (start < content.length) {
                        var end = (start + MAX_CHARS).coerceAtMost(content.length)
                        if (end < content.length) {
                            val newline = content.lastIndexOf('\n', end - 1)
                            if (newline > start + MAX_CHARS / 2) end = newline + 1
                            if (Character.isHighSurrogate(content[end - 1])) end--
                        }
                        part++
                        // Only generated markup is rendered; original EPUB scripts/resources are never loaded.
                        val html = Element("pre").attr("style", "white-space:pre-wrap;overflow-wrap:anywhere;font:inherit")
                            .text(content.substring(start, end)).outerHtml()
                        val name = "$bookName · ${chapter.toString().padStart(3, '0')} · $title" +
                            if (part == 1) "" else " ($part)"
                        parts.add(Part(name, "html", html))
                        require(parts.size <= MAX_PARTS) { "EPUB 章节过多，请拆分电子书" }
                        start = end
                    }
                }
                require(parts.isNotEmpty()) { "EPUB 无可读正文，可能是图片书或受 DRM 保护" }
                parts
            }
        } finally {
            temp.delete()
        }
    }
}
