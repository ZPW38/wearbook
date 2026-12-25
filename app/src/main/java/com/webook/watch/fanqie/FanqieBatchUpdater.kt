package com.webook.watch.fanqie

/**
 * 书架批量在线更新：目标匹配 + 进度/结果模型（纯逻辑；真正的编排在 MainActivity，
 * 因为它要复用私有的 updateFanqieIncremental / fetchFanqieToWork）。
 *
 * 「只补新章」：对每个目标书拉最新目录 → FanqieUpdatePlan.plan(旧章, 新目录标题)：
 *   - INCREMENTAL → 走 updateFanqieIncremental（只下新章，保留 bookId 与进度）
 *   - LATEST      → 记一笔「已是最新」，不发正文章请求
 *   - FULL        → 目录和书架里的对不上（改版/变短/改名）；批量只补新章，**跳过**并提示用长按菜单的「重新下载整本」
 *
 * 出错继续：某一本目录拉不到 / 中途失败只记 FAILED，继续下一本；已下好的章组仍留在工作区，下次只补缺。
 *
 * 节奏：章组间的 2.5 秒 + 抖动由 fetchFanqieToWork 负责；本文件给的是**书与书之间**的额外间隔
 * （上一本最后一组请求完，下一本马上拉目录也算连续请求）。
 */
object FanqieBatchUpdater {

    /** 两本书之间的冷却（含目录请求），避免一本接一本触发限流。 */
    const val BOOK_GAP_MS = 2_500L

    /** 自动检查新章：两次检查的最小间隔（启动 / 回书架时判断，节流）。 */
    const val AUTO_CHECK_MIN_INTERVAL_MS = 30L * 60L * 1000L

    /** 自动检查新章：每次最多顺带检查几本书（「轻量」上限，其余留到下次或手动批量更新）。 */
    const val AUTO_CHECK_MAX_BOOKS = 12

    /** 自动检查新章：相邻两本书目录请求之间的间隔。 */
    const val AUTO_CHECK_BOOK_GAP_MS = 1_500L

    data class Target(val meta: com.webook.watch.data.BookMeta, val record: FanqieHistoryStore.Record)

    /**
     * 正在批量更新时的进度（书架上的浮条读它）。
     * @param bookIndex 当前第几本（1 起）
     * @param bookTotal 本次一共几本
     * @param title 当前书名
     * @param detail 当前细状态（检查目录 / 第几组 / 正在合并…）
     * @param bookFraction 当前这本书的章节进度 0..1
     */
    data class Progress(
        val bookIndex: Int,
        val bookTotal: Int,
        val title: String,
        val detail: String = "",
        val bookFraction: Float = 0f
    ) {
        /** 总体进度（含已完成的整本），0..1。 */
        val fraction: Float
            get() {
                if (bookTotal <= 0) return 0f
                val done = (bookIndex - 1).coerceAtLeast(0).coerceAtMost(bookTotal)
                return ((done + bookFraction.coerceIn(0f, 1f)) / bookTotal).coerceIn(0f, 1f)
            }
    }

    enum class Status { UPDATED, LATEST, SKIPPED, FAILED, CANCELLED }

    data class BookOutcome(
        val title: String,
        val status: Status,
        val added: Int = 0,
        val total: Int = 0,
        val message: String = ""
    )

    data class Summary(
        val outcomes: List<BookOutcome>,
        val cancelled: Boolean = false
    ) {
        val updated: Int get() = outcomes.count { it.status == Status.UPDATED }
        val latest: Int get() = outcomes.count { it.status == Status.LATEST }
        val skipped: Int get() = outcomes.count { it.status == Status.SKIPPED }
        val failed: Int get() = outcomes.count { it.status == Status.FAILED }
        val addedChapters: Int get() = outcomes.filter { it.status == Status.UPDATED }.sumOf { it.added }
        val finished: Int get() = updated + latest + skipped + failed

        fun message(): String {
            val parts = ArrayList<String>()
            if (updated > 0) {
                parts.add(if (addedChapters > 0) "更新 $updated 本（新增 $addedChapters 章）" else "更新 $updated 本")
            }
            if (latest > 0) parts.add("$latest 本已是最新")
            if (skipped > 0) parts.add("跳过 $skipped 本")
            if (failed > 0) parts.add("失败 $failed 本")
            if (parts.isEmpty()) return if (cancelled) "已停止批量更新" else "没有需要更新的书"
            val body = parts.joinToString("，")
            return if (cancelled) "批量更新已停止（已完成：$body）" else "批量更新完成：$body"
        }
    }

    /**
     * 给书架上每一本有番茄下载记录的书配一条目标。
     *
     * - 匹配规则与单本「在线更新」一致：书名经 [com.webook.watch.data.BookMerge.normTitle] 归一化后相同。
     * - 同一本书（同一个书架 id）最多一条目标；同一份记录只配给书架上的第一本同名书
     *   （「两本都留」时的旧副本不会重复下载，避免白耗流量；要重下旧副本可长按它选「重新下载整本」）。
     * - 保留书架顺序（books 的顺序），进度/汇总顺序稳定。
     */
    fun findTargets(
        books: List<com.webook.watch.data.BookMeta>,
        records: List<FanqieHistoryStore.Record>
    ): List<Target> {
        if (books.isEmpty() || records.isEmpty()) return emptyList()
        // 每本书记录按最近更新时间优先；同书名只取最近一条
        val latestByTitle = LinkedHashMap<String, FanqieHistoryStore.Record>()
        records.sortedByDescending { it.updatedAt }.forEach { r ->
            val k = com.webook.watch.data.BookMerge.normTitle(r.title)
            if (k.isNotEmpty() && !latestByTitle.containsKey(k)) latestByTitle[k] = r
        }
        val usedRecordIds = HashSet<String>()
        val out = ArrayList<Target>()
        for (b in books) {
            val k = com.webook.watch.data.BookMerge.normTitle(b.title)
            if (k.isEmpty()) continue
            val r = latestByTitle[k] ?: continue
            if (!usedRecordIds.add(r.bookId)) continue
            out.add(Target(b, r))
        }
        return out
    }

    fun summarize(outcomes: List<BookOutcome>, cancelled: Boolean = false): Summary = Summary(outcomes.toList(), cancelled)
}
