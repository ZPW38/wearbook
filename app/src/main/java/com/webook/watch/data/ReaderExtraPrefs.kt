package com.webook.watch.data

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.Locale

/**
 * 阅读细节设置（2.0.4 新增）—— 单独一份 SharedPreferences，不动老的 [Settings]。
 *
 * 存在这里的东西：翻页方向（左手/右手）、点击区域（预设/自定义比例）、护眼色温强度、
 * 正文导入字体、基础竖排。它们都只影响「阅读体验」，与全应用设置分开存，
 * 也不进「日间/夜间共用布局」那一套逻辑。
 *
 * 可观察性：每次写入都把 [rev] +1。Composable 里读一下 `prefs.rev` 就等于订阅了
 * 这份设置（和 [Settings.rev] 同一套约定）—— 否则普通对象里的值变了，Compose
 * 会因为参数没变而跳过重组，出现「点了开关状态不更新」的毛病。
 */
class ReaderExtraPrefs private constructor(ctx: Context) {

    private val appCtx: Context = ctx.applicationContext ?: ctx
    private val sp = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /** 设置修订号：每次改这里的一项就 +1。界面里读一下它就等于订阅了变化。 */
    var rev by mutableIntStateOf(0)
        private set

    /**
     * 翻页方向（左手 / 右手）：
     *   ltr = 左手模式（默认）：点左 = 上一页、点右 = 下一页；向左拖 = 下一页、向右拖 = 上一页
     *   rtl = 右手模式：左右含义对调；仿真翻页的折痕方向同时镜像
     */
    var turnDirection: String
        get() = if ((sp.getString("turn_dir", "ltr") ?: "ltr") == "rtl") "rtl" else "ltr"
        set(v) {
            sp.edit().putString("turn_dir", if (v == "rtl") "rtl" else "ltr").apply()
            rev++
        }

    /**
     * 点击区域预设：
     *   0 = 经典（左 32% / 中 36% / 右 32%）
     *   1 = 宽翻页（左 40% / 中 20% / 右 40%）
     *   2 = 对半分（左 50% / 右 50%，没有菜单区；长按开菜单）
     *   3 = 自定义（用 [tapLeftPct] / [tapRightPct]）
     */
    var tapPreset: Int
        get() = sp.getInt("tap_preset", 0).coerceIn(0, 3)
        set(v) {
            sp.edit().putInt("tap_preset", v.coerceIn(0, 3)).apply()
            rev++
        }

    /**
     * 自定义点击区：左侧翻页区占屏宽百分比（10..85）。
     * 写入时自动把右侧收住，保证 左 + 右 ≤ 100%（至少留 0% 菜单区），右侧最小 10%。
     */
    var tapLeftPct: Int
        get() = sp.getInt("tap_left", 30).coerceIn(10, 85)
        set(v) {
            val l = v.coerceIn(10, 85)
            val r = sp.getInt("tap_right", 30).coerceAtMost(100 - l).coerceAtLeast(10)
            sp.edit().putInt("tap_left", l).putInt("tap_right", r).apply()
            rev++
        }

    /** 自定义点击区：右侧翻页区占屏宽百分比（10..85）。写入时同样互相夹紧。 */
    var tapRightPct: Int
        get() = sp.getInt("tap_right", 30).coerceIn(10, 85)
        set(v) {
            val r = v.coerceIn(10, 85)
            val l = sp.getInt("tap_left", 30).coerceAtMost(100 - r).coerceAtLeast(10)
            sp.edit().putInt("tap_right", r).putInt("tap_left", l).apply()
            rev++
        }

    /** 护眼色温强度 0..1（0 = 关闭，1 = 最强） */
    var warmStrength: Float
        get() = sp.getFloat("warm", 0f).coerceIn(0f, 1f)
        set(v) {
            sp.edit().putFloat("warm", v.coerceIn(0f, 1f)).apply()
            rev++
        }

    /** 正文字体绝对路径（指向应用内部 fonts 目录里的副本）；空串 = 系统默认字体 */
    var fontPath: String
        get() = sp.getString("font_path", "") ?: ""
        set(v) {
            sp.edit().putString("font_path", v).apply()
            rev++
        }

    /** 字体修订号：重新导入 / 换字体会 +1，用来让界面重新加载 Typeface */
    var fontEpoch: Int
        get() = sp.getInt("font_epoch", 0)
        set(v) {
            sp.edit().putInt("font_epoch", v).apply()
            rev++
        }

    /** 竖排（基础版）：仅翻页 / 仿真模式的纯文字章节生效；滚动模式与含图章节自动横排 */
    var vertical: Boolean
        get() = sp.getBoolean("vertical", false)
        set(v) {
            sp.edit().putBoolean("vertical", v).apply()
            rev++
        }

    /** 选择 / 清除正文字体（null 或空串 = 回退系统默认）。同一路径重新选择也会重载。 */
    fun setFont(path: String?) {
        val p = path ?: ""
        sp.edit().putString("font_path", p).putInt("font_epoch", fontEpoch + 1).apply()
        rev++
    }

    companion object {
        private const val PREF_NAME = "wearbook_reader_extra"
        private const val MAX_FONT_BYTES = 24L * 1024L * 1024L

        @Volatile
        private var instance: ReaderExtraPrefs? = null

        /** 进程内单例：ReaderScreen 与 TypoPanel 观察的是同一个 rev */
        fun get(ctx: Context): ReaderExtraPrefs {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                return ReaderExtraPrefs(ctx.applicationContext ?: ctx).also { instance = it }
            }
        }

        /** 应用内部的字体目录（导入的字体复制到这里）：filesDir/fonts */
        fun fontDir(ctx: Context): File {
            val d = File(ctx.applicationContext.filesDir, "fonts")
            if (!d.exists()) runCatching { d.mkdirs() }
            return d
        }

        /** 用户可直接访问的应用外置目录：Android/data/<包名>/files/fonts（可用数据线丢字体进去） */
        fun externalFontDir(ctx: Context): File? {
            val base = runCatching { ctx.applicationContext.getExternalFilesDir(null) }.getOrNull() ?: return null
            val d = File(base, "fonts")
            if (!d.exists()) runCatching { d.mkdirs() }
            return d
        }

        /** 界面提示用：让用户知道该把字体文件放到哪儿 */
        fun fontDirHint(ctx: Context): String {
            val ext = externalFontDir(ctx)
            return (ext ?: fontDir(ctx)).absolutePath
        }

        fun isFontFile(name: String): Boolean {
            val n = name.lowercase(Locale.ROOT)
            return n.endsWith(".ttf") || n.endsWith(".otf")
        }

        /** 列出应用字体目录（内部导入目录 + 外置目录）里可用的 .ttf / .otf */
        fun listAppFonts(ctx: Context): List<File> {
            val out = ArrayList<File>()
            for (d in listOfNotNull(fontDir(ctx), externalFontDir(ctx))) {
                val files = runCatching {
                    d.listFiles()?.filter { it.isFile && it.length() > 0L && isFontFile(it.name) }
                }.getOrNull() ?: continue
                out.addAll(files.sortedBy { it.name.lowercase(Locale.ROOT) })
            }
            return out
        }

        /**
         * 从文件加载 Typeface。失败（文件不在、空文件、不是有效字体）一律返回 null，
         * 调用方看到 null 就保留系统默认字体 —— 绝不因为字体坏了把正文画崩。
         */
        fun loadTypeface(path: String?): Typeface? {
            if (path.isNullOrBlank()) return null
            return try {
                val f = File(path)
                if (!f.isFile || f.length() <= 0L) return null
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Typeface.Builder(f).build()
                } else {
                    Typeface.createFromFile(f)
                }
            } catch (t: Throwable) {
                null
            }
        }

        /**
         * 从系统文件选择器（SAF）拿到的 Uri 导入字体：
         * 校验扩展名 → 复制到应用内部 fonts 目录（先写 .part 再改名）→ 试着加载一次 →
         * 成功才写入设置并启用；任何一步失败都删掉半成品并回退默认字体。
         * 会做磁盘 IO，请在 IO 线程调用。
         */
        fun importFontFromUri(ctx: Context, uri: Uri): FontImportResult {
            var tmp: File? = null
            var dst: File? = null
            try {
                val app = ctx.applicationContext ?: ctx
                val resolver = app.contentResolver
                var name = ""
                runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) name = c.getString(idx) ?: ""
                        }
                    }
                }
                if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/') ?: ""
                if (!isFontFile(name)) return FontImportResult(false, "只支持 .ttf / .otf 字体文件")
                val safe = name.replace(Regex("[^\\p{L}\\p{N}._-]"), "_").ifBlank { "font_" + System.currentTimeMillis() + ".ttf" }
                val dir = fontDir(app)
                val workDst = File(dir, safe)
                val workTmp = File(dir, safe + ".part")
                dst = workDst
                tmp = workTmp
                if (workTmp.exists()) workTmp.delete()
                val input = resolver.openInputStream(uri) ?: return FontImportResult(false, "无法读取所选文件")
                var tooBig = false
                input.use { ins ->
                    workTmp.outputStream().use { outs ->
                        val buf = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_FONT_BYTES) { tooBig = true; break }
                            outs.write(buf, 0, n)
                        }
                    }
                }
                if (tooBig) {
                    workTmp.delete()
                    tmp = null
                    return FontImportResult(false, "字体文件过大（上限 24MB）")
                }
                if (workTmp.length() <= 0L) {
                    workTmp.delete()
                    tmp = null
                    return FontImportResult(false, "字体文件为空")
                }
                if (workDst.exists()) workDst.delete()
                if (!workTmp.renameTo(workDst)) {
                    workTmp.copyTo(workDst, overwrite = true)
                    workTmp.delete()
                }
                tmp = null
                val tf = loadTypeface(workDst.absolutePath)
                if (tf == null) {
                    workDst.delete()
                    dst = null
                    return FontImportResult(false, "字体解析失败，已回退默认字体")
                }
                get(app).setFont(workDst.absolutePath)
                return FontImportResult(true, "已导入并启用：$safe", workDst.absolutePath)
            } catch (t: Throwable) {
                runCatching { tmp?.delete() }
                runCatching { dst?.delete() }
                return FontImportResult(false, "导入失败：${t.message ?: "未知错误"}")
            }
        }
    }
}

/** 字体导入结果（给面板显示一句人话） */
data class FontImportResult(val ok: Boolean, val message: String, val path: String? = null)
