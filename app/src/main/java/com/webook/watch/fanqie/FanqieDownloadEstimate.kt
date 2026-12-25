package com.webook.watch.fanqie

/**
 * 下载耗时预估（纯计算，可单测）。
 *
 * 依据的是 [MainActivity][com.webook.watch.FanqieClient] 实际下载循环的行为：
 *   - 每组最多 `groupSize` 章（= 设置里的「每组下载章数」20 / 25 / 30，默认 25），一个落盘组 = 一次 batch_full 请求；
 *   - 一次请求按约 0.8 秒估（网络 + 解密 + 落盘）；
 *   - 每两组之间等 2.5 秒 + 0~300ms 随机抖动（只在还有下一组、且本轮没被限流打断时才等）；
 *   - 某组拿不满（被限流）会结束本轮，等 15 秒后整轮补漏，最多 1 次首轮 + 3 次重试。
 *
 * 所以给出三个数：
 *   - [Estimate.typicalMs]：不触发限流重试的 typical 用时（含抖动期望）；
 *   - [Estimate.expectedMs]：typical + 一次 15 秒重试等待的余量（界面上「预计约 …」用这个，略保守）；
 *   - [Estimate.worstMs]：首轮 + 3 次重试全部用满的最坏情况（仅作上限参考，不是承诺）。
 *
 * 组边界与 [FanqieWorkStore] 对齐：从 `groupStartFor(from)` 起按 groupSize 切，不按「所选章数」重新切。
 */
object FanqieDownloadEstimate {

    const val DEFAULT_GROUP_SIZE = FanqieWorkStore.DEFAULT_GROUP_SIZE
    /** 单次 batch_full 大致耗时（秒级网络 + 解密 + 落盘的经验值）。 */
    const val REQUEST_MS = 800L
    /** 两次请求之间的固定间隔（与 MainActivity.fetchFanqieToWork 一致）。 */
    const val GROUP_GAP_MS = 2_500L
    /** 组间隔抖动上限（0~300ms 随机）。 */
    const val JITTER_MAX_MS = 300L
    /** 限流后每轮补漏前的等待（与 MainActivity.fetchFanqieToWork 一致）。 */
    const val RETRY_WAIT_MS = 15_000L
    /** 1 次首轮 + 3 次重试。 */
    const val MAX_ROUNDS = 4

    data class Estimate(
        val chapters: Int,
        val groups: Int,
        val groupSize: Int,
        val typicalMs: Long,
        val expectedMs: Long,
        val worstMs: Long
    ) {
        /** 供 toast / 状态文案用的一句话（不含最坏情况，避免太长）。 */
        val summary: String
            get() = if (chapters <= 0 || groups <= 0) "没有可下载的章节"
            else "$chapters 章 / $groups 组，预计${FanqieDownloadEstimate.humanDuration(expectedMs)}"

        /** 较完整的说明：含最坏情况。 */
        val detail: String
            get() = if (chapters <= 0 || groups <= 0) "没有可下载的章节"
            else "$summary；若反复被限流最慢${FanqieDownloadEstimate.humanDuration(worstMs)}"

        val worstNote: String
            get() = if (chapters <= 0 || groups <= 0) ""
            else "若反复被限流最慢${FanqieDownloadEstimate.humanDuration(worstMs)}"
    }

    private fun sanitizeGroupSize(groupSize: Int): Int =
        if (groupSize <= 0) DEFAULT_GROUP_SIZE else groupSize.coerceAtMost(100)

    /** 从 0 开始整本/连续章节时的组数。 */
    fun groupCount(chapters: Int, groupSize: Int = DEFAULT_GROUP_SIZE): Int {
        if (chapters <= 0) return 0
        val gs = sanitizeGroupSize(groupSize)
        return (chapters + gs - 1) / gs
    }

    /**
     * 下载 [from]..[to]（含，0 起）这段章节会用到多少个章组。
     * 与 fetchFanqieToWork 的循环一致：从 `floor(from/groupSize)*groupSize` 开始，每步 groupSize，直到超过 to。
     */
    fun groupCountForRange(from: Int, to: Int, groupSize: Int = DEFAULT_GROUP_SIZE): Int {
        if (from < 0 || to < from) return 0
        val gs = sanitizeGroupSize(groupSize)
        val firstGroup = (from / gs) * gs
        return ((to - firstGroup) / gs) + 1
    }

    /** 整本/连续 N 章的预估。 */
    fun estimate(
        chapters: Int,
        groupSize: Int = DEFAULT_GROUP_SIZE,
        requestMs: Long = REQUEST_MS,
        gapMs: Long = GROUP_GAP_MS,
        jitterMaxMs: Long = JITTER_MAX_MS,
        retryWaitMs: Long = RETRY_WAIT_MS
    ): Estimate {
        val n = chapters.coerceAtLeast(0)
        return build(n, groupCount(n, groupSize), sanitizeGroupSize(groupSize), requestMs, gapMs, jitterMaxMs, retryWaitMs)
    }

    /** 下载 [from]..[to]（含）这段章节的预估（支持续传 / 只补新章等非零起点）。 */
    fun estimateRange(
        from: Int,
        to: Int,
        groupSize: Int = DEFAULT_GROUP_SIZE,
        requestMs: Long = REQUEST_MS,
        gapMs: Long = GROUP_GAP_MS,
        jitterMaxMs: Long = JITTER_MAX_MS,
        retryWaitMs: Long = RETRY_WAIT_MS
    ): Estimate {
        if (from < 0 || to < from) return Estimate(0, 0, sanitizeGroupSize(groupSize), 0L, 0L, 0L)
        val n = to - from + 1
        return build(n, groupCountForRange(from, to, groupSize), sanitizeGroupSize(groupSize), requestMs, gapMs, jitterMaxMs, retryWaitMs, from)
    }

    /**
     * @param from 用于 [estimateRange]：只影响组数（已经算好）；保留参数方便以后做更细的续传估算。
     */
    private fun build(
        chapters: Int, groups: Int, groupSize: Int,
        requestMs: Long, gapMs: Long, jitterMaxMs: Long, retryWaitMs: Long,
        from: Int = 0
    ): Estimate {
        if (chapters <= 0 || groups <= 0) return Estimate(0, 0, groupSize, 0L, 0L, 0L)
        val req = requestMs.coerceAtLeast(0L)
        val gap = gapMs.coerceAtLeast(0L)
        val jitter = jitterMaxMs.coerceAtLeast(0L)
        val retry = retryWaitMs.coerceAtLeast(0L)
        val gaps = (groups - 1).coerceAtLeast(0).toLong()
        // 不重试的 typical：每组请求耗时 + 组间（固定间隔 + 抖动期望）
        val typical = groups * req + gaps * (gap + jitter / 2)
        // 预计：再预留一次限流重试等待（不是必然发生，所以是偏保守的 estimate）
        val expected = typical + retry
        // 最坏：每轮都把所有组重下 4 遍 + 轮内组间隔 + 3 次重试等待
        val rounds = MAX_ROUNDS.toLong()
        val worst = rounds * groups * req + rounds * gaps * (gap + jitter) + (rounds - 1) * retry
        return Estimate(chapters, groups, groupSize, typical, expected, worst)
    }

    /**
     * 把毫秒说成人话（超过 30 秒向上取整到分钟，避免「1 分 1 秒」这种假精确）。
     * 返回的字符串总带「约」或「左右」，可以直接接在「预计」后面。
     */
    fun humanDuration(ms: Long): String {
        if (ms <= 0L) return "约 0 秒"
        val sec = (ms + 999L) / 1000L
        return when {
            sec < 30L -> "约 $sec 秒"
            sec < 60L -> "半分钟左右"
            sec < 3600L -> {
                val minutes = (sec + 30L) / 60L
                "约 $minutes 分钟"
            }
            else -> {
                var hours = sec / 3600L
                var minutes = ((sec % 3600L) + 30L) / 60L
                if (minutes == 60L) { hours += 1; minutes = 0 }
                if (minutes == 0L) "约 $hours 小时" else "约 $hours 小时 $minutes 分"
            }
        }
    }
}
