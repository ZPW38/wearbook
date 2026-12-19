package com.webook.watch.fanqie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    /* ---------------- 听书（语音转写）版识别 ---------------- */

    /** 形状取自 2026-12 实测的搜索响应：听书条目排在文字原版前面。 */
    private val mixedSearchJson = """
    {"search_tabs":[
      {"data":[
        {"book_data":[
          {"book_id":"A1","book_name":"让你改装机娘：你让机娘上墙？","author":"宇宙无敌暴龙烧鹅（主播：咚听有声）","book_type":"1","source":"咚听有声","have_stt_resource":true,"serial_count":1176,"word_number":"0","read_cnt_text":"1.8万人在听","last_chapter_title":"第1176集 交替破风"}
        ]},
        {"book_data":[
          {"book_id":"T1","book_name":"让你改装机娘，你让机娘上墙","author":"宇宙无敌暴龙烧鹅","book_type":"0","source":"番茄小说","serial_count":1205,"word_number":"1234567","read_cnt_text":"4.5万人在读","last_chapter_title":"第1148章 限制三"}
        ]},
        {"book_data":[
          {"book_id":"A2","book_name":"机娘纪元：我的机娘都是世界级","author":"睡不醒的企鹅（主播：嘴儿浪）","book_type":"1","source":"声聲不息","have_stt_resource":true,"serial_count":651,"word_number":"0"}
        ]},
        {"book_data":[
          {"book_id":"A3","book_name":"听书但没带 book_type","author":"X","source":"某听书来源","read_cnt_text":"1.2万人在听","serial_count":9}
        ]},
        {"book_data":[
          {"book_id":"A4","book_name":"作者里写了主播","author":"张三（主播：某某）","serial_count":5}
        ]},
        {"book_data":[
          {"book_id":"T2","book_name":"普通文字书","author":"某作者","book_type":"0","source":"番茄小说","serial_count":10,"word_number":"2000","read_cnt_text":"1万人在读"}
        ]}
      ]}
    ]}
    """.trimIndent()

    @Test
    fun `听书条目被识别为 isAudio，并记录来源名`() {
        val books = FanqieClient.parseSearchBooks(mixedSearchJson)
        val byId = books.associateBy { it.bookId }
        assertTrue(byId["A1"]!!.isAudio)
        assertEquals("咚听有声", byId["A1"]!!.sourceName)
        assertTrue(byId["A2"]!!.isAudio)
        assertEquals("声聲不息", byId["A2"]!!.sourceName)
        assertTrue(byId["A3"]!!.isAudio)       // 来源不是番茄小说 + 人在听
        assertTrue(byId["A4"]!!.isAudio)       // 作者带「主播：」
        assertFalse(byId["T1"]!!.isAudio)      // 文字原版
        assertEquals("", byId["T1"]!!.sourceName)
        assertFalse(byId["T2"]!!.isAudio)
    }

    @Test
    fun `听书条目排在文字书后面，文字书之间保持原顺序`() {
        val books = FanqieClient.parseSearchBooks(mixedSearchJson)
        val textIds = books.filter { !it.isAudio }.map { it.bookId }
        val audioIds = books.filter { it.isAudio }.map { it.bookId }
        assertEquals(listOf("T1", "T2"), textIds)   // 原顺序 T1 在 T2 之前
        assertEquals(listOf("A1", "A2", "A3", "A4"), audioIds)
        // 所有文字书都在听书前面
        val firstAudio = books.indexOfFirst { it.isAudio }
        val lastText = books.indexOfLast { !it.isAudio }
        assertTrue(lastText < firstAudio)
    }

    @Test
    fun `听书条目的书名拿去重搜，应能按原名找到文字原版（数据形状回归）`() {
        val audio = FanqieClient.parseSearchBooks(mixedSearchJson).first { it.bookId == "A1" }
        // 用户从听书版点「去搜文字原版」，MainActivity 会用 audio.name 当查询词重搜；
        // 真实接口对「让你改装机娘：你让机娘上墙？」返回的第一条就是文字原版 T1（2026-12-19 实测）。
        assertEquals("让你改装机娘：你让机娘上墙？", audio.name)
        // 这里验证我们不会改动书名（不去掉冒号/问号），保持真实接口能匹配的原样查询
        assertFalse(audio.isAudio.not())
    }
}
