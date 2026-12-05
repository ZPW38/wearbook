package com.webook.watch.ui

/**
 * 插图解码采样率计算。
 *
 * 这里刻意不引用任何 android.* 类型，纯 JVM 逻辑，便于单测覆盖 OOM 回归。
 *
 * 旧实现（EpubImages.load / BookParser.coverBitmap 里各写一份）只按「宽度」算
 * inSampleSize：
 *     while (outWidth / (sample * 2) >= targetW) sample *= 2
 * 对正常漫画整页（如 1000×1500）没问题，但遇到长条图 / 超长拼接图
 * （如 800×20000， widths 适中但 height 极大）时 sample 只有 2，
 * 解码后 400×10000 = 400 万像素，RGB_565 也要 ~8MB。手表只有 96MB 堆，
 * ReaderScreen.imgCache 最多同时留 12 张，几张长图叠加就把堆吃穿。
 *
 * 本函数在宽度采样之后再补一道「解码后总像素上限」约束，保证任意一张图
 * 解码后都不超过 [MAX_DECODE_PIXELS] 像素，从源头封住单张图的内存上限。
 */
object ImageSampling {

    /**
     * 单张插图解码后的像素上限。
     *
     * RGB_565 每像素 2 字节 → 200 万像素约 4MB/张。配合 ReaderScreen 最多
     * 12 张缓存、EpubImages 最多 4 张 LRU，最坏情况也在 96MB 堆的可控范围。
     */
    const val MAX_DECODE_PIXELS = 2_000_000

    /**
     * 算 BitmapFactory 的 inSampleSize（2 的幂）。
     *
     * @param outW     原图宽（decode bounds）
     * @param outH     原图高（decode bounds）
     * @param targetW  期望显示宽度（px）
     * @param maxPixels 解码后允许的最大总像素数
     * @return >=1 的 2 的幂
     */
    fun computeSampleSize(
        outW: Int,
        outH: Int,
        targetW: Int,
        maxPixels: Int = MAX_DECODE_PIXELS
    ): Int {
        if (outW <= 0 || outH <= 0 || targetW <= 0 || maxPixels <= 0) return 1

        // 第一道：宽度降到 targetW 附近（保留旧行为）。
        // 加 sample 上限防止 outW 极大 / targetW 极小时无限翻倍导致 Int 溢出。
        var sample = 1
        while (sample < 16384 && outW / (sample * 2) >= targetW) sample *= 2

        // 第二道：宽度达标不代表总像素达标（长条图高度没被约束）。
        // 用 Long 做乘法，避免 65535×65535 溢出 Int。
        val cap = maxPixels.toLong()
        while (sample < 16384 &&
            (outW.toLong() / sample) * (outH.toLong() / sample) > cap
        ) sample *= 2

        return sample
    }
}
