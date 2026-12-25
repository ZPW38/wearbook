package com.webook.watch.fanqie

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 发现页的封面缩略图加载：只做「按需 + 内存缓存」的最小事，不引入图片库。
 *
 * - 搜索接口的 thumb_url 是带签名的 CDN 直链（fqnovelpic.com，https），过期后返回非 200，
 *   加载失败时调用方会退回「首字文字封面」，不影响列表可用；
 * - 只在 Dispatchers.IO 上调用；按目标宽度算 inSampleSize 下采样再解码（RGB_565），
 *   避免把 1200px 的原图整张解进内存 —— 手表内存很紧；
 * - 单次下载上限 1.5MB，超时 8s/10s，失败不重试（换关键词或重新进入页面自然会重试）；
 * - 结果放在进程内 LruCache（最多 64 张小图），离开发现页后仍可复用。
 */
object FanqieDiscoverCover {

    private const val MAX_BYTES = 1_500_000
    private const val CACHE_ENTRIES = 64

    private val cache = object : LruCache<String, Bitmap>(CACHE_ENTRIES) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    /** 只读缓存（不触发网络），用于滚动回列表时立即显示已下过的封面 */
    fun peek(url: String): Bitmap? = if (url.isBlank()) null else cache.get(url)

    /**
     * 取封面缩略图：命中缓存直接返回；否则同步下载 + 下采样解码。
     * 必须在后台线程调用。返回 null 表示这次没拿到（调用方显示文字占位）。
     */
    fun load(url: String, targetWidthPx: Int): Bitmap? {
        if (url.isBlank()) return null
        cache.get(url)?.let { return it }
        val bytes = download(url) ?: return null
        val bitmap = decodeDownsampled(bytes, targetWidthPx) ?: return null
        cache.put(url, bitmap)
        return bitmap
    }

    private fun download(url: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            val c = URL(url).openConnection() as? HttpURLConnection ?: return null
            conn = c
            c.requestMethod = "GET"
            c.connectTimeout = 8_000
            c.readTimeout = 10_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12; WearBook)")
            c.setRequestProperty("Accept", "image/*,*/*;q=0.8")
            val code = c.responseCode
            if (code !in 200..299) return null
            c.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (e: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun decodeDownsampled(bytes: ByteArray, targetWidthPx: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }.getOrNull() ?: return null
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        val target = targetWidthPx.coerceAtLeast(1)
        var sample = 1
        // 目标：解码后的宽度 >= 目标宽度，同时尽量小（sample 为 2 的幂）
        while (w / (sample * 2) >= target) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
    }
}
