package com.webook.watch

import com.webook.watch.parser.BookParser
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 编码识别回归测试：B 站有人反馈「上传的书全是乱码」。
 * 样本由 gen_test_books.py 生成，放在 app/src/test/resources/books/。
 * 这里要求**精确内容匹配**，不只是"有中文"——后者太宽松，UTF-16 解错也能蒙混过关。
 */
class EncodingTest {

    private val booksDir: File
        get() {
            val url = javaClass.classLoader!!.getResource("books/utf8.txt")
                ?: throw AssertionError("测试样本没找到：请确认 app/src/test/resources/books/ 存在")
            return File(url.toURI()).parentFile
        }

    private fun decodeOf(name: String): String {
        val f = File(booksDir, name)
        assertTrue("样本不存在: $name", f.exists())
        return BookParser.decode(f.readBytes())
    }

    /** 断言解码结果包含预期的句子（去掉换行差异） */
    private fun assertContains(name: String, vararg expected: String) {
        val s = decodeOf(name).replace("\r\n", "\n")
        for (e in expected) {
            assertTrue(
                "$name 没解出「$e」，疑似乱码。前 100 字符: ${s.take(100).replace("\uFFFD", "?")}",
                s.contains(e)
            )
        }
        // 短文本时 length/20 整数除法会得到 0，bad=0 也会被判失败，放宽为 <= 1
        assertTrue("$name 出现大量替换符（乱码标志）", s.count { it == '\uFFFD' } <= 1)
    }

    @Test fun `UTF8 无 BOM`() = assertContains("utf8.txt", "第一章 开始", "你好世界，读书。")
    @Test fun `UTF8 有 BOM`() = assertContains("utf8-bom.txt", "第一章 开始", "你好世界，读书。")
    @Test fun `GBK`() = assertContains("gbk.txt", "第一章 开始", "你好世界，读书。")
    @Test fun `GB18030 生僻字`() = assertContains("gb18030.txt", "龘靐", "䶮")
    @Test fun `UTF16LE 有 BOM`() = assertContains("utf16le.txt", "第一章 开始", "你好世界，读书。")
    @Test fun `UTF16BE 有 BOM`() = assertContains("utf16be.txt", "第一章 开始", "你好世界，读书。")
    @Test fun `UTF8 混入坏字节`() = assertContains("utf8-badbyte.txt", "第一章 开始", "读书")
}
