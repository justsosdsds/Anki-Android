// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class KnowledgeEpubImporterTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun epub(chapter: String = "<h1>第一章</h1><p>欧姆定律</p>"): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            val entries = linkedMapOf(
                "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OPS/book.opf"/></rootfiles></container>""",
                "OPS/book.opf" to """<package><manifest><item id="b" href="b.xhtml" media-type="application/xhtml+xml"/><item id="a" href="chapter%20a.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="a"/><itemref idref="b"/></spine></package>""",
                "OPS/b.xhtml" to "<html><body><p>第二章</p></body></html>",
                "OPS/chapter a.xhtml" to "<html><body>$chapter</body></html>",
            )
            entries.forEach { (path, value) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(value.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    @Test
    fun importsSpineOrderAndChineseText() {
        val parts = KnowledgeEpubImporter.read(ByteArrayInputStream(epub()), temp.root, "电路")
        assertEquals(2, parts.size)
        assertTrue(parts[0].content.contains("欧姆定律"))
        assertTrue(parts[1].content.contains("第二章"))
        assertEquals("html", parts[0].format)
        assertTrue(temp.root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun removesActiveHtmlAndEscapesLiteralMarkup() {
        val input = epub("<p>&lt;script&gt;文本&lt;/script&gt;</p><script>malicious()</script>")
        val result = KnowledgeEpubImporter.read(ByteArrayInputStream(input), temp.root, "book")
        assertFalse(result[0].content.contains("malicious()"))
        assertFalse(result[0].content.contains("<script>"))
        assertTrue(result[0].content.contains("&lt;script&gt;"))
    }

    @Test
    fun longChapterIsSplit() {
        val result = KnowledgeEpubImporter.read(ByteArrayInputStream(epub("<p>" + "电".repeat(170_000) + "</p>")), temp.root, "book")
        assertTrue(result.size >= 4)
        assertTrue(result.all { it.content.length < 100_000 })
    }

    @Test(expected = java.util.zip.ZipException::class)
    fun corruptEpubFailsBeforeDatabaseWrite() {
        KnowledgeEpubImporter.read(ByteArrayInputStream("invalid".toByteArray()), temp.root, "bad")
    }

    @Test(expected = IllegalArgumentException::class)
    fun oversizedTextRejected() {
        KnowledgeEpubImporter.readText(ByteArrayInputStream(ByteArray(512 * 1024 + 1)))
    }
}
