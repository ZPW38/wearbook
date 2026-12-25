package com.webook.watch.fanqie

import java.io.File
import java.util.Locale

/**
 * 番茄下载工作区的缓存统计 / 清理。
 *
 * 工作区就是 [FanqieWorkStore] 的 root：`filesDir/fanqie/<safeBookId>/groups/g000025.json …`。
 * 真正下载完成并导入书架后，[MainActivity][com.webook.watch.MainActivity] 会清掉对应 bookId 的工作区；
 * 这里管的是**没下完 / 下失败 / 暂停后留在磁盘上的断点缓存**，以及异常残留的目录。
 *
 * 注意：`fanqie/` 下还有 `device.json`、`history.json` 这些不是缓存。统计和清理**只动子目录**，
 * 绝不删除这两个文件，否则会丢设备身份（触发注册风控）和下载历史。
 */
object FanqieCache {

    data class Stats(
        val bytes: Long = 0L,
        val books: Int = 0,
        val groups: Int = 0,
        val files: Int = 0
    ) {
        val isEmpty: Boolean get() = files == 0 && bytes == 0L && groups == 0
    }

    data class ClearResult(
        val freedBytes: Long = 0L,
        val removedBooks: Int = 0,
        val removedGroups: Int = 0,
        val failedBooks: Int = 0,
        /** 正在下载/更新时拒绝清理（由调用方先拦，这里再兜一次底）。 */
        val blocked: Boolean = false
    ) {
        val ok: Boolean get() = failedBooks == 0 && !blocked
    }

    /**
     * 「当前是否正在下载/更新」的探针：由 MainActivity 在 onCreate 里挂上，
     * 检查 `fqJob` / `batchJob` 是否活跃，onDestroy 里清空。
     * 面板在清理前会问一下，避免把正在写的章组目录删掉。
     */
    @Volatile
    var busyProbe: (() -> Boolean)? = null

    fun isBusyNow(): Boolean = try {
        busyProbe?.invoke() ?: false
    } catch (e: Throwable) {
        true // 不确定时当作忙，宁可不清理
    }

    /** 与 FanqieWorkStore 的 bookDir 命名规则保持一致。 */
    fun safeBookId(bookId: String): String =
        bookId.replace(Regex("[^0-9A-Za-z_-]"), "_").ifBlank { "_" }

    private fun workDirs(fanqieDir: File): List<File> =
        fanqieDir.listFiles()?.filter { it.isDirectory } ?: emptyList()

    private fun groupFiles(bookDir: File): List<File> {
        val groupsDir = File(bookDir, "groups")
        return groupsDir.listFiles()?.filter { it.isFile && it.name.startsWith("g") && it.name.endsWith(".json") } ?: emptyList()
    }

    private fun allFiles(dir: File): List<File> =
        dir.walkTopDown().filter { it.isFile }.toList()

    fun stats(fanqieDir: File): Stats {
        var bytes = 0L
        var books = 0
        var groups = 0
        var files = 0
        for (d in workDirs(fanqieDir)) {
            val fs = allFiles(d)
            if (fs.isEmpty()) continue
            books++
            files += fs.size
            bytes += fs.sumOf { it.length() }
            groups += groupFiles(d).size
        }
        return Stats(bytes, books, groups, files)
    }

    /** 清掉本书的工作区目录（强制整本重下前用）。目录不存在视为已清掉。 */
    fun clearBook(fanqieDir: File, bookId: String): Boolean {
        val d = File(fanqieDir, safeBookId(bookId))
        if (!d.exists()) return true
        return runCatching { d.deleteRecursively() }.getOrDefault(false)
    }

    /**
     * 清掉所有书的下载缓存（fanqie/ 下的子目录）。
     * 设备身份 device.json、下载历史 history.json、已导入书架的书和阅读进度都不受影响。
     * 如果正在下载/更新，拒绝执行并返回 [ClearResult.blocked] = true。
     */
    fun clearAll(fanqieDir: File): ClearResult {
        if (isBusyNow()) return ClearResult(blocked = true)
        var freed = 0L
        var books = 0
        var groups = 0
        var failed = 0
        for (d in workDirs(fanqieDir)) {
            val fs = allFiles(d)
            val size = fs.sumOf { it.length() }
            val g = groupFiles(d).size
            val removed = runCatching { d.deleteRecursively() }.getOrDefault(false)
            if (removed || !d.exists()) {
                freed += size
                if (fs.isNotEmpty()) books++
                groups += g
            } else {
                failed++
            }
        }
        return ClearResult(freed, books, groups, failed)
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.ROOT, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.ROOT, "%.1f MB", mb)
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0)
    }
}
