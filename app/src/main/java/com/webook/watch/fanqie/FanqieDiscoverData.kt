package com.webook.watch.fanqie

/**
 * 发现页的静态配置 + 纯逻辑（不依赖 Android / Compose）。
 *
 * 为什么是「预置热词」而不是「官方榜」：
 *  - 番茄 App 的搜索接口只支持 关键词 + offset/count，没有公开的榜单/分类频道接口，
 *    现有 [FanqieClient.search] 返回的 [FanqieClient.SearchBook] 里也没有连载/完结状态字段；
 *  - 因此「榜单」做成编辑预置的热词分榜，「分类」做成预置关键词池。界面会明确标注
 *    「预置热词 · 非官方排行」，不冒充实时排行榜，也不伪造连载/完结筛选；
 *  - 「换一批」= 在同一个词池里换下一个关键词重新搜（分类换同题材词，榜单换下一个热词）。
 *
 * 实测记录（2026-12-25，真实搜索接口逐词验证过，下列每个词都有非空返回）：
 *  - 同一关键词不同 offset 的结果会有重叠，单次去重后的条数少于请求的 count（例如请求 20
 *    实际 15~16 本），所以分页合并必须按 bookId 去重，offset 按「请求条数」推进
 *    （offset += PAGE_SIZE），不能按去重后的条数推进；某一页没有带来任何新书就停止加载更多；
 *  - 结果条数与顺序每次请求略有波动，这是接口本身的行为，界面只展示真实返回；
 *  - 结果里混有「听书（转写）」条目（isAudio），界面沿用搜索列表的红色警示，不隐藏、不冒充文字版。
 *
 * 纯函数集中在这里，后续可直接补 JVM 单测。
 */
object FanqieDiscoverData {

    /** 每次向搜索接口请求的条数（与在线搜书默认搜索一致） */
    const val PAGE_SIZE: Int = 20

    /** 首页「热词推荐」每次请求的条数；界面最多展示 HOME_SHOW_COUNT 本 */
    const val HOME_REQUEST_COUNT: Int = 10
    const val HOME_SHOW_COUNT: Int = 4

    /** 总共最多加载几页（含首页），避免无意义地追加深层 offset */
    const val MAX_PAGES: Int = 6

    data class Category(
        val label: String,
        /** 第一个是分类本名，其余是「换一批」时轮换的同题材关键词（均已实测有结果） */
        val keywords: List<String>
    )

    data class Board(
        val id: String,
        val name: String,
        /** 榜单的一句话说明（界面小字） */
        val tagline: String,
        /** 热词列表，顺序即热搜榜展示顺序；第一个作为进入发现页时的默认推荐词 */
        val keywords: List<String>
    )

    /** 一次发现搜索：source 用于标注来源，keyword 是当前真正发给接口的词，pool 是换一批的备选池 */
    data class Query(
        val source: String,
        val keyword: String,
        val pool: List<String>
    ) {
        /** 当前词在备选池里的位置（1 起）；找不到时按 1 处理 */
        val poolPosition: Int
            get() = pool.indexOf(keyword).let { if (it < 0) 0 else it } + 1
    }

    enum class SortMode(val label: String) {
        DEFAULT("默认"),
        CHAPTERS_DESC("章数↓"),
        CHAPTERS_ASC("章数↑")
    }

    /** 「只看多少章以上」档位；0 = 不限。章数以接口返回的 serial_count 为准。 */
    val minChapterOptions: List<Int> = listOf(0, 300, 1000)

    fun minChapterLabel(minChapters: Int): String =
        if (minChapters <= 0) "不限" else "≥${minChapters}章"

    val categories: List<Category> = listOf(
        Category("都市", listOf("都市", "都市异能", "神豪", "都市爽文")),
        Category("悬疑", listOf("悬疑", "悬疑推理", "刑侦", "惊悚")),
        Category("科幻", listOf("科幻", "星际", "机甲", "赛博朋克")),
        Category("历史", listOf("历史", "历史架空", "穿越古代", "权谋")),
        Category("言情", listOf("言情", "甜宠", "古言", "豪门")),
        Category("玄幻", listOf("玄幻", "东方玄幻", "异世大陆", "玄幻爽文")),
        Category("修仙", listOf("修仙", "凡人修仙", "长生", "炼气")),
        Category("系统流", listOf("系统流", "系统签到", "神豪系统", "无敌系统")),
        Category("无限流", listOf("无限流", "副本流", "规则怪谈", "求生游戏")),
        Category("末世", listOf("末世", "末世囤货", "丧尸", "天灾")),
        Category("克苏鲁", listOf("克苏鲁", "旧日支配者", "诡秘", "邪神")),
        Category("游戏", listOf("游戏", "电竞", "网游", "游戏入侵"))
    )

    val boards: List<Board> = listOf(
        Board(
            id = "hot",
            name = "热读榜",
            tagline = "番茄热门作品与人气角色，先看大家都在追什么",
            keywords = listOf(
                "十日终焉", "我在精神病院学斩神", "我不是戏神", "大奉打更人",
                "诡舍", "开局签到荒古圣体", "神域囚徒", "遮天"
            )
        ),
        Board(
            id = "brain",
            name = "脑洞榜",
            tagline = "设定越怪越上头：规则怪谈、无限流、克苏鲁",
            keywords = listOf(
                "规则怪谈", "无限流", "克苏鲁", "末世",
                "系统流", "副本流", "游戏入侵", "求生游戏"
            )
        ),
        Board(
            id = "fav",
            name = "口碑榜",
            tagline = "老书虫常翻的长篇：从修仙到历史权谋",
            keywords = listOf(
                "天渊", "大乾第一纨绔", "山野珠子，竟是上古仙源", "请活到天明时分",
                "全球冰封：我打造了末日安全屋", "我在精神病院学斩神", "凡人修仙传", "遮天"
            )
        )
    )

    fun board(index: Int): Board = boards[index.coerceIn(boards.indices)]

    /** 点分类：先搜分类本名（第一个词），换一批再轮换同题材词 */
    fun queryForCategory(category: Category): Query = Query(
        source = "分类·${category.label}",
        keyword = category.keywords.first(),
        pool = category.keywords
    )

    /** 点热搜词：从该词开始搜；换一批按榜单里的词序循环 */
    fun queryForHot(board: Board, keyword: String): Query = Query(
        source = "热搜·${board.name}",
        keyword = keyword,
        pool = board.keywords
    )

    /**
     * 换一批：同词池里取下一个词（循环）。词池不足两个时返回 null（界面不显示换一批）。
     * 注意：这是「换关键词重新搜」，不是对同一结果做随机洗牌，也不是 offset 翻页。
     */
    fun nextBatch(query: Query): Query? {
        if (query.pool.size <= 1) return null
        val i = query.pool.indexOf(query.keyword)
        val next = query.pool[((if (i < 0) 0 else i) + 1) % query.pool.size]
        return query.copy(keyword = next)
    }

    /**
     * 合并分页并去重（保持已有顺序，新书追加在后）。
     * 接口的 offset 分页会出现重复条目，必须去重；返回与 existing 等长表示这一页没有新书。
     */
    fun mergePage(
        existing: List<FanqieClient.SearchBook>,
        page: List<FanqieClient.SearchBook>
    ): List<FanqieClient.SearchBook> {
        if (existing.isEmpty()) return page.distinctBy { it.bookId }
        val seen = HashSet<String>(existing.size * 2)
        existing.forEach { seen.add(it.bookId) }
        val merged = ArrayList<FanqieClient.SearchBook>(existing.size + page.size)
        merged.addAll(existing)
        page.forEach { if (seen.add(it.bookId)) merged.add(it) }
        return merged
    }

    /**
     * 客户端筛选 + 排序（只对已加载的结果生效，不会自动去服务端取全量）。
     *  - 只看 minChapters 章以上：章数未知（接口给 0）的书不算「达标」，会被筛掉；
     *  - 章数升序时章数未知的排最后；章数降序时自然排最后；
     *  - 同章数按书名升序，保证顺序稳定。
     */
    fun filterAndSort(
        books: List<FanqieClient.SearchBook>,
        minChapters: Int,
        sort: SortMode
    ): List<FanqieClient.SearchBook> {
        val filtered = if (minChapters <= 0) books else books.filter { it.chapterCount >= minChapters }
        return when (sort) {
            SortMode.DEFAULT -> filtered
            SortMode.CHAPTERS_DESC -> filtered.sortedWith(
                compareByDescending<FanqieClient.SearchBook> { it.chapterCount }.thenBy { it.name }
            )
            SortMode.CHAPTERS_ASC -> filtered.sortedWith(
                compareBy<FanqieClient.SearchBook> { if (it.chapterCount > 0) it.chapterCount else Int.MAX_VALUE }
                    .thenBy { it.name }
            )
        }
    }

    /** 章数文案：0 表示接口没给（未上架 / 无数据），不硬编数字 */
    fun chapterLabel(chapterCount: Int): String = when {
        chapterCount > 0 -> "共 ${chapterCount} 章"
        else -> "章数以目录为准"
    }
}
