package com.webook.watch.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阅读手势纯逻辑单测（点击分区 / 翻页方向 / 仿真翻页松手判定）。
 * 这些规则直接决定「点哪儿翻页、拖多少算翻页」，不能只靠手测。
 */
class ReaderGesturesTest {

    private val w = 320f

    @Test
    fun classicPreset_splitsAt32And68Percent() {
        assertEquals(TapZone.PREV, resolveTapZone(0f, w, 0, 30, 30, rtl = false))
        assertEquals(TapZone.PREV, resolveTapZone(w * 0.31f, w, 0, 30, 30, rtl = false))
        assertEquals(TapZone.MENU, resolveTapZone(w * 0.32f, w, 0, 30, 30, rtl = false))
        assertEquals(TapZone.MENU, resolveTapZone(w * 0.5f, w, 0, 30, 30, rtl = false))
        assertEquals(TapZone.MENU, resolveTapZone(w * 0.679f, w, 0, 30, 30, rtl = false))
        assertEquals(TapZone.NEXT, resolveTapZone(w * 0.68f, w, 0, 30, 30, rtl = false))
        assertEquals(TapZone.NEXT, resolveTapZone(w, w, 0, 30, 30, rtl = false))
    }

    @Test
    fun rtlSwapsPrevAndNextButNotMenu() {
        assertEquals(TapZone.NEXT, resolveTapZone(w * 0.1f, w, 0, 30, 30, rtl = true))
        assertEquals(TapZone.PREV, resolveTapZone(w * 0.9f, w, 0, 30, 30, rtl = true))
        assertEquals(TapZone.MENU, resolveTapZone(w * 0.5f, w, 0, 30, 30, rtl = true))
    }

    @Test
    fun widePreset_uses40And40() {
        assertEquals(TapZone.PREV, resolveTapZone(w * 0.39f, w, 1, 30, 30, rtl = false))
        assertEquals(TapZone.MENU, resolveTapZone(w * 0.40f, w, 1, 30, 30, rtl = false))
        assertEquals(TapZone.MENU, resolveTapZone(w * 0.599f, w, 1, 30, 30, rtl = false))
        // 右 40% 从 60% 开始（含边界）→ 60% 处已经是下一页
        assertEquals(TapZone.NEXT, resolveTapZone(w * 0.60f, w, 1, 30, 30, rtl = false))
        assertEquals(TapZone.NEXT, resolveTapZone(w * 0.61f, w, 1, 30, 30, rtl = false))
    }

    @Test
    fun halfPreset_hasNoMenuZone() {
        assertEquals(TapZone.PREV, resolveTapZone(w * 0.499f, w, 2, 30, 30, rtl = false))
        assertEquals(TapZone.NEXT, resolveTapZone(w * 0.5f, w, 2, 30, 30, rtl = false))
        assertEquals(TapZone.NEXT, resolveTapZone(w * 0.499f, w, 2, 30, 30, rtl = true))
        assertEquals(TapZone.PREV, resolveTapZone(w * 0.501f, w, 2, 30, 30, rtl = true))
    }

    @Test
    fun customPreset_usesGivenPercentages() {
        // 左 50% / 右 20% → 中间 30% 是菜单
        assertEquals(TapZone.PREV, resolveTapZone(w * 0.49f, w, 3, 50, 20, rtl = false))
        assertEquals(TapZone.MENU, resolveTapZone(w * 0.50f, w, 3, 50, 20, rtl = false))
        assertEquals(TapZone.MENU, resolveTapZone(w * 0.795f, w, 3, 50, 20, rtl = false))
        assertEquals(TapZone.NEXT, resolveTapZone(w * 0.80f, w, 3, 50, 20, rtl = false))
    }

    @Test
    fun customPreset_clampsIllegalStoredValues() {
        val (l, r) = tapZoneRatios(3, 95, 95)
        assertEquals(0.85f, l, 0.0001f)
        assertEquals(0.15f, r, 0.0001f)
        // 夹紧后左右仍相接：最右端一定是下一页、最左端一定是上一页
        assertEquals(TapZone.PREV, resolveTapZone(0f, w, 3, 95, 95, rtl = false))
        assertEquals(TapZone.NEXT, resolveTapZone(w, w, 3, 95, 95, rtl = false))
        // 负数 / 过小比例同样夹回 10%
        val (l2, r2) = tapZoneRatios(3, -5, -5)
        assertEquals(0.10f, l2, 0.0001f)
        assertEquals(0.10f, r2, 0.0001f)
    }

    @Test
    fun zeroWidth_isMenuNotCrash() {
        assertEquals(TapZone.MENU, resolveTapZone(10f, 0f, 0, 30, 30, rtl = false))
    }

    @Test
    fun forwardDragDirectionFollowsHand() {
        assertTrue(isForwardDrag(-20f, rtl = false))
        assertFalse(isForwardDrag(20f, rtl = false))
        assertTrue(isForwardDrag(20f, rtl = true))
        assertFalse(isForwardDrag(-20f, rtl = true))
        assertFalse(isForwardDrag(0f, rtl = false))
        assertFalse(isForwardDrag(0f, rtl = true))
    }

    @Test
    fun curlCommit_byProgressThreshold() {
        assertTrue(curlShouldCommit(0.30f, 0f))
        assertTrue(curlShouldCommit(0.75f, 0f))
        assertFalse(curlShouldCommit(0.29f, 0f))
        assertFalse(curlShouldCommit(0f, 0f))
    }

    @Test
    fun curlCommit_byFlingVelocity() {
        // 进度不够，但朝着翻页方向甩得够快 → 翻页
        assertTrue(curlShouldCommit(0.08f, 900f))
        assertTrue(curlShouldCommit(0.08f, 650f))
        // 速度差一点 → 弹回
        assertFalse(curlShouldCommit(0.08f, 649f))
    }

    @Test
    fun curlCommit_reverseFlingAlwaysCancels() {
        // 拖过了进度阈值，但松手明显往回甩 → 弹回
        assertFalse(curlShouldCommit(0.6f, -650f))
        assertFalse(curlShouldCommit(0.95f, -1200f))
        // 只是轻微往回带一点、速度不大 → 仍按进度判定
        assertTrue(curlShouldCommit(0.6f, -300f))
        assertFalse(curlShouldCommit(0.1f, -300f))
    }
}
