package com.webook.watch.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * 书架扩展偏好（外观主题 / 排序 / 分组 / 隐藏已读 / 列表网格）。
 *
 * 仍然落在应用原有的 "wearbook" SharedPreferences 里，但**只使用新 key**
 * （统一 shelf_ 前缀），不碰 [Settings] 已有的任何键，所以：
 *   - 老用户升级后照旧用原来的深浅色 / 动态取色 / 字号设置；
 *   - 这里的书架主题只影响书架这一屏，不会改全局 MaterialTheme，也不会写进阅读器。
 *
 * 可观察性沿用 [Settings] 的 rev 思路：`rev` 是 Compose 的 mutableIntStateOf，
 * 任何一项写入都会 +1；界面里读一下 `prefs.rev` 就等于订阅了全部偏好变化。
 *
 * 存的是稳定的字符串 key；枚举与展示文案在 `ui/shelf` 里，data 层不依赖 UI。
 */
class ShelfExtraPrefs(ctx: Context) {

    private val sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 设置修订号：每次写入 +1，用来触发 Compose 重组 */
    var rev by mutableIntStateOf(0)
        private set

    /** 书架主题：teal（默认，跟随应用主题与动态取色）/ amber / ink / paper */
    var theme: String
        get() = normalizeTheme(sp.getString(KEY_THEME, THEME_TEAL))
        set(v) {
            val n = normalizeTheme(v)
            if (sp.getString(KEY_THEME, THEME_TEAL) != n) {
                sp.edit().putString(KEY_THEME, n).apply()
                rev++
            }
        }

    /** 排序：recent_read（最近阅读）/ added（最近添加）/ title（书名）/ chapters（章节数） */
    var sort: String
        get() = normalizeSort(sp.getString(KEY_SORT, SORT_RECENT_READ))
        set(v) {
            val n = normalizeSort(v)
            if (sp.getString(KEY_SORT, SORT_RECENT_READ) != n) {
                sp.edit().putString(KEY_SORT, n).apply()
                rev++
            }
        }

    /** 分组：all / reading（在读）/ unread（未读）/ finished（已读完） */
    var filter: String
        get() = normalizeFilter(sp.getString(KEY_FILTER, FILTER_ALL))
        set(v) {
            val n = normalizeFilter(v)
            if (sp.getString(KEY_FILTER, FILTER_ALL) != n) {
                sp.edit().putString(KEY_FILTER, n).apply()
                rev++
            }
        }

    /** 隐藏已读完的书（只影响「全部」分组；「已读完」分组本身就是为了看它们） */
    var hideFinished: Boolean
        get() = sp.getBoolean(KEY_HIDE_FINISHED, false)
        set(v) {
            if (sp.getBoolean(KEY_HIDE_FINISHED, false) != v) {
                sp.edit().putBoolean(KEY_HIDE_FINISHED, v).apply()
                rev++
            }
        }

    /** 书架视图：list（列表）/ grid（网格） */
    var viewMode: String
        get() = normalizeView(sp.getString(KEY_VIEW_MODE, VIEW_LIST))
        set(v) {
            val n = normalizeView(v)
            if (sp.getString(KEY_VIEW_MODE, VIEW_LIST) != n) {
                sp.edit().putString(KEY_VIEW_MODE, n).apply()
                rev++
            }
        }

    companion object {
        /** 与 [Settings] 共用同一个偏好文件（不同 key） */
        const val PREFS_NAME = "wearbook"

        const val KEY_THEME = "shelf_theme"
        const val KEY_SORT = "shelf_sort"
        const val KEY_FILTER = "shelf_filter"
        const val KEY_HIDE_FINISHED = "shelf_hide_finished"
        const val KEY_VIEW_MODE = "shelf_view_mode"

        const val THEME_TEAL = "teal"
        const val THEME_AMBER = "amber"
        const val THEME_INK = "ink"
        const val THEME_PAPER = "paper"
        val THEMES: List<String> = listOf(THEME_TEAL, THEME_AMBER, THEME_INK, THEME_PAPER)

        const val SORT_RECENT_READ = "recent_read"
        const val SORT_ADDED = "added"
        const val SORT_TITLE = "title"
        const val SORT_CHAPTERS = "chapters"
        val SORTS: List<String> = listOf(SORT_RECENT_READ, SORT_ADDED, SORT_TITLE, SORT_CHAPTERS)

        const val FILTER_ALL = "all"
        const val FILTER_READING = "reading"
        const val FILTER_UNREAD = "unread"
        const val FILTER_FINISHED = "finished"
        val FILTERS: List<String> = listOf(FILTER_ALL, FILTER_READING, FILTER_UNREAD, FILTER_FINISHED)

        const val VIEW_LIST = "list"
        const val VIEW_GRID = "grid"
        val VIEWS: List<String> = listOf(VIEW_LIST, VIEW_GRID)

        /** 容错：偏好文件被手改/旧版本写进未知值时一律退回安全默认 */
        fun normalizeTheme(raw: String?): String = raw?.takeIf { it in THEMES } ?: THEME_TEAL
        fun normalizeSort(raw: String?): String = raw?.takeIf { it in SORTS } ?: SORT_RECENT_READ
        fun normalizeFilter(raw: String?): String = raw?.takeIf { it in FILTERS } ?: FILTER_ALL
        fun normalizeView(raw: String?): String = raw?.takeIf { it in VIEWS } ?: VIEW_LIST
    }
}
