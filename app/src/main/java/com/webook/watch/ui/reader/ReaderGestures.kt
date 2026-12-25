package com.webook.watch.ui.reader

/**
 * 阅读手势的纯逻辑（不依赖 Android / Compose，JVM 单测直接覆盖）。
 *
 * 这里只算「点哪儿 / 往哪拖 / 松手算不算翻页」，真正画页面、写设置仍在 ReaderScreen。
 */

/** 一次点击最终应执行的动作（已按左手 / 右手模式换算成「上一页 / 下一页」语义） */
enum class TapZone { PREV, NEXT, MENU }

/**
 * 某个点击区域预设下，左侧、右侧翻页区各占屏宽的比例（0..1）。
 * 中间剩下的是菜单区；左右加起来正好 100% 时没有菜单区（靠长按开菜单）。
 */
fun tapZoneRatios(preset: Int, leftPct: Int, rightPct: Int): Pair<Float, Float> {
    return when (preset) {
        1 -> 0.40f to 0.40f
        2 -> 0.50f to 0.50f
        3 -> {
            val l = leftPct.coerceIn(10, 85)
            val r = rightPct.coerceIn(10, (100 - l).coerceAtLeast(10))
            l / 100f to r / 100f
        }
        else -> 0.32f to 0.32f
    }
}

/**
 * 把点击坐标换算成动作。
 *
 * @param x 触点横坐标（px），与 [width] 同一坐标系
 * @param width 阅读区宽度（px）
 * @param preset 0 经典 / 1 宽翻页 / 2 对半分 / 3 自定义
 * @param rtl true = 右手模式：左右动作对调（点左变下一页、点右变上一页）
 */
fun resolveTapZone(
    x: Float,
    width: Float,
    preset: Int,
    leftPct: Int,
    rightPct: Int,
    rtl: Boolean
): TapZone {
    if (width <= 0f) return TapZone.MENU
    val (l, r) = tapZoneRatios(preset, leftPct, rightPct)
    val f = (x / width).coerceIn(0f, 1f)
    val raw = when {
        f < l -> TapZone.PREV
        f >= 1f - r -> TapZone.NEXT
        else -> TapZone.MENU
    }
    if (!rtl) return raw
    return when (raw) {
        TapZone.PREV -> TapZone.NEXT
        TapZone.NEXT -> TapZone.PREV
        TapZone.MENU -> TapZone.MENU
    }
}

/**
 * 横向拖动方向是否朝「下一页」。
 * 左手模式（ltr）：向左拖（dx < 0）= 下一页；右手模式（rtl）：向右拖（dx > 0）= 下一页。
 */
fun isForwardDrag(dx: Float, rtl: Boolean): Boolean = if (rtl) dx > 0f else dx < 0f

/**
 * 仿真翻页拖动松手后：提交翻页还是弹回原页。
 *
 * @param progress 当前翻页进度 0..1（手指已拖过的屏宽比例）
 * @param velocityAlong 沿「提交方向」的松手速度 px/s（>0 = 正朝翻页方向甩；<0 = 反着甩）
 * @param minProgress 进度阈值：拖过屏宽的这个比例即算翻页（默认 30%）
 * @param minVelocityPxPerSec 速度阈值：进度不够但甩得够快也算翻页（默认 650 px/s）
 *
 * 规则：
 *   1. 明显往回甩（反向速度超过阈值）→ 一律弹回，哪怕已经拖过阈值；
 *   2. 正向速度够快 → 翻页（轻扫）；
 *   3. 否则看进度是否过阈值。
 */
fun curlShouldCommit(
    progress: Float,
    velocityAlong: Float,
    minProgress: Float = 0.30f,
    minVelocityPxPerSec: Float = 650f
): Boolean {
    val p = progress.coerceIn(0f, 1f)
    if (velocityAlong <= -minVelocityPxPerSec) return false
    if (velocityAlong >= minVelocityPxPerSec) return true
    return p >= minProgress
}
