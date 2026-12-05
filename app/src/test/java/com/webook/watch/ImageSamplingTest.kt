package com.webook.watch

import com.webook.watch.ui.ImageSampling
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插图采样率的纯 JVM 单测（不依赖 Android API）。
 *
 * 回归目标：长条图 / 超长拼接图若只按宽度算 inSampleSize，解码后总像素会爆炸，
 * 在 96MB 堆的手表上 OOM。这里验证任意宽高比都被压到总像素上限内。
 */
class ImageSamplingTest {

    /** 按 inSampleSize 解码后的像素数（与 BitmapFactory 的整数除法一致） */
    private fun decodedPixels(w: Int, h: Int, sample: Int): Long =
        (w / sample).toLong() * (h / sample).toLong()

    private fun assertWithinCap(w: Int, h: Int, targetW: Int) {
        val sample = ImageSampling.computeSampleSize(w, h, targetW)
        val px = decodedPixels(w, h, sample)
        assertTrue(
            "解码后像素 $px 超过上限 ${ImageSampling.MAX_DECODE_PIXELS} (${w}x${h}, sample=$sample)",
            px <= ImageSampling.MAX_DECODE_PIXELS.toLong()
        )
        // inSampleSize 必须是 >=1 的 2 的幂
        assertTrue("sample 必须 >=1，实际 $sample", sample >= 1)
        assertTrue("sample 必须是 2 的幂，实际 $sample", sample and (sample - 1) == 0)
    }

    @Test
    fun `正常整页图采样率不变`() {
        // 1000×1500，targetW=320：宽度采样 sample=2，总像素 37.5 万 < 上限，不该额外缩
        assertEquals(2, ImageSampling.computeSampleSize(1000, 1500, 320))
    }

    @Test
    fun `长条图被总像素上限兜住`() {
        // 800×20000：只按宽度的话 sample=2 → 400×10000=400 万像素（RGB_565 ~8MB）。
        // 新逻辑应至少 sample=4，把总像素压到 100 万以内。
        val sample = ImageSampling.computeSampleSize(800, 20000, 320)
        assertTrue("长条图采样率应 >=4，实际 $sample", sample >= 4)
        assertWithinCap(800, 20000, 320)
    }

    @Test
    fun `极长拼接图不会 OOM`() {
        // 500×40000：宽度本就小于 targetW，旧逻辑 sample=1 → 2000 万像素，必 OOM。
        assertWithinCap(500, 40000, 300)
        assertTrue(
            ImageSampling.computeSampleSize(500, 40000, 300) >= 4
        )
    }

    @Test
    fun `超大分辨率图被约束`() {
        assertWithinCap(6000, 4000, 400)
        assertWithinCap(12000, 8000, 400)
    }

    @Test
    fun `各种宽高比都不突破上限`() {
        val ratios = listOf(
            1 to 1, 1 to 10, 1 to 50, 10 to 1, 50 to 1,
            2 to 3, 9 to 16, 3 to 4, 100 to 1, 1 to 100
        )
        for ((w, h) in ratios) {
            assertWithinCap(w * 100, h * 100, 320)
        }
    }

    @Test
    fun `无效输入返回安全值`() {
        assertEquals(1, ImageSampling.computeSampleSize(0, 100, 320))
        assertEquals(1, ImageSampling.computeSampleSize(100, 0, 320))
        assertEquals(1, ImageSampling.computeSampleSize(100, 100, 0))
        assertEquals(1, ImageSampling.computeSampleSize(-1, 100, 320))
    }

    @Test
    fun `自定义上限也生效`() {
        val sample = ImageSampling.computeSampleSize(1000, 1000, 320, maxPixels = 100_000)
        assertTrue(
            "自定义 10 万像素上限, sample=$sample 解码后 ${decodedPixels(1000, 1000, sample)}",
            decodedPixels(1000, 1000, sample) <= 100_000L
        )
    }
}
