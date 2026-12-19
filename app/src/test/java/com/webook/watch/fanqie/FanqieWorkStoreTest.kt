package com.webook.watch.fanqie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

/**
 * 分组落盘 + 合并 EPUB 的纯 JVM 单测：
 *   - 分组边界 / 续传（只补缺章）/ 合并顺序（按全局章号，不是按下载顺序）
 *   - 缺章不合并；损坏组按空组处理；合并结果可读且章节齐全
 */
class FanqieWorkStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun store(size: Int = 4) = FanqieWorkStore(tmp.root, groupSize = size)

    private fun put(s: FanqieWorkStore, bookId: String, i: Int, paras: List<String> = listOf("第${i + 1}章的正文")) =
        s.saveChapter(bookId, i, "item-$i", "第${i + 1}章", paras)

    @Test
    fun `同一组的章落在同一个文件，组边界按全书章号对齐`() {
        val s = store()
        put(s, "b1", 0); put(s, "b1", 3); put(s, "b1", 4)
        val groups = File(tmp.root, "b1/groups").listFiles()!!.map { it.name }.sorted()
        assertEquals(listOf("g000000.json", "g000004.json"), groups)
        assertEquals(3, s.cachedCount("b1", 0, 4))
        assertEquals(listOf(1, 2), s.missingChapters("b1", 0, 4))
    }

    @Test
    fun `没有缓存时整个范围都算缺`() {
        val s = store()
        assertEquals((10..29).toList(), s.missingChapters("b1", 10, 29))
        assertEquals(0, s.cachedCount("b1", 10, 29))
    }

    @Test
    fun `续传只补缺章，已有章的内容不会被重新下载覆盖`() {
        val s = store()
        val b = "b1"
        for (i in 0..5) put(s, b, i)
        assertEquals(emptyList<Int>(), s.missingChapters(b, 0, 5))
        // 人为在组里挖掉一章（模拟上次失败没下到的章）
        // 6..9 组里只存 7、9，缺 6、8
        put(s, b, 7); put(s, b, 9)
        assertEquals(listOf(6, 8), s.missingChapters(b, 0, 9))
        put(s, b, 8)
        assertEquals(listOf(6), s.missingChapters(b, 0, 9))
        // 再补 6 就齐了
        put(s, b, 6)
        assertEquals(emptyList<Int>(), s.missingChapters(b, 0, 9))
        assertEquals(10, s.cachedCount(b, 0, 9))
    }

    @Test
    fun `范围外已下的章不算进本次缓存`() {
        val s = store()
        for (i in 0..9) put(s, "b1", i)
        assertEquals(0, s.cachedCount("b1", 10, 19))
        put(s, "b1", 12)
        assertEquals(1, s.cachedCount("b1", 10, 19))
        assertEquals(1, s.cachedCount("b1", 12, 12))
    }

    @Test
    fun `缺章时合并抛错且不留下 epub 文件`() {
        val s = store()
        put(s, "b1", 0); put(s, "b1", 2)   // 缺 1
        val out = File(tmp.root, "out.epub")
        try {
            s.assemble(out, "b1", 0, 2, title = "书", author = "作者")
            fail("缺章时应该抛错")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("还缺 1 章"))
        }
        assertFalse(out.exists())
    }

    @Test
    fun `全部齐全时合并成一本 EPUB，章节顺序按全书章号而不是下载顺序`() {
        val s = store(size = 3)
        // 故意打乱顺序写入，并且写两遍意味着覆盖，不应重复
        for (i in listOf(5, 2, 0, 4, 1, 3)) put(s, "b1", i, listOf("CH${i}-p1", "CH${i}-p2"))
        put(s, "b1", 4, listOf("CH4-更新", "CH4-第二段"))
        val out = File(tmp.root, "out.epub")
        s.assemble(out, "b1", 0, 5, title = "书", author = "作者")
        assertTrue(out.length() > 0)
        ZipFile(out).use { zip ->
            val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).readBytes().toString(Charsets.UTF_8)
            assertEquals(6, Regex("<itemref idref=").findAll(opf).count())
            for (i in 0..5) {
                val html = zip.getInputStream(zip.getEntry("OEBPS/text/ch%05d.xhtml".format(i))).readBytes().toString(Charsets.UTF_8)
                assertTrue("第 $i 章应为第 ${i + 1} 章", html.contains("<h1>第${i + 1}章</h1>"))
                if (i == 4) assertTrue(html.contains("CH4-更新"))
                else assertTrue(html.contains("CH${i}-p1"))
            }
        }
    }

    @Test
    fun `只合并选中范围，不把范围外的章带进去`() {
        val s = store(size = 2)
        for (i in 0..7) put(s, "b1", i)
        val out = File(tmp.root, "range.epub")
        s.assemble(out, "b1", 2, 5, title = "书（3-6章）", author = "作者")
        ZipFile(out).use { zip ->
            val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).readBytes().toString(Charsets.UTF_8)
            assertEquals(4, Regex("<itemref idref=").findAll(opf).count())
            for (j in 0..3) {
                val html = zip.getInputStream(zip.getEntry("OEBPS/text/ch%05d.xhtml".format(j))).readBytes().toString(Charsets.UTF_8)
                assertTrue(html.contains("<h1>第${j + 3}章</h1>"))
            }
        }
    }

    @Test
    fun `损坏的组文件按空组处理，不会抛错也不会卡死`() {
        val s = store()
        val dir = File(tmp.root, "b1/groups").apply { mkdirs() }
        File(dir, "g000000.json").writeText("{ not valid json !!!")
        assertEquals(listOf(0, 1, 2, 3), s.missingChapters("b1", 0, 3))
        put(s, "b1", 1)
        assertEquals(listOf(0, 2), s.missingChapters("b1", 0, 3).take(2))
        assertTrue(s.cachedCount("b1", 0, 3) == 1)
    }

    @Test
    fun `空章节不落盘，避免把没下到的章算成已缓存`() {
        val s = store()
        try {
            s.saveChapter("b1", 0, "id", "标题", emptyList())
            fail("空章节应被拒绝")
        } catch (e: IllegalArgumentException) { /* expected */ }
        assertEquals(listOf(0), s.missingChapters("b1", 0, 0))
    }

    @Test
    fun `clear 清掉工作区`() {
        val s = store()
        put(s, "b1", 0)
        assertTrue(File(tmp.root, "b1/groups/g000000.json").exists())
        s.clear("b1")
        assertFalse(File(tmp.root, "b1").exists())
    }

    @Test
    fun `大书跨多个组也能顺序合并`() {
        val s = store(size = 20)
        for (i in 0 until 105) put(s, "big", i)
        val out = File(tmp.root, "big.epub")
        s.assemble(out, "big", 0, 104, title = "大书", author = "作者")
        ZipFile(out).use { zip ->
            assertEquals(105, zip.entries().asSequence().count { it.name.startsWith("OEBPS/text/") })
            val first = zip.getInputStream(zip.getEntry("OEBPS/text/ch00000.xhtml")).readBytes().toString(Charsets.UTF_8)
            val last = zip.getInputStream(zip.getEntry("OEBPS/text/ch00104.xhtml")).readBytes().toString(Charsets.UTF_8)
            assertTrue(first.contains("第1章")); assertTrue(last.contains("第105章"))
            // 0-104 跨 6 个组，组文件都在
            assertEquals(6, File(tmp.root, "big/groups").listFiles()!!.size)
        }
    }
}
