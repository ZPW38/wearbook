package com.webook.watch.ui.shelf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.webook.watch.data.BookMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 书架封面（item16）。
 *
 * 封面来源的优先级：
 *   1. 调用方已经解码好的 `covers[book.id]`（MainActivity.refresh() 用 store.coverBitmap 读出来的）——
 *      这是正常路径，不重复读盘；
 *   2. 没给 bitmap 时，按 [BookMeta.cover] 自己找文件解一遍：
 *      它可能是 covers 目录下的文件名（LibraryStore.add 的写法），
 *      也可能是绝对路径 / file:// URI / 相对 filesDir 的路径（导入或迁移场景）；
 *      在 IO 线程按需降采样解码，不卡书架滚动；
 *   3. 都没有（或解码失败 / bitmap 已被回收）→ 用书名首字生成渐变占位封面。
 *
 * 不引入任何外部图片库，只用系统 BitmapFactory。
 */

/** 把 [BookMeta.cover] 解析成实际存在的封面文件；找不到返回 null（不抛异常） */
fun resolveCoverFile(ctx: Context, cover: String?): File? {
    val raw = cover?.trim().orEmpty()
    if (raw.isEmpty()) return null
    val candidates = ArrayList<File>(5)
    if (raw.startsWith("file://")) {
        runCatching { Uri.parse(raw).path }.getOrNull()?.takeIf { it.isNotBlank() }?.let { candidates.add(File(it)) }
    }
    val direct = runCatching { File(raw) }.getOrNull()
    if (direct != null && direct.isAbsolute) candidates.add(direct)
    // LibraryStore 的封面目录：<filesDir>/wearbook/covers/<cover 文件名>
    candidates.add(File(File(File(ctx.filesDir, "wearbook"), "covers"), raw))
    // 兜底：相对 filesDir 或相对 wearbook 私有目录的路径
    candidates.add(File(ctx.filesDir, raw))
    candidates.add(File(File(ctx.filesDir, "wearbook"), raw))
    return candidates.firstOrNull { it.isFile && it.canRead() }
}

/**
 * 解码封面，按 [maxSidePx] 的目标边长做 2 的幂降采样，避免手表上为大封面分配过多内存。
 * 失败返回 null，由调用方退回首字占位。
 */
fun decodeCoverBitmap(file: File, maxSidePx: Int = 256): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val w = bounds.outWidth
    val h = bounds.outHeight
    if (w <= 0 || h <= 0) return@runCatching null
    val target = maxSidePx.coerceAtLeast(32)
    var sample = 1
    val longest = maxOf(w, h)
    while (longest / (sample * 2) >= target) sample *= 2
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
    bmp?.takeIf { !it.isRecycled }
}.getOrNull()

/**
 * 拿到这本书实际可画的封面 bitmap。
 * 调用方传了可用 bitmap 就直接用；否则按元数据异步补读；都没有返回 null。
 */
@Composable
fun rememberBookCover(book: BookMeta, provided: Bitmap?): Bitmap? {
    val usable = provided?.takeIf { !it.isRecycled }
    val ctx = LocalContext.current
    val metaCover = book.cover?.trim().orEmpty()
    val needDisk = usable == null && metaCover.isNotEmpty()
    // key 里用 usable != null（布尔）而不是 bitmap 本身：同一张图对象变化不该重启解码
    var disk by remember(book.id, metaCover, usable != null) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(book.id, metaCover, usable != null) {
        disk = if (needDisk) {
            withContext(Dispatchers.IO) {
                runCatching { resolveCoverFile(ctx, metaCover)?.let { decodeCoverBitmap(it) } }.getOrNull()
            }
        } else null
    }
    return usable ?: disk
}

/**
 * 一本书的封面：有真封面就圆角裁切铺满展示；没有就画主题渐变 + 书脊 + 书名首字。
 * 尺寸由调用方通过 [modifier] 决定（列表 52×70dp 左右，网格自适应宽度）。
 */
@Composable
fun ShelfCover(
    book: BookMeta,
    cover: Bitmap?,
    palette: ShelfPalette,
    modifier: Modifier = Modifier,
    cornerDp: Dp = 6.dp,
    fontSize: TextUnit = 22.sp
) {
    val bitmap = rememberBookCover(book, cover)
    // 书脊一侧平直、书口一侧圆一些，像一本竖着立起的书
    val shape = RoundedCornerShape(
        topStart = cornerDp * 0.45f,
        topEnd = cornerDp * 1.35f,
        bottomEnd = cornerDp * 1.35f,
        bottomStart = cornerDp * 0.45f
    )
    val image = remember(bitmap) { bitmap?.takeIf { !it.isRecycled }?.asImageBitmap() }
    val gradient = palette.covers.getOrElse(coverGradientIndex(book, palette.covers.size)) {
        palette.covers.firstOrNull() ?: ShelfGradient(palette.accentSoft, palette.accent, palette.onAccentSoft)
    }

    Box(
        modifier = modifier.clip(shape).background(palette.cardAlt),
        contentAlignment = Alignment.Center
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        } else {
            Box(
                Modifier.matchParentSize().background(Brush.linearGradient(listOf(gradient.start, gradient.end)))
            )
            // 书脊阴影 + 顶部一道细装饰线，让纯色块看起来像一本小书的封面
            Canvas(Modifier.matchParentSize()) {
                val spineW = size.width * 0.11f
                drawRect(
                    color = Color.Black.copy(alpha = if (palette.dark) 0.30f else 0.12f),
                    topLeft = Offset.Zero,
                    size = Size(spineW, size.height)
                )
                drawRect(
                    color = Color.White.copy(alpha = if (palette.dark) 0.08f else 0.22f),
                    topLeft = Offset(spineW, 0f),
                    size = Size((size.width * 0.025f).coerceAtLeast(1f), size.height)
                )
                drawLine(
                    color = gradient.ink.copy(alpha = 0.30f),
                    start = Offset(size.width * 0.28f, size.height * 0.16f),
                    end = Offset(size.width * 0.80f, size.height * 0.16f),
                    strokeWidth = (size.width * 0.035f).coerceAtLeast(1f),
                    cap = StrokeCap.Round
                )
            }
            Text(
                text = coverInitial(book.title),
                color = gradient.ink,
                fontSize = fontSize,
                lineHeight = fontSize,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif,
                maxLines = 1,
                modifier = Modifier.padding(start = 2.dp)
            )
        }
        // 一圈很细的描边：真封面与渐变色块在浅色底上都能和卡片分开
        Box(Modifier.matchParentSize().border(1.dp, palette.coverBorder, shape))
    }
}
