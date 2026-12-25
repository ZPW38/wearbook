package com.webook.watch.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.webook.watch.R
import com.webook.watch.data.BookMeta
import com.webook.watch.data.LibraryStore
import com.webook.watch.data.ShelfExtraPrefs
import com.webook.watch.ui.shelf.ShelfBookRow
import com.webook.watch.ui.shelf.ShelfEmptyState
import com.webook.watch.ui.shelf.ShelfFilter
import com.webook.watch.ui.shelf.ShelfFilteredEmptyState
import com.webook.watch.ui.shelf.ShelfGridCard
import com.webook.watch.ui.shelf.ShelfImportRow
import com.webook.watch.ui.shelf.ShelfOrganizerBar
import com.webook.watch.ui.shelf.ShelfOrganizerSheet
import com.webook.watch.ui.shelf.ShelfSort
import com.webook.watch.ui.shelf.ShelfThemeId
import com.webook.watch.ui.shelf.ShelfView
import com.webook.watch.ui.shelf.arrangeShelf
import com.webook.watch.ui.shelf.rememberShelfPalette

/**
 * 我的书架（item16：外观主题 / 封面 / 整理）。
 *
 * 对调用方保持向后兼容：原有参数一个没动，只在最后新增了带默认值的 [lastRead]。
 * 主题、排序、分组、隐藏已读、列表/网格全部由本屏内部通过 [ShelfExtraPrefs] 持久化，
 * 不需要 MainActivity 额外传状态或回调。
 *
 * @param lastRead 可选的「最近阅读时间」（bookId -> 毫秒时间戳）。不传时本屏自己从
 *   LibraryStore 的 progress.json 里读取（只读），所以「最近阅读」排序开箱即用；
 *   调用方若已有现成的 map（例如 store.allProgress().mapValues { it.value.updatedAt }）
 *   可以传进来，省掉这一次小文件读取。
 */
@Composable
fun LibraryScreen(
    books: List<BookMeta>,
    covers: Map<String, Bitmap?>,
    progress: Map<String, Float>,
    onOpen: (BookMeta) -> Unit,
    /** 长按一本书：弹出「在线更新 / 删除」菜单（由调用方画） */
    onLongPress: (BookMeta) -> Unit,
    /** 主界面上的「在线搜书」入口 */
    onSearchOnline: () -> Unit,
    onImport: () -> Unit,
    /** 扫目录收书：把 Download / Books 里已经下载好的书直接收进书架 */
    onScan: () -> Unit,
    scanning: Boolean,
    onSettings: () -> Unit,
    /** 圆屏：标题栏要按自身高度额外内缩，否则最右侧图标会跑到圆外 */
    round: Boolean = false,
    /** 可选：最近阅读时间表（bookId -> 毫秒）。默认空 = 本屏从进度文件里读 */
    lastRead: Map<String, Long> = emptyMap()
) {
    val ctx = LocalContext.current
    val prefs = remember(ctx) { ShelfExtraPrefs(ctx) }

    // 读一下 prefs.rev 就订阅了全部书架偏好：任何一项写入都会让 rev +1 触发重组
    val rev = prefs.rev
    val themeId = remember(rev) { ShelfThemeId.fromKey(prefs.theme) }
    val sort = remember(rev) { ShelfSort.fromKey(prefs.sort) }
    val filter = remember(rev) { ShelfFilter.fromKey(prefs.filter) }
    val hideFinished = remember(rev) { prefs.hideFinished }
    val view = remember(rev) { ShelfView.fromKey(prefs.viewMode) }
    val palette = rememberShelfPalette(themeId)

    var showOrganizer by remember { mutableStateOf(false) }
    // 整理面板打开时，返回键先关面板而不是退出书架
    BackHandler(enabled = showOrganizer) { showOrganizer = false }

    /*
     * 最近阅读时间：
     *   ① 调用方显式传了 lastRead 就直接用；
     *   ② 否则只读地看一眼 LibraryStore 的进度文件（带 updatedAt），
     *      按 books / progress 变化重新读取 —— 从阅读器返回时 refresh() 会刷新 progress；
     *   ③ 本屏点开一本书时先记下「刚刚点过」，即使阅读器还没写回进度，它也会排到最前。
     */
    val storedReadAt = remember(ctx, books, progress, lastRead) {
        if (lastRead.isNotEmpty()) {
            emptyMap()
        } else {
            runCatching {
                LibraryStore(ctx).allProgress().mapValues { it.value.updatedAt }
            }.getOrDefault(emptyMap())
        }
    }
    var openedAt by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    val readAt = remember(storedReadAt, lastRead, openedAt) {
        val merged = HashMap<String, Long>(storedReadAt.size + lastRead.size + openedAt.size)
        merged.putAll(storedReadAt)
        lastRead.forEach { (k, v) -> if (v > (merged[k] ?: 0L)) merged[k] = v }
        openedAt.forEach { (k, v) -> if (v > (merged[k] ?: 0L)) merged[k] = v }
        merged
    }

    // 纯函数：先按分组/隐藏已读筛，再按当前排序排
    val displayed = remember(books, progress, sort, filter, hideFinished, readAt) {
        arrangeShelf(books, progress, sort, filter, hideFinished, readAt)
    }

    // 从书架点开书：先记下访问时间，再交给调用方（签名仍是 (BookMeta) -> Unit）
    val openBook: (BookMeta) -> Unit = { b ->
        openedAt = openedAt + (b.id to System.currentTimeMillis())
        onOpen(b)
    }

    Box(Modifier.fillMaxSize().background(palette.background)) {
        Column(Modifier.fillMaxSize()) {
            /*
             * 圆屏标题栏：**不用矩形底色**，也不用大圆角矩形去"贴"圆弧。
             * 标题居中、图标在中轴附近，让不该被切的东西压根不存在。
             * 三个按钮（扫目录 / 在线搜书 / 设置）及其位置、回调与改版前完全一致，只是颜色跟书架主题走。
             */
            if (round) {
                // 圆屏：三个图标按钮压成一行，省下约 60dp 给导入条和书卡
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onScan, enabled = !scanning) {
                        if (scanning) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp),
                                color = palette.accent
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_folder),
                                contentDescription = "扫描目录收书",
                                tint = palette.muted
                            )
                        }
                    }
                    IconButton(onClick = onSearchOnline) {
                        Icon(
                            painter = painterResource(R.drawable.ic_search),
                            contentDescription = "在线搜书",
                            tint = palette.muted
                        )
                    }
                    IconButton(onClick = onSettings) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings),
                            contentDescription = "设置",
                            tint = palette.accent
                        )
                    }
                }
            } else {
                Surface(color = palette.card) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "我的书架",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.onSurface,
                            modifier = Modifier.weight(1f).padding(start = 8.dp)
                        )
                        IconButton(onClick = onSearchOnline) {
                            Icon(
                                painter = painterResource(R.drawable.ic_search),
                                contentDescription = "在线搜书",
                                tint = palette.muted
                            )
                        }
                        IconButton(onClick = onScan, enabled = !scanning) {
                            if (scanning) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                    color = palette.accent
                                )
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_folder),
                                    contentDescription = "扫描目录收书",
                                    tint = palette.muted
                                )
                            }
                        }
                        IconButton(onClick = onSettings) {
                            Icon(
                                painter = painterResource(R.drawable.ic_settings),
                                contentDescription = "设置",
                                tint = palette.accent
                            )
                        }
                    }
                }
            }

            // 整理入口条：只占 34dp 高；主题、排序、筛选、隐藏已读、列表/网格都在点开的浮层里
            ShelfOrganizerBar(
                palette = palette,
                filter = filter,
                sort = sort,
                hideFinished = hideFinished,
                view = view,
                onOpenOrganizer = { showOrganizer = true },
                onToggleView = {
                    prefs.viewMode = if (view == ShelfView.LIST) ShelfView.GRID.key else ShelfView.LIST.key
                },
                modifier = Modifier.padding(horizontal = if (round) 20.dp else 10.dp)
            )

            /*
             * 整块可滚动区域：第一项永远是整行的「导入图书」，后面是书（列表或网格）。
             * 列表/网格共用同一个 BoxWithConstraints：网格列数按可用宽度自适应，
             * 225dp 的圆屏上是 2 列，大一点的方形屏会自动多排几列。
             */
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (view == ShelfView.GRID) {
                    val columns = (maxWidth / 88.dp).toInt().coerceIn(2, 5)
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier.fillMaxSize(),
                        // 圆屏底部额外留 30dp：滚到底时最后一张书卡能完全升到圆弧以内，不被表盘下沿切掉
                        contentPadding = PaddingValues(
                            start = if (round) 20.dp else 10.dp,
                            top = 4.dp,
                            end = if (round) 20.dp else 10.dp,
                            bottom = if (round) 30.dp else 6.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "import-row", span = { GridItemSpan(maxLineSpan) }) {
                            ShelfImportRow(palette = palette, onClick = onImport)
                        }
                        if (books.isEmpty()) {
                            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                                ShelfEmptyState(palette = palette)
                            }
                        } else if (displayed.isEmpty()) {
                            item(key = "filtered-empty", span = { GridItemSpan(maxLineSpan) }) {
                                ShelfFilteredEmptyState(
                                    palette = palette,
                                    filter = filter,
                                    hideFinished = hideFinished,
                                    hiddenCount = (books.size - displayed.size).coerceAtLeast(0),
                                    booksSize = books.size,
                                    onShowAll = {
                                        prefs.filter = ShelfFilter.ALL.key
                                        prefs.hideFinished = false
                                    }
                                )
                            }
                        } else {
                            items(count = displayed.size, key = { i -> displayed[i].id }) { i ->
                                val b = displayed[i]
                                ShelfGridCard(
                                    book = b,
                                    cover = covers[b.id],
                                    progress = (progress[b.id] ?: 0f).coerceIn(0f, 1f),
                                    palette = palette,
                                    onClick = { openBook(b) },
                                    onLongClick = { onLongPress(b) }
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        // 圆屏底部额外留 30dp：滚到底时最后一本书能完全升到圆弧以内，不被表盘下沿切掉
                        contentPadding = PaddingValues(
                            start = if (round) 20.dp else 10.dp,
                            top = 4.dp,
                            end = if (round) 20.dp else 10.dp,
                            bottom = if (round) 30.dp else 6.dp
                        )
                    ) {
                        // 导入行：整行可点，56dp 高，和书卡片同宽
                        item(key = "import-row") {
                            ShelfImportRow(palette = palette, onClick = onImport)
                        }

                        if (books.isEmpty()) {
                            item(key = "empty") {
                                ShelfEmptyState(palette = palette)
                            }
                        } else if (displayed.isEmpty()) {
                            item(key = "filtered-empty") {
                                ShelfFilteredEmptyState(
                                    palette = palette,
                                    filter = filter,
                                    hideFinished = hideFinished,
                                    hiddenCount = (books.size - displayed.size).coerceAtLeast(0),
                                    booksSize = books.size,
                                    onShowAll = {
                                        prefs.filter = ShelfFilter.ALL.key
                                        prefs.hideFinished = false
                                    }
                                )
                            }
                        } else {
                            itemsIndexed(displayed, key = { _, b -> b.id }) { _, b ->
                                ShelfBookRow(
                                    book = b,
                                    cover = covers[b.id],
                                    progress = (progress[b.id] ?: 0f).coerceIn(0f, 1f),
                                    palette = palette,
                                    onClick = { openBook(b) },
                                    onLongClick = { onLongPress(b) },
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = tween(220),
                                        placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        fadeOutSpec = tween(160)
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // 整理与外观浮层：盖在整个书架之上；点遮罩 / 关闭按钮 / 返回键退出
        AnimatedVisibility(
            visible = showOrganizer,
            enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.92f, animationSpec = tween(220)),
            exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.94f, animationSpec = tween(180))
        ) {
            ShelfOrganizerSheet(
                palette = palette,
                currentTheme = themeId,
                sort = sort,
                filter = filter,
                hideFinished = hideFinished,
                view = view,
                onThemeChange = { prefs.theme = it.key },
                onSortChange = { prefs.sort = it.key },
                onFilterChange = { f ->
                    prefs.filter = f.key
                    // 明确要看「已读完」时，自动关掉「隐藏已读完」，免得出现「点了分组却什么都没有」
                    if (f == ShelfFilter.FINISHED && prefs.hideFinished) prefs.hideFinished = false
                },
                onHideFinishedChange = { checked ->
                    prefs.hideFinished = checked
                    // 打开隐藏开关时，如果正停在「已读完」分组，切回「全部」才看得到书
                    if (checked && ShelfFilter.fromKey(prefs.filter) == ShelfFilter.FINISHED) {
                        prefs.filter = ShelfFilter.ALL.key
                    }
                },
                onViewChange = { prefs.viewMode = it.key },
                onDismiss = { showOrganizer = false }
            )
        }
    }
}
