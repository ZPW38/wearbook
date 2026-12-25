package com.webook.watch.fanqie

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 在线书源自检：依次验证 密钥 → 搜索 → 目录 → 正文。
 *
 *  - 密钥：用同一个 device_id 调 registerkey（[FanqieClient.refreshSecretKey]）验证能解出新的 secret_key；
 *  - 搜索：用固定探针词搜一次，取第一条文字书（避开听书转写条目）；
 *  - 目录：拉这本书的目录，选第一章可读的作为正文探针；
 *  - 正文：走真实下载用的 batch_full 路径；返回 Invalid 时自动 refreshSecretKey 后重试一次；
 *          刷新后仍 Invalid 且配置了备用正文源 → 尝试备用源（与 MainActivity 下载时的降级路径一致）；
 *          批量空响应（可能被限流）时再用单章接口确认一次。
 *
 * 整个检查在 [Dispatchers.IO] 上串行执行（约 4~5 次请求 + 最多 1.5 秒等待），调用方可在主线程调用。
 * 结果可序列化保存（[Result.toJson] / [Result.fromJson]）。
 */
object FanqieSourceHealth {

    const val PROBE_QUERY = "剑来"

    enum class Stage(val key: String, val label: String) {
        KEY("key", "密钥"),
        SEARCH("search", "搜索"),
        DIRECTORY("directory", "目录"),
        CONTENT("content", "正文");

        companion object {
            fun of(key: String): Stage? = values().firstOrNull { it.key == key }
        }
    }

    data class Step(
        val stage: String,
        val ok: Boolean,
        val detail: String,
        val ms: Long,
        val skipped: Boolean = false,
        val viaBackup: Boolean = false
    ) {
        val label: String get() = Stage.of(stage)?.label ?: stage

        /** 状态展示用：正常 / 异常 / 未测。 */
        val statusText: String
            get() = when {
                ok -> "正常"
                skipped -> "未测"
                else -> "异常"
            }

        fun toJson(): JSONObject = JSONObject().apply {
            put("stage", stage); put("ok", ok); put("detail", detail); put("ms", ms)
            if (skipped) put("skipped", true)
            if (viaBackup) put("viaBackup", true)
        }

        companion object {
            fun fromJson(o: JSONObject): Step = Step(
                stage = o.optString("stage"),
                ok = o.optBoolean("ok"),
                detail = o.optString("detail"),
                ms = o.optLong("ms"),
                skipped = o.optBoolean("skipped"),
                viaBackup = o.optBoolean("viaBackup")
            )
        }
    }

    data class Result(
        val checkedAt: Long,
        /** 四项全部通过（走了备用源也算正文可用，但看 [degraded]）。 */
        val ok: Boolean,
        val steps: List<Step>,
        val backupConfigured: Boolean,
        /** 正文是靠备用源取的（主源 refresh 后仍 Invalid）。 */
        val backupUsed: Boolean
    ) {
        /** 能读但主源正文有问题、走了备用源。 */
        val degraded: Boolean get() = ok && backupUsed

        val summary: String
            get() = when {
                ok && backupUsed -> "主源正文异常，备用正文源可用"
                ok -> "书源正常，四项全部通过"
                else -> {
                    val bad = steps.filter { !it.ok }
                    if (bad.isEmpty()) "书源异常" else "书源异常：" + bad.joinToString("、") { it.label } + "未通过"
                }
            }

        fun step(stage: Stage): Step? = steps.firstOrNull { it.stage == stage.key }

        fun toJson(): String = JSONObject().apply {
            put("checkedAt", checkedAt); put("ok", ok)
            put("backupConfigured", backupConfigured); put("backupUsed", backupUsed)
            put("steps", JSONArray().apply { steps.forEach { put(it.toJson()) } })
        }.toString()

        companion object {
            fun fromJson(json: String): Result? = runCatching {
                val o = JSONObject(json)
                val arr = o.optJSONArray("steps") ?: JSONArray()
                val steps = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { Step.fromJson(it) } }
                Result(
                    checkedAt = o.optLong("checkedAt"),
                    ok = o.optBoolean("ok"),
                    steps = steps,
                    backupConfigured = o.optBoolean("backupConfigured"),
                    backupUsed = o.optBoolean("backupUsed")
                )
            }.getOrNull()
        }
    }

    /** 批量接口返回的探测结果（内部用）。 */
    private sealed class Probe {
        class Ok(val viaSingle: Boolean = false) : Probe()
        class Invalid(val error: Throwable) : Probe()
        class Error(val error: Throwable) : Probe()
    }

    private fun reason(e: Throwable): String = (e.message ?: e.javaClass.simpleName).take(90)

    private fun elapsed(startNanos: Long): Long = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)

    /**
     * 执行一次完整自检。
     *
     * @param dir 应用私有目录 `filesDir/fanqie`（device.json 所在）
     * @param backupBaseUrl 备用正文基地址（已保存的配置；空 = 未配置）。会经 [FanqieBackupSource.batchUrl] 校验。
     * @param probeQuery 搜索阶段用的探针词
     * @param onProgress 进度文案回调；在 IO 线程触发，UI 侧自行切主线程
     * @return [Result]；不会因为单个阶段失败而抛异常（网络异常都收进步骤 detail）
     */
    suspend fun check(
        dir: File,
        backupBaseUrl: String = "",
        probeQuery: String = PROBE_QUERY,
        onProgress: (String) -> Unit = {}
    ): Result = withContext(Dispatchers.IO) {
        val checkedAt = System.currentTimeMillis()
        val steps = ArrayList<Step>()
        val backupEndpoint = FanqieBackupSource.batchUrl(backupBaseUrl)

        // ---------- 1) 密钥 ----------
        onProgress("正在验证密钥…")
        var dev: FanqieClient.Device? = null
        run {
            val t = System.nanoTime()
            try {
                // 已经注册过：用同一个 device_id 换一把新 key（验证 registerkey）；全新设备：getDevice 本身就会注册并换 key
                val hadDevice = File(dir, "device.json").isFile
                val cached = FanqieClient.getDevice(dir)
                val fresh = if (hadDevice) FanqieClient.refreshSecretKey(dir, cached) else cached
                if (fresh.secretKey.isEmpty()) throw RuntimeException("返回的密钥为空")
                dev = fresh
                steps.add(Step(Stage.KEY.key, true, "registerkey 成功，密钥可用", elapsed(t)))
            } catch (e: Throwable) {
                steps.add(Step(Stage.KEY.key, false, "密钥获取失败：${reason(e)}", elapsed(t)))
                // 已有设备身份仍可用于探测搜索/目录/正文（不重新注册，免得触发风控）
                dev = runCatching { FanqieClient.getDevice(dir) }.getOrNull()
            }
        }
        val d = dev
        if (d == null) {
            steps.add(Step(Stage.SEARCH.key, false, "设备身份不可用，未检测", 0, skipped = true))
            steps.add(Step(Stage.DIRECTORY.key, false, "设备身份不可用，未检测", 0, skipped = true))
            steps.add(Step(Stage.CONTENT.key, false, "设备身份不可用，未检测", 0, skipped = true))
            return@withContext Result(checkedAt, false, steps, backupEndpoint != null, false)
        }

        // ---------- 2) 搜索 ----------
        onProgress("正在检查搜索…")
        var picked: FanqieClient.SearchBook? = null
        run {
            val t = System.nanoTime()
            try {
                val list = FanqieClient.search(d, probeQuery, 0, 5)
                val book = list.firstOrNull { !it.isAudio } ?: list.firstOrNull()
                if (book == null) {
                    steps.add(Step(Stage.SEARCH.key, false, "搜索没有结果（可能被限流或接口变动）", elapsed(t)))
                } else {
                    picked = book
                    steps.add(Step(Stage.SEARCH.key, true, "搜到 ${list.size} 条，取《${book.name}》", elapsed(t)))
                }
            } catch (e: Throwable) {
                steps.add(Step(Stage.SEARCH.key, false, "搜索失败：${reason(e)}", elapsed(t)))
            }
        }

        // ---------- 3) 目录 ----------
        onProgress("正在检查目录…")
        var probeBookId = ""
        var probeChapter: FanqieClient.ChapterRef? = null
        run {
            val book = picked
            if (book == null) {
                steps.add(Step(Stage.DIRECTORY.key, false, "搜索未拿到书，无法检查目录", 0, skipped = true))
            } else {
                val t = System.nanoTime()
                try {
                    val (chs, _) = FanqieClient.fetchDirectoryInfo(d, book.bookId)
                    val first = chs.firstOrNull { !it.locked } ?: chs.firstOrNull()
                    if (chs.isEmpty() || first == null) {
                        steps.add(Step(Stage.DIRECTORY.key, false, "目录为空（可能已下架或接口变动）", elapsed(t)))
                    } else {
                        probeBookId = book.bookId
                        probeChapter = first
                        steps.add(Step(Stage.DIRECTORY.key, true, "目录 ${chs.size} 章", elapsed(t)))
                    }
                } catch (e: Throwable) {
                    steps.add(Step(Stage.DIRECTORY.key, false, "目录获取失败：${reason(e)}", elapsed(t)))
                }
            }
        }

        // ---------- 4) 正文 ----------
        val chapter = probeChapter
        if (chapter == null) {
            steps.add(Step(Stage.CONTENT.key, false, "目录未拿到章节，无法检查正文", 0, skipped = true))
        } else {
            onProgress("正在检查正文（可能自动刷新密钥）…")
            steps.add(probeContent(dir, d, probeBookId, chapter.itemId, backupBaseUrl, backupEndpoint != null, onProgress))
        }

        val ok = steps.size == Stage.values().size && steps.all { it.ok }
        val usedBackup = steps.any { it.stage == Stage.CONTENT.key && it.ok && it.viaBackup }
        Result(checkedAt, ok, steps, backupEndpoint != null, usedBackup)
    }

    /**
     * 只探测正文。正常走批量接口；[FanqieClient.SecretKeyExpiredException] 视为密钥过期信号。
     */
    private fun probeOnce(dev: FanqieClient.Device, bookId: String, itemId: String): Probe {
        try {
            val got = FanqieClient.fetchChaptersBatch(dev, bookId, listOf(itemId))
            if (got[itemId] != null) return Probe.Ok()
        } catch (e: FanqieClient.SecretKeyExpiredException) {
            return Probe.Invalid(e)
        } catch (e: Throwable) {
            return Probe.Error(e)
        }
        // 批量接口正常返回但没给这一章（空响应 / 被限流）：再用单章接口确认一次
        return try {
            val ch = FanqieClient.fetchChapter(dev, itemId, bookId)
            if (ch.paragraphs.isNotEmpty()) Probe.Ok(viaSingle = true)
            else Probe.Invalid(RuntimeException("正文为空"))
        } catch (e: Throwable) {
            val msg = e.message ?: ""
            if (msg.contains("无效") || msg.contains("Invalid")) Probe.Invalid(e) else Probe.Error(e)
        }
    }

    private suspend fun probeContent(
        dir: File,
        dev0: FanqieClient.Device,
        bookId: String,
        itemId: String,
        backupBaseUrl: String,
        backupConfigured: Boolean,
        onProgress: (String) -> Unit
    ): Step {
        val t = System.nanoTime()
        fun ok(msg: String, viaBackup: Boolean = false) =
            Step(Stage.CONTENT.key, true, msg, elapsed(t), viaBackup = viaBackup)
        fun fail(msg: String) = Step(Stage.CONTENT.key, false, msg, elapsed(t))

        var dev = dev0
        var probe = probeOnce(dev, bookId, itemId)
        when (val p = probe) {
            is Probe.Ok -> return ok(if (p.viaSingle) "单章接口正常（批量接口本轮未返回）" else "批量接口正常，正文可解密")
            is Probe.Error -> return fail("正文获取失败：${reason(p.error)}")
            is Probe.Invalid -> Unit
        }

        // 返回 Invalid：同一 device_id 重新 registerkey 换一把 key 后重试一次（与下载链路一致）
        onProgress("密钥可能过期，正在重新获取后重试正文…")
        var refreshFailed: Throwable? = null
        try {
            dev = FanqieClient.refreshSecretKey(dir, dev)
            delay(1_500L)
            probe = probeOnce(dev, bookId, itemId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            refreshFailed = e
            // 刷新失败也继续尝试备用源（备用源若能取到仍是可用状态）
        }

        when (val p = probe) {
            is Probe.Ok -> return ok(
                if (p.viaSingle) "刷新密钥后恢复：单章接口可读" else "刷新密钥后恢复：批量接口正常，正文可解密"
            )
            is Probe.Error -> return fail("刷新密钥后正文仍失败：${reason(p.error)}")
            is Probe.Invalid -> Unit
        }

        // 刷新后仍 Invalid（或刷新失败）→ 有配置就试备用正文源
        if (!backupConfigured || backupBaseUrl.isBlank()) {
            val extra = refreshFailed?.let { "（重新获取密钥也失败：${reason(it)}）" } ?: ""
            return fail("主源正文无效（Invalid），刷新密钥后仍不可用$extra；未配置备用正文源")
        }
        onProgress("主源正文仍无效，正在尝试备用正文源…")
        return try {
            val got = FanqieClient.fetchChaptersBatchFromBackup(dev, backupBaseUrl, bookId, listOf(itemId))
            if (got[itemId] != null) {
                ok("主源刷新后仍 Invalid，已改用备用正文源（解密正常）", viaBackup = true)
            } else {
                fail("主源刷新后仍 Invalid；备用源没有返回该章正文")
            }
        } catch (e: Throwable) {
            fail("主源刷新后仍 Invalid；备用源失败：${reason(e)}")
        }
    }
}
