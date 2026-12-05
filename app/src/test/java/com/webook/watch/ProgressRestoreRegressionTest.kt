package com.webook.watch

import com.webook.watch.data.BookMerge
import com.webook.watch.data.Chapter
import com.webook.watch.data.Progress
import com.webook.watch.text.Page
import com.webook.watch.ui.restoreScrollTopLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 进度恢复 / 迁移的回归测试（纯 JVM，不直接依赖 Android API）。
 *
 * 覆盖两个真实缺陷：
 *  1. BookMerge.migrate 在章节标题归一化后变成空串时，把"同一章的续读位置"
 *     按全书相对比例重新映射到错误的章，并把段内偏移清零；
 *  2. 滚动模式续读时，精确目标行落在页中段却被折算成页首，导致每次退出重进
 *     都往后漂一页。
 *
 * 这不是臆造的边界：TXT 书里「第一章 / 第二章 …」、EPUB 里
 * 「Chapter 1 / Chapter 2 …」这类标题非常常见，normChapter 会把它们
 * 全部剥成空串（见 BookMerge.normChapter 的第 53-55 行）。
 */
class ProgressRestoreRegressionTest {

    private fun ch(title: String, vararg paras: String) = Chapter(title, paras.toList())

    /**
     * 造一批只有序号、没有名字的章节标题 —— TXT / EPUB 里最常见的写法。
     * 每段正文都带上章节号，保证 chapterPrint 各不相同（否则同一标题会
     * 让 diff/migrate 的指纹判断失真）。
     */
    private fun numberedChapters(count: Int, style: (Int) -> String): List<Chapter> =
        (1..count).map { i -> ch(style(i), "第${i}章第一段", "第${i}章第二段", "第${i}章第三段") }

    @Test
    fun migrate_chapterTitleNormalizesToEmpty_keepsSameChapterOnAppend() {
        // 旧版 100 章，标题是「第一章」「第二章」…（normChapter 会把它们剥成空串）
        val old = numberedChapters(100) { "第${it}章" }
        // 新版只是往后追加了 30 章：原有 100 章的章号和正文都没动
        val new = old + numberedChapters(30) { "第${it + 100}章" }
        // 确认这是"纯追加"（章号与正文都未变），migrate 本应直接保留原索引
        assertTrue(BookMerge.diff("某书", old, "某书", new).isPureAppend)

        // 读者停在第 90 章（索引 89）第 2 段第 5 个字
        val oldProgress = Progress(chapter = 89, page = 3, para = 2, charStart = 5, frac = 0.89f)

        val migrated = BookMerge.migrate(oldProgress, old, new)

        assertEquals(
            "纯追加不该改变原有章节的索引：仍是第 90 章（索引 89）。" +
                "实际跳到了索引 ${migrated.chapter}，相当于往后跳了 ${migrated.chapter - 89} 章",
            89, migrated.chapter
        )
        assertEquals("章节正文没变，段号必须保留", 2, migrated.para)
        assertEquals("章节正文没变，段内偏移必须保留", 5, migrated.charStart)
    }

    @Test
    fun migrate_englishChapterTitleNormalizesToEmpty_keepsSameChapterOnAppend() {
        // EPUB 里同样常见：Chapter 1 / Chapter 2 …（normChapter 也剥成空串）
        val old = numberedChapters(100) { "Chapter $it" }
        val new = old + numberedChapters(30) { "Chapter ${it + 100}" }
        assertTrue(BookMerge.diff("某书", old, "某书", new).isPureAppend)
        val oldProgress = Progress(chapter = 89, page = 3, para = 2, charStart = 5, frac = 0.89f)

        val migrated = BookMerge.migrate(oldProgress, old, new)

        assertEquals("纯追加不该改变原有章节索引", 89, migrated.chapter)
        assertEquals(2, migrated.para)
        assertEquals(5, migrated.charStart)
    }

    @Test
    fun migrate_namedChapters_happyPathStillWorks() {
        // 对照组：章节标题带名字且各不相同（normChapter 后非空），迁移本来就正确。
        // 这条测试保证上面两条失败不是因为测试写错，而是空标题这个分支特有的。
        val old = numberedChapters(100) { "第${it}章 荒野$it" }
        val new = old + numberedChapters(30) { "第${it + 100}章 荒野${it + 100}" }
        assertTrue(BookMerge.diff("某书", old, "某书", new).isPureAppend)
        val oldProgress = Progress(chapter = 89, page = 3, para = 2, charStart = 5, frac = 0.89f)

        val migrated = BookMerge.migrate(oldProgress, old, new)

        assertEquals(89, migrated.chapter)
        assertEquals(2, migrated.para)
        assertEquals(5, migrated.charStart)
    }

    @Test
    fun migrate_numberOnlyTitles_handlesFrontInsertedPrologue() {
        // 更真实的连载场景：新版在最前面插了序章，后面所有章号 +1，
        // 标题全是「第N章」，没有名字可匹配。读者原本在第 90 章第 2 段。
        val old = numberedChapters(100) { "第${it}章" }
        val prologue = listOf(ch("序章", "序章第一段", "序章第二段"))
        val new = prologue + numberedChapters(100) { "第${it}章" } +
            numberedChapters(30) { "第${101 + it}章" }
        val oldProgress = Progress(chapter = 89, page = 3, para = 2, charStart = 5, frac = 0.89f)

        val migrated = BookMerge.migrate(oldProgress, old, new)

        assertEquals("插入序章后，原第 90 章变成索引 90", 90, migrated.chapter)
        assertEquals("章节正文没变，段号必须保留", 2, migrated.para)
        assertEquals(5, migrated.charStart)
    }

    /**
     * Bug：滚动模式续读时，精确目标行落在页中段，却被折算成"页首"写回存档。
     *
     * 真实代码（ReaderScreen.kt 布局 effect）：
     *   val li = findLineFor(ls, restore.first, restore.second)   // 目标行，比如 85
     *   pageIdx = 页索引(li)                                     // 第 2 页 [60,90)
     *   val targetLine = ps.getOrNull(pageIdx)?.start ?: 0        // ← 取了页首 60
     *   lineAtTop = targetLine
     * 随后防抖上报把 lineAtTop 对应的 para/charStart 写回 progress.json。
     * 结果：用户上次停在第 85 行，重进后被记成第 60 行，再进又往后漂一页。
     */
    @Test
    fun scrollRestore_keepsExactLineWhenItIsInsidePage() {
        val pages = (0..5).map { Page(it * 30, (it + 1) * 30) }
        val exactLine = 85   // 续读目标：第 3 页 [90,120) 之前的 [60,90) 页中段
        // 注意 85 属于第 2 页 [60,90)，pageIdx=2
        val pageIdx = 2
        val top = restoreScrollTopLine(pageIdx, pages, exactLine)
        assertEquals("续读应停在精确目标行 85，而不是页首 60", 85, top)
    }

    @Test
    fun scrollRestore_fallsBackToPageStartWithoutExactLine() {
        val pages = (0..5).map { Page(it * 30, (it + 1) * 30) }
        // 没有精确目标（如跳页/翻页恢复）：仍退回页首，行为不变
        assertEquals(60, restoreScrollTopLine(2, pages, null))
    }

    @Test
    fun scrollRestore_ignoresExactLineOutsidePage() {
        val pages = (0..5).map { Page(it * 30, (it + 1) * 30) }
        // 目标行不在该页范围内（脏数据）：退回页首，不越界
        assertEquals(60, restoreScrollTopLine(2, pages, 200))
    }

    @Test
    fun migrate_confirmsRootCause_normChapterStripsNumberOnlyTitles() {
        // 把根因钉死：这些标题确实会被剥成空串，所以 migrate 里
        // `normChapter(it.title) == oldKey && oldKey.isNotEmpty()` 永远不成立，
        // 只能走"按相对位置映射 + para/charStart 归零"的错误分支。
        assertEquals("第1章 normChapter 结果", "", BookMerge.normChapter("第1章"))
        assertEquals("Chapter 1 normChapter 结果", "", BookMerge.normChapter("Chapter 1"))
        assertEquals("", BookMerge.normChapter("12."))
        assertTrue(BookMerge.normChapter("第九十章 荒野").isNotEmpty())
    }
}
