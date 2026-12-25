package com.webook.watch.ui.shelf

import com.webook.watch.data.BookMeta
import com.webook.watch.data.ShelfExtraPrefs
import java.text.Collator
import java.util.Locale

/**
 * 书架整理的纯逻辑层（不依赖 Android / Compose，方便单测与复用）。
 *
 * 书架本身只拿到两样与阅读进度有关的东西：
 *   - progress: Map<id, 0..1>   —— 用来判断 未读 / 在读 / 已读完；
 *   - lastRead: Map<id, 毫秒>   —— 用来做「最近阅读」排序。
 * 两者都缺失/为空时要有确定的退路，不能崩、也不能让列表顺序每次重组都变。
 */

/** 排序方式 */
enum class ShelfSort(val key: String, val label: String) {
    RECENT_READ(ShelfExtraPrefs.SORT_RECENT_READ, "最近阅读"),
    ADDED(ShelfExtraPrefs.SORT_ADDED, "最近添加"),
    TITLE(ShelfExtraPrefs.SORT_TITLE, "书名"),
    CHAPTERS(ShelfExtraPrefs.SORT_CHAPTERS, "章节数");

    companion object {
        fun fromKey(raw: String?): ShelfSort {
            val k = ShelfExtraPrefs.normalizeSort(raw)
            return entries.firstOrNull { it.key == k } ?: RECENT_READ
        }
    }
}

/** 分组（筛选） */
enum class ShelfFilter(val key: String, val label: String) {
    ALL(ShelfExtraPrefs.FILTER_ALL, "全部"),
    READING(ShelfExtraPrefs.FILTER_READING, "在读"),
    UNREAD(ShelfExtraPrefs.FILTER_UNREAD, "未读"),
    FINISHED(ShelfExtraPrefs.FILTER_FINISHED, "已读完");

    companion object {
        fun fromKey(raw: String?): ShelfFilter {
            val k = ShelfExtraPrefs.normalizeFilter(raw)
            return entries.firstOrNull { it.key == k } ?: ALL
        }
    }
}

/** 列表 / 网格 */
enum class ShelfView(val key: String, val label: String) {
    LIST(ShelfExtraPrefs.VIEW_LIST, "列表"),
    GRID(ShelfExtraPrefs.VIEW_GRID, "网格");

    companion object {
        fun fromKey(raw: String?): ShelfView {
            val k = ShelfExtraPrefs.normalizeView(raw)
            return entries.firstOrNull { it.key == k } ?: LIST
        }
    }
}

/** 一本书在书架上的阅读状态 */
enum class ShelfStatus(val label: String) {
    UNREAD("未读"),
    READING("在读"),
    FINISHED("已读完")
}

/**
 * 读到多少算「已读完」。
 *
 * 正文阅读器读到最后一页最后一章时 frac 会到 1.0；漫画把进度封顶在 0.999，
 * 从 0.995 起算「读完」既能覆盖漫画的 0.999，也不会把只读了 99% 的正文书误判成读完。
 */
const val SHELF_FINISHED_THRESHOLD = 0.995f

/**
 * 进度 → 状态。
 *
 * 注意 [progress] 拿不到（书不在进度表里）时按 0 处理 = 未读；
 * 而不是「没有记录 = 在读」。NaN / 负数 / 超过 1 的脏数据都夹到合法范围。
 */
fun shelfStatusOf(progress: Float?): ShelfStatus {
    val p = progress?.takeIf { !it.isNaN() }?.coerceIn(0f, 1f) ?: 0f
    return when {
        p <= 0f -> ShelfStatus.UNREAD
        p >= SHELF_FINISHED_THRESHOLD -> ShelfStatus.FINISHED
        else -> ShelfStatus.READING
    }
}

/**
 * 按分组与「隐藏已读完」筛书。
 *
 * 「隐藏已读完」只在「全部」分组下生效 —— 选了「已读完」分组就是明确要看它们，
 * 这时开关不应该把它清空（界面层在打开开关时会自动切回「全部」）。
 */
fun filterShelf(
    books: List<BookMeta>,
    progress: Map<String, Float>,
    filter: ShelfFilter,
    hideFinished: Boolean
): List<BookMeta> {
    val hide = hideFinished && filter != ShelfFilter.FINISHED
    return books.filter { b ->
        val status = shelfStatusOf(progress[b.id])
        when (filter) {
            ShelfFilter.ALL -> !(hide && status == ShelfStatus.FINISHED)
            ShelfFilter.READING -> status == ShelfStatus.READING
            ShelfFilter.UNREAD -> status == ShelfStatus.UNREAD
            ShelfFilter.FINISHED -> status == ShelfStatus.FINISHED
        }
    }
}

/**
 * 排序。所有排序都给出确定的次级顺序，保证同一批书每次排出来一模一样。
 *
 * 「最近阅读」：有阅读时间记录的按时间倒序排最前；从未读过的（没有记录 = 0）
 * 按加入时间倒序跟在后面 —— 没读过任何书时与原来的「最近添加」一致。
 */
fun sortShelf(
    books: List<BookMeta>,
    sort: ShelfSort,
    lastRead: Map<String, Long>
): List<BookMeta> = when (sort) {
    ShelfSort.RECENT_READ -> books.sortedWith(
        compareByDescending<BookMeta> { lastRead[it.id] ?: 0L }
            .thenByDescending { it.addedAt }
            .thenBy { it.title.trim().lowercase(Locale.ROOT) }
            .thenBy { it.id }
    )

    ShelfSort.ADDED -> books.sortedWith(
        compareByDescending<BookMeta> { it.addedAt }
            .thenBy { it.title.trim().lowercase(Locale.ROOT) }
            .thenBy { it.id }
    )

    ShelfSort.TITLE -> {
        // 中文书名按拼音排（Collator 在 Android 上走 ICU 拼音规则），纯英文按字母序
        val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
        books.sortedWith(Comparator { a, b ->
            val c = collator.compare(displayTitle(a), displayTitle(b))
            if (c != 0) c else a.id.compareTo(b.id)
        })
    }

    ShelfSort.CHAPTERS -> books.sortedWith(
        compareByDescending<BookMeta> { it.chapterCount }
            .thenBy { it.title.trim().lowercase(Locale.ROOT) }
            .thenBy { it.id }
    )
}

/** 筛选 + 排序一步到位（先筛后排，避免对看不到的书做无谓排序） */
fun arrangeShelf(
    books: List<BookMeta>,
    progress: Map<String, Float>,
    sort: ShelfSort,
    filter: ShelfFilter,
    hideFinished: Boolean,
    lastRead: Map<String, Long>
): List<BookMeta> =
    sortShelf(filterShelf(books, progress, filter, hideFinished), sort, lastRead)

/**
 * 整理按钮上那一行摘要，如「在读 · 最近阅读」。
 * 打开「隐藏已读」且分组为「全部」时显示「未读完」，让用户一眼知道书架被过滤过。
 */
fun shelfSummary(filter: ShelfFilter, sort: ShelfSort, hideFinished: Boolean): String {
    val group = if (filter == ShelfFilter.ALL && hideFinished) "未读完" else filter.label
    return "$group · ${sort.label}"
}

/** 书名兜底显示（空白标题不让书架出现一行空白） */
fun displayTitle(book: BookMeta): String = book.title.trim().ifEmpty { "未命名" }

/**
 * 列表卡片上的元信息：作者 · 章节数 · 格式。
 *
 * 把格式放在最后：圆屏列表的文字列只有约 93dp 宽，长作者名会把行尾省略掉，
 * 优先保证「作者 + 章节数」这两个更有用的信息留在可见范围内。
 * 缺项就跳过对应的分隔点，不留下孤零零的「 · 」。
 */
fun bookMetaLine(book: BookMeta): String = buildString {
    val author = book.author.trim()
    if (author.isNotEmpty()) append(author).append(" · ")
    append(book.chapterCount.coerceAtLeast(0)).append(" 章")
    val fmt = book.fmt.trim().uppercase(Locale.ROOT)
    if (fmt.isNotEmpty()) append(" · ").append(fmt)
}

/** 卡片上的进度文案：未读 / 在读 37% / 已读完 */
fun progressLabel(progress: Float?): String {
    val p = progress?.takeIf { !it.isNaN() }?.coerceIn(0f, 1f) ?: 0f
    return when (shelfStatusOf(p)) {
        ShelfStatus.UNREAD -> "未读"
        ShelfStatus.READING -> "在读 ${(p * 100f).toInt().coerceAtLeast(1)}%"
        ShelfStatus.FINISHED -> "已读完"
    }
}

/**
 * 没有封面图时，用书名生成一个「首字」作为占位封面上的大字。
 *
 * 跳过开头的标点/空白（如《三体》→「三」、「“骆驼祥子”」→「骆」），
 * 用 codePoint 取，避免把 emoji 这种代理对拆成半个字符；全是标点或空标题时退回首字符/「书」。
 */
fun coverInitial(title: String): String {
    val t = title.trim()
    if (t.isEmpty()) return "书"
    var i = 0
    while (i < t.length) {
        val cp = t.codePointAt(i)
        if (Character.isLetterOrDigit(cp)) return String(Character.toChars(cp))
        i += Character.charCount(cp)
    }
    return String(Character.toChars(t.codePointAt(0)))
}

/**
 * 同一本书的占位封面永远是同一套渐变（按书名 + id 固定取索引）；
 * 换主题时配色跟着换，但索引不变，不会一刷新就跳色。
 */
fun coverGradientIndex(book: BookMeta, count: Int): Int {
    if (count <= 0) return 0
    val h = book.title.hashCode() * 31 + book.id.hashCode()
    return (h and 0x7fffffff) % count
}
