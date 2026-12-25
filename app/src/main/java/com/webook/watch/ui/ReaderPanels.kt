package com.webook.watch.ui

import com.webook.watch.R

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.webook.watch.data.Bookmark
import com.webook.watch.data.Chapter
import com.webook.watch.data.ReaderExtraPrefs
import com.webook.watch.data.SearchHit
import com.webook.watch.ui.components.M3Card
import com.webook.watch.data.Settings
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* ============================================================
 * 阅读背景：日间 4 套 + 夜间 4 套，各自记住选择
 * ============================================================ */
data class ReaderBg(val name: String, val bg: Long, val text: Long)

object ReaderBackgrounds {
    val light = listOf(
        ReaderBg("纸白", 0xFFF7F5F0, 0xFF1F1B16),
        ReaderBg("米黄", 0xFFF3E7CE, 0xFF3B2F1C),
        ReaderBg("淡绿", 0xFFE6EFE3, 0xFF22301F),
        ReaderBg("浅灰", 0xFFEDEDED, 0xFF1A1A1A)
    )
    val dark = listOf(
        ReaderBg("纯黑", 0xFF000000, 0xFFD8D8D8),
        ReaderBg("深灰", 0xFF1C1B1F, 0xFFE2DFE6),
        ReaderBg("深蓝", 0xFF0F1720, 0xFFCADFEF),
        ReaderBg("深棕", 0xFF1E1813, 0xFFDCCEB8)
    )
}

/**
 * 面板通用外壳：半屏卡片 + 标题栏 + 可滚动内容。
 * scrollable=false 用于内容自身是 LazyColumn 的面板（嵌套滚动会报无限高度）。
 */
@Composable
fun PanelShell(
    title: String,
    onClose: () -> Unit,
    extraAction: (@Composable () -> Unit)? = null,
    scrollable: Boolean = true,
    content: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f),
        modifier = Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { onClose() }
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            AnimatedVisibility(
                visible = true,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(0.68f)
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp, top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                title, style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f).padding(start = 4.dp),
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            extraAction?.invoke()
                            IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_close),
                                    contentDescription = "关闭本次面板",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        if (scrollable) {
                            Column(
                                Modifier.weight(1f).verticalScroll(rememberScrollState())
                                    .padding(bottom = 10.dp)
                            ) { content() }
                        } else {
                            Box(Modifier.weight(1f)) { content() }
                        }
                    }
                }
            }
        }
    }
}

/** 一行开关 */
@Composable
fun SwitchRow(
    label: String,
    checked: Boolean,
    tip: String? = null,
    /** 子项：额外缩进，圆点更小更淡，用来表示从属关系 */
    indent: Boolean = false,
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .padding(start = if (indent) 22.dp else 14.dp, end = 14.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            // 所有行都带一个前导圆点，靠大小/浓淡/缩进区分层级
            Row(verticalAlignment = Alignment.CenterVertically) {
                val dot = if (indent) 4.dp else 5.dp
                val tint = if (indent) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
                }
                Box(
                    Modifier
                        .padding(end = if (indent) 8.dp else 9.dp)
                        .size(dot)
                        .background(tint, CircleShape)
                )
                Text(
                    label,
                    style = if (indent) MaterialTheme.typography.labelMedium
                            else MaterialTheme.typography.bodySmall,
                    color = if (indent) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurface
                )
            }
            if (!tip.isNullOrBlank()) {
                Text(
                    tip,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = if (indent) 12.dp else 14.dp)
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/**
 * 一行滑杆。
 * 关键：拖动过程只更新本地状态，松手才写设置。
 * 原来每拖一像素就写一次 SharedPreferences 并触发整棵 Compose 树重组，
 * 在手表上会卡到「拖不动、要重进界面才响应」。
 */
@Composable
fun SliderRow(
    label: String,
    value: Float,
    min: Float,
    max: Float,
    steps: Int = 0,
    fmt: (Float) -> String,
    onChange: (Float) -> Unit
) {
    var local by remember { mutableFloatStateOf(value) }
    var dragging by remember { mutableStateOf(false) }
    // 外部值变化时同步（切日夜/换书），正在拖动时不要打断
    LaunchedEffect(value) { if (!dragging) local = value }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 3.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text(fmt(local), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = local.coerceIn(min, max),
            onValueChange = { dragging = true; local = it },
            onValueChangeFinished = { dragging = false; onChange(local) },
            valueRange = min..max,
            steps = steps,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/* ============================================================
 * 目录 & 书签
 * ============================================================ */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TocPanel(
    chapters: List<Chapter>,
    bookmarks: List<Bookmark>,
    chapterIdx: Int,
    onJumpChapter: (Int) -> Unit,
    onJumpBookmark: (Bookmark) -> Unit,
    onRemoveBookmark: (Int) -> Unit,
    onClose: () -> Unit
) {
    var tab by remember { mutableStateOf(0) }   // 0=目录 1=书签
    PanelShell(
        title = if (tab == 0) "目录（${chapters.size} 章）" else "书签（${bookmarks.size} 条）",
        onClose = onClose,
        scrollable = false,
        extraAction = {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (tab == 0) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainer,
                onClick = { tab = if (tab == 0) 1 else 0 },
                modifier = Modifier.padding(end = 6.dp)
            ) {
                Text(
                    if (tab == 0) "看书签" else "看目录",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    ) {
        if (tab == 0) {
            // 打开目录时直接停在**当前章**，而不是从头开始翻。
            // 连载几百章的书，每次都要滑过前面几百条才能到正在读的地方，实际上没法用。
            // 往上留 1 条：让用户还能看到上一章，方便往回跳。
            // key 用章节数：换书时（列表长度变了）重建状态，避免停在上本书的位置。
            val listState = rememberLazyListState(
                initialFirstVisibleItemIndex = (chapterIdx - 1).coerceAtLeast(0)
            )
            // 同一本书里切到别的章再打开目录，也要跳到新位置（rememberLazyListState 只在首次生效）
            LaunchedEffect(chapterIdx) {
                val target = (chapterIdx - 1).coerceAtLeast(0)
                if (listState.firstVisibleItemIndex != target) listState.scrollToItem(target)
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                // ⚠️ 必须给 key：不提供时 Compose 按**位置**复用列表项，
                // 1102 章的书里一旦章节列表变化（更新书籍、换书），整表会按错误身份重建，
                // 表现为高亮串位、滚动位置跳。key 用序号 + 标题前若干字，
                // 既稳定又不会因为两章同名而冲突。
                itemsIndexed(
                    chapters,
                    key = { i, c -> "$i:${c.title.take(16)}" }
                ) { i, c ->
                    val cur = i == chapterIdx
                    // 用 M3Card：带按压反馈（按下 0.97）。目录是阅读时最常点的列表，
                    // 原先裸 Surface 完全没有按压态，手表上点一下不知道有没有响应。
                    M3Card(
                        onClick = { onJumpChapter(i); onClose() },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp),
                        emphasized = cur
                    ) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${i + 1}.", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(30.dp)
                            )
                            Text(
                                c.title.ifBlank { "第 ${i + 1} 章" },
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        } else {
            if (bookmarks.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "还没有书签，菜单里点「书签」添加",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
                    itemsIndexed(bookmarks) { i, b ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp)
                                .combinedClickable(
                                    onClick = { onJumpBookmark(b); onClose() },
                                    onLongClick = { onRemoveBookmark(i) }
                                )
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text(
                                    b.chapterTitle.ifBlank { "第 ${b.chapter + 1} 章" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    b.excerpt, style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "第 ${b.page + 1} 页 · 长按删除",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/* ============================================================
 * 全文搜索（只搜本地已缓存内容）
 * ============================================================ */
@Composable
fun SearchPanel(
    hits: List<SearchHit>,
    searching: Boolean,
    onQuery: (String) -> Unit,
    onJump: (SearchHit) -> Unit,
    onClose: () -> Unit
) {
    var q by remember { mutableStateOf("") }
    PanelShell(title = "全文搜索", onClose = onClose, scrollable = false) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                TextField(
                    value = q, onValueChange = { q = it },
                    placeholder = { Text("输入关键词") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer
                    ),
                    modifier = Modifier.weight(1f).height(52.dp)
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    onClick = { onQuery(q) },
                    modifier = Modifier.padding(start = 6.dp).height(52.dp)
                ) {
                    Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        Text("搜索", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            when {
                searching -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("正在搜索…", style = MaterialTheme.typography.bodySmall)
                }
                q.isBlank() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "只搜已缓存章节，点结果跳页",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                hits.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("没有找到「$q」", style = MaterialTheme.typography.bodySmall)
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
                    itemsIndexed(hits) { _, h ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            onClick = { onJump(h); onClose() },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text(
                                    h.chapterTitle.ifBlank { "第 ${h.chapter + 1} 章" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(h.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

/* ============================================================
 * 排版（界面）
 * ============================================================ */
@Composable
fun TypoPanel(
    settings: Settings,
    dark: Boolean,
    /** 当前亮度：< 0 表示跟随系统 */
    brightness: Float,
    onBrightnessChange: (Float, Boolean) -> Unit,
    onMutate: (Settings.() -> Unit) -> Unit,
    onClose: () -> Unit
) {
    settings.rev    // 订阅设置变化，改完立刻刷新

    /* ---------- 2.0.4 阅读细节设置（独立 ReaderExtraPrefs：自己的 SP + rev） ---------- */
    val ctx = LocalContext.current
    val prefs = remember { ReaderExtraPrefs.get(ctx) }
    prefs.rev      // 订阅扩展设置变化：改完立刻刷新
    val scope = rememberCoroutineScope()
    var fontMsg by remember { mutableStateOf<String?>(null) }
    var fontScan by remember { mutableIntStateOf(0) }
    // 应用字体目录（内部导入目录 + 外置 fonts 目录）里的候选字体；点了「刷新」或设置变化时重扫
    val fontFiles = remember(prefs.rev, fontScan) { ReaderExtraPrefs.listAppFonts(ctx) }
    val currentFont = prefs.fontPath
    val currentFontOk = remember(currentFont, prefs.fontEpoch) {
        currentFont.isBlank() || ReaderExtraPrefs.loadTypeface(currentFont) != null
    }
    // 系统文件选择器选 .ttf / .otf：读到的 Uri 立刻复制进应用内部字体目录并校验，失败回退默认字体
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                fontMsg = "正在导入字体…"
                val r = withContext(Dispatchers.IO) { ReaderExtraPrefs.importFontFromUri(ctx, uri) }
                fontMsg = r.message
                fontScan++
            }
        }
    }

    val bgs = if (dark) ReaderBackgrounds.dark else ReaderBackgrounds.light
    val bgIdx = if (dark) settings.bgDark else settings.bgLight
    Column(Modifier.fillMaxSize()) {
        Text(
            "阅读模式", style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            listOf("page" to "翻页", "curl" to "仿真翻页", "scroll" to "滑动").forEach { (v, label) ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (settings.readMode == v) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
                    onClick = { onMutate { readMode = v } },
                    modifier = Modifier.weight(1f).padding(horizontal = 3.dp)
                ) {
                    Box(Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
        SliderRow(
            "字号", settings.fontSizeOf(dark), 14f, 26f, steps = 11,
            fmt = { "${it.toInt()} px" },
            onChange = { v -> onMutate { setFontSizeOf(dark, v) } }
        )
        SliderRow(
            "行距", settings.lineSpacingOf(dark), 1.3f, 2.2f, steps = 8,
            fmt = { String.format(java.util.Locale.ROOT, "%.1f", it) },
            onChange = { v -> onMutate { setLineSpacingOf(dark, v) } }
        )
        /*
         * 屏幕亮度。
         *
         * 这个控件在 v1.2.0 被删掉之后**一直没恢复**，但 Settings.brightness /
         * applyBrightness / ReaderMenu 的参数却全留着 —— 结果是：夜里想调暗一点，
         * 界面上根本找不到入口，而代码里躺着一堆死参数和"从未被读取"的 showBrightness。
         *
         * 用 -1 表示"跟随系统"（WindowManager.BRIGHTNESS_OVERRIDE_NONE）。
         * 下限 0.05 而不是 0：全黑等于把屏幕关掉，用户会以为设备坏了。
         */
        SliderRow(
            "屏幕亮度",
            if (brightness < 0f) 1f else brightness.coerceIn(0.05f, 1f),
            0.05f, 1f, steps = 9,
            fmt = { v ->
                if (brightness < 0f) "跟随系统" else "${Math.round(v * 100)}%"
            },
            onChange = { v -> onBrightnessChange(v, false) }
        )
        SwitchRow(
            "亮度跟随系统", brightness < 0f,
            "打开后不再覆盖系统亮度"
        ) { follow -> onBrightnessChange(if (follow) -1f else 0.85f, follow) }
        Text(
            "背景（${if (dark) "夜间" else "日间"}）",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            bgs.forEachIndexed { i, b ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(b.bg),
                    border = androidx.compose.foundation.BorderStroke(
                        if (i == bgIdx) 2.dp else 1.dp,
                        if (i == bgIdx) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    onClick = { onMutate { if (dark) bgDark = i else bgLight = i } },
                    modifier = Modifier.weight(1f).height(38.dp).padding(horizontal = 3.dp)
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(b.name, style = MaterialTheme.typography.labelSmall, color = Color(b.text))
                    }
                }
            }
        }
        /* ---------- 翻页方向（左手 / 右手） ---------- */
        Text(
            "翻页方向", style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            listOf("ltr" to "左手 LTR", "rtl" to "右手 RTL").forEach { (v, label) ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (prefs.turnDirection == v) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
                    onClick = { prefs.turnDirection = v },
                    modifier = Modifier.weight(1f).padding(horizontal = 3.dp)
                ) {
                    Box(Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
        Text(
            if (prefs.turnDirection == "rtl")
                "右手：点左 / 向右拖 = 下一页；点右 / 向左拖 = 上一页；仿真折痕左右镜像"
            else
                "左手：点左 / 向右拖 = 上一页；点右 / 向左拖 = 下一页",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
        )

        /* ---------- 点击区域（预设 / 自定义比例） ---------- */
        Text(
            "点击区域", style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            listOf(0 to "经典", 1 to "宽翻页", 2 to "对半分", 3 to "自定义").forEach { (v, label) ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (prefs.tapPreset == v) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
                    onClick = { prefs.tapPreset = v },
                    modifier = Modifier.weight(1f).padding(horizontal = 2.dp)
                ) {
                    Box(Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
        val rtlTip = if (prefs.turnDirection == "rtl") "（左右动作已按右手模式对调）" else ""
        Text(
            when (prefs.tapPreset) {
                1 -> "左 40% / 右 40% 翻页，中间 20% 开菜单$rtlTip"
                2 -> "左半屏 / 右半屏翻页，没有中间菜单区；长按开菜单$rtlTip"
                3 -> "左 ${prefs.tapLeftPct}% / 右 ${prefs.tapRightPct}% 翻页，其余开菜单$rtlTip"
                else -> "左 32% 上一页，右 32% 下一页，中间 36% 开菜单$rtlTip"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
        )
        if (prefs.tapPreset == 3) {
            SliderRow(
                "左侧翻页区", prefs.tapLeftPct.toFloat(), 10f, 85f, steps = 14,
                fmt = { "${Math.round(it)}%" },
                onChange = { v -> prefs.tapLeftPct = Math.round(v).toInt().coerceIn(10, 85) }
            )
            SliderRow(
                "右侧翻页区", prefs.tapRightPct.toFloat(), 10f, 85f, steps = 14,
                fmt = { "${Math.round(it)}%" },
                onChange = { v -> prefs.tapRightPct = Math.round(v).toInt().coerceIn(10, 85) }
            )
            Text(
                "左右之和不超过 100%：拖大一边会自动收小另一边；中间剩下的就是菜单区。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
            )
        }

        /* ---------- 护眼色温 ---------- */
        Text(
            "护眼 · 暖色温", style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        SliderRow(
            "色温强度", prefs.warmStrength.coerceIn(0f, 1f), 0f, 1f, steps = 9,
            fmt = { if (it <= 0.005f) "关闭" else "${Math.round(it * 100)}%" },
            onChange = { v -> prefs.warmStrength = v }
        )
        Text(
            "整页盖一层暖琥珀：白底变暖米色、夜间微暖不刺眼；菜单与看图器不受影响。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
        )

        /* ---------- 正文字体 ---------- */
        Text(
            "正文字体", style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            FontChoiceRow(
                label = "系统默认",
                selected = currentFont.isBlank(),
                onClick = { prefs.setFont(null); fontMsg = null }
            )
            fontFiles.forEach { f ->
                FontChoiceRow(
                    label = f.name + if (f.parentFile?.absolutePath == ReaderExtraPrefs.externalFontDir(ctx)?.absolutePath) "（外置目录）" else "",
                    selected = currentFont == f.absolutePath,
                    onClick = { prefs.setFont(f.absolutePath); fontMsg = null }
                )
            }
        }
        Text(
            when {
                currentFont.isBlank() -> "当前：系统默认字体"
                currentFontOk -> "当前：${File(currentFont).name}（已用于正文排版与绘制）"
                else -> "当前：${File(currentFont).name} 加载失败，已自动回退系统默认字体"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (currentFontOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                onClick = {
                    fontMsg = null
                    // 个别精简手表 ROM 没有系统文件选择器：不崩，提示改用下面的「fonts 目录 + 刷新」方式
                    val err = runCatching { fontPicker.launch(arrayOf("*/*")) }.exceptionOrNull()
                    if (err != null) fontMsg = "这台设备没有可用的文件选择器，请把字体放进 fonts 目录后点刷新"
                },
                modifier = Modifier.weight(1f).padding(end = 4.dp)
            ) {
                Box(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text("选择 .ttf / .otf", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                onClick = { fontScan++; fontMsg = null },
                modifier = Modifier.weight(1f).padding(start = 4.dp)
            ) {
                Box(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text("刷新字体目录", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
        fontMsg?.let { msg ->
            Text(
                msg,
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    msg.startsWith("已导入") -> MaterialTheme.colorScheme.primary
                    msg.startsWith("正在") -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.error
                },
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
            )
        }
        Text(
            "也可以把 .ttf / .otf 放进应用的 fonts 目录后点「刷新字体目录」：\n${ReaderExtraPrefs.fontDirHint(ctx)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
        )

        /* ---------- 竖排（基础版） ---------- */
        SwitchRow(
            "竖排（基础版）", prefs.vertical,
            "翻页 / 仿真模式：逐列自上而下、列从右向左，段首缩进两字；滚动模式与含插图章节自动按横排"
        ) { prefs.vertical = it }

        SwitchRow("文字两端对齐", settings.justify, "中文章节更整齐") { onMutate { justify = it } }
        SwitchRow(
            "共用布局", settings.sharedLayout,
            "关闭后夜间单独排版"
        ) { onMutate { sharedLayout = it } }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.End) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                onClick = onClose
            ) {
                Text("完成", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
            }
        }
    }
}

/**
 * 字体候选行：整行可点，选中项用主色容器高亮。
 * 不用横向 chips 是因为字体文件名可能很长，手表 213dp 宽一行放不下。
 */
@Composable
private fun FontChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainer,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(8.dp).background(
                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    CircleShape
                )
            )
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp).weight(1f)
            )
        }
    }
}

/* ============================================================
 * 其它设置
 * ============================================================ */
@Composable
fun OtherPanel(
    settings: Settings,
    onMutate: (Settings.() -> Unit) -> Unit,
    onApplySystem: () -> Unit,
    onClose: () -> Unit,
    /** 切到漫画模式看图；只有"这本书有插图"时才传，否则不显示这个入口 */
    onComic: (() -> Unit)? = null
) {
    settings.rev    // 订阅设置变化，改完立刻刷新
    Column(
        Modifier.fillMaxSize().padding(bottom = 8.dp)
            .padding(top = 2.dp)
    ) {
        // 屏幕方向
        Text(
            "屏幕方向", style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            listOf("auto" to "跟随系统", "portrait" to "竖屏", "landscape" to "横屏").forEach { (v, label) ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (settings.orientation == v) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
                    onClick = { onMutate { orientation = v }; onApplySystem() },
                    modifier = Modifier.weight(1f).padding(horizontal = 3.dp)
                ) {
                    Box(Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        Text(label, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        SwitchRow(
            "自动翻页", settings.autoSeconds > 0,
            "按间隔自动翻页"
        ) { on ->
            // 关闭只是把秒数归零，autoRemember 留着上次的值，下次打开直接回到原速度
            onMutate { autoSeconds = if (on) autoRemember else 0 }
        }
        if (settings.autoSeconds > 0) {
            SliderRow(
                "翻页间隔",
                settings.autoSeconds.toFloat().coerceIn(1f, 30f),
                1f, 30f,
                // steps = 0 → 无级连续调节：以前只有 0/5/10/20/30/60 几个死档，
                // 想要 8 秒、12 秒根本调不出来
                steps = 0,
                fmt = { "${Math.round(it)} 秒" },
                onChange = { v ->
                    val sec = Math.round(v).toInt().coerceIn(1, 30)
                    onMutate { autoSeconds = sec; autoRemember = sec }
                }
            )
        }
        SwitchRow("阅读时常亮", settings.keepScreenOn, "屏幕超时") { onMutate { keepScreenOn = it }; onApplySystem() }
        SwitchRow("隐藏状态栏", settings.hideStatusbar, "全屏沉浸式阅读") { onMutate { hideStatusbar = it }; onApplySystem() }
        SwitchRow("音量键翻页", settings.volumeKeys, "音量上/下 = 上/下一章") { onMutate { volumeKeys = it } }
        SwitchRow("点击屏幕两侧翻页", settings.tapPaging, "关闭后点击只用来开关菜单") { onMutate { tapPaging = it } }
        SwitchRow("底部状态栏", settings.showStatusBar, "正文最下方显示一条细状态栏") { onMutate { showStatusBar = it } }
        if (settings.showStatusBar) {
            // 子项：靠 indent 参数真正缩进，而不是在标题里塞一个「·」假缩进
            SwitchRow("显示百分比", settings.statusPercent, "读到全书的百分之多少", indent = true) { onMutate { statusPercent = it } }
            SwitchRow("显示时间", settings.statusTime, "显示当前时间，看书时不用退出去看表", indent = true) { onMutate { statusTime = it } }
        }
        SwitchRow("圆屏安全边距", settings.roundScreen, "圆屏手表请打开") { onMutate { roundScreen = it }; onApplySystem() }

        // 漫画模式：只对"这本书里有图"的书显示。
        // 不靠自动判断，是因为"一章一张整页图 + 两千多字"这种书到底是当漫画看还是当小说读，
        // 只有读者自己知道 —— 给个入口让他随时切，比猜准得多。
        if (onComic != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                onClick = { onClose(); onComic() },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(
                        "用漫画模式看图",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        "一屏一张，点右侧翻页、双击放大",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
    }
}

/* ============================================================
 * 朗读设置
 * ============================================================ */
@Composable
fun SpeakPanel(
    settings: Settings,
    speakerAvailable: Boolean,
    speaking: Boolean,
    /** 当前实际生效的引擎名，显示给用户看 */
    engineName: String = "",
    /** 机器上装了哪些 TTS 引擎：包名 -> 显示名 */
    engines: Map<String, String> = emptyMap(),
    onMutate: (Settings.() -> Unit) -> Unit,
    onToggleSpeak: () -> Unit,
    onClose: () -> Unit
) {
    settings.rev    // 订阅设置变化，改完立刻刷新
    var showEngines by remember { mutableStateOf(false) }
    // ⚠️ 不要在这里加 verticalScroll：外层 PanelShell 已经套了一层，
    // 两层的 maxHeight 都是 infinity，Compose 会直接抛
    // "Vertically scrollable component was measured with an infinity maximum height"。
    Column(Modifier.fillMaxSize()) {
        if (!speakerAvailable) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    "本机没有 TTS 引擎，朗读可能没声音",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(8.dp)
                )
            }
        }

        /* ---------------- 朗读引擎 ---------------- */
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            Column(Modifier.padding(10.dp)) {
                Text("朗读引擎", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    listOf(
                        "auto" to "自动",
                        "builtin" to "内置",
                        "system" to "系统"
                    ).forEach { (v, label) ->
                        val on = settings.ttsEngine == v
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = if (on) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                            onClick = { onMutate { ttsEngine = v } },
                            modifier = Modifier.weight(1f).padding(horizontal = 3.dp)
                        ) {
                            Text(
                                label, style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                            )
                        }
                    }
                }
                Text(
                    "正在使用：" + engineName.ifBlank { "—" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
                // 只在选了「系统」之后才需要指定具体引擎
                if (settings.ttsEngine == "system") {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        onClick = { showEngines = !showEngines },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (settings.ttsPackage.isBlank()) "系统默认"
                                else engines[settings.ttsPackage] ?: settings.ttsPackage,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text("▾", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (showEngines) {
                        val opts = listOf("" to "系统默认") + engines.toList()
                        opts.forEach { (pkg, label) ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (settings.ttsPackage == pkg)
                                    MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = {
                                    onMutate { ttsPackage = pkg }
                                    showEngines = false
                                },
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                            ) {
                                Text(
                                    label, style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                        if (engines.isEmpty()) {
                            Text(
                                "没检测到已安装的 TTS 引擎",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        SliderRow(
            "朗读语速", settings.speechRate, 0.5f, 1.5f, steps = 9,
            fmt = { String.format(java.util.Locale.ROOT, "%.2f 倍", it) },
            onChange = { v -> onMutate { speechRate = v } }
        )
        SwitchRow("朗读时保持常亮", settings.keepOnSpeaking) { onMutate { keepOnSpeaking = it } }
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (speaking) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                onClick = { onToggleSpeak(); onClose() },
                modifier = Modifier.weight(1f)
            ) {
                Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(if (speaking) "停止朗读" else "开始朗读", style = MaterialTheme.typography.labelMedium)
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                onClick = onClose,
                modifier = Modifier.weight(1f)
            ) {
                Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text("返回阅读", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Text(
            "读完本页自动翻下一页，退出自动停止。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp)
        )
    }
}


/** 竖向滑杆（Slider 只有横向版本，这里自绘一个） */
@Composable
private fun VerticalSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    activeColor: Color = MaterialTheme.colorScheme.primary
) {
    val track = trackColor
    val active = activeColor
    Box(
        modifier = modifier
            .width(36.dp)
            .height(120.dp)
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, _ ->
                    val frac = 1f - (change.position.y / size.height.toFloat())
                    onValueChange(frac.coerceIn(0.05f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    val frac = 1f - (pos.y / size.height.toFloat())
                    onValueChange(frac.coerceIn(0.05f, 1f))
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val r = 7.dp.toPx()
            val top = r
            val bottom = size.height - r
            val stroke = 6.dp.toPx()
            drawLine(track, Offset(cx, top), Offset(cx, bottom), strokeWidth = stroke, cap = StrokeCap.Round)
            val y = bottom - (bottom - top) * value
            drawLine(active, Offset(cx, y), Offset(cx, bottom), strokeWidth = stroke, cap = StrokeCap.Round)
            drawCircle(color = active, radius = r, center = Offset(cx, y))
        }
    }
}
