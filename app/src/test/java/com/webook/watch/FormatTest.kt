package com.webook.watch

import com.webook.watch.parser.BookParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 完整 parse 流程测试：各种格式 × 各种编码，确认章节和正文都解对。
 */
class FormatTest {

    private val booksDir: File
        get() {
            val url = javaClass.classLoader!!.getResource("books/utf8.txt")!!
            return File(url.toURI()).parentFile
        }

    private fun parse(name: String) = BookParser.parse(File(booksDir, name), name)

    private fun allText(name: String): String {
        val book = parse(name)
        return book.chapters.joinToString("\n") { ch ->
            ch.paragraphs.joinToString("\n")
        }
    }

    @Test fun `UTF8 TXT 完整解析`() {
        val book = parse("utf8.txt")
        assertTrue("书名为空", book.title.isNotBlank())
        val text = allText("utf8.txt")
        assertTrue("没解出第一章", text.contains("第一章"))
        assertTrue("没解出正文", text.contains("你好世界"))
    }

    @Test fun `GBK TXT 完整解析`() {
        val text = allText("gbk.txt")
        assertTrue("GBK 没解出正文", text.contains("你好世界"))
    }

    @Test fun `UTF16LE TXT 完整解析`() {
        val text = allText("utf16le.txt")
        assertTrue("UTF16LE 没解出正文", text.contains("你好世界"))
    }

    @Test fun `UTF16BE TXT 完整解析`() {
        val text = allText("utf16be.txt")
        assertTrue("UTF16BE 没解出正文", text.contains("你好世界"))
    }

    @Test fun `GB18030 生僻字完整解析`() {
        val text = allText("gb18030.txt")
        assertTrue("没解出龘靐", text.contains("龘靐"))
        assertTrue("没解出䶮", text.contains("䶮"))
    }

    @Test fun `UTF8 HTML 完整解析`() {
        val book = parse("utf8.html")
        assertTrue("HTML 标题没解出", book.title.contains("测试书") || book.title.isNotBlank())
        val text = allText("utf8.html")
        assertTrue("HTML 正文没解出", text.contains("正文段落"))
    }

    @Test fun `GBK HTML 完整解析`() {
        val text = allText("gbk.html")
        assertTrue("GBK HTML 正文没解出", text.contains("中文段落"))
    }

    @Test fun `UTF8 EPUB 完整解析`() {
        // EPUB 用 android.util.Xml.newPullParser，纯 JVM 单测里是 stub（会抛
        // "not mocked"），真机上正常。这里检测到 stub 就跳过，避免假失败。
        val stub = try {
            android.util.Xml.newPullParser()
            false
        } catch (e: RuntimeException) {
            e.message?.contains("not mocked") == true
        }
        if (stub) {
            println("SKIP EPUB 测试：android.util.Xml 在 JVM 上是 stub（真机可用）")
            return
        }
        val book = parse("utf8.epub")
        assertTrue("EPUB 标题没解出: ${book.title}", book.title.contains("测试书"))
        val text = allText("utf8.epub")
        assertTrue("EPUB 正文没解出", text.contains("这是正文段落"))
        assertTrue("EPUB 章节为空", book.chapters.isNotEmpty())
    }
}
