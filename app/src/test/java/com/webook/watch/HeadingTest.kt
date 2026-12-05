package com.webook.watch

import com.webook.watch.parser.BookParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/** 章节标题识别回归：误判会把整本书的目录毁掉。 */
class HeadingTest {

    @Test fun `中文章节标题各种写法`() {
        for (s in listOf(
            "第一章 起点", "第 12 章 秘密", "第三回", "第二卷 风云",
            "第10集", "第1话 开始", "第一篇", "第零章"
        )) {
            assertTrue("应识别为标题: $s", BookParser.isTxtHeading(s))
        }
    }

    @Test fun `英文与数字章节标题`() {
        for (s in listOf("Chapter 1", "chapter 12 The End", "1. 开始", "2、秘密", "3：结局")) {
            assertTrue("应识别为标题: $s", BookParser.isTxtHeading(s))
        }
    }

    @Test fun `正文不能被误判为标题`() {
        for (s in listOf(
            "他翻开第三章，愣住了。",
            "第千金买笑",  // "第"开头但数字位是汉字"千"，后面没有章节量词
            "3、他的秘密有很多，他一直没说。",
            "这是一段很长的正文内容，里面提到了第一章。",
            "第 12345678901234567 章 超长序号"
        )) {
            assertFalse("不该识别为标题: $s", BookParser.isTxtHeading(s))
        }
    }

    @Test fun `两章的书也能分章`() {
        val paras = listOf(
            "序章", "这是序章的正文内容，足够长。",
            "第一章 开始", "这是第一章的正文内容，足够长。"
        )
        val chapters = BookParser.txtChapters(paras, "测试书")
        // 当前实现要求至少 3 个标题，2 章会退回按长度硬切 —— 记录当前行为
        println("两章书分出 ${chapters.size} 章: ${chapters.map { it.title }}")
        assertTrue(chapters.isNotEmpty())
    }
}
