package com.webook.watch.ui.shelf

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.webook.watch.R
import com.webook.watch.data.BookMeta

/**
 * 书架上的各个「零件」：导入行、空态、列表书卡、网格书卡。
 * 所有颜色都从 [ShelfPalette] 取，不再直接读 MaterialTheme.colorScheme —— 换肤只需要换色板。
 */

/** 整行可点的「导入图书」入口（和原来一样 56dp 高，位置固定在列表第一项） */
@Composable
fun ShelfImportRow(
    palette: ShelfPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.accentSoft,
        contentColor = palette.onAccentSoft,
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(56.dp).padding(vertical = 3.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = null,
                tint = palette.onAccentSoft,
                modifier = Modifier.size(24.dp)
            )
            Text(
                "导入图书",
                style = MaterialTheme.typography.titleSmall,
                color = palette.onAccentSoft,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
    }
}

/** 书架一本实体书都没有时的空态（文案与原版一致，颜色跟主题走） */
@Composable
fun ShelfEmptyState(
    palette: ShelfPalette,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_auto_stories),
            contentDescription = null,
            tint = palette.accent,
            modifier = Modifier.size(40.dp)
        )
        Text(
            "书架上还没有书",
            style = MaterialTheme.typography.titleSmall,
            color = palette.onSurface,
            modifier = Modifier.padding(top = 10.dp)
        )
        Text(
            "点上面的导入图书，选一种方式把书放进来",
            style = MaterialTheme.typography.labelSmall,
            color = palette.muted,
            textAlign = TextAlign.Center,
            lineHeight = 16.sp,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/**
 * 有书、但被当前分组或「隐藏已读」筛空了时的空态。
 * 必须说清楚为什么空、以及怎么回去 —— 否则用户会以为书丢了。
 */
@Composable
fun ShelfFilteredEmptyState(
    palette: ShelfPalette,
    filter: ShelfFilter,
    hideFinished: Boolean,
    hiddenCount: Int,
    booksSize: Int,
    onShowAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val title = when {
        filter == ShelfFilter.FINISHED -> "还没有已读完的书"
        filter == ShelfFilter.READING -> "没有在读的书"
        filter == ShelfFilter.UNREAD -> "没有未读的书"
        hideFinished -> "读完的书都藏起来了"
        else -> "没有符合条件的书"
    }
    val hint = when {
        filter == ShelfFilter.FINISHED -> "读到 ${(SHELF_FINISHED_THRESHOLD * 100).toInt()}% 以上会自动归到这里"
        filter == ShelfFilter.ALL && hideFinished -> "共 ${booksSize.coerceAtLeast(hiddenCount)} 本，已隐藏 $hiddenCount 本已读完的"
        filter == ShelfFilter.READING -> "在「全部」里挑一本书开始读吧"
        filter == ShelfFilter.UNREAD -> "书都读过了，去「在读」或「已读完」看看"
        else -> "点下面按钮查看全部图书"
    }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_auto_stories),
            contentDescription = null,
            tint = palette.accent.copy(alpha = 0.85f),
            modifier = Modifier.size(30.dp)
        )
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = palette.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp)
        )
        Text(
            hint,
            style = MaterialTheme.typography.labelSmall,
            color = palette.muted,
            textAlign = TextAlign.Center,
            lineHeight = 16.sp,
            modifier = Modifier.padding(top = 5.dp)
        )
        // 自绘胶囊按钮：不用可点击 Surface，避免被 Material3 的最小 48dp 触控尺寸撑高
        Box(
            Modifier
                .padding(top = 10.dp)
                .height(32.dp)
                .clip(RoundedCornerShape(50))
                .background(palette.accent)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = androidx.compose.material3.ripple(),
                    role = Role.Button,
                    onClick = onShowAll
                )
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "查看全部图书",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.onAccent
            )
        }
    }
}

/**
 * 列表视图的一行书。
 *
 * 与原版相比：封面从 44×60 放大到 52×70dp，第三行把进度条和「未读 / 在读 37% / 已读完」
 * 放在一起；整行高度基本不变，不挤压圆屏上仅有的可视区域。
 * 点击 = 开书，长按 = 调用方的操作菜单，交互方式与原版完全一致。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ShelfBookRow(
    book: BookMeta,
    cover: Bitmap?,
    progress: Float,
    palette: ShelfPalette,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // 按压缩放：手表屏小、无震动反馈，没有按压态时用户会怀疑点没点上，于是连点导致误翻页
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = tween(if (pressed) 90 else 160),
        label = "bookPress"
    )
    val shape = RoundedCornerShape(16.dp)
    val p = progress.takeIf { !it.isNaN() }?.coerceIn(0f, 1f) ?: 0f
    val status = shelfStatusOf(p)

    Surface(
        shape = shape,
        color = palette.card,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .then(
                if (palette.cardBorder != null) Modifier.border(1.dp, palette.cardBorder, shape) else Modifier
            )
            .scale(scale)
            .combinedClickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ShelfCover(
                book = book,
                cover = cover,
                palette = palette,
                modifier = Modifier.width(52.dp).aspectRatio(0.75f),
                cornerDp = 6.dp,
                fontSize = 22.sp
            )
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(
                    text = displayTitle(book),
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = bookMetaLine(book),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LinearProgressIndicator(
                        progress = { p },
                        modifier = Modifier.weight(1f).height(4.dp),
                        color = palette.accent,
                        trackColor = palette.progressTrack
                    )
                    Text(
                        text = progressLabel(p),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (status == ShelfStatus.UNREAD) palette.muted else palette.accent,
                        fontWeight = if (status == ShelfStatus.READING) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
            }
        }
    }
}

/**
 * 网格视图的一张书卡：大封面 + 一行书名 + 进度条/状态。
 * 宽度由 LazyVerticalGrid 的列分给，封面按 3:4 自适应；点击/长按与列表一致。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ShelfGridCard(
    book: BookMeta,
    cover: Bitmap?,
    progress: Float,
    palette: ShelfPalette,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = tween(if (pressed) 90 else 160),
        label = "bookGridPress"
    )
    val shape = RoundedCornerShape(14.dp)
    val p = progress.takeIf { !it.isNaN() }?.coerceIn(0f, 1f) ?: 0f
    val status = shelfStatusOf(p)

    Surface(
        shape = shape,
        color = palette.card,
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (palette.cardBorder != null) Modifier.border(1.dp, palette.cardBorder, shape) else Modifier
            )
            .scale(scale)
            .combinedClickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Column(
            Modifier.fillMaxWidth().padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ShelfCover(
                book = book,
                cover = cover,
                palette = palette,
                modifier = Modifier.fillMaxWidth().aspectRatio(0.75f),
                cornerDp = 8.dp,
                fontSize = 26.sp
            )
            Text(
                text = displayTitle(book),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = palette.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            )
            Text(
                text = progressLabel(p),
                style = MaterialTheme.typography.labelSmall,
                color = if (status == ShelfStatus.UNREAD) palette.muted else palette.accent,
                fontWeight = if (status == ShelfStatus.READING) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                modifier = Modifier.padding(top = 2.dp)
            )
            LinearProgressIndicator(
                progress = { p },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp),
                color = palette.accent,
                trackColor = palette.progressTrack
            )
        }
    }
}

/** 纯色小圆点（用在整理按钮 / 主题预览上） */
@Composable
fun ShelfDot(color: Color, size: Int = 8, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size.dp).background(color, RoundedCornerShape(50))
    )
}
