package com.webook.watch.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.sin

/**
 * Material You 风格的小组件集合。
 *
 * 这些不是"Material 3 骨架 + 换颜色"，而是用 M3 的两条表达语汇重做：
 *   - **形状**：圆角/胶囊/圆形按角色分（图标容器用超椭圆圆角，徽标用圆形）
 *   - **动效**：缓慢连续的形变，而不是生硬的 0→1 动画
 */

/**
 * 三个呼吸的小圆点。比转圈的 CircularProgressIndicator 更"轻"，适合
 * 手表上那种"还在解析、马上就好"的短等待。
 *
 * 做法：三个点共享一条时间轴，相位差 0.15 / 0.30，用 sin 做缩放+透明度，
 * 所以看起来像水波依次起伏，而不是三个点各跳各的。
 */
@Composable
fun DotWaveLoading(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    dotSize: androidx.compose.ui.unit.Dp = 7.dp,
    gap: androidx.compose.ui.unit.Dp = 7.dp
) {
    val t = rememberInfiniteTransition(label = "dotwave")
    val phase by t.animateFloat(
        initialValue = 0f,
        targetValue = (2 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            tween(durationMillis = 1100, easing = LinearEasing),
            RepeatMode.Restart
        ),
        label = "phase"
    )
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(3) { i ->
            // 相位差让三个点依次到达波峰；sin 的范围 -1..1 映射到 0.45..1 的缩放
            val s = sin(phase - i * 0.85f).toFloat()
            val scale = 0.62f + 0.38f * ((s + 1f) / 2f)
            val alpha = 0.45f + 0.55f * ((s + 1f) / 2f)
            Box(
                Modifier
                    .size(dotSize * scale)
                    .clip(CircleShape)
                    .background(color.copy(alpha = alpha))
            )
        }
    }
}

/**
 * M3 expressive 的「波浪进度条」：一条线本身在缓慢起伏，填充部分用主色。
 *
 * 比 LinearProgressIndicator 更有生命感，且不需要知道百分比就能当不确定进度用。
 *
 * @param progress 0..1；传 null 表示不确定进度（整条都做成波浪）
 */
@Composable
fun WavyProgressBar(
    modifier: Modifier = Modifier,
    progress: Float? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    strokeWidth: androidx.compose.ui.unit.Dp = 4.dp
) {
    val t = rememberInfiniteTransition(label = "wavy")
    val shift by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(durationMillis = 1600, easing = LinearEasing),
            RepeatMode.Restart
        ),
        label = "shift"
    )
    Canvas(modifier = modifier.fillMaxWidth().height(strokeWidth * 3)) {
        val h = size.height
        val mid = h / 2f
        val amp = h * 0.26f
        val w = size.width
        val steps = 64
        // 先画轨道（同样起伏，颜色更淡）
        fun wave(fractionEnd: Float, c: Color, width: Float) {
            val segs = (steps * fractionEnd).toInt().coerceAtLeast(1)
            var prevX = 0f
            var prevY = 0f
            var has = false
            for (i in 0..segs) {
                val f = i / steps.toFloat()
                if (f > fractionEnd) break
                val x = w * f
                val y = mid + amp * kotlin.math.sin(((f * 3f + shift) * 2f * Math.PI).toFloat())
                if (has) {
                    drawLine(
                        color = c,
                        start = Offset(prevX, prevY),
                        end = Offset(x, y),
                        strokeWidth = width,
                        cap = StrokeCap.Round
                    )
                }
                prevX = x; prevY = y; has = true
            }
        }
        if (progress == null) {
            wave(1f, color, strokeWidth.toPx())
        } else {
            wave(1f, trackColor, strokeWidth.toPx() * 0.8f)
            wave(progress.coerceIn(0f, 1f), color, strokeWidth.toPx())
        }
    }
}

/**
 * M3 的图标容器：按角色给不同形状和色调。
 *
 * 这套"图标放进 tonal 容器"是 Material You 最显眼的特征之一 ——
 * 裸图标太素，而固定底色的方块又不像 M3。
 */
enum class IconContainerShape { Squircle, Circle, Square }

@Composable
fun IconBadge(
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 40.dp,
    shape: IconContainerShape = IconContainerShape.Squircle,
    container: Color = MaterialTheme.colorScheme.primaryContainer,
    content: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    /** 容器内图标/字形，通常传一个 Text 或 Icon */
    glyph: @Composable () -> Unit
) {
    val corner = when (shape) {
        IconContainerShape.Squircle -> size * 0.32f
        IconContainerShape.Circle -> size / 2
        IconContainerShape.Square -> 4.dp
    }
    Surface(
        modifier = modifier.size(size),
        shape = if (shape == IconContainerShape.Circle) CircleShape else RoundedCornerShape(corner),
        color = container,
        contentColor = content
    ) {
        Box(Modifier.fillMaxWidth().height(size), contentAlignment = Alignment.Center) {
            glyph()
        }
    }
}

/**
 * 加载遮罩：解析大书时盖一层。用 M3 的 scrim + 圆角卡片，
 * 并把 [DotWaveLoading] 放在里面，避免用户以为没反应。
 */
@Composable
fun LoadingOverlay(
    text: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp
    ) {
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DotWaveLoading()
            Text(text, style = MaterialTheme.typography.bodySmall, fontSize = 13.sp)
        }
    }
}
