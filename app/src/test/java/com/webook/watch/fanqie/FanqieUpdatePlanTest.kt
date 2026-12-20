package com.webook.watch.fanqie

import com.webook.watch.data.BookMerge
import com.webook.watch.data.Chapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 「在线更新只补新章」的纯 JVM 单测：
 *   - 旧章是新目录前缀 → INCREMENTAL（from=旧章数，只下新增的）
 *   - 章数相同且标题对得上 → LATEST（零下载）
 *   - 对不上 / 目录更短 / 旧书为空 → FULL（退回整本更新）
 *   - 书名 → 搜索词（去掉区间后缀）
 */
class FanqieUpdatePlanTest {

    private fun ch(title: String) = Chapter(title, listOf("正文"))

    private fun titles(n: Int, start: Int = 1) = (start until start + n).map { "第${it}章 标题${it}" }

    @Test
    fun `旧章是新目录前缀时走增量，只下新增的章`() {
        val old = titles(3).map { ch(it) }
        val dir = titles(6)
        val p = FanqieUpdatePlan.plan(old, dir)
        assertEquals(FanqieUpdatePlan.Kind.INCREMENTAL, p.kind)
        assertEquals(3, p.oldCount)
        assertEquals(6, p.newCount)
        assertEquals(3, p.from)        // 只下下标 3..5（第4-6章）
        assertEquals(3, p.toDownload)
        assertTrue(p.incremental)
        assertFalse(p.latest)
    }

    @Test
    fun `章数相同且标题对得上是最新，零下载`() {
        val old = titles(5).map { ch(it) }
        val p = FanqieUpdatePlan.plan(old, titles(5))
        assertEquals(FanqieUpdatePlan.Kind.LATEST, p.kind)
        assertEquals(0, p.toDownload)
        assertTrue(p.latest)
        assertFalse(p.incremental)
    }

    @Test
    fun `章节编号写法不同（第1章 vs 第001章）也能对上是同一章`() {
        val old = listOf(ch("第1章 开始"), ch("第2章  继续"), ch("第3章 结束"))
        val dir = listOf("第001章 开始", "第002章 继续", "第003章 结束", "第004章 新章")
        val p = FanqieUpdatePlan.plan(old, dir)
        assertEquals(FanqieUpdatePlan.Kind.INCREMENTAL, p.kind)
        assertEquals(3, p.from)
        assertEquals(1, p.toDownload)
    }

    @Test
    fun `只有序号没有名字的章节按原始标题比`() {
        val old = listOf(ch("第1章"), ch("第2章"))
        val dir = listOf("第1章", "第2章", "第3章")
        val p = FanqieUpdatePlan.plan(old, dir)
        assertEquals(FanqieUpdatePlan.Kind.INCREMENTAL, p.kind)
        assertEquals(2, p.from)
        assertEquals(1, p.toDownload)
    }

    @Test
    fun `中间有一章标题对不上就不算前缀，退回整本更新`() {
        val old = titles(3).map { ch(it) }
        val dir = titles(5).toMutableList()
        dir[1] = "第2章 作者把标题改了"
        val p = FanqieUpdatePlan.plan(old, dir)
        assertEquals(FanqieUpdatePlan.Kind.FULL, p.kind)
        assertEquals(0, p.from)
    }

    @Test
    fun `新目录比书架短或旧书为空时不增量`() {
        val old = titles(5).map { ch(it) }
        assertEquals(FanqieUpdatePlan.Kind.FULL, FanqieUpdatePlan.plan(old, titles(3)).kind)
        assertEquals(FanqieUpdatePlan.Kind.FULL, FanqieUpdatePlan.plan(emptyList(), titles(3)).kind)
    }

    @Test
    fun `新目录多出的是中间插章时（旧章只匹配到一半）不误判为前缀`() {
        val old = listOf(ch("第1章 开始"), ch("第2章 继续"))
        // 新目录在第一章前面插了一章「序章」
        val dir = listOf("序章 关于本书", "第1章 开始", "第2章 继续", "第3章 新章")
        val p = FanqieUpdatePlan.plan(old, dir)
        assertEquals(FanqieUpdatePlan.Kind.FULL, p.kind)
    }

    /* ---------------- 书名 → 搜索词 ---------------- */

    @Test
    fun `搜同名书会去掉区间后缀`() {
        assertEquals("一剑一酒一乾坤", BookMerge.searchTitle("一剑一酒一乾坤（第1-50章）"))
        assertEquals("一剑一酒一乾坤", BookMerge.searchTitle("一剑一酒一乾坤（第101-200章）"))
        assertEquals("推理囚笼：嵌套在剧本中的真相", BookMerge.searchTitle("推理囚笼：嵌套在剧本中的真相"))
        assertEquals("让你改装机娘，你让机娘上墙", BookMerge.searchTitle("让你改装机娘，你让机娘上墙"))
        assertEquals("剑种", BookMerge.searchTitle("《剑种》"))
    }

    @Test
    fun `搜同名书的搜索词保留标点与大小写，只动区间后缀`() {
        assertEquals("My Book: Part 1", BookMerge.searchTitle("My Book: Part 1"))
        assertEquals("My Book", BookMerge.searchTitle("My Book（第1-20章）"))
    }

    /* ---------------- FanqieWorkStore.chapter（增量合并取新章） ---------------- */

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `落盘的章能按绝对章号取回，缺的返回 null`() {
        val s = FanqieWorkStore(tmp.root, groupSize = 4)
        s.saveChapter("b1", 5, "item-5", "第6章", listOf("正文A", "正文B"))
        val p = s.chapter("b1", 5)
        assertEquals("第6章", p?.title)
        assertEquals(listOf("正文A", "正文B"), p?.paragraphs)
        assertEquals(null, s.chapter("b1", 4))
        assertEquals(null, s.chapter("b1", 6))
    }
}
