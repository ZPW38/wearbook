package com.webook.watch.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.webook.watch.fanqie.FanqieClient
import com.webook.watch.fanqie.FanqieDiscoverCover
import com.webook.watch.fanqie.FanqieDiscoverData
import com.webook.watch.ui.components.DotWaveLoading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 在线搜书 → 发现页签（自包含，不依赖 MainActivity 新增状态）。
 *
 * 结构（全部在发现页内部切换，不改 phase）：
 *   首页：[榜单推荐（预置热词分榜 + 真实书籍）] → [热搜榜词条] → [12 个分类] → [说明]
 *   结果页：点热词/分类后进入；可排序（默认 / 章数降序 / 章数升序）、只看 N 章以上、
 *          换一批（换同词池里的下一个关键词重搜）、加载更多（offset += PAGE_SIZE，按 bookId 去重）。
 *   点任意一本书 → onPick(book)，走 MainActivity 现有的 pickFanqieBook 进入详情/下载流程。
 *
 * 数据来源：全部走现有公开接口 [FanqieClient.getDevice] + [FanqieClient.search]
 * （注意参数顺序是 dev, query, offset, count），在 Dispatchers.IO 上调用；
 * 页面自己持有 loading / error / empty 状态与协程（离开发现页签时随 rememberCoroutineScope 取消）。
 *
 * 诚实边界（不伪造）：
 *  - 榜单/热词/分类都是预置的找书关键词，不是番茄官方实时排行，界面有明确标注；
 *  - 现有搜索接口/客户端没有连载/完结状态字段，所以不提供「连载/完结」筛选，界面在筛选面板里注明；
 *  - 章节数展示接口返回的 serial_count，为 0 时显示「章数以目录为准」；
 *  - 听书（转写）条目沿用搜索列表的红色警示「听书（转写）· 非文字原版」，不隐藏也不冒充文字版；
 *  - 封面为接口返回的 thumb_url 缩略图（内存缓存 + 下采样），失败时显示首字文字封面。
 */
@Composable
fun FanqieDiscoverPage(
    /** 点书回调：与搜索结果列表同一个 onPick，MainActivity 里进入详情/选范围/下载 */
    onPick: (FanqieClient.SearchBook) -> Unit,
    modifier: Modifier = Modifier,
    /** 次级入口：带着当前关键词跳到「在线搜书」搜索页签再搜一遍（复用原 onDiscoverPick） */
    onSearchInSearchTab: (String) -> Unit = {}
) {
    val context = LocalContext.current
    // 与 MainActivity.fanqieDir() 同一个目录：设备身份复用，不会重复注册新设备
    val dir = remember {
        File(context.applicationContext.filesDir, "fanqie").apply { mkdirs() }
    }
    val scope = rememberCoroutineScope()
    val state = remember(scope, dir) { DiscoverState(scope, dir) }
    LaunchedEffect(state) { state.ensureFeatured() }

    Box(modifier.fillMaxSize()) {
        val route = state.route
        AnimatedContent(
            targetState = route,
            transitionSpec = {
                (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 7 }) togetherWith
                    (fadeOut(tween(160)) + slideOutHorizontally(tween(200)) { -it / 10 })
            },
            label = "discoverRoute"
        ) { r ->
            if (r == null) {
                DiscoverHome(state = state, onPick = onPick)
            } else {
                DiscoverResults(
                    state = state,
                    query = r,
                    onPick = onPick,
                    onSearchInSearchTab = onSearchInSearchTab
                )
            }
        }
    }
}

/* =====================================================================================
 * 状态与网络
 * ===================================================================================== */

/**
 * 发现页的状态机。只在主线程读写 Compose 状态；网络/设备注册都在 Dispatchers.IO。
 * 每个请求带自增序号，取消/换词后迟到的结果不会覆盖新状态。
 */
private class DiscoverState(
    private val scope: CoroutineScope,
    private val dir: File
) {
    // ---------------- 首页：榜单推荐 ----------------
    var boardIndex by mutableIntStateOf(0)
        private set
    var featuredIndex by mutableIntStateOf(0)
        private set
    var featuredBooks by mutableStateOf<List<FanqieClient.SearchBook>>(emptyList())
        private set
    var featuredLoading by mutableStateOf(true)
        private set
    var featuredError by mutableStateOf<String?>(null)
        private set
    private var featuredJob: Job? = null
    private var featuredReq = 0
    private var featuredStarted = false

    val board: FanqieDiscoverData.Board
        get() = FanqieDiscoverData.board(boardIndex)

    val featuredKeyword: String
        get() = board.keywords.getOrElse(featuredIndex) { board.keywords.first() }

    // ---------------- 结果页：搜索 / 排序筛选 / 换一批 / 加载更多 ----------------
    /** null = 首页；非空 = 正在看某个关键词的结果 */
    var route by mutableStateOf<FanqieDiscoverData.Query?>(null)
        private set
    var books by mutableStateOf<List<FanqieClient.SearchBook>>(emptyList())
        private set
    /** 首次加载（或换词后的首次加载）进行中 */
    var loading by mutableStateOf(false)
        private set
    /** 底部「加载更多」进行中 */
    var loadingMore by mutableStateOf(false)
        private set
    /** 首次加载失败的信息 */
    var error by mutableStateOf<String?>(null)
        private set
    /** 加载更多失败的信息（已有结果保留） */
    var moreError by mutableStateOf<String?>(null)
        private set
    var hasMore by mutableStateOf(true)
        private set
    var loadedPages by mutableIntStateOf(0)
        private set
    private var nextOffset = 0
    private var loadJob: Job? = null
    private var moreJob: Job? = null
    private var loadReq = 0

    fun ensureFeatured() {
        if (featuredStarted) return
        featuredStarted = true
        loadFeatured()
    }

    fun selectBoard(index: Int) {
        if (index == boardIndex || index !in FanqieDiscoverData.boards.indices) return
        boardIndex = index
        featuredIndex = 0
        loadFeatured()
    }

    /** 首页推荐词「换一批」：换当前榜单里的下一个热词 */
    fun nextFeatured() {
        val words = board.keywords
        if (words.size <= 1) return
        featuredIndex = (featuredIndex + 1) % words.size
        loadFeatured()
    }

    fun retryFeatured() = loadFeatured()

    private fun loadFeatured() {
        val kw = board.keywords.getOrNull(featuredIndex) ?: return
        val req = ++featuredReq
        featuredJob?.cancel()
        featuredBooks = emptyList()
        featuredError = null
        featuredLoading = true
        featuredJob = scope.launch {
            try {
                val dev = withContext(Dispatchers.IO) { FanqieClient.getDevice(dir) }
                val list = withContext(Dispatchers.IO) {
                    FanqieClient.search(dev, kw, 0, FanqieDiscoverData.HOME_REQUEST_COUNT)
                }
                if (req != featuredReq) return@launch
                featuredBooks = list
                featuredLoading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (req != featuredReq) return@launch
                featuredError = friendlyError(e)
                featuredLoading = false
            }
        }
    }

    fun openCategory(category: FanqieDiscoverData.Category) {
        openQuery(FanqieDiscoverData.queryForCategory(category))
    }

    fun openHot(word: String) {
        openQuery(FanqieDiscoverData.queryForHot(board, word))
    }

    private fun openQuery(query: FanqieDiscoverData.Query) {
        route = query
        loadFirst()
    }

    /** 结果页「‹ 发现」：回到首页（首页推荐数据保留，不重拉） */
    fun backToHome() {
        ++loadReq
        loadJob?.cancel()
        moreJob?.cancel()
        route = null
        books = emptyList()
        loading = false
        loadingMore = false
        error = null
        moreError = null
        hasMore = true
        loadedPages = 0
        nextOffset = 0
    }

    /** 结果页「换一批」：同一词池里换下一个关键词重新搜（不是随机洗牌，也不是翻页） */
    fun rotateBatch() {
        val current = route ?: return
        val next = FanqieDiscoverData.nextBatch(current) ?: return
        route = next
        loadFirst()
    }

    /** 首次加载失败 / 空结果时的重试：按当前关键词从 offset 0 重新搜 */
    fun retryFirst() = loadFirst()

    private fun loadFirst() {
        val query = route ?: return
        val req = ++loadReq
        loadJob?.cancel()
        moreJob?.cancel()
        loading = true
        loadingMore = false
        error = null
        moreError = null
        books = emptyList()
        hasMore = true
        loadedPages = 0
        nextOffset = 0
        loadJob = scope.launch {
            try {
                val dev = withContext(Dispatchers.IO) { FanqieClient.getDevice(dir) }
                val page = withContext(Dispatchers.IO) {
                    FanqieClient.search(dev, query.keyword, 0, FanqieDiscoverData.PAGE_SIZE)
                }
                if (req != loadReq) return@launch
                books = FanqieDiscoverData.mergePage(emptyList(), page)
                loadedPages = 1
                // offset 按「请求条数」推进：接口去重后的条数少于请求条数是常态
                nextOffset = FanqieDiscoverData.PAGE_SIZE
                hasMore = page.isNotEmpty() && loadedPages < FanqieDiscoverData.MAX_PAGES
                loading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (req != loadReq) return@launch
                error = friendlyError(e)
                loading = false
            }
        }
    }

    /** 结果页「加载更多」：offset += PAGE_SIZE 取下一页，按 bookId 去重后追加 */
    fun loadMore() {
        val query = route ?: return
        if (loading || loadingMore || !hasMore) return
        val req = loadReq
        val offset = nextOffset
        loadingMore = true
        moreError = null
        moreJob = scope.launch {
            try {
                val dev = withContext(Dispatchers.IO) { FanqieClient.getDevice(dir) }
                val page = withContext(Dispatchers.IO) {
                    FanqieClient.search(dev, query.keyword, offset, FanqieDiscoverData.PAGE_SIZE)
                }
                if (req != loadReq) return@launch
                val before = books.size
                val merged = FanqieDiscoverData.mergePage(books, page)
                books = merged
                loadedPages += 1
                nextOffset = offset + FanqieDiscoverData.PAGE_SIZE
                // 接口这一页全是重复书（没有新书）→ 再翻也很可能重复，停止；也设总页数上限
                hasMore = page.isNotEmpty() && merged.size > before &&
                    loadedPages < FanqieDiscoverData.MAX_PAGES
                loadingMore = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (req != loadReq) return@launch
                moreError = friendlyError(e)
                loadingMore = false
            }
        }
    }
}

/** 把异常翻译成手表小屏上能看懂的短句（完整堆栈不上屏） */
private fun friendlyError(e: Throwable): String {
    return when (e) {
        is UnknownHostException -> "网络不可用，检查连接后重试"
        is SocketTimeoutException -> "请求超时，稍后重试"
        is ConnectException -> "连不上服务器，稍后重试"
        else -> {
            val raw = e.message?.trim().orEmpty()
            if (raw.isEmpty()) "网络开小差了，请稍后重试"
            else if (raw.length > 48) raw.take(48) + "…" else raw
        }
    }
}

/* =====================================================================================
 * 首页：榜单推荐 + 热搜榜 + 分类
 * ===================================================================================== */

@Composable
private fun DiscoverHome(
    state: DiscoverState,
    onPick: (FanqieClient.SearchBook) -> Unit
) {
    val board = state.board
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "boards") {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SectionTitle(title = "榜单推荐", trailing = "预置热词 · 非官方排行")
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FanqieDiscoverData.boards.forEachIndexed { index, b ->
                        ChoiceChip(
                            text = b.name,
                            selected = index == state.boardIndex,
                            onClick = { state.selectBoard(index) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Text(
                    board.tagline,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item(key = "featured") {
            FeaturedCard(
                keyword = state.featuredKeyword,
                books = state.featuredBooks,
                loading = state.featuredLoading,
                error = state.featuredError,
                onPick = onPick,
                onNext = { state.nextFeatured() },
                onRetry = { state.retryFeatured() },
                onSeeAll = { state.openHot(state.featuredKeyword) }
            )
        }

        item(key = "hot") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionTitle(title = "热搜榜", trailing = "${board.name} · 点词搜书")
                board.keywords.forEachIndexed { index, word ->
                    HotWordRow(
                        rank = index + 1,
                        word = word,
                        highlighted = word == state.featuredKeyword,
                        onClick = { state.openHot(word) }
                    )
                }
            }
        }

        item(key = "categories") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionTitle(title = "分类逛书", trailing = "点开在发现页内看结果")
                CategoryGrid(onCategory = { state.openCategory(it) })
            }
        }

        item(key = "note") {
            Text(
                "说明：榜单与热词是编辑预置的找书关键词，不是番茄官方实时排行；" +
                    "书名、作者、章数与封面均来自番茄搜索接口，章数以接口返回为准。" +
                    "封面没加载出来时显示文字占位。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SectionTitle(title: String, trailing: String? = null) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
        if (!trailing.isNullOrEmpty()) {
            Spacer(Modifier.weight(1f))
            Text(
                trailing,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 6.dp)
            )
        }
    }
}

/** 等宽的胶囊选项（榜单切换用，整行平分） */
@Composable
private fun ChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = bg,
        contentColor = fg,
        modifier = modifier
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp)
        )
    }
}

/** 小号操作胶囊（换一批 / 重试 / 筛选开关等） */
@Composable
private fun ActionChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = bg,
        contentColor = fg,
        modifier = modifier
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

/** 首页「热词推荐」卡片：真实拉取当前榜单第一个/换一批后的关键词结果 */
@Composable
private fun FeaturedCard(
    keyword: String,
    books: List<FanqieClient.SearchBook>,
    loading: Boolean,
    error: String?,
    onPick: (FanqieClient.SearchBook) -> Unit,
    onNext: () -> Unit,
    onRetry: () -> Unit,
    onSeeAll: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "热词 · $keyword",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "来自番茄搜索的真实书籍",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(4.dp))
                ActionChip(text = "换一批", onClick = onNext)
            }
            when {
                loading -> Row(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DotWaveLoading()
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "正在找书…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                error != null -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "加载失败：$error",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    ActionChip(text = "重试", onClick = onRetry, selected = true)
                }

                books.isEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "这个词暂时没搜到书，换一批试试。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ActionChip(text = "换一批试试", onClick = onNext, selected = true)
                }

                else -> {
                    books.take(FanqieDiscoverData.HOME_SHOW_COUNT).forEach { b ->
                        DiscoverBookRow(book = b, onClick = { onPick(b) }, nested = true)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        ActionChip(text = "看全部结果 ›", onClick = onSeeAll)
                    }
                }
            }
        }
    }
}

/** 热搜榜的一行：名次 + 热词（当前首页推荐词高亮） */
@Composable
private fun HotWordRow(
    rank: Int,
    word: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    val bg = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer
    val fg = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = bg,
        contentColor = fg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.padding(start = 9.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "$rank",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (rank <= 3) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(16.dp)
            )
            Text(
                word,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                "›",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 12 个分类，3 列 × 4 行；点开在发现页内展示结果 */
@Composable
private fun CategoryGrid(onCategory: (FanqieDiscoverData.Category) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FanqieDiscoverData.categories.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { category ->
                    Surface(
                        onClick = { onCategory(category) },
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            category.label,
                            style = MaterialTheme.typography.labelMedium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp)
                        )
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/* =====================================================================================
 * 结果页
 * ===================================================================================== */

@Composable
private fun DiscoverResults(
    state: DiscoverState,
    query: FanqieDiscoverData.Query,
    onPick: (FanqieClient.SearchBook) -> Unit,
    onSearchInSearchTab: (String) -> Unit
) {
    // 排序/筛选是客户端状态：只作用于已加载的书；换一批时保留用户的排序与门槛
    var sort by remember { mutableStateOf(FanqieDiscoverData.SortMode.DEFAULT) }
    var minChapters by remember { mutableIntStateOf(0) }
    var filtersOpen by remember { mutableStateOf(false) }
    val visible = remember(state.books, minChapters, sort) {
        FanqieDiscoverData.filterAndSort(state.books, minChapters, sort)
    }
    val listState = rememberLazyListState()
    // 换一批 / 重新搜后回到列表顶部
    LaunchedEffect(query) {
        if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
            listState.scrollToItem(0)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        item(key = "nav") {
            ResultsHeader(
                query = query,
                loadedCount = state.books.size,
                visibleCount = visible.size,
                sort = sort,
                minChapters = minChapters,
                filtersOpen = filtersOpen,
                canRotate = query.pool.size > 1,
                onBack = { state.backToHome() },
                onRotate = { state.rotateBatch() },
                onToggleFilters = { filtersOpen = !filtersOpen }
            )
        }
        if (filtersOpen) {
            item(key = "filters") {
                FilterPanel(
                    sort = sort,
                    minChapters = minChapters,
                    onSort = { sort = it },
                    onMinChapters = { minChapters = it },
                    onReset = {
                        sort = FanqieDiscoverData.SortMode.DEFAULT
                        minChapters = 0
                    }
                )
            }
        }
        when {
            state.loading -> item(key = "loading") {
                LoadingCard("正在搜「${query.keyword}」…")
            }

            state.error != null && state.books.isEmpty() -> item(key = "error") {
                DiscoverErrorCard(
                    message = state.error.orEmpty(),
                    keyword = query.keyword,
                    onRetry = { state.retryFirst() },
                    onRotate = if (query.pool.size > 1) ({ state.rotateBatch() }) else null
                )
            }

            state.books.isEmpty() -> item(key = "empty") {
                DiscoverEmptyCard(
                    keyword = query.keyword,
                    onRetry = { state.retryFirst() },
                    onRotate = if (query.pool.size > 1) ({ state.rotateBatch() }) else null
                )
            }

            else -> {
                if (visible.isEmpty()) {
                    item(key = "filtered-empty") {
                        FilteredEmptyCard(
                            loadedCount = state.books.size,
                            onReset = {
                                sort = FanqieDiscoverData.SortMode.DEFAULT
                                minChapters = 0
                            }
                        )
                    }
                }
                items(visible, key = { "book|" + it.bookId }) { book ->
                    DiscoverBookRow(book = book, onClick = { onPick(book) }, nested = false)
                }
                item(key = "footer") {
                    ResultsFooter(
                        state = state,
                        keyword = query.keyword,
                        onSearchInSearchTab = onSearchInSearchTab
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultsHeader(
    query: FanqieDiscoverData.Query,
    loadedCount: Int,
    visibleCount: Int,
    sort: FanqieDiscoverData.SortMode,
    minChapters: Int,
    filtersOpen: Boolean,
    canRotate: Boolean,
    onBack: () -> Unit,
    onRotate: () -> Unit,
    onToggleFilters: () -> Unit
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ActionChip(text = "‹ 发现", onClick = onBack)
            Text(
                query.keyword,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (canRotate) ActionChip(text = "换一批", onClick = onRotate)
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val countText = buildString {
                append(query.source)
                append(" · ")
                if (visibleCount != loadedCount) append("$visibleCount/$loadedCount 本")
                else append("$loadedCount 本")
            }
            Text(
                countText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            val filterActive = sort != FanqieDiscoverData.SortMode.DEFAULT || minChapters > 0
            val arrow = if (filtersOpen) " ▴" else " ▾"
            val summary = if (!filterActive) {
                "排序筛选$arrow"
            } else {
                buildString {
                    if (minChapters > 0) append(FanqieDiscoverData.minChapterLabel(minChapters))
                    if (minChapters > 0 && sort != FanqieDiscoverData.SortMode.DEFAULT) append(" · ")
                    if (sort != FanqieDiscoverData.SortMode.DEFAULT) append(sort.label)
                    append(arrow)
                }
            }
            ActionChip(text = summary, onClick = onToggleFilters, selected = filterActive)
        }
    }
}

/** 可折叠的排序/筛选面板（默认收起，省手表竖向空间） */
@Composable
private fun FilterPanel(
    sort: FanqieDiscoverData.SortMode,
    minChapters: Int,
    onSort: (FanqieDiscoverData.SortMode) -> Unit,
    onMinChapters: (Int) -> Unit,
    onReset: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    "排序",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(24.dp)
                )
                FanqieDiscoverData.SortMode.values().forEach { mode ->
                    ActionChip(
                        text = mode.label,
                        onClick = { onSort(mode) },
                        selected = sort == mode
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    "章数",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(24.dp)
                )
                FanqieDiscoverData.minChapterOptions.forEach { option ->
                    ActionChip(
                        text = FanqieDiscoverData.minChapterLabel(option),
                        onClick = { onMinChapters(option) },
                        selected = minChapters == option
                    )
                }
            }
            Text(
                "注：搜索接口未返回连载/完结状态，故不设该筛选；章数以接口为准，排序与门槛只作用于已加载的书。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (sort != FanqieDiscoverData.SortMode.DEFAULT || minChapters > 0) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ActionChip(text = "重置排序与筛选", onClick = onReset)
                }
            }
        }
    }
}

@Composable
private fun LoadingCard(text: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            DotWaveLoading()
            Spacer(Modifier.width(8.dp))
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DiscoverErrorCard(
    message: String,
    keyword: String,
    onRetry: () -> Unit,
    onRotate: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "没搜出来",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.error
            )
            Text(
                "搜「$keyword」时加载失败：$message",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                Text("重试", style = MaterialTheme.typography.labelMedium)
            }
            if (onRotate != null) {
                ActionChip(text = "换一批关键词试试", onClick = onRotate)
            }
        }
    }
}

@Composable
private fun DiscoverEmptyCard(
    keyword: String,
    onRetry: () -> Unit,
    onRotate: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "没搜到「$keyword」",
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center
            )
            Text(
                "这个词暂时没有结果。可以换一批看看，或稍后重试。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                Text("重试", style = MaterialTheme.typography.labelMedium)
            }
            if (onRotate != null) {
                ActionChip(text = "换一批关键词", onClick = onRotate)
            }
        }
    }
}

/** 已加载到书，但当前排序/门槛筛完一本不剩 */
@Composable
private fun FilteredEmptyCard(loadedCount: Int, onReset: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "当前筛选下没有书",
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center
            )
            Text(
                "已加载 $loadedCount 本，和当前章数门槛不匹配。可以放宽筛选，或继续加载更多再找找。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            ActionChip(text = "重置排序与筛选", onClick = onReset, selected = true)
        }
    }
}

/** 列表底部：加载更多 / 加载中 / 加载更多失败重试 / 到头提示 + 诚实说明 + 搜索页次级入口 */
@Composable
private fun ResultsFooter(
    state: DiscoverState,
    keyword: String,
    onSearchInSearchTab: (String) -> Unit
) {
    Column(
        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        when {
            state.loadingMore -> Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                DotWaveLoading()
                Spacer(Modifier.width(8.dp))
                Text(
                    "正在加载更多…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            state.moreError != null -> Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    "加载更多失败：${state.moreError}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
                ActionChip(text = "重试加载更多", onClick = { state.loadMore() }, selected = true)
            }

            state.hasMore -> Button(
                onClick = { state.loadMore() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "加载更多（已载 ${state.books.size} 本）",
                    style = MaterialTheme.typography.labelMedium
                )
            }

            else -> Text(
                "先看到这里 · 已加载 ${state.books.size} 本",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "章数、封面来自番茄搜索接口；封面加载失败时显示文字占位。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        TextButton(onClick = { onSearchInSearchTab(keyword) }) {
            Text(
                "在搜索页再搜「$keyword」",
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center
            )
        }
    }
}

/* =====================================================================================
 * 书籍行 + 封面
 * ===================================================================================== */

/**
 * 一本书：封面缩略图（失败 → 首字文字封面）+ 书名 + 作者 · 共 N 章（接口没给章数时不硬编）+ 听书警示。
 * @param nested true = 放在首页推荐卡片里（底色用 surfaceContainerHigh 与外层卡区分）
 */
@Composable
private fun DiscoverBookRow(
    book: FanqieClient.SearchBook,
    onClick: () -> Unit,
    nested: Boolean = false
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (nested) MaterialTheme.colorScheme.surfaceContainerHigh
        else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BookCover(
                url = book.cover,
                title = book.name,
                seed = book.bookId,
                modifier = Modifier.width(36.dp).height(48.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(
                    book.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${book.author.ifBlank { "佚名" }} · ${FanqieDiscoverData.chapterLabel(book.chapterCount)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
                if (book.isAudio) {
                    // 与搜索结果列表同一口径：听书条目正文是语音转写文本，不是原版文字，必须明确标出
                    Text(
                        "听书（转写）· 非文字原版",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
            }
        }
    }
}

/**
 * 封面：先看内存缓存（滚动回来立即显示），没有再在 IO 上下采样下载缩略图；
 * 没有封面地址 / 下载失败 / 解码失败时显示按书名首字生成的文字封面（色调随 bookId 变化）。
 */
@Composable
private fun BookCover(
    url: String,
    title: String,
    seed: String,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val targetWidthPx = with(density) { 48.dp.roundToPx() }
    var bitmap by remember(url) {
        mutableStateOf(if (url.isBlank()) null else FanqieDiscoverCover.peek(url))
    }
    LaunchedEffect(url) {
        if (url.isBlank() || bitmap != null) return@LaunchedEffect
        val loaded: Bitmap? = withContext(Dispatchers.IO) {
            runCatching { FanqieDiscoverCover.load(url, targetWidthPx) }.getOrNull()
        }
        if (loaded != null) bitmap = loaded
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null, // 旁边就是书名，封面是装饰性缩略图
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(RoundedCornerShape(6.dp))
        )
    } else {
        val palette = listOf(
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer,
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer,
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        )
        val pair = palette[((seed.hashCode() and 0x7fffffff) % palette.size)]
        Box(
            modifier = modifier.clip(RoundedCornerShape(6.dp)).background(pair.first),
            contentAlignment = Alignment.Center
        ) {
            Text(
                title.trim().firstOrNull()?.toString() ?: "书",
                style = MaterialTheme.typography.titleSmall,
                color = pair.second
            )
        }
    }
}
