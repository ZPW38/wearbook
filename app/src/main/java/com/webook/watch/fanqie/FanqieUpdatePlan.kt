package com.webook.watch.fanqie

import com.webook.watch.data.BookMerge
import com.webook.watch.data.Chapter

/**
 * 在线更新计划（纯函数，可单测）。
 *
 * 背景：书架里已有一本番茄下载的书（N 章正文都在本地 LibraryStore 里）。
 * 在线更新时拿到最新的目录（M 章），先判断旧章能不能直接复用：
 *
 *   - [Kind.LATEST]       旧章正好是完整目录（M == N 且标题对得上）→ 不用下载任何章
 *   - [Kind.INCREMENTAL]  旧章是新目录的**前缀**（N < M，标题逐章对得上）→ 只下第 N+1..M 章
 *   - [Kind.FULL]         对不上（改版 / 章名全变 / 旧书为空 / 目录比书架还短）→ 走旧的整本更新流程
 *
 * 「对得上」用 [BookMerge.normChapter] 比较（去掉「第12章」这类序号前缀，忽略空白、大小写），
 * 这样旧库里的「第1章 xxx」和新目录的「第001章 xxx」也能认出是同一章。
 */
object FanqieUpdatePlan {

    enum class Kind { LATEST, INCREMENTAL, FULL }

    /** @param from 增量更新时第一个要下载的目录下标（0 起，含）；FULL 时无意义 */
    data class Plan(val kind: Kind, val oldCount: Int, val newCount: Int, val from: Int) {
        val latest: Boolean get() = kind == Kind.LATEST
        val incremental: Boolean get() = kind == Kind.INCREMENTAL
        val toDownload: Int get() = (newCount - oldCount).coerceAtLeast(0)
    }

    fun plan(oldChapters: List<Chapter>, dirTitles: List<String>): Plan {
        val oldN = oldChapters.size
        val newN = dirTitles.size
        if (oldN == 0) return Plan(Kind.FULL, oldN, newN, 0)
        if (oldN > newN) return Plan(Kind.FULL, oldN, newN, 0)
        val aligned = (0 until oldN).all { i ->
            sameTitle(oldChapters[i].title, dirTitles[i])
        }
        if (!aligned) return Plan(Kind.FULL, oldN, newN, 0)
        return if (oldN == newN) Plan(Kind.LATEST, oldN, newN, oldN)
        else Plan(Kind.INCREMENTAL, oldN, newN, oldN)
    }

    /**
     * 两章标题是否算同一章：
     * 归一化后相同 → 是；归一化都为空（只有「第X章」没有名字）时，原始标题（trim 后）相同也算。
     */
    fun sameTitle(oldTitle: String, newTitle: String): Boolean {
        val a = BookMerge.normChapter(oldTitle)
        val b = BookMerge.normChapter(newTitle)
        if (a.isNotEmpty() || b.isNotEmpty()) return a == b
        return oldTitle.trim().equals(newTitle.trim(), ignoreCase = true)
    }
}
