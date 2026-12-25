package com.webook.watch.ui.shelf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.webook.watch.R

/**
 * 书架的「整理与外观」入口条 + 浮层面板。
 *
 * 为什么是浮层而不是把选项全铺在书架上：
 *  - 450×450 圆屏在 2x 密度下只有约 225dp 宽，顶部还已经被扫目录/搜索/设置三个按钮占满；
 *  - 铺开四组 chips 会把书卡挤到看不见。所以标题栏保持原样，下面只加一条 34dp 高的
 *    摘要按钮（当前分组·排序 + 主题色点），点开后在居中的圆角卡片里慢慢选；
 *  - 卡片用 verticalScroll 兜底，屏幕再小也不会把选项裁掉；点遮罩或返回键关闭。
 */

/** 用 Canvas 画列表/网格小图标（不依赖额外图标库）：列表 = 三行圆点+横线，网格 = 2×2 方块 */
@Composable
fun ShelfViewGlyph(grid: Boolean, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (grid) {
            val gap = w * 0.18f
            val cw = (w - gap) / 2f
            val ch = (h - gap) / 2f
            val cr = CornerRadius(w * 0.08f, w * 0.08f)
            drawRoundRect(tint, Offset(0f, 0f), Size(cw, ch), cr)
            drawRoundRect(tint, Offset(cw + gap, 0f), Size(cw, ch), cr)
            drawRoundRect(tint, Offset(0f, ch + gap), Size(cw, ch), cr)
            drawRoundRect(tint, Offset(cw + gap, ch + gap), Size(cw, ch), cr)
        } else {
            val rowH = h / 3f
            val cr = CornerRadius(w * 0.06f, w * 0.06f)
            for (i in 0..2) {
                val cy = rowH * (i + 0.5f)
                drawCircle(tint, radius = w * 0.085f, center = Offset(w * 0.09f, cy))
                drawRoundRect(
                    tint,
                    Offset(w * 0.30f, cy - rowH * 0.20f),
                    Size(w * 0.70f, rowH * 0.40f),
                    cr
                )
            }
        }
    }
}

/** 勾选指示：未勾 = 空心圆；已勾 = 实心圆 + 对勾（对勾颜色用 [mark]） */
@Composable
fun ShelfCheckGlyph(checked: Boolean, tint: Color, mark: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val strokeW = (w * 0.12f).coerceAtLeast(1.2f)
        if (checked) {
            drawCircle(color = tint, radius = w / 2f, center = Offset(w / 2f, h / 2f))
            val path = Path().apply {
                moveTo(w * 0.27f, h * 0.52f)
                lineTo(w * 0.43f, h * 0.68f)
                lineTo(w * 0.74f, h * 0.34f)
            }
            drawPath(
                path,
                color = mark,
                style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        } else {
            drawCircle(
                color = tint,
                radius = w / 2f - strokeW / 2f,
                center = Offset(w / 2f, h / 2f),
                style = Stroke(width = strokeW)
            )
        }
    }
}

/**
 * 胶囊选择项：选中 = 强调色实底 + 对色文字；未选中 = 次级底 + 细描边。
 *
 * 这里刻意不用 Material3 的可点击 Surface：它内部会强制 48dp 的最小触控尺寸
 * （minimumInteractiveComponentSize），在 450×450 圆屏的浮层里会把每个 chip 撑到 48dp 高，
 * 一整屏就放不下几项了。用自绘的 Box + clickable 才能保持 29dp 的紧凑高度。
 */
@Composable
fun ShelfChoiceChip(
    text: String,
    selected: Boolean,
    palette: ShelfPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .height(29.dp)
            .clip(shape)
            .background(if (selected) palette.accent else palette.cardAlt, shape)
            .border(
                1.dp,
                if (selected) palette.accent else palette.outline.copy(alpha = 0.8f),
                shape
            )
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) palette.onAccent else palette.onSurface,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 书架顶部（标题栏下方）的整理入口条：
 *   [色点 · 当前分组 · 当前排序        ic_tune]  [列表/网格切换按钮]
 * 高 34dp，不抢书卡的空间。
 */
@Composable
fun ShelfOrganizerBar(
    palette: ShelfPalette,
    filter: ShelfFilter,
    sort: ShelfSort,
    hideFinished: Boolean,
    view: ShelfView,
    onOpenOrganizer: () -> Unit,
    onToggleView: () -> Unit,
    modifier: Modifier = Modifier
) {
    val summary = shelfSummary(filter, sort, hideFinished)
    val viewDesc = if (view == ShelfView.LIST) "切换为网格视图" else "切换为列表视图"
    val summaryInteraction = remember { MutableInteractionSource() }
    val viewInteraction = remember { MutableInteractionSource() }
    val pillShape = RoundedCornerShape(50)
    Row(
        modifier.fillMaxWidth().padding(top = 1.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 同样不用可点击 Surface：Android 的 48dp 最小触控尺寸会把这行 34dp 的入口撑高
        Box(
            modifier = Modifier
                .weight(1f)
                .height(34.dp)
                .clip(pillShape)
                .background(palette.card, pillShape)
                .border(1.dp, palette.outline, pillShape)
                .clickable(
                    interactionSource = summaryInteraction,
                    indication = androidx.compose.material3.ripple(),
                    role = Role.Button,
                    onClick = onOpenOrganizer
                )
                .semantics { contentDescription = "整理与外观，当前 $summary" }
        ) {
            Row(
                Modifier.fillMaxSize().padding(start = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 一个主题色小点：不打开面板也能看出当前是哪套外观
                ShelfDot(palette.accent, size = 6)
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurface,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 4.dp, end = 2.dp)
                )
                Icon(
                    painter = painterResource(R.drawable.ic_tune),
                    contentDescription = null,
                    tint = palette.muted,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(pillShape)
                .background(palette.card, pillShape)
                .border(1.dp, palette.outline, pillShape)
                .clickable(
                    interactionSource = viewInteraction,
                    indication = androidx.compose.material3.ripple(),
                    role = Role.Button,
                    onClick = onToggleView
                )
                .semantics { contentDescription = viewDesc },
            contentAlignment = Alignment.Center
        ) {
            // 图标显示的是「点了会切到哪种视图」：列表时画网格、网格时画列表
            ShelfViewGlyph(
                grid = view == ShelfView.LIST,
                tint = palette.accent,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

/** 面板里的小节标题（用强调色，弱但可读） */
@Composable
private fun ShelfSectionLabel(text: String, palette: ShelfPalette, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = palette.accent,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = modifier.padding(start = 2.dp, bottom = 2.dp)
    )
}

/** 主题预览色块：强调色圆 + 背景色圆心；选中时外圈描边 */
@Composable
private fun ShelfThemeSwatch(
    id: ShelfThemeId,
    selected: Boolean,
    palette: ShelfPalette,
    preview: ShelfPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .semantics {
                contentDescription = "${id.label}主题，${id.hint}${if (selected) "，已选中" else ""}"
            }
            .padding(vertical = 1.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(26.dp)
                .then(if (selected) Modifier.border(2.dp, palette.accent, CircleShape) else Modifier)
                .padding(3.dp)
                .clip(CircleShape)
                .background(preview.accent),
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(preview.background))
        }
        Text(
            text = id.label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
            color = if (selected) palette.accent else palette.muted,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.padding(top = 1.dp)
        )
    }
}

/**
 * 整理与外观浮层。所有改动立即写进 [com.webook.watch.data.ShelfExtraPrefs] 并触发重组：
 * 换主题时遮罩后面的书架（以及这张卡片本身）会当场变色，不用退出再进。
 */
@Composable
fun ShelfOrganizerSheet(
    palette: ShelfPalette,
    currentTheme: ShelfThemeId,
    sort: ShelfSort,
    filter: ShelfFilter,
    hideFinished: Boolean,
    view: ShelfView,
    onThemeChange: (ShelfThemeId) -> Unit,
    onSortChange: (ShelfSort) -> Unit,
    onFilterChange: (ShelfFilter) -> Unit,
    onHideFinishedChange: (Boolean) -> Unit,
    onViewChange: (ShelfView) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    // 四套主题的预览色都按当前深浅色模式构造，保证预览和点下去之后一致
    val previews = remember(scheme) { ShelfThemeId.entries.associateWith { buildShelfPalette(it, scheme) } }
    val scrimInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.58f))
            .clickable(interactionSource = scrimInteraction, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = palette.card,
            contentColor = palette.onSurface,
            border = BorderStroke(1.dp, palette.outline),
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .fillMaxWidth()
                // 吃掉卡片内部的点击，避免冒泡到遮罩把面板关掉；拖动仍交给下面的 verticalScroll
                .clickable(interactionSource = cardInteraction, indication = null) {}
        ) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "整理与外观",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.onSurface,
                        maxLines = 1
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "上下滑动",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
                        color = palette.muted,
                        maxLines = 1
                    )
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(palette.cardAlt)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = androidx.compose.material3.ripple(),
                                role = Role.Button,
                                onClick = onDismiss
                            )
                            .semantics { contentDescription = "关闭整理面板" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = null,
                            tint = palette.muted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))

                // 主题：左侧小节名 + 右侧四色预览横排，省掉一整行标题的高度
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ShelfSectionLabel("主题", palette, Modifier.width(28.dp))
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        ShelfThemeId.entries.forEach { id ->
                            ShelfThemeSwatch(
                                id = id,
                                selected = id == currentTheme,
                                palette = palette,
                                preview = previews[id] ?: palette,
                                onClick = { onThemeChange(id) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))

                ShelfSectionLabel("筛选", palette)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ShelfFilter.entries.forEach { f ->
                        ShelfChoiceChip(
                            text = f.label,
                            selected = f == filter,
                            palette = palette,
                            onClick = { onFilterChange(f) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(5.dp))

                ShelfSectionLabel("排序", palette)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ShelfSort.entries.take(2).forEach { s ->
                            ShelfChoiceChip(
                                text = s.label,
                                selected = s == sort,
                                palette = palette,
                                onClick = { onSortChange(s) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ShelfSort.entries.drop(2).forEach { s ->
                            ShelfChoiceChip(
                                text = s.label,
                                selected = s == sort,
                                palette = palette,
                                onClick = { onSortChange(s) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(5.dp))

                ShelfSectionLabel("显示", palette)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ShelfView.entries.forEach { v ->
                        ShelfChoiceChip(
                            text = v.label,
                            selected = v == view,
                            palette = palette,
                            onClick = { onViewChange(v) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                // 「隐藏已读完」做成整行可点的开关条，而不是 Material Switch：
                // 40dp 高的 Switch 在这块 175dp 宽的卡片里太占地方，整行点击也更适合手表手指
                val toggleShape = RoundedCornerShape(10.dp)
                val toggleInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .clip(toggleShape)
                        .background(if (hideFinished) palette.accentSoft else palette.cardAlt, toggleShape)
                        .border(
                            1.dp,
                            if (hideFinished) palette.accentSoft else palette.outline.copy(alpha = 0.8f),
                            toggleShape
                        )
                        .clickable(
                            interactionSource = toggleInteraction,
                            indication = androidx.compose.material3.ripple(),
                            role = Role.Button
                        ) { onHideFinishedChange(!hideFinished) }
                        .semantics {
                            contentDescription = "隐藏已读完的书，${if (hideFinished) "已开启" else "未开启"}"
                        }
                ) {
                    Row(
                        Modifier.fillMaxSize().padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ShelfCheckGlyph(
                            checked = hideFinished,
                            tint = if (hideFinished) palette.onAccentSoft else palette.muted,
                            mark = palette.accentSoft,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "隐藏已读完的书",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hideFinished) palette.onAccentSoft else palette.onSurface,
                            fontWeight = if (hideFinished) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            modifier = Modifier.weight(1f).padding(start = 6.dp)
                        )
                        Text(
                            text = if (hideFinished) "已开启" else "未开启",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hideFinished) palette.onAccentSoft else palette.muted,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
