package com.webook.watch.fanqie

import com.webook.watch.data.Chapter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 下载工作区：按「章组」落盘，最后按顺序合并成一本 EPUB。
 *
 * 为什么要分组存盘，而不是边下边往内存里堆：
 *   - 番茄一本几千章，全攒在内存里手表堆（96MB）扛不住
 *   - 下到一半退出/被杀/被限流，内存里的东西全没了；落盘的已完成章组还在
 *   - 重试时只补缺失的章，不会从第 1 章重新下
 *
 * 文件布局（都在应用内部存储）：
 *   fanqie/work/<bookId>/groups/g000000.json   第 0 组（全局第 0..groupSize-1 章）
 *   fanqie/work/<bookId>/groups/g000020.json   第 1 组（全局第 20..39 章）
 * 章组按「全局章号 / groupSize」对齐：同一个位置无论从哪个范围下载，
 * 都落在同一个文件里，换范围也能复用已下好的章。
 *
 * 每一组是原子写的 JSON；章组内保存绝对章号，读取/合并时按章号排序，
 * 不依赖 JSON 里数组的顺序。只有全部选中的章都下齐，[assemble] 才会出 EPUB，
 * 避免静默缺章生成一本文不对版的「残本」。
 */
class FanqieWorkStore(
    private val root: File,
    val groupSize: Int = DEFAULT_GROUP_SIZE
) {
    init {
        require(groupSize > 0) { "groupSize 必须大于 0" }
    }

    /** 一组里已经下好的一章。index 是全书里的绝对章号（0 起）。 */
    data class Part(
        val index: Int,
        val itemId: String,
        val title: String,
        val paragraphs: List<String>
    )

    private fun bookDir(bookId: String): File {
        val safe = bookId.replace(Regex("[^0-9A-Za-z_-]"), "_").ifBlank { "_" }
        return File(root, safe)
    }

    fun groupStartFor(index: Int): Int {
        require(index >= 0) { "章号不能为负：$index" }
        return (index / groupSize) * groupSize
    }

    private fun groupFile(bookId: String, groupStart: Int): File =
        File(File(bookDir(bookId), "groups").apply { mkdirs() }, "g%06d.json".format(groupStart))

    /**
     * 读一组。不存在/损坏都当空组处理（重新下载即可），不让坏缓存把下载卡死。
     * 只接受落在该组全局范围内的章号。
     */
    fun loadGroup(bookId: String, groupStart: Int): Map<Int, Part> {
        val f = groupFile(bookId, groupStart)
        if (!f.isFile) return emptyMap()
        return runCatching {
            val arr = JSONObject(f.readText()).optJSONArray("entries") ?: JSONArray()
            val out = LinkedHashMap<Int, Part>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val idx = o.optInt("i", -1)
                if (idx < groupStart || idx >= groupStart + groupSize) continue
                val p = o.optJSONArray("p") ?: continue
                val paras = (0 until p.length()).map { p.optString(it) }.filter { it.isNotEmpty() }
                if (paras.isEmpty()) continue
                out[idx] = Part(
                    index = idx,
                    itemId = o.optString("itemId"),
                    title = o.optString("title"),
                    paragraphs = paras
                )
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun writeGroup(bookId: String, groupStart: Int, entries: Map<Int, Part>) {
        val arr = JSONArray()
        entries.values.sortedBy { it.index }.forEach { part ->
            val o = JSONObject()
            o.put("i", part.index)
            o.put("itemId", part.itemId)
            o.put("title", part.title)
            o.put("p", JSONArray().apply { part.paragraphs.forEach { put(it) } })
            arr.put(o)
        }
        val json = JSONObject().apply {
            put("bookId", bookId)
            put("start", groupStart)
            put("entries", arr)
        }.toString()
        val target = groupFile(bookId, groupStart)
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(json)
        // rename 在 Linux/Android 上原子覆盖；Windows 单测环境不支持覆盖已存在文件时退回普通写
        if (!tmp.renameTo(target)) {
            target.writeText(json)
            tmp.delete()
        }
    }

    /** 保存一章到它所属的章组（同组里已有的其它章会保留）。 */
    fun saveChapter(
        bookId: String, index: Int, itemId: String, title: String, paragraphs: List<String>
    ) {
        require(index >= 0) { "章号不能为负：$index" }
        require(paragraphs.isNotEmpty()) { "空章节不能存：$index" }
        val start = groupStartFor(index)
        val entries = loadGroup(bookId, start).toMutableMap()
        entries[index] = Part(index, itemId, title, paragraphs)
        writeGroup(bookId, start, entries)
    }

    /** 读某一章落盘的内容；还没有或没有正文时返回 null。 */
    fun chapter(bookId: String, index: Int): Part? {
        require(index >= 0) { "章号不能为负：$index" }
        val p = loadGroup(bookId, groupStartFor(index))[index] ?: return null
        return if (p.paragraphs.isEmpty()) null else p
    }

    /**
     * 返回 [from]..[to]（含）里还没下好的绝对章号，升序。
     * 只有「有内容」的章才算已下好。
     */
    fun missingChapters(bookId: String, from: Int, to: Int): List<Int> {
        require(from >= 0 && to >= from) { "范围不合法：$from..$to" }
        val missing = ArrayList<Int>()
        var start = groupStartFor(from)
        while (start <= to) {
            val entries = loadGroup(bookId, start)
            val lo = maxOf(from, start)
            val hi = minOf(to, start + groupSize - 1)
            for (i in lo..hi) {
                val part = entries[i]
                if (part == null || part.paragraphs.isEmpty()) missing.add(i)
            }
            start += groupSize
        }
        return missing
    }

    /** 已下好的章数（用来在开始前显示「已有 x 章」）。 */
    fun cachedCount(bookId: String, from: Int, to: Int): Int =
        (to - from + 1) - missingChapters(bookId, from, to).size

    /**
     * 把 [from]..[to] 的全部章组按顺序写进 [out]（一本 EPUB）。
     *
     * 注意：
     *   - 先校验序号连续齐全，缺任何一章都抛错，不生成残本
     *   - 逐个章组读入，一次只在内存里放一组，不会把几千章全摊开
     *   - 写出的 EPUB 可由现有的 EpubBuilder / BookParser 读取
     */
    fun assemble(out: File, bookId: String, from: Int, to: Int, title: String, author: String) {
        require(from >= 0 && to >= from) { "范围不合法：$from..$to" }
        val missing = missingChapters(bookId, from, to)
        if (missing.isNotEmpty()) {
            throw IllegalStateException("还缺 ${missing.size} 章（第 ${missing.take(3).joinToString("、") { (it + 1).toString() }}${if (missing.size > 3) " 等" else ""} 章），暂不能合并")
        }
        val count = to - from + 1
        var cachedStart = -1
        var cached: Map<Int, Part> = emptyMap()
        EpubBuilder.write(
            out = out,
            title = title,
            author = author,
            chapterCount = count,
            chapterAt = { local ->
                val abs = from + local
                val gs = groupStartFor(abs)
                if (gs != cachedStart) {
                    cachedStart = gs
                    cached = loadGroup(bookId, gs)
                }
                val part = cached[abs] ?: throw IllegalStateException("缺少第 ${abs + 1} 章，暂不能合并")
                Chapter(part.title, part.paragraphs)
            }
        )
    }

    /** 下载并成功导入后清掉工作区，释放内部存储。 */
    fun clear(bookId: String) {
        bookDir(bookId).deleteRecursively()
    }

    companion object {
        const val DEFAULT_GROUP_SIZE = 25
    }
}
