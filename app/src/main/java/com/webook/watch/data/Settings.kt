package com.webook.watch.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * 阅读设置（SharedPreferences）
 *
 * 说明：日间/夜间两套排版（字号、行距、背景）默认共用；
 * 关掉「共用布局」后，夜间会单独记一套，互不影响。
 */
class Settings(ctx: Context) {

    private val sp = ctx.getSharedPreferences("wearbook", Context.MODE_PRIVATE)

    /**
     * 设置修订号：每次改设置 +1。
     *
     * 界面里读一下 `settings.rev` 就等于"订阅了设置变化"。不加这个的话，Compose 会把
     * 参数没变的 composable 直接跳过重组（设置值本身存在普通对象里、不是 Compose 状态），
     * 于是出现「点了开关状态不更新，退出界面再进来才正常」的怪毛病。
     */
    var rev by mutableIntStateOf(0)
        internal set

    var fontSize: Float
        get() = sp.getFloat("fs", 18f)
        set(v) = sp.edit().putFloat("fs", v).apply()

    var lineSpacing: Float
        get() = sp.getFloat("lh", 1.7f)
        set(v) = sp.edit().putFloat("lh", v).apply()

    /**
     * 阅读模式：
     *   page   = 翻页（默认，一屏一页，点两侧/左右滑动翻页）
     *   scroll = 滑动（整章连续上下滚动，像看网页一样）
     */
    var readMode: String
        get() = sp.getString("readmode", "page") ?: "page"
        set(v) = sp.edit().putString("readmode", v).apply()

    /** 主题：auto / light / dark */
    var theme: String
        get() = sp.getString("theme", "dark") ?: "dark"
        set(v) = sp.edit().putString("theme", v).apply()

    /**
     * Material You 动态取色：跟随系统壁纸配色。
     *
     * **默认关闭**。手表 ROM 的取色器实现参差不齐：部分 Wear OS 定制系统
     * 取出的颜色对比度很差（深底上出现深字），个别精简 ROM 甚至直接抛异常。
     * 固定色板在哪个系统上都长一样，先保证可读；想要动态色的人可以自己开。
     */
    var dynamicColor: Boolean
        get() = sp.getBoolean("dync", false)
        set(v) { sp.edit().putBoolean("dync", v).apply(); rev++ }

    /** 自动翻页间隔秒，0 = 关闭 */
    var autoSeconds: Int
        get() = sp.getInt("auto", 0)
        set(v) = sp.edit().putInt("auto", v).apply()

    /**
     * 上次用过的自动翻页间隔（1~30 秒）。
     * 关掉自动翻页时 autoSeconds 归零，但这里留着 —— 下次打开直接回到原来的秒数，
     * 不用每次都从 10 秒重新拖一遍滑杆。
     */
    var autoRemember: Int
        get() = sp.getInt("auto_mem", 10).coerceIn(1, 30)
        set(v) = sp.edit().putInt("auto_mem", v.coerceIn(1, 30)).apply()

    /** 朗读语速 */
    var speechRate: Float
        get() = sp.getFloat("rate", 0.95f)
        set(v) = sp.edit().putFloat("rate", v).apply()

    /**
     * 内置 eSpeak 朗读语速（0.5×～2.0×，默认 1.0×）。
     * 和系统/第三方 TTS 的 [speechRate] 分开：两套引擎的语速刻度不一样，
     * 用户往往给内置引擎单独调一个顺耳的语速。映射到 eSpeak wpm = 175 × 该值。
     */
    var builtinSpeechRate: Float
        get() = sp.getFloat("builtin_rate", 1.0f).coerceIn(0.5f, 2.0f)
        set(v) {
            sp.edit().putFloat("builtin_rate", v.coerceIn(0.5f, 2.0f)).apply()
            rev++
        }

    /**
     * 在线搜书「每组章数」：一次 batch_full 请求向番茄要多少章 / 一个落盘组多大。
     *
     * 只允许 20 / 25 / 30 三档（设置里是滑块）。实测（2026-12-25，2.6 秒间隔）：
     * 20、25、30 都能满员，35 只回 30。默认 25（比上限留余量，比 20 少 20% 请求）。
     * 注意：改这个值会让正在进行的暂停任务按新的分组边界找缓存，旧分组里已下好的章
     * 可能被当成缺章重下一次（不会坏书、不会丢已导入的书）。
     */
    var fanqieBatchSize: Int
        get() = sp.getInt("fq_batch", 25).let { if (it == 20 || it == 25 || it == 30) it else 25 }
        set(v) {
            val n = when {
                v <= 20 -> 20
                v <= 25 -> 25
                else -> 30
            }
            sp.edit().putInt("fq_batch", n).apply()
            rev++
        }

    /**
     * 朗读引擎选择：
     *   auto    = 自动（有内置就用内置，反正是我们自己带的；想用系统的去下面选）
     *   builtin = 强制内置 eSpeak（不依赖任何系统组件，音质一般但一定能出声）
     *   system  = 强制系统/第三方 TTS（音质好，但机器上没装引擎就是哑的）
     */
    var ttsEngine: String
        get() = sp.getString("tts_engine", "auto") ?: "auto"
        set(v) { sp.edit().putString("tts_engine", v).apply(); rev++ }

    /**
     * 外接第三方 TTS 引擎包名，空 = 用系统默认引擎。
     * 例如讯飞「com.iflytek.speechcloud」、Google「com.google.android.tts」。
     * 只在 ttsEngine = system 时生效。
     */
    var ttsPackage: String
        get() = sp.getString("tts_pkg", "") ?: ""
        set(v) { sp.edit().putString("tts_pkg", v.trim()).apply(); rev++ }

    /**
     * 界面缩放（等效 DPI）。
     * 1.0 = 系统标准；>1 元素更大（density 变小）；<1 元素更小。
     * 手表屏幕小、系统 DPI 又常常标得很高，字和按钮会显得极小，这个值就是给那种情况用的。
     */
    var uiScale: Float
        get() = sp.getFloat("uiScale", 1f).coerceIn(0.80f, 1.25f)
        set(v) { sp.edit().putFloat("uiScale", v.coerceIn(0.80f, 1.25f)).apply() }

    /**
     * 模拟屏幕规格，形如 "320x360"；"auto" 表示按真实屏幕走。
     * 选一个比当前屏幕小的规格，界面会缩进那个比例的黑框里 —— 用来在手机上预览手表效果，
     * 或者在大屏设备上验证小屏布局有没有被裁（本项目吃过好几次这个亏）。
     */
    var simScreen: String
        get() = sp.getString("simScreen", "auto") ?: "auto"
        set(v) { sp.edit().putString("simScreen", v).apply() }

    /** 首次启动引导是否已完成 */
    var firstRunDone: Boolean
        get() = sp.getBoolean("firstRunDone", false)
        set(v) { sp.edit().putBoolean("firstRunDone", v).apply() }

    /** 圆屏安全边距 */
    var roundScreen: Boolean
        get() = sp.getBoolean("round", true)
        set(v) = sp.edit().putBoolean("round", v).apply()

    /**
     * 「扫目录收书」要扫哪些目录，分号分隔的**绝对路径**。
     * 留空则用默认的 Download / Downloads / Books（见 BookScanner.defaultDirs）。
     * 用分号而不是逗号：路径里本身就可能带逗号（用户自己命名的文件夹）。
     */
    var scanDirs: String
        get() = sp.getString("scanDirs", "") ?: ""
        set(v) { sp.edit().putString("scanDirs", v).apply() }

    /* ---------------- 1.0.5 新增 ---------------- */

    /** 屏幕亮度 0~1；负数表示跟随系统 */
    var brightness: Float
        get() = sp.getFloat("bright", -1f)
        set(v) = sp.edit().putFloat("bright", v).apply()

    /** 阅读时常亮（不自动熄屏） */
    var keepScreenOn: Boolean
        get() = sp.getBoolean("keep", true)
        set(v) = sp.edit().putBoolean("keep", v).apply()

    /** 音量键翻页 */
    var volumeKeys: Boolean
        get() = sp.getBoolean("volkey", false)
        set(v) = sp.edit().putBoolean("volkey", v).apply()

    /** 点击屏幕左右两侧翻页；关闭后点击只用来开关菜单 */
    var tapPaging: Boolean
        get() = sp.getBoolean("tappage", true)
        set(v) = sp.edit().putBoolean("tappage", v).apply()

    /** 文字两端对齐 */
    var justify: Boolean
        get() = sp.getBoolean("justify", false)
        set(v) = sp.edit().putBoolean("justify", v).apply()

    /** 是否显示左侧亮度调节控件 */
    var showBrightness: Boolean
        get() = sp.getBoolean("showbright", true)
        set(v) = sp.edit().putBoolean("showbright", v).apply()

    /** 屏幕方向：auto / portrait / landscape */
    var orientation: String
        get() = sp.getString("orient", "auto") ?: "auto"
        set(v) = sp.edit().putString("orient", v).apply()

    /**
     * 屏蔽屏幕左边缘的「侧滑返回」：很多手表 ROM 会在左边缘划一下就返回。
     * 原理是把左边缘一条窄带声明成系统手势排除区，系统就不再把它当返回手势，
     * 这段滑动会原样交给应用 —— 阅读页左边缘滑动于是变成翻页，而不是返回。
     */
    var blockEdgeSwipe: Boolean
        get() = sp.getBoolean("edge", true)
        set(v) = sp.edit().putBoolean("edge", v).apply()

    /** 隐藏状态栏（沉浸式） */
    var hideStatusbar: Boolean
        get() = sp.getBoolean("hidebar", true)
        set(v) = sp.edit().putBoolean("hidebar", v).apply()

    /** 朗读时保持屏幕常亮 */
    var keepOnSpeaking: Boolean
        get() = sp.getBoolean("keepspk", true)
        set(v) = sp.edit().putBoolean("keepspk", v).apply()

    /** 共用布局：日间/夜间使用同一套字号行距 */
    var sharedLayout: Boolean
        get() = sp.getBoolean("shared", true)
        set(v) = sp.edit().putBoolean("shared", v).apply()

    /** 夜间字号（不共用布局时生效） */
    var fontSizeDark: Float
        get() = sp.getFloat("fs_d", fontSize)
        set(v) = sp.edit().putFloat("fs_d", v).apply()

    /** 夜间行距（不共用布局时生效） */
    var lineSpacingDark: Float
        get() = sp.getFloat("lh_d", lineSpacing)
        set(v) = sp.edit().putFloat("lh_d", v).apply()

    /** 日间背景序号（见 ui.ReaderBackgrounds.light） */
    var bgLight: Int
        get() = sp.getInt("bg_l", 0)
        set(v) = sp.edit().putInt("bg_l", v).apply()

    /** 夜间背景序号（见 ui.ReaderBackgrounds.dark） */
    var bgDark: Int
        get() = sp.getInt("bg_d", 0)
        set(v) = sp.edit().putInt("bg_d", v).apply()

    /* ---------------- 1.0.21 新增：底部状态栏 ---------------- */

    /** 正文最下方显示一条状态栏（百分比 / 时间） */
    var showStatusBar: Boolean
        get() = sp.getBoolean("stbar", true)
        set(v) = sp.edit().putBoolean("stbar", v).apply()

    /** 状态栏里显示阅读百分比 */
    var statusPercent: Boolean
        get() = sp.getBoolean("stpct", true)
        set(v) = sp.edit().putBoolean("stpct", v).apply()

    /** 状态栏里显示当前时间 */
    var statusTime: Boolean
        get() = sp.getBoolean("sttime", true)
        set(v) = sp.edit().putBoolean("sttime", v).apply()

    /** 首次进入阅读页是否显示过操作说明 */
    var readerTipsShown: Boolean
        get() = sp.getBoolean("tips", false)
        set(v) = sp.edit().putBoolean("tips", v).apply()

    fun isDark(systemDark: Boolean): Boolean = when (theme) {
        "light" -> false
        "dark" -> true
        else -> systemDark
    }

    /** 当前主题下实际生效的字号 */
    fun fontSizeOf(dark: Boolean): Float = if (dark && !sharedLayout) fontSizeDark else fontSize

    /** 当前主题下实际生效的行距 */
    fun lineSpacingOf(dark: Boolean): Float = if (dark && !sharedLayout) lineSpacingDark else lineSpacing

    fun setFontSizeOf(dark: Boolean, v: Float) {
        if (dark && !sharedLayout) fontSizeDark = v else fontSize = v
    }

    fun setLineSpacingOf(dark: Boolean, v: Float) {
        if (dark && !sharedLayout) lineSpacingDark = v else lineSpacing = v
    }
}
