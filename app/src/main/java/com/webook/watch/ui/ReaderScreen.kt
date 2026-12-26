package com.webook.watch.ui

import com.webook.watch.R

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.webook.watch.data.Bookmark
import com.webook.watch.data.Chapter
import com.webook.watch.data.ImageRef
import com.webook.watch.data.ReaderExtraPrefs
import com.webook.watch.data.SearchHit
import com.webook.watch.data.Settings
import com.webook.watch.data.chapterFitsBook
import com.webook.watch.data.collectImages
import com.webook.watch.data.parseImagePara
import com.webook.watch.data.paraFitsChapter
import com.webook.watch.text.Page
import com.webook.watch.text.PageLine
import com.webook.watch.text.PagePacker
import com.webook.watch.text.LineBreaker
import com.webook.watch.text.readerPaint
import com.webook.watch.tts.Speaker
import com.webook.watch.ui.reader.TapZone
import com.webook.watch.ui.reader.curlShouldCommit
import com.webook.watch.ui.reader.isForwardDrag
import com.webook.watch.ui.reader.resolveTapZone
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/** 阅读页可能打开的面板 */
private enum class Panel { NONE, TOC, SEARCH, TYPO, OTHER, SPEAK }

@Composable
fun ReaderScreen(
    title: String,
    chapters: List<Chapter>,
    /** epub 原文件路径：插图要按需从它里面读（为 null 时插图显示占位框） */
    bookPath: String? = null,
    settings: Settings,
    speaker: Speaker,
    dark: Boolean,
    initialChapter: Int,
    initialPage: Int,
    /**
     * 精确续读位置：段落号 + 段内字符偏移（-1 = 没有，退回按页码）。
     * 比页码可靠：页码是排版产物，换个字号/行距/屏幕就漂了。
     */
    initialPara: Int = -1,
    initialCharStart: Int = 0,
    bookmarks: List<Bookmark>,
    /** 章、页、段、段内偏移、全书进度 0~1 */
    onProgress: (Int, Int, Int, Int, Float) -> Unit,
    /** 记下「这一章停在哪」；para 是段号、charStart 是段内偏移。切章前会为旧章补记一次。 */
    onChapterProgress: (chapter: Int, para: Int, charStart: Int) -> Unit = { _, _, _ -> },
    /** 查「这一章上次停在哪」；没读过返回 null */
    chapterSpot: (chapter: Int) -> Pair<Int, Int>? = { null },
    onBack: () -> Unit,
    onMutate: (Settings.() -> Unit) -> Unit, // 改设置并立即生效
    onThemeToggle: () -> Unit,
    onBrightness: (Float) -> Unit,
    /** 屏幕方向 / 状态栏 / 常亮 / 圆屏边距这类跟窗口有关的开关，改完必须真正应用一次 */
    onApplySystem: () -> Unit,
    onAddBookmark: (Bookmark) -> Unit,
    onRemoveBookmark: (Int) -> Unit,
    onRegisterTurn: ((Boolean) -> Unit) -> Unit,  // 注册音量键翻页回调（null 表示注销）
    /**
     * 注册「立刻把进度落盘」的回调。
     * 界面被收起 / Activity 进 onStop 时调用 —— 防抖还没到点就切走或划掉任务卡，
     * 也能保证最后一次读到哪儿被写进磁盘，而不是等到下次翻开才发现回到老地方。
     */
    onRegisterFlush: ((() -> Unit)?) -> Unit = {},
    /** 切到漫画模式；null 表示这本书没有插图，不显示入口 */
    onComic: (() -> Unit)? = null
) {
    var chapterIdx by remember { mutableIntStateOf(initialChapter.coerceIn(0, chapters.lastIndex.coerceAtLeast(0))) }
    var pageIdx by remember { mutableIntStateOf(initialPage) }
    var lines by remember { mutableStateOf<List<PageLine>>(emptyList()) }
    var pages by remember { mutableStateOf<List<Page>>(emptyList()) }
    /**
     * 当前 [lines] / [pages] 属于第几章。
     *
     * 切章后排版（LineBreaker）是**异步**的，中间有个窗口：章号已经换成新的，
     * 行表还是旧章的。这期间如果照常上报进度，就会存下「新章号 + 旧章段落号」的脏档案，
     * 下次打开会跳到莫名其妙的位置。进度上报前拿它对一下，不一致就宁可不报。
     */
    /*
     * 定位是否已经完成。
     *
     * ⚠️ 没有它会丢阅读进度：打开书的头 500ms 里 pageIdx/lineAtTop 还是初始的 0，
     * 而进度上报的防抖计时器已经跑起来了 —— 先把 (0,0) 写进存档，恢复逻辑再去读，
     * 读到的就是 0。用户看到的就是「退出再进来，回到本章开头」。
     * 同理 onDispose 在界面被收起时会 flush，那一刻位置也可能还没就位。
     */
    /*
     * 哪一章已经完成定位。不能只用一个布尔：ReaderScreen 可能先进旧章节、再换成
     * 存档里的章节（两次组合共用同一批 remember），布尔在第一次就被置 true，
     * 于是第二次的 0 位置被当成"已就位"写进存档 —— 章内位置依旧是丢的。
     */
    var restoreDoneChapter by remember { mutableStateOf(-1) }
    /**
     * 待执行的滚动目标行号。
     *
     * 布局算完当场调 scrollToItem 是没用的：那一刻组合还没把新章的 items 换上去，
     * 紧接着新 items 带着全新 key 落地，LazyColumn 找不到可锚定的旧 key，
     * 就把位置重置回 0 —— 章内阅读位置就是这么丢的。
     * 改成先记下来，交给 ScrollBody 在布局完成后再滚。
     */
    var pendingScrollLine by remember { mutableStateOf<Int?>(null) }
    var laidOutChapter by remember {
        mutableIntStateOf(if (chapterFitsBook(chapters, initialChapter)) initialChapter else 0)
    }
    var showOverlay by remember { mutableStateOf(false) }
    /** 首次进入时要恢复到的精确位置（段落 + 段内偏移）；null 表示这次不用精确恢复 */
    var pendingRestore by remember {
        mutableStateOf(if (initialPara >= 0) initialPara to initialCharStart else null)
    }
    /** 底部状态栏里显示的当前时间（每分钟刷新一次就够） */
    var clock by remember { mutableStateOf("") }
    var speaking by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    /** 正在放大查看的插图（null = 没在放大）。手表屏小，正文里的图看不清细节，点开看大图 */
    var zoomImage by remember { mutableStateOf<ImageRef?>(null) }
    /**
     * 全书插图序列（按阅读顺序、已去重）。查看器打开后靠它做「上一张 / 下一张」。
     *
     * ⚠️ 原先写成 `remember(chapters) { collectImages(chapters) }`，注释还说
     * 「几万段也不过几毫秒」—— 实测**完全是错的**：
     * 那本 1102 章 / 每章 53 段的书有近 6 万段，在华为手表上要 **2.7 秒**，
     * 而这发生在 remember 里，也就是**主线程的组合过程**中，
     * 结果是每次点开插图、每次进阅读页都会卡住两三秒。
     * 现在改为后台线程算，算完再赋值；期间看图为空，到齐后自动补上。
     */
    var galleryImages by remember(chapters) { mutableStateOf<List<ImageRef>>(emptyList()) }
    LaunchedEffect(chapters) {
        galleryImages = withContext(Dispatchers.Default) { collectImages(chapters) }
    }

    // 订阅设置变化：设置一改，本页（含各个面板）就会重新读取最新的值
    settings.rev

    /*
     * 阅读细节设置（2.0.4）：翻页方向 / 点击区域 / 护眼色温 / 导入字体 / 基础竖排。
     * 存在独立的 ReaderExtraPrefs（自己的 SharedPreferences + rev），不动老的 Settings，
     * 所以 MainActivity 不用改：ReaderScreen 与 TypoPanel 各自从 Context 拿同一个单例即可。
     */
    val readerCtx = LocalContext.current
    val prefs = remember { ReaderExtraPrefs.get(readerCtx) }
    prefs.rev    // 订阅扩展设置：任何一项改了都会让本页重新取下面这些值
    val rtl = prefs.turnDirection == "rtl"
    val warmStrength = prefs.warmStrength.coerceIn(0f, 1f)
    val verticalPref = prefs.vertical
    val fontPath = prefs.fontPath
    val fontEpoch = prefs.fontEpoch
    /** 自定义正文字体；null = 系统默认（没导入 / 文件丢了 / 解析失败都回退到这里） */
    val customTypeface = remember(fontPath, fontEpoch) { ReaderExtraPrefs.loadTypeface(fontPath) }
    /** 竖排是否真的应用在当前这份排版结果上（含图章节 / 滚动模式会退回横排） */
    var verticalApplied by remember { mutableStateOf(false) }

    // 首次进入给一次操作说明，之后不再打扰
    var tip by remember { mutableStateOf(if (settings.readerTipsShown) null else FIRST_TIP) }
    var searching by remember { mutableStateOf(false) }
    var hits by remember { mutableStateOf(listOf<SearchHit>()) }
    /** 搜索任务的失效标记：换关键词时自增，旧任务看到不一致就自行退出 */
    var searchToken by remember { mutableStateOf(0) }

    /** 待定位：章节跳转后要落到哪一页（para=按段落找，page=直接页码） */
    var pendingPara by remember { mutableStateOf<Int?>(null) }
    var pendingPage by remember { mutableStateOf<Int?>(null) }

    /* ---- 滑动阅读（整章连续滚动）---- */
    val scrollMode = settings.readMode == "scroll"
    val scroller = rememberLazyListState()
    /** 当前阅读到第几行（滚动模式用来算进度、续读） */
    var lineAtTop by remember { mutableIntStateOf(0) }

    val scope = rememberCoroutineScope()
    val slide = remember { Animatable(0f) }   // 翻页横向滑动动画
    /*
     * 仿真翻页（readMode == "curl"）：手指跟手拖动卷页 / 折痕。
     *
     * 状态约定（拖动与自动翻页共用同一套绘制）：
     *   curlFrom = 当前已提交的页（pageIdx），curlTo = 目标页，curlDir = +1 下一页 / -1 上一页。
     *   pageIdx 只在「提交」真正完成时才更新到 curlTo —— 松手弹回时页面不动。
     *   拖动中进度取 curlDragP（指针每动一次同步更新，零延迟）；松手后的提交/弹回动画取 curlP。
     *   curlJob / curlSeq 用来防止旧动画被取消后的 finally 清掉新一轮的状态。
     */
    val curlP = remember { Animatable(0f) }
    var curlFrom by remember { mutableIntStateOf(-1) }
    var curlTo by remember { mutableIntStateOf(-1) }
    var curlDir by remember { mutableIntStateOf(0) }   // 1 = 下一页，-1 = 上一页
    var curlDragging by remember { mutableStateOf(false) }
    var curlDragP by remember { mutableFloatStateOf(0f) }
    var curlJob by remember { mutableStateOf<Job?>(null) }
    val curlSeq = remember { intArrayOf(0) }
    LaunchedEffect(chapterIdx) {
        curlSeq[0]++
        curlJob?.cancel()
        curlFrom = -1; curlTo = -1; curlDir = 0
        curlDragging = false; curlDragP = 0f
        runCatching { curlP.snapTo(0f) }
    }
    // 切回普通翻页 / 滑动时，把可能还在跑的仿真动画收掉，避免两套绘制叠在一起
    LaunchedEffect(settings.readMode) {
        if (settings.readMode != "curl") {
            curlSeq[0]++
            curlJob?.cancel()
            curlFrom = -1; curlTo = -1; curlDir = 0
            curlDragging = false; curlDragP = 0f
            runCatching { curlP.snapTo(0f) }
        }
    }

    val density = LocalDensity.current
    /** 松手速度阈值（px/s，按 dp 换算，不随屏幕密度漂） */
    val flingPxPerSec = with(density) { 420.dp.toPx() }
    val bg = (if (dark) ReaderBackgrounds.dark else ReaderBackgrounds.light)
        .let { if (dark) it[settings.bgDark.coerceIn(it.indices)] else it[settings.bgLight.coerceIn(it.indices)] }
    val textColor = Color(bg.text)
    val fontSizePx = with(density) { settings.fontSizeOf(dark).sp.toPx() }
    val lineHeightPx = fontSizePx * settings.lineSpacingOf(dark)
    val paraGapPx = lineHeightPx * 0.6f
    /** 竖排的列距：跟着行距滑杆走一点（默认 1.7 → 约 1.33 字宽一列） */
    val verticalColW = fontSizePx * (settings.lineSpacingOf(dark) * 0.78f).coerceIn(1.08f, 1.55f)
    val paint = remember(fontSizePx, textColor, customTypeface) {
        readerPaint(fontSizePx, textColor.toArgb()).apply {
            // 导入字体成功才换；null（没选 / 文件丢了 / 解析失败）保持系统默认
            if (customTypeface != null) typeface = customTypeface
        }
    }
    val justify = settings.justify

    /* ---- 进度：按「字符数」算，而不是按页码 ---- */
    val chapterChars = remember(chapters) {
        chapters.map { ch -> ch.paragraphs.sumOf { it.length }.coerceAtLeast(1) }
    }
    val totalChars = remember(chapterChars) { chapterChars.sum().coerceAtLeast(1) }

    /** 第 chIdx 章、第 para 段、段内第 cs 个字符 —— 占全书的百分之多少 */
    fun progressOf(chIdx: Int, para: Int, cs: Int): Float {
        var done = 0
        for (i in 0 until chIdx.coerceIn(0, chapterChars.size)) done += chapterChars[i]
        var inChapter = 0
        chapters.getOrNull(chIdx)?.let { ch ->
            for (i in 0 until para.coerceIn(0, ch.paragraphs.size)) inChapter += ch.paragraphs[i].length
        }
        return ((done + inChapter + cs).toFloat() / totalChars).coerceIn(0f, 1f)
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(bg.bg))) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        // 圆屏时正文边距收一点：外层已经按短边留了安全区（上下约 7%、左右约 2.8%），
        // 这里再叠 14dp 会让本来就窄的版面更挤。方屏维持原来的 14/12。
        /*
         * 圆屏左右边距：按圆弧算，但只看**正文实际占的那段高度**。
         *
         * 两个坑都踩过：
         *  1. 固定 9dp —— 靠近上下端的行会跑出圆外；
         *  2. 从 y=0 算到底 —— y=0 处圆宽为 0，算出内缩 70dp，正文被挤成一列单字。
         * 正确做法：正文上下各留 28dp（圆端本来该空着），只在这段里取最窄处。
         */
        // 圆屏正文的上下留白：上下各一条弧带，状态栏（百分比/时间）就住在那里面
        val roundVPadDp = 42f
        val padX = with(density) {
            if (settings.roundScreen) {
                val cfg0 = androidx.compose.ui.platform.LocalConfiguration.current
                val shortDp = minOf(cfg0.screenWidthDp, cfg0.screenHeightDp).toFloat()
                CircleSafeArea.horizontalInsetAt(
                    shortDp, roundVPadDp,
                    (shortDp - roundVPadDp * 2f).coerceAtLeast(1f)
                ).toPx()
            } else 14.dp.toPx()
        }
        // 正文上边距：圆屏要把顶部那条弧带给状态栏让出来
        val padY = with(density) {
            if (settings.roundScreen) roundVPadDp.dp.toPx() else 12.dp.toPx()
        }
        val textW = wPx - padX * 2
        // 底部状态栏（百分比 / 时间）占掉一行，正文相应让出空间，免得盖住字
        val showBar = settings.showStatusBar && (settings.statusPercent || settings.statusTime)
        val statusH = if (showBar) lineHeightPx * 1.15f else 0f
        val bodyH = (hPx - padY * 2 - statusH).coerceAtLeast(lineHeightPx * 3f)

        // 插图：zip 内路径 -> 解码好的位图（值是 null 表示文件不在或解码失败，画占位框）
        //
        // ⚠️ 必须有上限。缓存原本只增不减，翻完一本插图多的书（比如 1100 章、每章一张整页图的
        // 漫画 epub），一千多张 Bitmap 全常驻内存 —— 手表只有 96MB 堆，必 OOM。
        // 按屏宽解码后单张约 200KB，留 12 张够用（当前页 + 前后几页），再多纯属浪费。
        val imgCache = remember { mutableStateMapOf<String, android.graphics.Bitmap?>() }
        val imagePaint = remember { android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG) }
        // 一张插图最多占版面高度的 62%，再长就等比缩小，免得一整页只有一张图
        val maxImgH = bodyH * 0.62f

        // 预取当前页用到的插图（翻页模式一页最多一两张；滑动模式看当前滚动位置附近）
        LaunchedEffect(pageIdx, lines, bookPath, textW, scrollMode, lineAtTop / 40) {
            val range = if (scrollMode) {
                (lineAtTop - 40).coerceAtLeast(0)..(lineAtTop + 120).coerceAtMost(lines.size - 1)
            } else {
                val p = pages.getOrNull(pageIdx) ?: return@LaunchedEffect
                p.start..(p.end - 1).coerceAtLeast(p.start)
            }
            for (i in range) {
                val ref = lines.getOrNull(i)?.img ?: continue
                if (imgCache.containsKey(ref.path)) continue
                val b = withContext(Dispatchers.IO) {
                    EpubImages.load(bookPath, ref, lines[i].imgW.toInt())
                }
                imgCache[ref.path] = b
                // 超出上限就淘汰最早插入的那张（LinkedHashMap 语义：keys.first 就是最旧的）
                while (imgCache.size > MAX_IMG_CACHE) {
                    val oldest = imgCache.keys.firstOrNull() ?: break
                    imgCache.remove(oldest)
                }
            }
        }

        // 排版（章节/字号/尺寸/字体/竖排变化时重算）
        LaunchedEffect(
            chapterIdx, fontSizePx, settings.lineSpacingOf(dark), wPx, hPx, scrollMode, statusH,
            customTypeface, verticalPref, padX, padY, textW, bodyH
        ) {
            val ch = chapters.getOrNull(chapterIdx) ?: return@LaunchedEffect
            launch {
                // 重排前先记下「当前停在哪个字」——改字号/行距/开关状态栏之后，
                // 排版结果会变，但那个字不会变，靠它把读者放回原处，不会莫名跳页。
                // 但只有"行表确实属于当前这一章"时才敢记：切章的这一刻 lines 还是上一章的，
                // 拿它的段落号当锚点，等于把旧章的段号安到新章头上。
                val anchor = if (laidOutChapter == chapterIdx) {
                    lines.getOrNull(
                        if (scrollMode) lineAtTop else (pages.getOrNull(pageIdx)?.start ?: 0)
                    )?.let { it.paraIndex to it.charStart }
                } else null

                /*
                 * 竖排（基础版）：只对翻页 / 仿真模式下的纯文字章节生效。
                 * 含插图章节、滚动模式一律退回横排 —— 滚动模式是 LazyColumn 的横向绘制管线，
                 * 插图行在竖排里也没有可用的旋转绘制；宁可整章回退，也不丢图。
                 */
                val useVertical = verticalPref && !scrollMode &&
                    ch.paragraphs.none { parseImagePara(it) != null }
                val ls = if (useVertical) {
                    // 把「列高 bodyH」当作每列可用的长度：breakText 按字宽切列；
                    // 段首列缩进两个字（firstLineIndent 在竖排里就是列顶缩进）。
                    LineBreaker.layout(ch.paragraphs, paint, bodyH, paint.textSize * 2, 0f)
                } else {
                    LineBreaker.layout(ch.paragraphs, paint, textW, paint.textSize * 2, maxImgH)
                }
                // 竖排按「列」横向装页：每列占 verticalColW，一页宽 textW；段首列靠缩进区分，不再加段间距
                val ps = if (useVertical) {
                    PagePacker.pack(ls, textW, verticalColW, 0f)
                } else {
                    PagePacker.pack(ls, bodyH, lineHeightPx, paraGapPx)
                }
                lines = ls
                pages = ps
                verticalApplied = useVertical
                laidOutChapter = chapterIdx      // 行表已换成这一章的，之后才能上报进度
                // 定位优先级：段落跳转（搜索）> 页码（书签/目录）> 精确位置（续读/重排）
                // pendingRestore 要先验一下段落号是不是属于这一章 —— 存档脏了（章号与段落号
                // 来自不同的章）就丢掉它，退回页码恢复，免得跳到书中部。
                val para = pendingPara?.takeIf { paraFitsChapter(chapters, chapterIdx, it) }
                val pg = pendingPage
                /*
                 * 恢复位置有三个来源，按优先级：
                 *   1. pendingRestore：本次会话里由目录/书签/搜索下发的临时指令；
                 *   2. initialPara：从存档带进来的续读位置 —— **必须留作兜底**。
                 *      ReaderScreen 有可能被组合两次（先进旧章节、进度加载完再换成正确的章），
                 *      pendingRestore 在第一次就已被消费掉，第二次进来它是 null，
                 *      没有这条兜底，章内阅读位置就丢了，只剩章首。
                 *   3. anchor：同章内重排（改字号/行距）时把读者放回原处。
                 */
                val fromSaved =
                    if (restoreDoneChapter != chapterIdx && chapterIdx == initialChapter && initialPara >= 0 &&
                        paraFitsChapter(chapters, chapterIdx, initialPara)
                    ) initialPara to initialCharStart else null
                val restore = pendingRestore?.takeIf { paraFitsChapter(chapters, chapterIdx, it.first) }
                    ?: fromSaved
                    ?: anchor
                pendingPara = null
                pendingRestore = null
                /** 续读/搜索跳转定位到的具体某一行；页首只在没有精确目标时兜底 */
                var exactLine: Int? = null
                when {
                    para != null -> {
                        val li = ls.indexOfFirst { it.paraIndex == para }
                        exactLine = li.takeIf { it >= 0 }
                        pageIdx = if (li >= 0) ps.indexOfFirst { it.start <= li && li < it.end }.coerceAtLeast(0) else 0
                        pendingPara = null
                    }
                    pg != null -> { pageIdx = pg.coerceIn(0, (ps.size - 1).coerceAtLeast(0)); pendingPage = null }
                    restore != null -> {
                        pendingRestore = null
                        val li = findLineFor(ls, restore.first, restore.second)
                        exactLine = li.takeIf { it >= 0 }
                        pageIdx = if (li >= 0) ps.indexOfFirst { it.start <= li && li < it.end }.coerceAtLeast(0) else 0
                    }
                    else -> pageIdx = pageIdx.coerceIn(0, (ps.size - 1).coerceAtLeast(0))
                }
                restoreDoneChapter = chapterIdx   // 本章定位就位，之后才允许上报
                // 滑动模式：把"第几页"换算成"第几行"，然后滚到那儿
                if (scrollMode) {
                    val targetLine = restoreScrollTopLine(pageIdx, ps, exactLine)
                    lineAtTop = targetLine
                    pendingScrollLine = targetLine      // 等布局落地后再滚（见状态定义处）
                }
            }
        }

        /**
         * 手动翻页的「计数信号」：每手动翻一次就 +1，正在跑的自动翻页计时器随之重启。
         * 自动翻页自己翻的页**不**加，否则会自己把自己的计时器打断。
         */
        var autoTick by remember { mutableIntStateOf(0) }

        // 自动翻页倒计时（毫秒）：用于屏幕边缘那圈进度，以及菜单里的读数
        var autoLeftMs by remember { mutableLongStateOf(0L) }
        var autoTotalMs by remember { mutableLongStateOf(0L) }

        // 朗读时正在念的那一行（全书行号，-1 = 不高亮）
        var speakLine by remember { mutableIntStateOf(-1) }
        val highlightColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
        val highlightArgb = highlightColor.toArgb()
        // 左侧那道竖条用不透明主色：淡底 + 实条，才在 OLED 上"看得清"又不过分抢眼
        val highlightAccentArgb = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f).toArgb()

        /**
         * 把当前章读到哪儿记下来（段号 + 段内偏移）。
         *
         * 只在「行表确实属于当前这一章」时才记 —— 切章瞬间 lines 还是上一章的，
         * 拿它算出来的段号安到新章头上就错了。
         */
        fun rememberChapterSpot() {
            if (laidOutChapter != chapterIdx) return
            val idx = if (scrollMode) lineAtTop else (pages.getOrNull(pageIdx)?.start ?: 0)
            val ln = lines.getOrNull(idx.coerceIn(0, (lines.size - 1).coerceAtLeast(0))) ?: return
            onChapterProgress(chapterIdx, ln.paraIndex, ln.charStart)
        }

        /**
         * 统一切章口 —— **所有**换章的地方都必须走这里，不要就地写 `chapterIdx++`。
         *
         * 切章不只是改两个数字：
         * 1. 滑动模式的可视位置由 LazyColumn 和 [lineAtTop] 决定，旧行号不归零的话，
         *    重排跑完之前进度上报会拿旧章的行号当成新章的位置 —— 用户看到的就是
         *    「点下一章，进度莫名其妙跳一下」；
         * 2. [pendingPage] / [pendingPara] / [pendingRestore] 是上一次定位留下的指令，
         *    不清掉的话会跟着切到下一章去定位；
         * 3. 立刻 scrollToItem(0, 0) 把列表钉回顶部，同时**掐断**正在跑的惯性滚动，
         *    否则旧章的 fling 会继续把新章往下带。
         */
        fun gotoChapter(n: Int) {
            val t = n.coerceIn(0, chapters.lastIndex.coerceAtLeast(0))
            if (t == chapterIdx) return
            // 离开这一章之前，先把「停在哪儿」记到它自己名下 —— 回头跳回来能接着读
            rememberChapterSpot()
            chapterIdx = t
            pageIdx = 0
            lineAtTop = 0
            pendingPage = null
            pendingPara = null
            pendingRestore = null
            /*
             * 这一章以前读过就接着上次的位置，没读过才从头开始。
             *
             * 只认"这一章自己的记录"，不拿全书进度顶 —— 否则从第 50 章跳回第 3 章，
             * 会按全书百分比落在第 3 章中段，而不是第 3 章上次停的地方。
             */
            chapterSpot(t)?.let { (para, cs) ->
                if (paraFitsChapter(chapters, t, para)) pendingRestore = para to cs
            }
            if (scrollMode) scope.launch { scroller.scrollToItem(0, 0) }
        }

        /**
         * 自动翻页 / 点按 / 音量键触发的仿真翻页：从 0 动画到 1，动画完成后才把 pageIdx 提交到 target。
         * 手指拖动松手走的是另一条路（从当前进度继续），见绘制修饰符里的 curl 拖动手势。
         * 每次启动先 ++curlSeq：被取消的旧动画在 finally 里看到序号变了就不再清状态。
         */
        fun animateCurl(target: Int, dir: Int) {
            val my = ++curlSeq[0]
            curlJob?.cancel()
            curlDragging = false
            curlDragP = 0f
            curlFrom = pageIdx
            curlTo = target
            curlDir = dir
            curlJob = scope.launch {
                try {
                    curlP.snapTo(0f)
                    curlP.animateTo(1f, tween(CURL_TURN_MS, easing = LinearEasing))
                    if (curlSeq[0] == my) pageIdx = target
                } finally {
                    if (curlSeq[0] == my) {
                        curlFrom = -1; curlTo = -1; curlDir = 0
                        curlDragging = false; curlDragP = 0f
                        runCatching { curlP.snapTo(0f) }
                    }
                }
            }
        }

        /** 仿真模式下「这一翻最终要落到哪一页」：动画进行中算上还没提交的目标页，连点不丢页 */
        fun curlLogicalPage(): Int = if (curlFrom >= 0 && curlTo >= 0) curlTo else pageIdx

        /** 打断仿真动画并回到「只有 pageIdx 这一页」的静止态（不能在这里 suspend，进度归零交给下一次启动时做） */
        fun dropCurlAnimation() {
            curlSeq[0]++
            curlJob?.cancel()
            curlFrom = -1; curlTo = -1; curlDir = 0
            curlDragging = false; curlDragP = 0f
        }

        fun goNext(auto: Boolean = false) {
            if (pages.isEmpty()) return
            if (!auto) autoTick++
            if (scrollMode) {                       // 滑动模式：往下滚一屏
                // 用固定 380ms 的线性动画（默认 spring 又慢又拖），滚完如果已经到底，
                // 自动接上下一章 —— 否则自动翻页会在章末无声无息地"失灵"（1.0.24 的坑）
                scope.launch {
                    val chAtStart = chapterIdx      // 记住出发的章，动画结束时要确认还在这一章
                    // 自动翻页一次只滚 0.55 屏、手动仍 0.92 屏：
                    // 自动是陪着读，滚太快会追不上；多留重叠行才好跟
                    val scrollFrac = if (auto) 0.55f else 0.92f
                    scroller.animateScrollBy(hPx * scrollFrac, tween(SCROLL_TURN_MS, easing = LinearEasing))
                    // ⚠️ 必须核对 chapterIdx：动画要跑 380ms，这期间用户可能已经点了"下一章"。
                    // 早先没核对，新章（往往很短）立刻就是"滚到底"，于是**一次点击连翻两章**。
                    if (chapterIdx == chAtStart && !scroller.canScrollForward && chAtStart < chapters.size - 1) {
                        gotoChapter(chAtStart + 1)
                    }
                }
                return
            }
            if (settings.readMode == "curl") {
                val logical = curlLogicalPage()
                if (logical < pages.size - 1) {
                    // 目标页还在本章内：真·仿真卷页
                    animateCurl(logical + 1, 1)
                    return
                }
                // 已经是本章最后一页：跨章不卷页，回退到普通切章（横向滑入 + gotoChapter）
                dropCurlAnimation()
                pageIdx = logical
            }
            scope.launch { slide.snapTo(if (prefs.turnDirection == "rtl") -wPx else wPx); slide.animateTo(0f, tween(220)) }
            if (pageIdx < pages.size - 1) { pageIdx++ }
            else if (chapterIdx < chapters.size - 1) gotoChapter(chapterIdx + 1)
        }
        fun goPrev() {
            if (pages.isEmpty()) return
            autoTick++
            if (scrollMode) {                       // 滑动模式：往上滚一屏
                scope.launch {
                    scroller.animateScrollBy(-hPx * 0.92f, tween(SCROLL_TURN_MS, easing = LinearEasing))
                }
                return
            }
            if (settings.readMode == "curl") {
                val logical = curlLogicalPage()
                if (logical > 0) {
                    animateCurl(logical - 1, -1)
                    return
                }
                // 本章第一页再往前：跨章回退到普通切章
                dropCurlAnimation()
                pageIdx = logical
            }
            scope.launch { slide.snapTo(if (prefs.turnDirection == "rtl") wPx else -wPx); slide.animateTo(0f, tween(220)) }
            if (pageIdx > 0) { pageIdx-- }
            else if (chapterIdx > 0) gotoChapter(chapterIdx - 1)
        }


        // 音量键翻页：把翻页函数注册给 Activity
        DisposableEffect(Unit) {
            onRegisterTurn { next -> if (next) goNext() else goPrev() }
            onDispose { onRegisterTurn { } }
        }

        // 正文：滑动模式 = 整章连续滚动；翻页模式 = 一屏一页（canvas 逐行绘制）
        if (scrollMode) {
            ScrollBody(
                lines = lines,
                paint = paint,
                lineHeightPx = lineHeightPx,
                paraGapPx = paraGapPx,
                padX = padX,
                padY = padY,
                textW = textW,
                justify = justify,
                imgCache = imgCache,
                imagePaint = imagePaint,
                scroller = scroller,
                onLineAtTop = { ln ->
                    lineAtTop = ln
                    // 同步页码：菜单里的进度、书签、朗读都还按"页"来
                    val pi = pages.indexOfFirst { it.start <= ln && ln < it.end }
                    if (pi >= 0 && pi != pageIdx) pageIdx = pi
                },
                tapPaging = settings.tapPaging,
                onTapCenter = { showOverlay = !showOverlay },
                onPageDown = { goNext() },
                onPageUp = { goPrev() },
                hasNextChapter = chapterIdx < chapters.size - 1,
                onNextChapter = { gotoChapter(chapterIdx + 1) },
                onImageTap = { zoomImage = it },
                tapPreset = prefs.tapPreset,
                tapLeftPct = prefs.tapLeftPct,
                tapRightPct = prefs.tapRightPct,
                rtl = rtl,
                /*
                 * 方屏状态栏在底部占一行，滚动内容要让开它。
                 * 用 statusH * 1.6 而不是 statusH：contentPadding 只是"内容结束后多留这么长"，
                 * 但滚动时最后几行仍会滑到那块区域上方 —— 留够一整个行高外加余量才真的不压字。
                 * 圆屏状态栏已移到中轴，不需要再让。
                 */
                bottomInset = if (settings.roundScreen) 0f else statusH * 1.6f,
                chapterKey = chapterIdx,
                roundInset = if (settings.roundScreen) with(density) { roundVPadDp.dp.toPx() } else 0f,
                speakLine = speakLine,
                highlightArgb = highlightColor.toArgb(),
                highlightAccentArgb = highlightAccentArgb,
                pendingScrollLine = pendingScrollLine,
                onScrollApplied = { pendingScrollLine = null }
            )
        }

        /*
         * 竖排页：逐列自上而下、列从右往左。
         * 每个字按自身的横向步进（measureText）往下堆叠，与 LineBreaker 用 breakText(width = bodyH)
         * 切出来的列严格对应，所以不会溢出列高。
         * 这是「基础竖排」：汉字 / 标点 / 拉丁字母都直立居中排；不做标点避头尾、不横转西文、不排插图
         * （含插图章节在排版阶段就整章回退横排，见上面的 LaunchedEffect）。
         */
        fun drawVerticalPage(canvas: android.graphics.Canvas, pageIndex: Int) {
            val page = pages.getOrNull(pageIndex) ?: return
            val ascent = paint.fontMetrics.ascent
            val oneDp = with(density) { 1.dp.toPx() }
            val twoDp = with(density) { 2.dp.toPx() }
            val sixDp = with(density) { 6.dp.toPx() }
            for (i in page.start until page.end) {
                val ln = lines.getOrNull(i) ?: break
                val j = i - page.start
                val colLeft = padX + textW - (j + 1) * verticalColW
                if (colLeft < padX - 0.5f) break
                // 朗读高亮：正在念的那一列整列铺一层主色
                if (i == speakLine && highlightArgb != 0) {
                    val bg = android.graphics.Paint().apply { color = highlightArgb }
                    canvas.drawRoundRect(
                        colLeft - oneDp, padY - twoDp,
                        colLeft + verticalColW + oneDp, padY + bodyH + twoDp,
                        sixDp, sixDp, bg
                    )
                }
                // 列顶缩进（段首列 = 两个字，存在 PageLine.indent 里）；ascent 为负：基线 = 字顶 - ascent
                var baseline = padY + ln.indent - ascent
                for (ch in ln.text) {
                    val s = ch.toString()
                    val cw = paint.measureText(s)
                    val gx = colLeft + (verticalColW - cw) / 2f
                    canvas.drawText(s, gx, baseline, paint)
                    baseline += cw
                }
            }
        }

        // 把一页的内容画到 canvas 上（原 drawWithCache 里的逻辑抽出来，仿真翻页要同时画两页）
        fun drawPageOn(canvas: android.graphics.Canvas, pageIndex: Int) {
            // 先铺这页的不透明背景：仿真翻页时旧页会叠在新页上（带裁剪），
            // 不盖底色的话新页的字会从旧页的字缝里透出来，看起来就是两层字重叠。
            val pageBg = android.graphics.Paint().apply {
                color = bg.bg.toInt()
                style = android.graphics.Paint.Style.FILL
            }
            canvas.drawRect(0f, 0f, wPx, hPx, pageBg)
            if (verticalApplied) { drawVerticalPage(canvas, pageIndex); return }
            val page = pages.getOrNull(pageIndex) ?: return
            val oneDp = with(density) { 1.dp.toPx() }
            val twoDp = with(density) { 2.dp.toPx() }
            val threeDp = with(density) { 3.dp.toPx() }
            val sixDp = with(density) { 6.dp.toPx() }
            val sevenDp = with(density) { 7.dp.toPx() }
            canvas.save()
            var y = -paint.fontMetrics.ascent
            for (i in page.start until page.end) {
                val ln = lines.getOrNull(i) ?: break
                val ref = ln.img
                if (ref != null) {   // 插图行：图上边 = 该行行顶
                    drawInlineImage(
                        canvas, imgCache[ref.path], ln, imagePaint,
                        padX, padY + y + paint.fontMetrics.ascent, textW
                    )
                    y += ln.height(lineHeightPx)
                    continue
                }
                val x = if (i == page.start && !ln.paraStart) 0f else ln.indent
                val lastOfPara = (i + 1 >= lines.size) || lines[i + 1].paraStart
                // 朗读高亮：正在念的这一行铺一层主色 + 左侧一道实色竖条
                if (i == speakLine && highlightArgb != 0) {
                    val top = padY + y + paint.fontMetrics.ascent
                    val bottom = top + lineHeightPx
                    val bg = android.graphics.Paint().apply { color = highlightArgb }
                    canvas.drawRoundRect(
                        padX - sixDp, top - oneDp,
                        padX + textW + sixDp, bottom + oneDp,
                        sevenDp, sevenDp, bg
                    )
                    val accent = android.graphics.Paint().apply {
                        color = highlightAccentArgb
                        isAntiAlias = true
                    }
                    canvas.drawRoundRect(
                        padX - sixDp, top - oneDp,
                        padX - threeDp, bottom + oneDp,
                        twoDp, twoDp, accent
                    )
                }
                drawLine(canvas, paint, ln.text, padX + x, padY + y, textW, justify && !lastOfPara)
                y += lineHeightPx
            }
            canvas.restore()
        }

        // 仿真翻页的「纸边」：一条带弧度的裁剪路径，edge 是折痕所在的 x；mirror = 右手模式（左右镜像）
        fun foldPath(edge: Float, p: Float, mirror: Boolean): android.graphics.Path {
            val curve = wPx * 0.075f * kotlin.math.sin(p * kotlin.math.PI.toFloat())
            val path = android.graphics.Path()
            val topX = edge + curve * 0.55f
            val botX = edge - curve * 0.55f
            path.moveTo(-2f, -2f)
            path.lineTo(topX, -2f)
            path.cubicTo(topX - wPx * 0.10f, hPx * 0.30f, botX + wPx * 0.04f, hPx * 0.68f, botX, hPx + 2f)
            path.lineTo(-2f, hPx + 2f)
            path.close()
            if (mirror) {
                // 右手模式：只镜像几何（裁剪路径），页面内容本身仍正常绘制、文字不会反
                path.transform(android.graphics.Matrix().apply { setScale(-1f, 1f, wPx, 0f) })
            }
            return path
        }

        // 折痕处的阴影 + 微微的高光，让平面裁剪看起来像纸卷起来；mirror 时整条渐变镜像
        fun drawFoldShade(canvas: android.graphics.Canvas, edge: Float, mirror: Boolean) {
            val sh = android.graphics.Paint()
            val x0 = if (mirror) wPx - edge + 90f else edge - 90f
            val x1 = if (mirror) wPx - edge - 34f else edge + 34f
            sh.shader = android.graphics.LinearGradient(
                x0, 0f, x1, 0f,
                intArrayOf(0x00000000, 0x8A000000.toInt(), 0x26FFFFFF, 0x00000000),
                floatArrayOf(0f, 0.72f, 0.86f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            val l = if (mirror) maxOf(0f, wPx - edge - 36f) else maxOf(0f, edge - 95f)
            val r = if (mirror) minOf(wPx, wPx - edge + 95f) else minOf(wPx, edge + 36f)
            canvas.drawRect(l, 0f, r, hPx, sh)
        }

        // 被掀起那半页的「背面」：折痕左侧的一条弧形翻页带（右手模式镜像到右侧）。
        // 之前只有裁剪 + 一条阴影，看起来像两张纸硬叠在一起；补上纸背、卷边高光和渐变，
        // 才有仿真翻页的立体感。宽度随进度 0→最大→0 呼吸，像纸角被掀起再落下。
        fun drawFoldFlap(canvas: android.graphics.Canvas, edge: Float, p: Float, mirror: Boolean) {
            val flap = wPx * 0.17f * kotlin.math.sin(p * kotlin.math.PI.toFloat())
            if (flap <= 1f) return
            val curve = wPx * 0.075f * kotlin.math.sin(p * kotlin.math.PI.toFloat())
            val topX = edge + curve * 0.55f
            val botX = edge - curve * 0.55f
            val top2 = topX - flap * 0.78f
            val bot2 = botX - flap * 0.92f
            val path = android.graphics.Path()
            path.moveTo(topX, -2f)
            path.cubicTo(topX - wPx * 0.10f, hPx * 0.30f, botX + wPx * 0.04f, hPx * 0.68f, botX, hPx + 2f)
            path.lineTo(bot2, hPx + 2f)
            path.cubicTo(bot2 + wPx * 0.02f, hPx * 0.66f, top2 - wPx * 0.03f, hPx * 0.30f, top2, -2f)
            path.close()
            if (mirror) {
                path.transform(android.graphics.Matrix().apply { setScale(-1f, 1f, wPx, 0f) })
            }
            canvas.save()
            canvas.clipPath(path)
            // 先铺不透明纸色（就是阅读背景色），把底下旧页的字完全盖住
            val paper = android.graphics.Paint().apply {
                color = bg.bg.toInt()
                style = android.graphics.Paint.Style.FILL
            }
            canvas.drawRect(0f, 0f, wPx, hPx, paper)
            // 纸背的受光：外沿微亮 → 中间发白 → 靠近折痕处压暗
            val x0 = if (mirror) wPx - (edge + 12f) else edge - flap * 1.25f
            val x1 = if (mirror) wPx - (edge - flap * 1.25f) else edge + 12f
            val shade = android.graphics.Paint()
            shade.shader = android.graphics.LinearGradient(
                x0, 0f, x1, 0f,
                intArrayOf(0x14FFFFFF, 0x52FFFFFF, 0x2EFFFFFF, 0xB3000000.toInt()),
                floatArrayOf(0f, 0.42f, 0.78f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, wPx, hPx, shade)
            // 卷边：一条细高光沿着折痕走，强调纸张厚度
            val edgePaint = android.graphics.Paint().apply {
                isAntiAlias = true
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 1.6f * density.density
                color = 0x3DFFFFFF
            }
            val edgePath = android.graphics.Path()
            edgePath.moveTo(topX, -2f)
            edgePath.cubicTo(topX - wPx * 0.10f, hPx * 0.30f, botX + wPx * 0.04f, hPx * 0.68f, botX, hPx + 2f)
            if (mirror) edgePath.transform(android.graphics.Matrix().apply { setScale(-1f, 1f, wPx, 0f) })
            canvas.drawPath(edgePath, edgePaint)
            canvas.restore()
        }

        val drawModifier = Modifier
            .fillMaxSize()
            .drawWithCache {
                onDrawBehind {
                    val canvas = drawContext.canvas.nativeCanvas
                    val active = curlFrom >= 0 && curlTo >= 0 && curlDir != 0
                    if (!active) {
                        canvas.save()
                        canvas.translate(slide.value, 0f)   // 普通翻页横向滑动动画
                        drawPageOn(canvas, pageIdx)
                        canvas.restore()
                        return@onDrawBehind
                    }
                    // 拖动中直接用指针位置算出的进度（跟手、无动画延迟）；松手后的提交 / 弹回用 Animatable
                    val p = (if (curlDragging) curlDragP else curlP.value).coerceIn(0f, 1f)
                    val mirror = prefs.turnDirection == "rtl"
                    if (curlDir > 0) {
                        // 下一页：底层是新页，旧页从右边被掀起（右手模式左右镜像）
                        drawPageOn(canvas, curlTo)
                        val edge = wPx * (1f - p * 0.98f)
                        canvas.save()
                        canvas.clipPath(foldPath(edge, p, mirror))
                        drawPageOn(canvas, curlFrom)
                        canvas.restore()
                        drawFoldFlap(canvas, edge, p, mirror)
                        drawFoldShade(canvas, edge, mirror)
                    } else {
                        // 上一页：底层是当前页，上一页从左边翻回来盖住它（右手模式左右镜像）
                        drawPageOn(canvas, curlFrom)
                        val edge = wPx * p * 0.98f
                        canvas.save()
                        canvas.clipPath(foldPath(edge, p, mirror))
                        drawPageOn(canvas, curlTo)
                        canvas.restore()
                        drawFoldFlap(canvas, edge, p, mirror)
                        drawFoldShade(canvas, edge, mirror)
                    }
                }
            }
            /*
             * 点按检测：key 带上画笔 / 版心几何 —— 以前写死 pointerInput(Unit)，闭包捕获的是
             * 首次组合时的 paint / padX / lineHeightPx，换字体、改字号、开关状态栏之后命中矩形
             * 还在用旧参数，于是「点图没反应 / 弹菜单」。几何一变就重建手势检测器。
             * （图片本身的主点击路径是下面那层透明覆盖层，这里只是容差兜底 + 空白区翻页。）
             */
            .pointerInput(paint, padY, padX, textW, lineHeightPx, verticalApplied) {
                // 命中测试：图片所在的**整行**（左右到版心边缘）再外扩容差都算点中。
                val tol = 10.dp.toPx()
                val vTol = 26.dp.toPx()
                fun hitImageAt(x: Float, y: Float): ImageRef? {
                    val pg = pages.getOrNull(pageIdx) ?: return null
                    return imageRectsInRange(
                        lines, pg.start, pg.end, padY, padX, textW,
                        lineHeightPx, 0f, paint
                    ).firstOrNull { (_, r) ->
                        x >= padX - tol && x <= padX + textW + tol &&
                            y >= r.top - vTol && y <= r.bottom + vTol
                    }?.first
                }
                detectTapGestures(
                    // 手表上"点一下"很容易被判成长按（按住超过 500ms）。以前长按一律开菜单，
                    // 所以点插图经常变成弹菜单；现在长按图 = 看图，只有按空白才开菜单。
                    onLongPress = { pos ->
                        val hit = if (verticalApplied) null else hitImageAt(pos.x, pos.y)
                        if (hit != null) { zoomImage = hit } else showOverlay = true
                    },
                    onTap = { offset ->
                        val hit = if (verticalApplied) null else hitImageAt(offset.x, offset.y)
                        if (hit != null) { zoomImage = hit; return@detectTapGestures }

                        val w = size.width
                        if (!settings.tapPaging) { showOverlay = !showOverlay; return@detectTapGestures }
                        // 点击分区：经典 / 宽翻页 / 对半分 / 自定义比例；右手模式在 resolveTapZone 里对调
                        when (resolveTapZone(
                            offset.x, w.toFloat(), prefs.tapPreset, prefs.tapLeftPct, prefs.tapRightPct,
                            prefs.turnDirection == "rtl"
                        )) {
                            TapZone.PREV -> goPrev()
                            TapZone.NEXT -> goNext()
                            TapZone.MENU -> showOverlay = !showOverlay
                        }
                    }
                )
            }
            .pointerInput(settings.readMode == "curl") {
                if (settings.readMode != "curl") {
                    // 普通翻页：横拖累计过阈值就翻一页（同样遵守左手 / 右手方向）
                    var acc = 0f
                    var fired = false
                    val rtlNow = prefs.turnDirection == "rtl"
                    detectHorizontalDragGestures(
                        onDragStart = { acc = 0f; fired = false },
                        onDragEnd = { acc = 0f; fired = false },
                        onDragCancel = { acc = 0f; fired = false },
                        onHorizontalDrag = { _, dragAmount ->
                            if (fired) return@detectHorizontalDragGestures
                            // 菜单 / 面板 / 看图器开着时，画布在它们下面，拖动不算翻页
                            if (showOverlay || panel != Panel.NONE || zoomImage != null) {
                                fired = true
                                return@detectHorizontalDragGestures
                            }
                            acc += dragAmount
                            if (abs(acc) >= 36.dp.toPx()) {
                                fired = true
                                if (isForwardDrag(acc, rtlNow)) goNext() else goPrev()
                            }
                        }
                    )
                    return@pointerInput
                }
                /*
                 * 仿真翻页：手指跟手拖动（readMode == "curl"）。
                 *   1. 先等横向移动超过 touchSlop（纵向拖动不抢，也不 consume，点按交给上面那个检测器）；
                 *   2. 由拖动方向决定翻下一页还是上一页（右手模式左右镜像）；
                 *   3. 实时把「已拖过的屏宽比例」写进 curlDragP —— 绘制直接读它，所以折痕 / 纸边跟着手指走；
                 *   4. 松手：进度过阈值(30%) 或 沿翻页方向的速度够快 → 继续卷完并提交 pageIdx；
                 *      否则动画弹回原页。明显往回甩一律弹回（判定在 curlShouldCommit）。
                 *   5. 本章没有相邻页（首页往前 / 末页往后）：拖动期间不显示卷页，松手过阈值走普通切章。
                 */
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 菜单 / 设置面板 / 看图器打开时，画布在它们下面：上面工具条、滑杆、列表的横向拖动
                    // 绝不能被当成翻页（它们的 down 是被消费过的，而这里 requireUnconsumed = false 是为了
                    // 兼容插图透明覆盖层自己的 down 消费）。这三个都是 Compose 状态，读的是最新值。
                    if (showOverlay || panel != Panel.NONE || zoomImage != null) return@awaitEachGesture
                    // 已有仿真动画在跑（自动翻页 / 点按 / 上一次松手）：不抢，让它播完
                    if (curlFrom >= 0 || curlTo >= 0) return@awaitEachGesture
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val slop = viewConfiguration.touchSlop
                    val rtlNow = prefs.turnDirection == "rtl"
                    val startX = down.position.x
                    val startY = down.position.y
                    var lastX = startX
                    var lastT = down.uptimeMillis
                    var velocity = 0f          // px/s，+ 向右
                    var decided = false
                    var aborted = false
                    var dir = 0                // +1 下一页，-1 上一页
                    var target = -1            // 本章内的目标页；-1 = 没有相邻页或尚未决定
                    var p = 0f
                    // ---- 等横向 touchSlop ----
                    while (!decided && !aborted) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id }
                        if (ch == null || !ch.pressed) { aborted = true; break }
                        // 别的可交互控件（滑杆 / 列表等）已经消费了这次移动：不是我们的手势
                        if (ch.isConsumed) { aborted = true; break }
                        val dx = ch.position.x - startX
                        val dy = ch.position.y - startY
                        if (abs(dx) > slop && abs(dx) > abs(dy)) {
                            decided = true
                            ch.consume()
                            lastX = ch.position.x
                            lastT = ch.uptimeMillis
                            dir = if (isForwardDrag(dx, rtlNow)) 1 else -1
                            target = if (dir > 0) {
                                if (pageIdx < pages.size - 1) pageIdx + 1 else -1
                            } else {
                                if (pageIdx > 0) pageIdx - 1 else -1
                            }
                            p = (abs(dx) / w).coerceIn(0f, 1f)
                            if (target >= 0) {
                                curlSeq[0]++
                                curlJob?.cancel()
                                curlFrom = pageIdx
                                curlTo = target
                                curlDir = dir
                                curlDragging = true
                                curlDragP = p
                            }
                        } else if (abs(dy) > slop && abs(dy) > abs(dx)) {
                            aborted = true
                            break
                        }
                    }
                    if (decided) {
                        // ---- 跟手：每一次移动都更新进度 ----
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            // ⚠️ 抬手事件（pressed=false）的位置和时间戳与上一次移动相同 / 更晚，
                            // 拿它算速度会把松手速度稀释成 0.35 倍 —— 只对「还在按着」的移动事件计速。
                            if (!ch.pressed) break
                            val dt = (ch.uptimeMillis - lastT).coerceAtLeast(1L)
                            val inst = (ch.position.x - lastX) * 1000f / dt
                            // 指数平滑：手指抖动的瞬时速度不至于把关；最后一小段的速度仍占主导
                            velocity = velocity * 0.35f + inst * 0.65f
                            lastX = ch.position.x
                            lastT = ch.uptimeMillis
                            ch.consume()
                            p = (abs(ch.position.x - startX) / w).coerceIn(0f, 1f)
                            if (curlDragging) curlDragP = p
                        }
                        // 沿翻页方向的松手速度（>0 = 正朝翻页方向甩）
                        val along = if (dir > 0) {
                            if (rtlNow) velocity else -velocity
                        } else {
                            if (rtlNow) -velocity else velocity
                        }
                        val commit = curlShouldCommit(p, along, 0.30f, flingPxPerSec)
                        if (curlDragging && target >= 0) {
                            val fromP = curlDragP
                            val my = ++curlSeq[0]
                            curlJob?.cancel()
                            curlJob = scope.launch {
                                try {
                                    curlP.snapTo(fromP)
                                    // 先把 Animatable 对齐到手指松开的进度，再切回用 curlP.value 绘制：
                                    // 否则中间可能有一帧读到 curlP 的旧值，纸边会闪一下
                                    curlDragging = false
                                    if (commit) {
                                        // 剩下的路程按比例给时长：拖得越远收尾越快
                                        val ms = ((1f - fromP).coerceIn(0f, 1f) * CURL_TURN_MS).toInt().coerceAtLeast(60)
                                        curlP.animateTo(1f, tween(ms, easing = LinearEasing))
                                        if (curlSeq[0] == my) pageIdx = target
                                    } else {
                                        // 没过阈值：弹回原页，pageIdx 从头到尾没动过
                                        val ms = (fromP.coerceIn(0f, 1f) * CURL_SNAP_BACK_MS).toInt().coerceAtLeast(50)
                                        curlP.animateTo(0f, tween(ms))
                                    }
                                } finally {
                                    if (curlSeq[0] == my) {
                                        curlFrom = -1; curlTo = -1; curlDir = 0
                                        curlDragging = false; curlDragP = 0f
                                        runCatching { curlP.snapTo(0f) }
                                    }
                                }
                            }
                        } else if (commit) {
                            // 跨章：不卷页，回退普通切章（首页往前 / 末页往后由 goNext / goPrev 自己处理）
                            if (dir > 0) goNext() else goPrev()
                        } else if (curlDragging) {
                            // 兜底：target 无效时不会置 curlDragging，这里只做状态保险
                            curlDragging = false
                            curlFrom = -1; curlTo = -1; curlDir = 0
                        }
                    }
                }
            }

        if (!scrollMode) Box(drawModifier)

        /*
         * 翻页模式：给「当前页真正画出来的每一张插图」盖一层透明的可点击盒子。
         *
         * 坐标直接来自 imageRectsInRange（与 drawPageOn / drawInlineImage 同一套累加公式、
         * 同一组 padX/padY/textW/lineHeightPx/画笔），所以肉眼看到的图在哪儿、可点区域就在哪儿，
         * 不再依赖手势检测器里那套「整行 + 宽容差」的猜测，也不会被点空白区 = 开菜单的逻辑抢走。
         * 点按 / 长按都进同一个放大查看器；拖动会由画布上的仿真手势消费掉，不影响翻页。
         */
        if (!scrollMode) {
            val pgNow = pages.getOrNull(pageIdx)
            if (pgNow != null && !verticalApplied) {
                val rects = imageRectsInRange(
                    lines, pgNow.start, pgNow.end, padY, padX, textW, lineHeightPx, 0f, paint
                )
                rects.forEach { (ref, r) ->
                    if (r.width() > 0f && r.height() > 0f) {
                        val wDp = with(density) { r.width().toDp() }
                        val hDp = with(density) { r.height().toDp() }
                        Box(
                            Modifier
                                .offset { IntOffset(r.left.roundToInt(), r.top.roundToInt()) }
                                .size(wDp, hDp)
                                .pointerInput(ref.path, r.left, r.top, r.right, r.bottom) {
                                    detectTapGestures(
                                        onTap = { zoomImage = ref },
                                        onLongPress = { zoomImage = ref }
                                    )
                                }
                        )
                    }
                }
            }
        }

        /* ---- 进度：定位到「第几段的第几个字」，防抖落盘 + 离开前强制落盘 ---- */

        // 当前读到哪儿：翻页模式看本页第一行，滚动模式看屏幕最上面那一行。
        // 续读刚把 lineAtTop 精确落到目标行（可能在页中段），这里必须用同一个值，
        // 不能退回 page.start —— 否则一进入就把"页首"当成当前位置写回存档，
        // 下次进来又往后漂一页。
        val lineIdxNow = if (scrollMode) lineAtTop else (pages.getOrNull(pageIdx)?.start ?: 0)
        val lineNow = lines.getOrNull(lineIdxNow.coerceIn(0, (lines.size - 1).coerceAtLeast(0)))
        val paraNow = lineNow?.paraIndex ?: 0
        val charNow = lineNow?.charStart ?: 0
        val fracNow = progressOf(chapterIdx, paraNow, charNow)

        // 用最新值包一层：Activity 进 onStop / 界面被收起时，调用的永远是"此刻"的位置
        val flushRef = rememberUpdatedState<() -> Unit>({
            if (restoreDoneChapter == chapterIdx && laidOutChapter == chapterIdx) onProgress(chapterIdx, pageIdx, paraNow, charNow, fracNow)
        })
        DisposableEffect(Unit) {
            onRegisterFlush { flushRef.value() }
            onDispose {
                flushRef.value()          // 离开阅读页立刻落盘，不等防抖
                onRegisterFlush(null)
            }
        }

        LaunchedEffect(chapterIdx, pageIdx, paraNow, charNow, laidOutChapter) {
            /*
             * 防抖时长按模式分：
             * · 滑动模式 500ms —— lineAtTop 每滚一点就变，必须压住写入频率；
             * · 翻页模式 120ms —— 翻页是离散动作、频率低，写太快没代价。
             *   原来统一 500ms，实测"翻一页后立刻杀进程"会丢掉那一翻（回到上一页），
             *   缩短后退让窗口小得多，而连续狂翻仍有 120ms 合并。
             */
            delay(if (scrollMode) 500L else 120L)
            if (restoreDoneChapter == chapterIdx && laidOutChapter == chapterIdx) onProgress(chapterIdx, pageIdx, paraNow, charNow, fracNow)
        }

        /* ---- 底部状态栏：百分比 + 时间，可在设置里关掉 ---- */
        LaunchedEffect(showBar, settings.statusTime) {
            if (!showBar || !settings.statusTime) return@LaunchedEffect
            while (true) {
                clock = clockText()
                delay(15_000)             // 每 15 秒对一次表，显示到分钟够用
            }
        }
        if (showBar) {
            val statusFontSp = (settings.fontSizeOf(dark) * 0.7f).sp
            if (settings.roundScreen) {
                /*
                 * 圆屏：百分比在顶部、时间在底部，都压在垂直中轴线上。
                 * 圆的最宽处就在中轴，短文本放这儿最省地方，也不会被弧线切掉。
                 * 上下各留 26dp —— 那个高度圆的可用宽度还有 ~128dp，足够。
                 */
                val vPad = 26.dp
                if (settings.statusPercent) {
                    Text(
                        text = (fracNow * 100).roundToInt().toString() + "%",
                        color = textColor.copy(alpha = 0.55f),
                        fontSize = statusFontSp, maxLines = 1,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = vPad)
                    )
                }
                if (settings.statusTime) {
                    Text(
                        text = clock,
                        color = textColor.copy(alpha = 0.55f),
                        fontSize = statusFontSp, maxLines = 1,
                        // 底部时间比顶部百分比更贴边：正文下边界在 42dp 处，
                        // 时间放到 8dp 就落在弧带的"外侧"，不会和最后一行挤在一起
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 4.dp, top = 1.dp),
                    horizontalArrangement = when {
                        settings.statusPercent && settings.statusTime -> Arrangement.SpaceBetween
                        settings.statusPercent -> Arrangement.Start
                        else -> Arrangement.End
                    },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (settings.statusPercent) {
                        Text(
                            text = (fracNow * 100).roundToInt().toString() + "%",
                            color = textColor.copy(alpha = 0.55f),
                            fontSize = statusFontSp, maxLines = 1
                        )
                    }
                    if (settings.statusTime) {
                        Text(
                            text = clock,
                            color = textColor.copy(alpha = 0.55f),
                            fontSize = statusFontSp, maxLines = 1
                        )
                    }
                }
            }
        }

        /*
         * 护眼色温：在正文 / 状态栏之上、所有菜单面板之下盖一层暖色。
         * 强度 0 完全不画（零开销、零色偏）；1 约等于 30% 的暖琥珀，白底会变暖米色、黑底微暖不刺眼。
         * 纯色透明 Box 不参与命中测试，不会挡住任何点击 / 拖动；面板与看图器画在它后面，保持原色。
         */
        if (warmStrength > 0f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFFFFA24D).copy(alpha = warmStrength * 0.30f))
            )
        }

        // 朗读：读完本页自动翻页
        DisposableEffect(Unit) {
            speaker.onDone = { if (speaking) goNext() }
            onDispose { speaker.onDone = null; speaker.stop() }
        }
        // 设置里换了引擎/包名：同步给 Speaker，它会自己重建（旧回调按代际号作废）
        LaunchedEffect(settings.ttsEngine, settings.ttsPackage, settings.speechRate, settings.builtinSpeechRate) {
            speaker.enginePackage = settings.ttsPackage
            speaker.engineMode = settings.ttsEngine
            speaker.rate = settings.speechRate
            speaker.builtinRate = settings.builtinSpeechRate
        }
        LaunchedEffect(speaking, chapterIdx, pageIdx, pages.size) {
            if (!speaking) {
                speakLine = -1
                /*
                 * ⚠️ 这里必须真的把引擎停掉。
                 *
                 * 以前只说 `speakLine = -1; return` —— 「speaking」这个开关只关掉了
                 * Compose 的循环，声音早就排进音频缓冲里了，于是按钮文字变成「开始朗读」
                 * 但声音一直在放，再点也关不掉。这就是用户报的「关不掉音频」。
                 */
                speaker.stop()
                return@LaunchedEffect
            }
            /*
             * 逐句朗读而不是整页一口气念。
             *
             * 两个好处：一是能高亮"正在念的这一句"，用户知道读到哪儿了；
             * 二是整页几千字一次性喂给 TTS，很多引擎会在中间断掉或漏字。
             * 按句切、念完自动接下一句，到页末再走原来的 goNext()。
             */
            val page = pages.getOrNull(pageIdx) ?: return@LaunchedEffect
            val pageLines = (page.start until page.end).mapNotNull { lines.getOrNull(it) }
            if (pageLines.isEmpty()) {
                // 整页都是插图时没有可念的句子：直接翻到下一页，别停在图页不动
                if (speaking) goNext()
                return@LaunchedEffect
            }

            /*
             * 切句：先按标点切，**切完再按行拆**。
             *
             * ⚠️ 只按标点切有个坑：正文一页四五行的短段落往往只有最后一个句号，
             * 整页被当成「一句」，于是高亮永远停在第 1 行不动，看起来像坏了。
             * 按行拆之后每一行都是一个朗读单位，高亮就跟着一行行走。
             */
            val sentences = mutableListOf<Pair<Int, String>>()
            var buf = StringBuilder()
            var startLine = -1
            var lineOfStart = 0
            fun flushAsLines() {
                if (buf.isBlank()) { startLine = -1; return }
                val text = buf.toString()
                val first = if (startLine >= 0) startLine else 0
                buf = StringBuilder(); startLine = -1
                // 单行句子（绝大多数）直接一件
                if (first >= pageLines.size) return
                val single = pageLines.getOrNull(first)?.text ?: return
                if (text.length <= single.length) {
                    sentences.add(first to text)
                    return
                }
                // 跨行句子：每行的原文各算一件，读起来仍连贯通顺（TTS 每行只做轻微停顿）
                var consumed = 0
                var li = first
                for (k in first until pageLines.size) {
                    if (consumed >= text.length) break
                    val seg = pageLines[k].text
                    if (seg.isBlank()) { consumed += seg.length; continue }
                    sentences.add(k to seg)
                    consumed += seg.length
                    li = k + 1
                }
            }
            pageLines.forEachIndexed { i, ln ->
                if (startLine < 0) startLine = i
                buf.append(ln.text)
                val t = ln.text.trimEnd()
                if (t.isNotEmpty() && t.last() in "。！？…；」』") flushAsLines()
            }
            flushAsLines()
            if (sentences.isEmpty()) {
                if (speaking) goNext()
                return@LaunchedEffect
            }

            // 兜底定时器挂在 LaunchedEffect 的 scope 上：朗读一关，effect 取消，
            // 所有没跑完的兜底 delay 一起被取消，不会一句一个协程地泄漏。
            val speakScope = this
            for ((li, sentence) in sentences) {
                if (!speaking) break
                speakLine = page.start + li
                // 让 onDone 把"念完这一句"接上：用一个最简的等待，念完或超时都往下走
                kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
                    // 兜底：引擎没回调 onDone 时按句长估算时间，别卡死。
                    // 句柄用数组包一下，让 onDone 回调能取消它。
                    val fallback = arrayOfNulls<kotlinx.coroutines.Job>(1)
                    var done = false
                    speaker.onDone = {
                        done = true
                        fallback[0]?.cancel()
                        if (cont.isActive) cont.resumeWith(Result.success(Unit))
                    }
                    speaker.speak(sentence)
                    if (!done) {
                        fallback[0] = speakScope.launch {
                            // 兜底超时跟着语速走：0.5× 时给两倍时间，2× 时提前，避免慢速时刚念一半就翻页
                            val eff = if (settings.ttsEngine == "system") settings.speechRate
                                      else settings.builtinSpeechRate
                            val perChar = (190L / eff.coerceIn(0.5f, 2f)).toLong()
                            delay((sentence.length * perChar).coerceIn(1200L, 30000L))
                            if (cont.isActive) cont.resumeWith(Result.success(Unit))
                        }
                    }
                }
            }
            speakLine = -1
            speaker.onDone = { if (speaking) goNext() }
            // 最后一句的 onDone 已经被上面用来唤醒循环了，这里必须主动翻到下一页；
            // 否则朗读念完本页后就停在那页，不会自动翻页。
            if (speaking) goNext()
        }

        /**
         * 自动翻页：自己转圈，不靠翻页动作来"续命"。
         *
         * 旧写法把 chapterIdx / pageIdx 也当 key，靠"翻了一页"重启计时器 ——
         * 但**滑动模式滚 0.92 屏不一定跨过页的边界**，pageIdx 没变就不会重启，自动翻页就停住了。
         * 现在改成 while 循环：只有改间隔、开/关朗读、手动翻页（autoTick 自增）才会重新计时。
         */
        LaunchedEffect(settings.autoSeconds, speaking, autoTick) {
            val sec = settings.autoSeconds
            if (sec > 0 && !speaking) {
                while (true) {
                    // 倒计时：每 50ms 推进一次，底部那颗环就能平滑走完一圈
                    val total = sec * 1000L
                    var left = total
                    while (left > 0) {
                        autoLeftMs = left
                        autoTotalMs = total
                        val step = 50L.coerceAtMost(left)
                        delay(step)
                        left -= step
                    }
                    autoLeftMs = 0
                    goNext(auto = true)
                }
            } else {
                autoLeftMs = 0
            }
        }

        // 提示气泡 3 秒后自动消失
        LaunchedEffect(tip) {
            if (tip != null) { delay(3200); tip = null; settings.readerTipsShown = true }
        }

        /*
         * 自动翻页倒计时环：贴着屏幕边缘走一圈。
         *
         * 以前只在菜单里显示"自动 Ns"，得点开菜单才看得见 —— 等于没有。
         * 现在放在阅读界面上，抬眼就知道还有多久翻页。
         * 圆屏画圆弧、方屏画圆角矩形，各自贴合屏幕形状。
         */
        if (autoTotalMs > 0L) {
            AutoPageRing(
                leftMs = autoLeftMs,
                totalMs = autoTotalMs,
                round = settings.roundScreen,
                color = MaterialTheme.colorScheme.primary,
                trackColor = textColor.copy(alpha = 0.16f)
            )
        }

        // 遮罩层：顶部章节名 + 左侧亮度 + 底部菜单
        AnimatedVisibility(
            visible = showOverlay && panel == Panel.NONE,
            enter = fadeIn(tween(160)) + slideInVertically(tween(220)) { it / 3 },
            exit = fadeOut(tween(120)) + slideOutVertically(tween(160)) { it / 3 }
        ) {
            ReaderOverlay(
                title = title,
                chapterTitle = chapters.getOrNull(chapterIdx)?.title.orEmpty(),
                chapterIdx = chapterIdx,
                chapterCount = chapters.size,
                pageIdx = pageIdx,
                pageCount = pages.size,
                speaking = speaking,
                autoSeconds = settings.autoSeconds,
                autoLeftMs = autoLeftMs,
                autoTotalMs = autoTotalMs,
                round = settings.roundScreen,
                onBack = onBack,
                onOpenToc = { panel = Panel.TOC },
                onPrevChapter = { gotoChapter(chapterIdx - 1) },
                onNextChapter = { gotoChapter(chapterIdx + 1) },
                onSearch = { panel = Panel.SEARCH },
                onAutoPage = {
                    // 3 / 5 / 10 / 20 / 30 / 关闭 循环；1、2 秒这种极限速度去设置里用滑杆调。
                    // 以前最快只有 5 秒、最慢磨到 60 秒，观感是"自动翻页像没生效"。
                    val next = when (settings.autoSeconds) {
                        0 -> 3
                        1, 2 -> 3
                        3 -> 5
                        5 -> 10
                        10 -> 20
                        20 -> 30
                        else -> 0
                    }
                    onMutate { autoSeconds = next }
                    tip = if (next == 0) "自动翻页已关闭" else "自动翻页：每 ${next} 秒翻一页"
                },
                onBookmark = {
                    val excerpt = pages.getOrNull(pageIdx)?.let { p ->
                        (p.start until p.end).joinToString("") { lines[it].text }
                    }.orEmpty().take(24)
                    onAddBookmark(
                        Bookmark(chapterIdx, pageIdx, chapters.getOrNull(chapterIdx)?.title.orEmpty(), excerpt)
                    )
                    tip = "已加入书签"
                },
                onThemeToggle = onThemeToggle,
                onSpeak = {
                    if (speaking) speaker.stop()
                    speaking = !speaking
                },
                onSpeakSettings = { panel = Panel.SPEAK },
                onTypo = { panel = Panel.TYPO },
                onOther = { panel = Panel.OTHER },
                onDismiss = { showOverlay = false },
                onTip = { tip = it },
                bgColor = Color(bg.bg),
                fgColor = textColor
            )
        }

        // 提示气泡
        tip?.let { t ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 88.dp)
                ) {
                    Text(
                        t, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.padding(10.dp),
                        textAlign = TextAlign.Start
                    )
                }
            }
        }

        // 各类面板
        when (panel) {
            Panel.TOC -> TocPanel(
                chapters = chapters,
                bookmarks = bookmarks,
                chapterIdx = chapterIdx,
                onJumpChapter = { i -> gotoChapter(i) },
                onJumpBookmark = { b -> gotoChapter(b.chapter); pendingPage = b.page },
                onRemoveBookmark = onRemoveBookmark,
                onClose = { panel = Panel.NONE }
            )
            Panel.SEARCH -> SearchPanel(
                hits = hits,
                searching = searching,
                onQuery = { q ->
                    if (q.isBlank()) { hits = emptyList() } else {
                        searching = true
                        hits = emptyList()
                        // ⚠️ 原来的实现是「一次遍历全部章节、遍历完才把结果抛回主线程」。
                        // 实测 1102 章的书要卡 5 秒左右，期间界面冻住、没有任何反馈，
                        // 用户以为没搜到，会反复点搜索。
                        // 现在：**一边找一边吐结果**（每 24 章让出一次线程），
                        // 用户几毫秒内就能看到第一批命中，而且能边看边滚。
                        // 同时用 searchToken 做失效控制：换了关键词就把旧任务丢掉，
                        // 避免旧结果覆盖新结果（快速改词时很容易发生）。
                        searchToken++
                        val myToken = searchToken
                        scope.launch(Dispatchers.Default) {
                            val out = ArrayList<SearchHit>()
                            var lastPush = 0L
                            var segCount = 0
                            loop@ for (ci in chapters.indices) {
                                val ch = chapters[ci]
                                segCount += ch.paragraphs.size
                                for (pi in ch.paragraphs.indices) {
                                    val p = ch.paragraphs[pi]
                                    if (parseImagePara(p) != null) continue   // 插图段落没有可搜的文字
                                    val at = p.indexOf(q)
                                    if (at >= 0) {
                                        val s = (at - 12).coerceAtLeast(0)
                                        val e = (at + q.length + 24).coerceAtMost(p.length)
                                        out.add(
                                            SearchHit(
                                                chapter = ci, chapterTitle = ch.title, para = pi, offset = at,
                                                snippet = (if (s > 0) "…" else "") + p.substring(s, e)
                                            )
                                        )
                                        if (out.size >= 200) break@loop
                                    }
                                }
                                // 每 24 章（或积压够多段落）让出一次：既让主线程能刷新结果，
                                // 也能及时响应"用户改了关键词"的取消请求。
                                // 光按章数判断不够 —— 一章可能有上千段（那本 1102 章的书每章 53 页），
                                // 单章就能卡住几十毫秒，所以再按段落数兜一层。
                                if (ci % 24 == 23 || segCount > 4000) {
                                    segCount = 0
                                    val now = System.currentTimeMillis()
                                    if (now - lastPush > 120 || ci == chapters.size - 1) {
                                        lastPush = now
                                        val snapshot = ArrayList(out)
                                        withContext(Dispatchers.Main) {
                                            if (myToken == searchToken) hits = snapshot
                                        }
                                        yield()
                                        if (myToken != searchToken) return@launch
                                    }
                                }
                            }
                            val finalList = ArrayList(out)
                            withContext(Dispatchers.Main) {
                                if (myToken == searchToken) { hits = finalList; searching = false }
                            }
                        }
                    }
                },
                onJump = { h -> gotoChapter(h.chapter); pendingPara = h.para },
                onClose = { panel = Panel.NONE }
            )
            Panel.TYPO -> PanelShell("排版设置（界面）", onClose = { panel = Panel.NONE }) {
                TypoPanel(
                    settings = settings, dark = dark,
                    brightness = settings.brightness,
                    onBrightnessChange = { v, follow ->
                        onMutate { brightness = if (follow) -1f else v }
                        onBrightness(if (follow) -1f else v)
                    },
                    onMutate = onMutate, onClose = { panel = Panel.NONE }
                )
            }
            Panel.OTHER -> PanelShell("其它设置", onClose = { panel = Panel.NONE }) {
                OtherPanel(
                    onComic = onComic,
                    settings = settings,
                    onMutate = onMutate,
                    onApplySystem = onApplySystem,
                    onClose = { }
                )
            }
            Panel.SPEAK -> PanelShell("朗读设置", onClose = { panel = Panel.NONE }) {
                SpeakPanel(
                    settings = settings,
                    speakerAvailable = speaker.available,
                    speaking = speaking,
                    engineName = speaker.engineName,
                    engines = remember { speaker.availableEngines() },
                    onMutate = onMutate,
                    onToggleSpeak = {
                        // 关的时候先真的停引擎，再改状态，两个顺序反了会漏一拍声音
                        if (speaking) speaker.stop()
                        speaking = !speaking
                    },
                    onClose = { panel = Panel.NONE }
                )
            }
            Panel.NONE -> Unit
        }

        // 插图放大查看：盖在最上层（连菜单也盖住，专心看图）
        // 传入全书插图序列 + 点开的这张在其中的位置，查看器内部就能左右切换。
        // 极少数情况（图不在章节段落里，理论走不到）退化成「只有这一张」，界面自动隐藏切换控件。
        zoomImage?.let { ref ->
            val list = if (galleryImages.isEmpty()) listOf(ref) else galleryImages
            val start = list.indexOfFirst { it.path == ref.path }.coerceAtLeast(0)
            ImageZoomView(
                bookPath = bookPath,
                images = list,
                startIndex = start,
                onClose = { zoomImage = null },
            )
        }
    }
}

/** 插图行的占位框画笔（图还没解码好 / 原文件不在时用） */
private val imgPlaceholderFill by lazy {
    android.graphics.Paint().apply {
        color = 0x1F888888
        style = android.graphics.Paint.Style.FILL
    }
}
private val imgPlaceholderStroke by lazy {
    android.graphics.Paint().apply {
        color = 0x55888888
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 2f
        isAntiAlias = true
    }
}

/**
 * 画一行插图：按排版时算好的尺寸水平居中。
 * 位图还没加载好或者原文件不在了，就画一个淡框占位，避免这一行变成莫名其妙的空白。
 */
private fun drawInlineImage(
    canvas: android.graphics.Canvas,
    bmp: android.graphics.Bitmap?,
    line: PageLine,
    paint: android.graphics.Paint,
    padX: Float,
    top: Float,
    contentW: Float
) {
    val w = line.imgW
    val h = line.imgH
    if (w <= 0f || h <= 0f) return
    val left = padX + (contentW - w) / 2f
    if (bmp != null) {
        canvas.drawBitmap(bmp, null, android.graphics.RectF(left, top, left + w, top + h), paint)
    } else {
        val r = android.graphics.RectF(left, top, left + w, top + h)
        canvas.drawRoundRect(r, 10f, 10f, imgPlaceholderFill)
        canvas.drawRoundRect(r, 10f, 10f, imgPlaceholderStroke)
    }
}

/** 逐字绘制实现两端对齐；不需要对齐时整行一次画完 */
private fun drawLine(
    canvas: android.graphics.Canvas,
    paint: android.text.TextPaint,
    text: String,
    x: Float,
    y: Float,
    width: Float,
    justify: Boolean
) {
    if (!justify || text.length < 2) { canvas.drawText(text, x, y, paint); return }
    val used = paint.measureText(text)
    val room = width - used
    if (room <= 1f) { canvas.drawText(text, x, y, paint); return }
    val gap = room / (text.length - 1)
    var cx = x
    for (ch in text) {
        val s = ch.toString()
        canvas.drawText(s, cx, y, paint)
        cx += paint.measureText(s) + gap
    }
}

private const val FIRST_TIP =
    "点中间开菜单，两侧翻页，按钮长按看说明"

/** 滑动阅读：正文按每这么多行切成一块渲染（块之间无缝，视觉上是连续滚动） */
private const val SCROLL_CHUNK = 24

/**
 * 滑动模式「翻一屏」的动画时长（毫秒）。
 *
 * 以前用的是 animateScrollBy 的默认 spring，惯性大、收尾拖沓，一屏能磨掉一秒多；
 * 换成固定时长的线性 tween，翻页干脆、速度可控，自动翻页时才跟得上设定的秒数。
 */
private const val SCROLL_TURN_MS = 380

/** 仿真翻页：自动翻页 / 点按 / 音量键触发的整程卷页时长（毫秒）；拖动松手后的收尾按剩余进度折算 */
private const val CURL_TURN_MS = 300

/** 仿真翻页：拖动没过阈值松手后弹回原页的时长（毫秒，按已拖进度折算） */
private const val CURL_SNAP_BACK_MS = 200

/**
 * 滑动阅读（整章连续上下滚动）。
 * 用 LazyColumn 分块渲染，只绘制可见的几块 —— 长章节也不会一帧画几千行。
 * 块与块之间不留空行，所以看上去就是一篇连续的文章。
 */
@Composable
private fun ScrollBody(
    lines: List<PageLine>,
    paint: android.text.TextPaint,
    lineHeightPx: Float,
    paraGapPx: Float,
    padX: Float,
    padY: Float,
    textW: Float,
    justify: Boolean,
    imgCache: Map<String, android.graphics.Bitmap?>,
    imagePaint: android.graphics.Paint,
    scroller: LazyListState,
    onLineAtTop: (Int) -> Unit,
    tapPaging: Boolean,
    /** 点击区域预设：0 经典 / 1 宽翻页 / 2 对半分 / 3 自定义（新增参数，默认值保持老行为） */
    tapPreset: Int = 0,
    /** 自定义点击区左右百分比（仅 tapPreset == 3 时生效） */
    tapLeftPct: Int = 30,
    tapRightPct: Int = 30,
    /** 右手模式：左右点击含义对调 */
    rtl: Boolean = false,
    onTapCenter: () -> Unit,
    onPageDown: () -> Unit,
    onPageUp: () -> Unit,
    hasNextChapter: Boolean,
    onNextChapter: () -> Unit,
    /** 点到了正文插图（放大查看） */
    onImageTap: (ImageRef) -> Unit = {},
    /** 底部状态栏占掉的高度，滚动内容要给它让位，否则最后一行被压住 */
    bottomInset: Float = 0f,
    /**
     * 当前章标识，只用来做列表 key。
     *
     * ⚠️ 没有它的时候 `itemsIndexed` 按**位置**复用：换章后 LazyColumn 会把
     * 上一章的 firstVisibleItemIndex 原样保留下来，于是新章一进来就停在同一行号处
     * —— 用户看到的就是「点下一章，进度还是本章那个百分比，还得手动往回滑」。
     * 把章号拼进 key，换章时全部 key 都变，列表自然回到顶部。
     */
    chapterKey: Int = 0,
    /** 圆屏上下弧带高度（px）；>0 时滚动窗口要避开它 */
    roundInset: Float = 0f,
    /** 朗读正在念的行号（全书行号）；-1 = 不高亮 */
    speakLine: Int = -1,
    /** 高亮底色 ARGB；0 = 不高亮 */
    highlightArgb: Int = 0,
    /** 高亮左侧竖条 ARGB（不透明主色） */
    highlightAccentArgb: Int = 0,
    /** 待滚动到的目标行号（布局完成后执行一次） */
    pendingScrollLine: Int? = null,
    /** 滚完回调，用来清掉 pending */
    onScrollApplied: () -> Unit = {}
) {
    val density = LocalDensity.current
    val chunks = remember(lines) { lines.chunked(SCROLL_CHUNK) }

    LaunchedEffect(lines, pendingScrollLine, chapterKey) {
        val target = pendingScrollLine ?: return@LaunchedEffect
        val idx = (target / SCROLL_CHUNK).coerceAtLeast(0)
        /*
         * 必须等列表**真的完成测量**再滚，不能只等一帧。
         *
         * 新章的 items 带着全新 key 落地，LazyColumn 手上一帧还只有很短的旧内容
         * （日志里 lines=1），这时 scrollToItem(8) 会被夹到 0；
         * 等 items 装满后它又停在 0 —— 章内位置就这么丢了。
         * snapshotFlow 读 layoutInfo.totalItemsCount，凑够目标项再滚一次最稳。
         */
        snapshotFlow { scroller.layoutInfo.totalItemsCount }
            .first { it > idx }
        /*
         * 光 scrollToItem(idx, 0) 不够 —— 那只是滚到「这一块的第 0 行」。
         * 一个 chunk 装 SCROLL_CHUNK 行，目标行常落在块中间，offset 给 0
         * 就等于回到块首、也就是章首，阅读位置照样丢。
         * 这里把块内前几行的高度累加出来当 offset 用。
         */
        val startInChunk = idx * SCROLL_CHUNK
        var offsetPx = 0f
        for (gi in startInChunk until target.coerceAtMost(lines.size)) {
            val ln = lines.getOrNull(gi) ?: break
            if (gi > 0 && ln.paraStart) offsetPx += paraGapPx
            offsetPx += ln.height(lineHeightPx)
        }
        scroller.scrollToItem(idx, offsetPx.toInt())
        withFrameNanos { }
        onScrollApplied()
    }
    val topPad = with(density) { padY.toDp() }
    val bottomPad = with(density) { (padY + bottomInset).toDp() }

    /*
     * 滚动窗口还要再避开上下两条弧带。
     *
     * contentPadding 只管内容的起始/结束留白，**可见区域仍是整个 Box** ——
     * 滚起来之后文字照样跑到顶部百分比、底部时间底下。
     * 这里给 Box 加一层垂直 padding，把可滚动窗口真正压到两条弧带之间。
     */
    // 圆屏时上下都要让出状态栏的高度；方屏只让底部那条状态栏
    /*
     * 可见区域要真正避开上下两条"状态栏带"。
     *
     * contentPadding 只管"内容结束后多留一截"—— 滚动到中间时最后一行照样贴着屏底，
     * 于是文字和底部时间叠在一起（方屏实测）。所以这里给 Box 本身加 padding，
     * 把可滚动窗口压进两条带之间。
     *
     * 圆屏：上下都让（状态栏在中轴，上下各一条弧带）
     * 方屏：只让底部（状态栏在底部一行）
     */
    val safeTopPad = with(density) { roundInset.toDp() }
    val safeBottomPad = with(density) { (bottomInset * 0.55f).toDp() }

    Box(
        Modifier.fillMaxSize()
            .then(
                if (safeTopPad > 0.dp || safeBottomPad > 0.dp)
                    Modifier.padding(top = safeTopPad, bottom = safeBottomPad)
                else Modifier
            )
            /*
             * key 必须带上 lines / paint / 几何参数：
             * 以前只写 pointerInput(tapPaging)，闭包捕获的是首次组合时的 lines（那时还是空表）
             * 与首次的 paint —— 排版完成、换字号、换字体之后，命中测试还在拿旧行表 / 旧画笔算矩形，
             * 于是滚动模式下点图经常点不中（被判成翻页或开菜单）。这里任何一项变了都重建手势检测器。
             */
            .pointerInput(
                tapPaging, lines, paint, padX, textW, lineHeightPx, paraGapPx,
                tapPreset, tapLeftPct, tapRightPct, rtl
            ) {
            // 命中测试：用 imageRectsInRange 按每个可见块在列表里的真实偏移（item.offset，已含 contentPadding）
            // 算出插图矩形，再外围放容差。屏幕 y 与 item.offset 同一坐标系（都是 LazyColumn 顶部起算）。
            val tol = 10.dp.toPx()
            // 纵向容差放宽（理由同翻页模式：手表上按偏 10~20dp 很常见）
            val vTol = 26.dp.toPx()
            fun hitImageAt(x: Float, y: Float): ImageRef? {
                val info = scroller.layoutInfo
                for (item in info.visibleItemsInfo) {
                    val chunk = chunks.getOrNull(item.index) ?: continue
                    // ⚠️ 不再要求 y 必须落在 [item.offset, item.offset + item.size) 内：
                    // 那等于把容差在块边界上作废（手指恰好按在图上方一点、落在上一块里就点不中）。
                    // 直接对可见块里的每张图做「矩形 + 容差」判定，跨块边界也稳。
                    val startG = item.index * SCROLL_CHUNK
                    val r = imageRectsInRange(
                        lines, startG, startG + chunk.size,
                        item.offset.toFloat(), padX, textW,
                        lineHeightPx, paraGapPx, paint
                    ).firstOrNull { (_, rect) ->
                        x >= rect.left - tol && x <= rect.right + tol &&
                            y >= rect.top - vTol && y <= rect.bottom + vTol
                    }?.first
                    if (r != null) return r
                }
                return null
            }
            detectTapGestures(
                // 长按图 = 看图；长按空白才是开关菜单（手表上点击容易被判成长按）
                onLongPress = { pos ->
                    val hit = hitImageAt(pos.x, pos.y)
                    if (hit != null) onImageTap(hit) else onTapCenter()
                },
                onTap = { offset ->
                    val hit = hitImageAt(offset.x, offset.y)
                    if (hit != null) { onImageTap(hit); return@detectTapGestures }

                    val w = size.width
                    if (!tapPaging) { onTapCenter(); return@detectTapGestures }
                    // 与翻页模式共用同一套点击分区 / 左右手方向
                    when (resolveTapZone(
                        offset.x, w.toFloat(), tapPreset, tapLeftPct, tapRightPct, rtl
                    )) {
                        TapZone.PREV -> onPageUp()
                        TapZone.NEXT -> onPageDown()
                        TapZone.MENU -> onTapCenter()
                    }
                }
            )
        }
    ) {
        LazyColumn(
            state = scroller,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topPad, bottom = bottomPad)
        ) {
            // key 里带章号：换章 → 全部 key 失效 → 从顶部重新布局，不会继承旧滚动位置
            // ⚠️ key 必须**真插值**。上一版这里写成了带转义的字面量，
            // 每一块的 key 都是同一串 "$chapterKey-$ci"，LazyColumn 校验第二项就抛
            // IllegalArgumentException: Key was already used —— 滚动模式一翻页必崩。
            // 用字符串拼接而不是模板串，彻底避开 $ 转义这一坑。
            itemsIndexed(chunks, key = { ci, _ -> chapterKey.toString() + "-" + ci }) { ci, chunk ->
                val startGlobal = ci * SCROLL_CHUNK
                var h = 0f
                chunk.forEachIndexed { j, ln ->
                    if (startGlobal + j > 0 && ln.paraStart) h += paraGapPx
                    h += ln.height(lineHeightPx)
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(with(density) { h.toDp() })
                        .drawWithCache {
                            onDrawBehind {
                                val canvas = drawContext.canvas.nativeCanvas
                                var y = -paint.fontMetrics.ascent
                                chunk.forEachIndexed { j, ln ->
                                    val gi = startGlobal + j
                                    if (gi > 0 && ln.paraStart) y += paraGapPx
                                    val ref = ln.img
                                    if (ref != null) {
                                        drawInlineImage(
                                            canvas, imgCache[ref.path], ln, imagePaint,
                                            padX, y + paint.fontMetrics.ascent, textW
                                        )
                                        y += ln.height(lineHeightPx)
                                        return@forEachIndexed
                                    }
                                    val x = if (ln.paraStart) ln.indent else 0f
                                    val lastOfPara = (gi + 1 >= lines.size) || lines[gi + 1].paraStart
                                    // 朗读高亮：同翻页模式，基线 → 行顶要用 +ascent
                                    if (gi == speakLine && highlightArgb != 0) {
                                        val top = y + paint.fontMetrics.ascent
                                        val bottom = top + lineHeightPx
                                        val bg = android.graphics.Paint().apply { color = highlightArgb }
                                        canvas.drawRoundRect(
                                            padX - 6.dp.toPx(), top - 1.dp.toPx(),
                                            padX + textW + 6.dp.toPx(), bottom + 1.dp.toPx(),
                                            7.dp.toPx(), 7.dp.toPx(), bg
                                        )
                                        val accent = android.graphics.Paint().apply {
                                            color = highlightAccentArgb
                                            isAntiAlias = true
                                        }
                                        canvas.drawRoundRect(
                                            padX - 6.dp.toPx(), top - 1.dp.toPx(),
                                            padX - 3.dp.toPx(), bottom + 1.dp.toPx(),
                                            2.dp.toPx(), 2.dp.toPx(), accent
                                        )
                                    }
                                    drawLine(canvas, paint, ln.text, padX + x, y, textW, justify && !lastOfPara)
                                    y += lineHeightPx
                                }
                            }
                        }
                )
            }
            if (hasNextChapter) {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            onClick = onNextChapter
                        ) {
                            Text(
                                "下一章 ▶", style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        }

        // 把"当前顶部是第几行"报给外层（进度、续读位置）
        LaunchedEffect(scroller, chunks.size) {
            snapshotFlow { scroller.firstVisibleItemIndex to scroller.firstVisibleItemScrollOffset }
                .collect { (i, off) ->
                    val line = i * SCROLL_CHUNK + (off / lineHeightPx).toInt()
                    onLineAtTop(line.coerceIn(0, (lines.size - 1).coerceAtLeast(0)))
                }
        }
    }
}

/* ============================================================
 * 遮罩层：顶部 + 左侧亮度 + 底部菜单（图标 + 文字）
 * ============================================================ */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ReaderOverlay(
    title: String,
    chapterTitle: String,
    chapterIdx: Int,
    chapterCount: Int,
    pageIdx: Int,
    pageCount: Int,
    speaking: Boolean,
    autoSeconds: Int,
    /** 自动翻页剩余毫秒 / 总毫秒（画倒计时环） */
    autoLeftMs: Long = 0L,
    autoTotalMs: Long = 0L,
    /** 圆屏手表：标题居中、图标让位给文字 */
    round: Boolean,
    onBack: () -> Unit,
    onOpenToc: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSearch: () -> Unit,
    onAutoPage: () -> Unit,
    onBookmark: () -> Unit,
    onThemeToggle: () -> Unit,
    onSpeak: () -> Unit,
    onSpeakSettings: () -> Unit,
    onTypo: () -> Unit,
    onOther: () -> Unit,
    onDismiss: () -> Unit,
    onTip: (String) -> Unit,
    bgColor: Color,
    fgColor: Color
) {
    val frac = if (chapterCount > 0) (chapterIdx + (pageIdx + 1f) / pageCount.coerceAtLeast(1)) / chapterCount else 0f
    // 工具栏不给 MaterialTheme 决定颜色，直接用阅读底色的对比色推算 —— 深浅主题下都一定看得清
    val barColor = androidx.compose.ui.graphics.lerp(bgColor, fgColor, 0.12f)
    val dimColor = fgColor.copy(alpha = 0.78f)
    // 只在上/下加两条工具栏，中间正文保持原样可见（原来是整屏 94% 遮罩，夜间会把正文压成一片黑）
    Box(Modifier.fillMaxSize()) {
        // 整屏可点关闭：工具栏会盖在上面（后绘制的优先响应），
        // 所以这块实际只响应工具栏之外的空白 —— 但它是"点哪儿都能退"的兜底。
        Box(
            Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { onDismiss() }
        )

        // 圆屏：顶部工具栏贴着屏幕上沿，那里弧线收得最狠 ——
        // 按该高度算内缩，否则两端的返回/目录图标会被圆弧切掉。
        val cfgR = androidx.compose.ui.platform.LocalConfiguration.current
        val shortDpR = minOf(cfgR.screenWidthDp, cfgR.screenHeightDp).toFloat()
        // ⚠️ 不能用完整圆弧内缩（0~52dp 高度算出约 60dp），
        // 那会把顶部一行的返回和关闭按钮整个推出圆外 —— 用户就"关不掉菜单"了。
        // 取 1/3 就够让图标离开弧线，三个元素都还留在圆内。
        val barInset = if (round) (CircleSafeArea.horizontalInsetAt(shortDpR, 0f, 52f).value / 2f).dp else 0.dp
        Surface(
            shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp),
            // 圆屏：顶部是弧线，矩形底色会在两端露出方角。但完全透明会让正文
            // 透过工具栏、和标题叠成两层字（实测）。折中：用接近阅读底色的
            // 不透明色，并在圆屏下收窄到中轴附近 —— 既遮住正文，两端也不会露方角。
            color = barColor,
            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)
        ) {
            // 顶部：返回 / 书名·章节名（点一下进目录）/ 说明
            Row(
                Modifier.fillMaxWidth().padding(4.dp).padding(horizontal = barInset),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back),
                        contentDescription = "返回",
                        tint = if (round) fgColor.copy(alpha = 0.72f) else fgColor
                    )
                }
                // 圆屏：顶部只有返回 / 书名 / 关闭三个元素。
                // 章节号和进度在下面那行「第 x/61 章 · 第 y 页 · z%」已经显示，
                // 这里再放一遍会把顶栏挤成两行、在 225dp 屏上和进度行叠在一起。
                Box(
                    Modifier.weight(1f).height(40.dp).combinedClickable(
                        onClick = onOpenToc,
                        onLongClick = { onTip("打开目录") }
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.bodySmall,
                        color = fgColor,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                /*
                 * 关闭按钮。
                 *
                 * 原来这里放的是「目录」图标，但底部工具栏第一行第一个就是「目录」——
                 * 同一个功能占两个位置，反而把最需要的「关掉菜单」挤没了。
                 *
                 * 而"点空白处收起"在圆屏上很不可靠：上下两条工具栏占掉大半屏，
                 * 开了圆屏安全边距后两侧又被弧线切掉，中间那条缝窄到很难点中，
                 * 用户就卡在菜单里出不来。换成一个看得见的 × 最稳。
                 */
                IconButton(onClick = onDismiss) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = "关闭菜单",
                        tint = if (round) fgColor.copy(alpha = 0.72f) else fgColor
                    )
                }
            }

        }

        // 底部工具栏
        Surface(
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            color = barColor,
            modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // 上一章 · 页数进度 · 下一章
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextIconButton(
                        icon = R.drawable.ic_chevron_left, label = "上一章",
                        tip = "跳到上一章开头", onClick = onPrevChapter, onTip = onTip, tint = fgColor
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            "第 ${chapterIdx + 1}/$chapterCount 章 · 第 ${pageIdx + 1}/$pageCount 页 · ${(frac * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = dimColor,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        LinearProgressIndicator(
                            progress = frac.coerceIn(0f, 1f),
                            modifier = Modifier.fillMaxWidth().height(5.dp),
                            color = fgColor,
                            trackColor = fgColor.copy(alpha = 0.22f)
                        )
                    }
                    TextIconButton(
                        icon = R.drawable.ic_chevron_right, label = "下一章",
                        tip = "跳到下一章开头", onClick = onNextChapter, onTip = onTip, tint = fgColor
                    )
                }

                // 4 个圆形按钮：搜索 / 自动翻页 / 书签 / 夜间模式
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextIconButton(
                        icon = R.drawable.ic_search, label = "搜索",
                        tip = "搜已缓存章节，点结果跳页",
                        onClick = onSearch, onTip = onTip, tint = fgColor
                    )
                    // 自动翻页：开启时图标外圈带一道走完一圈就翻页的 M3 进度环，
                    // 剩余秒数压在图标上，比原来的"自动 5s"能看出还剩多久
                    AutoPageButton(
                        autoSeconds = autoSeconds,
                        leftMs = autoLeftMs,
                        totalMs = autoTotalMs,
                        onClick = onAutoPage,
                        onTip = { onTip("3/5/10/20/30 秒循环，设置里可调任意值") },
                        tint = fgColor
                    )
                    TextIconButton(
                        icon = R.drawable.ic_bookmark, label = "书签",
                        tip = "记下当前页，在目录里查看",
                        onClick = onBookmark, onTip = onTip, tint = fgColor
                    )
                    TextIconButton(
                        icon = R.drawable.ic_dark_mode, label = "夜间",
                        tip = "切换深色/浅色背景",
                        onClick = onThemeToggle, onTip = onTip, tint = fgColor
                    )
                }

                // 4 个按钮：目录 / 朗读 / 界面 / 设置
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextIconButton(
                        icon = R.drawable.ic_toc, label = "目录",
                        tip = "章节与书签",
                        onClick = onOpenToc, onTip = onTip, tint = fgColor
                    )
                    TextIconButton(
                        icon = if (speaking) R.drawable.ic_pause else R.drawable.ic_record_voice_over,
                        label = if (speaking) "朗读中" else "朗读",
                        tip = "朗读本页，长按设语速",
                        onClick = onSpeak, onLongClick = onSpeakSettings, onTip = onTip, tint = fgColor
                    )
                    TextIconButton(
                        icon = R.drawable.ic_format_size, label = "界面",
                        tip = "字号、行距、背景等排版设置",
                        onClick = onTypo, onTip = onTip, tint = fgColor
                    )
                    TextIconButton(
                        icon = R.drawable.ic_tune, label = "设置",
                        tip = "屏幕方向、常亮、翻页方式等",
                        onClick = onOther, onTip = onTip, tint = fgColor
                    )
                }
            }
        }
    }
}

/** 图标 + 文字的菜单按钮；长按显示功能说明 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RowScope.TextIconButton(
    icon: Int,
    label: String,
    tip: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onTip: (String) -> Unit,
    tint: Color = androidx.compose.ui.graphics.Color.Unspecified
) {
    Column(
        // ⚠️ 宽度用 weight 平分，**不要写死 56.dp**：
        // 320px 的屏在 density 240 下只有 213dp 宽，扣掉圆屏安全边距和行内边距只剩约 180dp，
        // 而 4 × 56 = 224dp —— 固定宽度必然溢出，最后一列会被挤出屏幕、第二行整行看不见
        // （模拟器实测就是这样）。平分之后任何宽度都放得下，213/4 ≈ 53dp 仍够 44dp 触控区。
        Modifier
            .weight(1f)
            .height(56.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = { if (onLongClick != null) onLongClick() else onTip(tip) }
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        /*
         * Material You 的图标容器：图标坐在一个 squircle（超椭圆圆角）tonal 底上，
         * 而不是裸图标贴文字。这是 M3 最认得出来的特征之一。
         *
         * 尺寸按 available width 自适应：320px 屏（density 240）一行 4 个只剩约 53dp，
         * 容器取 34dp + 上下留白，仍塞得下，且不把文字挤出去。
         */
        val container = MaterialTheme.colorScheme.secondaryContainer
        val onContainer = MaterialTheme.colorScheme.onSecondaryContainer
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(container),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = label,
                tint = if (tint == androidx.compose.ui.graphics.Color.Unspecified) onContainer else tint,
                modifier = Modifier.size(19.dp)
            )
        }
        Text(
            label, style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 3.dp)
        )
    }
}
/**
 * 自动翻页倒计时环：贴着屏幕边缘走一圈。
 *
 * 圆屏画同心圆弧，方屏画圆角矩形；只画一条细线（2.5dp），不挡正文。
 */
@Composable
private fun AutoPageRing(
    leftMs: Long,
    totalMs: Long,
    round: Boolean,
    color: androidx.compose.ui.graphics.Color,
    trackColor: androidx.compose.ui.graphics.Color
) {
    if (totalMs <= 0L) return
    val progress = (leftMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    Canvas(Modifier.fillMaxSize()) {
        // 线宽 3.5dp：太细在表盘上几乎看不见（2.5dp 实测只剩一条淡影）
        val stroke = 3.5.dp.toPx()
        val trackStroke = 1.5.dp.toPx()
        val inset = stroke / 2f + 1.dp.toPx()
        val w = size.width
        val h = size.height
        val style = androidx.compose.ui.graphics.drawscope.Stroke(
            stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round
        )

        if (round) {
            // 圆形：半径再往里收 2dp —— 表盘可见圆比 450×450 画布略小，贴边画会溢出
            val d = minOf(w, h) - inset * 2f - 2.dp.toPx() * 2f
            val topLeft = androidx.compose.ui.geometry.Offset((w - d) / 2f, (h - d) / 2f)
            val arcSize = androidx.compose.ui.geometry.Size(d, d)
            drawArc(color = trackColor, startAngle = -90f, sweepAngle = 360f,
                useCenter = false, topLeft = topLeft, size = arcSize,
                style = androidx.compose.ui.graphics.drawscope.Stroke(trackStroke))
            drawArc(color = color, startAngle = -90f, sweepAngle = 360f * progress,
                useCenter = false, topLeft = topLeft, size = arcSize, style = style)
        } else {
            // 方屏：圆角矩形，沿周长按进度截取
            val rr = 22.dp.toPx()
            val path = androidx.compose.ui.graphics.Path().apply {
                addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        inset, inset, w - inset, h - inset,
                        androidx.compose.ui.geometry.CornerRadius(rr, rr)
                    )
                )
            }
            drawPath(path, trackColor,
                style = androidx.compose.ui.graphics.drawscope.Stroke(trackStroke))
            val pm = androidx.compose.ui.graphics.PathMeasure().apply { setPath(path, false) }
            val seg = androidx.compose.ui.graphics.Path()
            pm.getSegment(0f, pm.length * progress, seg, true)
            drawPath(seg, color, style = style)
        }
    }
}

/**
 * 自动翻页按钮：图标外圈一道 Material 3 进度环。
 *
 * 环走完一圈正好翻一页，剩余秒数压在中间 —— 不用猜"还有多久"。
 * 关闭时就是普通图标按钮，环不出现。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RowScope.AutoPageButton(
    autoSeconds: Int,
    leftMs: Long,
    totalMs: Long,
    onClick: () -> Unit,
    onTip: () -> Unit,
    tint: androidx.compose.ui.graphics.Color
) {
    val on = autoSeconds > 0
    val progress = if (on && totalMs > 0L) {
        (leftMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val accent = MaterialTheme.colorScheme.primary

    Column(
        Modifier
            .weight(1f)
            .height(56.dp)
            .combinedClickable(onClick = onClick, onLongClick = { onTip() }),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // 与 TextIconButton 用同一套容器尺寸，保持菜单一排图标的形状一致
        val container = MaterialTheme.colorScheme.secondaryContainer
        val onContainer = MaterialTheme.colorScheme.onSecondaryContainer
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(container),
                contentAlignment = Alignment.Center
            ) {
                if (on) {
                    // 开启时：环画在容器内侧，中间压剩余秒数
                    Canvas(Modifier.size(28.dp)) {
                        val stroke = 2.2.dp.toPx()
                        val inset = stroke / 2f
                        val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
                        val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
                        drawArc(
                            color = onContainer.copy(alpha = 0.22f),
                            startAngle = -90f, sweepAngle = 360f, useCenter = false,
                            topLeft = topLeft, size = arcSize,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round
                            )
                        )
                        drawArc(
                            color = accent,
                            startAngle = -90f, sweepAngle = 360f * progress, useCenter = false,
                            topLeft = topLeft, size = arcSize,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round
                            )
                        )
                    }
                    Text(
                        text = ((leftMs + 999) / 1000).coerceAtLeast(0).toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        maxLines = 1
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_autoplay),
                        contentDescription = "自动翻页",
                        tint = onContainer,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
        Text(
            if (on) "自动" else "自动翻页",
            style = MaterialTheme.typography.labelSmall,
            color = if (on) accent else tint,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 3.dp)
        )
    }
}


/** 插图缓存上限：当前页 + 前后若干页，够翻页不卡，又不至于把内存吃穿 */
private const val MAX_IMG_CACHE = 12

/** 当前时间，形如 14:35（状态栏用） */
private fun clockText(): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())

/**
 * 在排版好的行里，找「第 para 段的第 cs 个字符」落在哪一行。
 *
 * 阅读进度存的是「段 + 段内偏移」而不是页码，所以换字号、换行距、开关状态栏之后
 * 行会重新切分，但同一个字还在，靠这个函数就能把读者放回原来的地方。
 * 找不到（比如字号变得太离谱）就逐级退让：该段最后一行 → 该段第一行。
 */
internal fun findLineFor(lines: List<PageLine>, para: Int, cs: Int): Int {
    if (lines.isEmpty() || para < 0) return -1
    val inside = lines.indexOfFirst {
        it.paraIndex == para && it.charStart <= cs && cs < it.charStart + it.text.length.coerceAtLeast(1)
    }
    if (inside >= 0) return inside
    val before = lines.indexOfLast { it.paraIndex == para && it.charStart <= cs }
    if (before >= 0) return before
    return lines.indexOfFirst { it.paraIndex == para }
}

/**
 * 续读恢复后，滑动模式要把"第几页"折算成顶部行号（纯逻辑，便于 JVM 单测）。
 *
 * ⚠️ 不能直接取 `page.start`：精确续读得到的目标行常落在页中段，
 * 取页首等于把读者往后甩一整页，之后防抖上报又把页首位置写回存档 ——
 * 每次退出重进都往后漂。页首只在"没有精确目标"时兜底。
 */
internal fun restoreScrollTopLine(
    pageIdx: Int,
    pages: List<com.webook.watch.text.Page>,
    exactLine: Int?
): Int {
    val page = pages.getOrNull(pageIdx)
    if (exactLine != null && page != null && exactLine in page.start until page.end) return exactLine
    return page?.start ?: 0
}

/**
 * 算出 [from, to) 这段行里所有插图的绘制矩形。
 *
 * 存在的意义是「绘制」和「点击命中」必须用同一套坐标，否则会出现"看着点中了却没反应"。
 * 所以这里的累加逻辑与两处 onDrawBehind 严格一致：
 *   - 翻页模式：y 从 -ascent 起，每行 += lineHeight；插图行 += 它自己的高度（**不加段间距**，因为翻页绘制也没加）
 *   - 滑动模式：同样，但**要加段间距**（滚动绘制加了），所以 paraGap 传 paraGapPx
 *
 * @param baseY 这段内容「第一行行顶」对应的屏幕 y（翻页传 padY；滚动传 LazyColumn item 的 offset）
 * @param paraGap 段间距，翻页模式传 0
 */
private fun imageRectsInRange(
    lines: List<PageLine>,
    from: Int,
    to: Int,
    baseY: Float,
    padX: Float,
    textW: Float,
    lineHeightPx: Float,
    paraGap: Float,
    paint: android.graphics.Paint
): List<Pair<ImageRef, android.graphics.RectF>> {
    val out = ArrayList<Pair<ImageRef, android.graphics.RectF>>()
    if (from >= to || lines.isEmpty()) return out
    val ascent = paint.fontMetrics.ascent
    var y = -ascent
    for (i in from until to) {
        val ln = lines.getOrNull(i) ?: break
        if (paraGap > 0f && i > 0 && ln.paraStart) y += paraGap
        val ref = ln.img
        if (ref != null) {
            if (ln.imgW > 0f && ln.imgH > 0f) {
                val left = padX + (textW - ln.imgW) / 2f
                val top = baseY + y + ascent
                out.add(ref to android.graphics.RectF(left, top, left + ln.imgW, top + ln.imgH))
            }
            y += ln.height(lineHeightPx)
        } else {
            y += lineHeightPx
        }
    }
    return out
}

/**
 * 插图放大查看层。
 *
 * 手表屏幕小，正文里的插图最多只占版面 62%，细节（地图、示意图、族谱）根本看不清。
 * 点一下图就撑满屏幕看，**单指拖动**平移看局部，再点一下退出 —— 全程不需要双指缩放，
 * 因为手表上双指手势本来就很难做出来。
 *
 * 1.0.24 起支持**多图连看**：传入整本书的插图序列 + 点开的那张的位置，
 * 顶部给「‹ 3 / 12 ›」的切换条，左右滑动也能换图。
 * 只有一张图时切换条整体不出现，界面与以前完全一致。
 *
 * 这里会**按更高的分辨率重新解码一次**：正文里那张是按正文宽度降采样的，直接放大是糊的。
 */
@Composable
private fun ImageZoomView(
    bookPath: String?,
    images: List<ImageRef>,
    startIndex: Int,
    onClose: () -> Unit,
) {
    val total = images.size
    /** 当前看的是第几张（0 起） */
    var index by remember { mutableIntStateOf(startIndex.coerceIn(0, (total - 1).coerceAtLeast(0))) }
    val ref = images.getOrNull(index) ?: return

    /**
     * 正在显示的那张位图。
     * 切图是异步解码（要回 zip 里现读），为了不闪白屏，**先接着显示上一张**，新图就绪再换上去。
     */
    var shown by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var shownPath by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }

    var offset by remember { mutableStateOf(Offset.Zero) }
    // 1f = 撑满屏幕宽度；>1 表示用户手动放大；封顶 3f 防止把手表 96MB 堆吃爆
    var scale by remember { mutableFloatStateOf(1f) }
    // 提示只在本次查看里出现一次；以前是「按 ref 记」，切一张图就重弹一次，很吵
    var showHint by remember { mutableStateOf(true) }

    /** 新图淡入一下，切换才有「翻过去」的连贯感，而不是硬切 */
    val reveal = remember { Animatable(1f) }
    val swipePx = with(LocalDensity.current) { 36.dp.toPx() }
    val cs = MaterialTheme.colorScheme
    // Material 3 Expressive：放大/缩小用带一点回弹的弹簧过渡，而不是硬跳变
    val zoomAnim by animateFloatAsState(
        targetValue = scale,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "imageZoom"
    )
    val zoomed = scale > 1.001f
    val zoomContainer by animateColorAsState(
        targetValue = if (zoomed) cs.primaryContainer else cs.surfaceContainerHighest,
        animationSpec = tween(220), label = "zoomContainer"
    )
    val zoomContent by animateColorAsState(
        targetValue = if (zoomed) cs.onPrimaryContainer else cs.onSurfaceVariant,
        animationSpec = tween(220), label = "zoomContent"
    )

    fun goTo(target: Int) {
        if (target !in 0 until total || target == index) {
            return
        }
        index = target
    }

    LaunchedEffect(ref.path, bookPath) {
        loading = true
        failed = false
        val b = withContext(Dispatchers.IO) {
            // 1000px 足够手表屏放大看，又不至于把 96MB 的堆吃满
            EpubImages.load(bookPath, ref, 1000)
        }
        if (b != null) {
            shown = b
            shownPath = ref.path
        } else {
            failed = true
        }
        loading = false
    }
    // 换图只复位平移，缩放倍数保留：连看几张图时「我要放大看细节」这个意图是连续的
    LaunchedEffect(index) { offset = Offset.Zero }
    LaunchedEffect(shownPath) {
        if (shownPath != null) {
            reveal.snapTo(0.55f)
            reveal.animateTo(1f, tween(200))
        }
    }
    LaunchedEffect(Unit) {
        delay(3000)
        showHint = false
    }

    // 兜底：少数手表有物理侧键，桌面 / 投屏模式下也有系统返回手势。
    // 主入口是下面的返回按钮，这里只是多一条退路。
    BackHandler { onClose() }

    Box(
        Modifier
            .fillMaxSize()
            .background(cs.surfaceContainerLowest)
    ) {
        // shown 可能还是上一张（新图正在解码），这样切换过程中画面不会空白；
        // 这张图确实坏了（failed）就不再顶着上一张骗人，直接进下面的「插图不可用」
        val img = if (failed) null else shown
        if (img != null) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = reveal.value }
                // 拖动：放大态是平移看图；未放大时攒横移量，松手超过阈值就切上一张 / 下一张。
                // detectDragGestures 用 requireUnconsumed=false 起手，所以和下面的点击检测可以共存。
                .pointerInput(ref.path) {
                    var swipe = 0f
                    detectDragGestures(
                        onDragStart = { swipe = 0f },
                        onDrag = { change, drag ->
                            change.consume()
                            if (scale > 1.001f) {
                                offset = Offset(offset.x + drag.x, offset.y + drag.y)
                            } else {
                                swipe += drag.x
                            }
                        },
                        onDragEnd = {
                            if (scale <= 1.001f && abs(swipe) > swipePx) {
                                if (swipe < 0f) goTo(index + 1) else goTo(index - 1)
                            }
                        }
                    )
                }
                .pointerInput(ref.path) {
                    // 只有在未放大（scale==1）时点一下才关闭；放大后点一下留给看图，
                    // 避免看图时误触闪退出界面。放大态下只能靠「返回」按钮退出。
                    detectTapGestures { if (scale <= 1.001f) onClose() }
                }
            ) {
                val iw = img.width.toFloat()
                val ih = img.height.toFloat()
                if (iw <= 0f || ih <= 0f) return@Canvas
                // 撑满屏幕宽度 = 1f；再乘 scale（带弹簧动画）即为用户手动放大的倍率
                val k = (size.width / iw) * zoomAnim
                val dw = iw * k
                val dh = ih * k
                // 平移量夹在「图刚好铺满屏幕」的范围内：小图拖不出屏幕，大图也拖不出空白边
                val maxX = ((dw - size.width) / 2f).coerceAtLeast(0f)
                val maxY = ((dh - size.height) / 2f).coerceAtLeast(0f)
                val dx = offset.x.coerceIn(-maxX, maxX)
                val dy = offset.y.coerceIn(-maxY, maxY)
                // 统一「居中 + 平移」：图比屏幕高时上下各露出一部分，居中最自然
                val left = (size.width - dw) / 2f + dx
                val top = (size.height - dh) / 2f + dy
                drawImage(
                    image = img.asImageBitmap(),
                    dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                    dstSize = IntSize(dw.roundToInt(), dh.roundToInt())
                )
            }
            AnimatedVisibility(
                visible = showHint,
                enter = fadeIn() + scaleIn(initialScale = 0.86f, animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy)),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = cs.surfaceContainerHighest.copy(alpha = 0.94f),
                    contentColor = cs.onSurfaceVariant,
                    tonalElevation = 4.dp
                ) {
                    Text(
                        if (total > 1) "拖动看细节 · 左右滑动换图" else "单指拖动可查看细节",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        } else if (failed) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = cs.errorContainer,
                contentColor = cs.onErrorContainer,
                tonalElevation = 6.dp,
                modifier = Modifier.align(Alignment.Center).padding(24.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    Text("插图不可用", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "原文件可能已被移动或删除\n点一下返回",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onErrorContainer.copy(alpha = 0.78f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
            Box(Modifier.fillMaxSize().pointerInput(ref.path) { detectTapGestures { onClose() } })
        } else {
            // 第一次打开、图还没解码出来：给个转圈，别让用户对着黑屏猜。
            // 这里必须铺一层全屏点击吸收 —— 否则这一瞬间的点击会穿透到底下的阅读页，
            // 把菜单打开（"点插图结果弹出菜单"的另一个来源）。
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }
            ) {
                CircularProgressIndicator(
                    color = cs.primary,
                    trackColor = cs.surfaceContainerHighest,
                    strokeWidth = 3.dp,
                    modifier = Modifier.align(Alignment.Center).size(28.dp)
                )
            }
        }

        // 切图时新图还在解码：上一张继续显示，右下角补一个小转圈，表示"下一张马上到"
        if (loading && shown != null && shownPath != ref.path) {
            CircularProgressIndicator(
                color = cs.primary,
                trackColor = cs.surfaceContainerHighest,
                strokeWidth = 2.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 96.dp)
                    .size(20.dp)
            )
        }

        /**
         * 顶部居中的切换条：‹ 3 / 12 ›。
         *
         * 为什么放顶部而不是和底部工具条挤在一行：手表屏只有 320×360，底部已经有
         * 返回 / 放大 / 缩小 三个「图标+文字」按钮了（1.0.23 的成果），再塞两个箭头加计数
         * 会把一行撑爆、边角还被圆屏吃掉。上下分居，拇指下够缩放、上够翻页，都不打架。
         *
         * 只有一张图时整条不出现 —— 数量为 1 的书不该看到"1 / 1"这种没用的控件。
         */
        if (total > 1) {
            // ⚠️ 0.45 太淡：实测在浅色整页插图（那种白底人物图）上，
            // 白字计数几乎看不见。提高到 0.72 —— 仍能透出一点底图，但文字始终清晰。
            Surface(
                color = cs.surfaceContainerHigh.copy(alpha = 0.94f),
                contentColor = cs.onSurface,
                shape = RoundedCornerShape(50),
                tonalElevation = 6.dp,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 16.dp)
                    .height(48.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 4.dp)
                ) {
                    GalleryArrow(
                        icon = R.drawable.ic_chevron_left,
                        desc = "上一张",
                        enabled = index > 0,
                        onClick = { goTo(index - 1) }
                    )
                    Text(
                        "${index + 1} / $total",
                        color = cs.onSurface,
                        // 等宽数字（tnum）：1→9 换到 10、99 换到 100 时整条不会左右抖动
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    GalleryArrow(
                        icon = R.drawable.ic_chevron_right,
                        desc = "下一张",
                        enabled = index < total - 1,
                        onClick = { goTo(index + 1) }
                    )
                }
            }
        }

        /**
         * 底部居中的常驻工具条：返回 / 放大 / 缩小 三个按钮并排。
         *
         * 手表（尤其圆屏）**没有物理返回键**，而左边缘侧滑返回又被本应用主动禁用了
         * （1.0.8 起，为的是阅读时从左边缘划一下是翻页而不是误退出）——
         * 所以这一层只能自己给看得见的出口，不能指望系统手势。
         *
         * 放底部居中而不是右上角：圆屏四角是弧形，角上摆按钮既难看又难点。
         * 放大/缩小和返回放一起，单手拇指一横扫就够到，不用够角。
         */
        Surface(
            color = cs.surfaceContainerHigh.copy(alpha = 0.96f),
            contentColor = cs.onSurface,
            shape = RoundedCornerShape(50),
            tonalElevation = 8.dp,
            shadowElevation = 10.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp)
                .height(54.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(horizontal = 5.dp)
            ) {
                ZoomBarButton(
                    icon = R.drawable.ic_arrow_back,
                    label = "返回",
                    containerColor = cs.secondaryContainer,
                    contentColor = cs.onSecondaryContainer,
                    onClick = onClose
                )
                ZoomBarButton(
                    icon = R.drawable.ic_add,
                    label = "放大",
                    containerColor = zoomContainer,
                    contentColor = zoomContent,
                    onClick = { scale = (scale * 1.4f).coerceAtMost(3f) }
                )
                ZoomBarButton(
                    icon = R.drawable.ic_remove,
                    label = "缩小",
                    containerColor = zoomContainer,
                    contentColor = zoomContent,
                    onClick = {
                        scale = (scale / 1.4f).coerceAtLeast(1f)
                        if (scale <= 1.001f) offset = Offset.Zero
                    }
                )
            }
        }
    }
}

/**
 * 顶部切换条上的箭头按钮：Material Symbols 的 chevron（与全应用图标同一套）。
 *
 * 到头时**变淡并禁用点击**，而不是隐藏 —— 两个箭头的位置始终固定，
 * 切到第一张 / 最后一张时整条不会突然缩短、左右乱跳。
 * 44dp 是手表上拇指能稳稳按到的最小尺寸，图标 20dp 居中。
 */
@Composable
private fun GalleryArrow(
    @DrawableRes icon: Int,
    desc: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = if (enabled) cs.primaryContainer else Color.Transparent,
        contentColor = if (enabled) cs.onPrimaryContainer else cs.onSurface.copy(alpha = 0.32f),
        shape = RoundedCornerShape(50),
        modifier = Modifier.size(40.dp)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(icon),
                contentDescription = desc,
                tint = if (enabled) cs.onPrimaryContainer else cs.onSurface.copy(alpha = 0.32f),
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

/**
 * 缩放工具条上的单个按钮：图标 + 文字。点击反馈交给 Surface 自带涟漪。
 */
@Composable
private fun ZoomBarButton(
    @DrawableRes icon: Int,
    label: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(50),
        modifier = Modifier.height(44.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 11.dp)
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(19.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                label,
                color = contentColor,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}
