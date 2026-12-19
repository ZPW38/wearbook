package com.webook.watch.fanqie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 下载历史（断点记录）与搜索响应解析的单测。 */
class FanqieHistoryStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun store() = FanqieHistoryStore(File(tmp.root, "history.json"))

    private fun rec(id: String, title: String, state: String = "failed", downloaded: Int = 3, at: Long = 1000L) =
        FanqieHistoryStore.Record(
            bookId = id, title = title, author = "作者", totalChapters = 500,
            from = 0, to = 19, downloaded = downloaded, state = state, updatedAt = at
        )

    @Test
    fun `记录可以增删查，按 bookId 覆盖`() {
        val s = store()
        s.upsert(rec("b1", "剑种", "failed", 3))
        s.upsert(rec("b2", "天渊", "done", 20))
        assertEquals(2, s.list().size)
        // 同一本再写一次：覆盖，不重复
        s.upsert(rec("b1", "剑种", "downloading", 8))
        val all = s.list()
        assertEquals(2, all.size)
        val b1 = all.first { it.bookId == "b1" }
        assertEquals(8, b1.downloaded)
        assertEquals("downloading", b1.state)
        s.remove("b1")
        assertEquals(listOf("b2"), s.list().map { it.bookId })
    }

    @Test
    fun `按修改时间倒序，最近的排前面`() {
        val s = store()
        s.upsert(rec("old", "旧书", at = 1000L))
        s.upsert(rec("new", "新书", at = 5000L))
        s.upsert(rec("mid", "中书", at = 3000L))
        assertEquals(listOf("new", "mid", "old"), s.list().map { it.bookId })
    }

    @Test
    fun `文件不存在或损坏时返回空列表，不抛错`() {
        assertEquals(emptyList<FanqieHistoryStore.Record>(), store().list())
        File(tmp.root, "history.json").writeText("{broken")
        assertEquals(emptyList<FanqieHistoryStore.Record>(), store().list())
    }

    @Test
    fun `按书架书名找来源：书名归一化后相同（带范围后缀也对得上）`() {
        val s = store()
        s.upsert(rec("b1", "剑种", "done"))
        s.upsert(rec("b2", "天渊", "failed"))
        assertNotNull(s.findForLibraryTitle("剑种"))
        assertEquals("b1", s.findForLibraryTitle("剑种（第1-50章）")?.bookId)
        assertEquals("b1", s.findForLibraryTitle("《剑种》全本")?.bookId)
        assertNull(s.findForLibraryTitle("完全无关的书"))
        assertNull(s.findForLibraryTitle(""))
    }

    @Test
    fun `done 标记与范围章数`() {
        val r = rec("b1", "剑种", "done", 20)
        assertTrue(r.done)
        assertEquals(20, r.to - r.from + 1)
    }

    /* ---------------- 搜索响应解析 ---------------- */

    private val searchJson = """
    {"search_tabs":[
      {"title":"书籍","data":[
        {"book_data":[
          {"book_id":"111","book_name":"剑种","author":"许、青","serial_count":502,"word_number":789866,"abstract":"a"},
          {"book_id":"222","book_name":"天渊","author":"沐潇三生","serial_count":3152,"word_number":100,"abstract":"b"},
          {"book_id":"333","book_name":"未上架书","author":"某","abstract":"c"}
        ]},
        {"book_data":[
          {"book_id":"111","book_name":"剑种","author":"许、青","serial_count":502,"word_number":789866}
        ]}
      ]},
      {"title":"作者","data":[]}
    ]}
    """.trimIndent()

    @Test
    fun `搜索结果解析章数，不用会永远为 0 的字段`() {
        val books = FanqieClient.parseSearchBooks(searchJson)
        // 去重后 3 本；111 只出现一次
        assertEquals(listOf("111", "222", "333"), books.map { it.bookId })
        assertEquals(502, books[0].chapterCount)
        assertEquals(3152, books[1].chapterCount)
        assertEquals(0, books[2].chapterCount)          // 接口没给就 0，界面显示「章数以目录为准」
        assertEquals("剑种", books[0].name)
        assertEquals("许、青", books[0].author)
    }

    @Test
    fun `没有 search_tabs 时返回空列表`() {
        assertTrue(FanqieClient.parseSearchBooks("""{"code":0,"message":"ok"}""").isEmpty())
    }
}
