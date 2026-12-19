package com.webook.watch.fanqie

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 真实网络冒烟测试（默认跳过：需要联网 + 会消耗一次设备注册）。
 * 运行方式：`gradle :app:testTtsReleaseUnitTest --tests "com.webook.watch.fanqie.FanqieLiveTest" -Dfq.live=1`
 */
class FanqieLiveTest {

    private val enabled = System.getProperty("fq.live") == "1"

    @Test
    fun `live 注册 + 搜索 + 目录 + 章节全链路`() {
        if (!enabled) { println("SKIP live test (set -Dfq.live=1)"); return }
        val dir = File(System.getProperty("java.io.tmpdir"), "fq-live-test").apply { mkdirs() }
        val dev = FanqieClient.getDevice(dir)
        println("device_id=${dev.deviceId.take(4)}*** secret_len=${dev.secretKey.length}")
        assertTrue("deviceId 应非空", dev.deviceId.isNotEmpty())
        assertTrue("secretKey 应 32 hex", dev.secretKey.length == 32)

        val books = FanqieClient.search(dev, "剑来", 0, 5)
        println("search results: ${books.size}")
        books.take(3).forEach { println("  ${it.bookId} | ${it.name} | ${it.author}") }
        assertTrue("搜索应有结果", books.isNotEmpty())

        val first = books.first()
        val chapters = FanqieClient.fetchDirectory(dev, first.bookId)
        println("directory chapters: ${chapters.size}")
        chapters.take(2).forEach { println("  ${it.itemId} | ${it.title} | locked=${it.locked}") }
        assertTrue("目录应非空", chapters.isNotEmpty())

        val ch = FanqieClient.fetchChapter(dev, chapters.first().itemId, first.bookId)
        val paras = ch.paragraphs
        println("chapter title=${ch.title} paras=${paras.size} chars=${paras.sumOf { it.length }}")
        assertTrue("章节应有内容", paras.isNotEmpty())
        paras.take(2).forEach { println("  $it") }
    }
}
