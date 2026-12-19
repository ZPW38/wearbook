package com.webook.watch.fanqie

import com.webook.watch.data.BookMerge
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 番茄下载记录（下载历史 / 断点信息）。
 *
 * 存的内容很克制：只记「下载过哪本、哪一段、下了多少、最后状态、什么时候」，
 * 不记正文（正文在书架与分组工作区里）、不记密钥。
 *
 * 两个用途：
 *   1. 在线搜书页的「下载记录」：看哪本下到一半、哪本失败，点进去接着补；
 *   2. 书架长按「在线更新」：靠记录里的番茄 bookId 找回同一本书的最新目录。
 */
class FanqieHistoryStore(private val file: File) {

    data class Record(
        val bookId: String,
        val title: String,
        val author: String,
        /** 整本目录的章数 */
        val totalChapters: Int,
        /** 已选范围（0 起、含两端） */
        val from: Int,
        val to: Int,
        /** 已落盘的章数 */
        val downloaded: Int,
        /** downloading / failed / done */
        val state: String,
        val message: String = "",
        val updatedAt: Long = System.currentTimeMillis(),
        /** 来源是番茄「听书（语音转写）」版（正文同音错字多）——用于在历史/在线更新时继续提醒 */
        val isAudio: Boolean = false
    ) {
        val done: Boolean get() = state == "done"
    }

    fun list(): List<Record> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                runCatching {
                    Record(
                        bookId = o.getString("bookId"),
                        title = o.optString("title"),
                        author = o.optString("author"),
                        totalChapters = o.optInt("total", 0),
                        from = o.optInt("from", 0),
                        to = o.optInt("to", 0),
                        downloaded = o.optInt("downloaded", 0),
                        state = o.optString("state", "failed"),
                        message = o.optString("message"),
                        updatedAt = o.optLong("updatedAt", 0L),
                        isAudio = o.optBoolean("isAudio", false)
                    )
                }.getOrNull()
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    /** 按 bookId 覆盖写入（一本书只保留一条记录）。 */
    fun upsert(r: Record) {
        val all = list().filter { it.bookId != r.bookId } + r
        write(all)
    }

    fun remove(bookId: String) {
        write(list().filter { it.bookId != bookId })
    }

    /**
     * 按书架上的书名找下载来源：书名归一化后相同即视为同一本
     * （「剑种（第1-50章）」与「剑种」归一化后都是「剑种」）。
     */
    fun findForLibraryTitle(title: String): Record? {
        val key = BookMerge.normTitle(title)
        if (key.isEmpty()) return null
        return list().firstOrNull { BookMerge.normTitle(it.title) == key }
    }

    private fun write(all: List<Record>) {
        val arr = JSONArray()
        all.sortedByDescending { it.updatedAt }.forEach { r ->
            arr.put(JSONObject().apply {
                put("bookId", r.bookId); put("title", r.title); put("author", r.author)
                put("total", r.totalChapters); put("from", r.from); put("to", r.to)
                put("downloaded", r.downloaded); put("state", r.state)
                put("message", r.message); put("updatedAt", r.updatedAt)
                if (r.isAudio) put("isAudio", true)
            })
        }
        val target = file
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(target)) {
            target.writeText(arr.toString())
            tmp.delete()
        }
    }
}
