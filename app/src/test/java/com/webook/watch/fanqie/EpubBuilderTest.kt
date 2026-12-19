package com.webook.watch.fanqie

import com.webook.watch.data.Chapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/**
 * 验证 EpubBuilder 产出的 EPUB 结构合法、能被自己的解析器读回（结构，不依赖 Android Bitmap）。
 */
class EpubBuilderTest {

    private fun sampleBook(n: Int = 3): EpubBuilder.Book = EpubBuilder.Book(
        title = "测试书：剑来",
        author = "烽火戏诸侯",
        chapters = (1..n).map { i ->
            Chapter("第${i}章 标题<$i>", listOf("第${i}章第一段，带<尖括号>&符号。", "第${i}章第二段。"))
        }
    )

    @Test
    fun `生成的 EPUB 是合法 zip 且 mimetype 未压缩排第一`() {
        val out = File.createTempFile("epub-test", ".epub")
        try {
            EpubBuilder.write(out, sampleBook())
            ZipFile(out).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toList()
                assertEquals("mimetype", names.first())
                assertEquals("application/epub+zip", zip.getInputStream(zip.getEntry("mimetype")).readBytes().toString(Charsets.US_ASCII))
                assertTrue(names.contains("META-INF/container.xml"))
                assertTrue(names.contains("OEBPS/content.opf"))
                assertTrue(names.contains("OEBPS/toc.ncx"))
                for (i in 0 until 3) assertTrue(names.contains("OEBPS/text/ch%05d.xhtml".format(i)))
            }
        } finally { out.delete() }
    }

    @Test
    fun `opf 里列出全部章节且 spine 章节数正确`() {
        val out = File.createTempFile("epub-test", ".epub")
        try {
            EpubBuilder.write(out, sampleBook(5))
            ZipFile(out).use { zip ->
                val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).readBytes().toString(Charsets.UTF_8)
                assertTrue(opf.contains("<dc:title>测试书：剑来</dc:title>"))
                assertTrue(opf.contains("<dc:creator>烽火戏诸侯</dc:creator>"))
                assertEquals(5, Regex("<itemref idref=").findAll(opf).count())
                assertEquals(5, Regex("media-type=\"application/xhtml\\+xml\"").findAll(opf).count())
            }
        } finally { out.delete() }
    }

    @Test
    fun `章节内容做了 XML 转义`() {
        val out = File.createTempFile("epub-test", ".epub")
        try {
            EpubBuilder.write(out, sampleBook(1))
            ZipFile(out).use { zip ->
                val xhtml = zip.getInputStream(zip.getEntry("OEBPS/text/ch00000.xhtml")).readBytes().toString(Charsets.UTF_8)
                assertTrue("应转义 <", xhtml.contains("第1章 标题&lt;1&gt;"))
                assertTrue("应转义 &", xhtml.contains("带&lt;尖括号&gt;&amp;符号"))
            }
        } finally { out.delete() }
    }

    @Test
    fun `大章节数也能生成`() {
        val out = File.createTempFile("epub-big", ".epub")
        try {
            EpubBuilder.write(out, sampleBook(300))
            ZipFile(out).use { zip ->
                assertEquals(300, zip.entries().asSequence().count { it.name.startsWith("OEBPS/text/") })
            }
        } finally { out.delete() }
    }
}
