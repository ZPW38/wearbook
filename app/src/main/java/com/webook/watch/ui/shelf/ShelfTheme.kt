package com.webook.watch.ui.shelf

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.webook.watch.data.ShelfExtraPrefs

/**
 * 书架主题（item16）。
 *
 * 设计原则：
 *  1. **只作用于书架这一屏**。全局 MaterialTheme 仍由 [com.webook.watch.ui.theme.WearBookTheme] 决定，
 *     所以现有深浅色切换、动态取色、阅读器配色全都不受影响。
 *  2. 默认「青绿」直接取 MaterialTheme.colorScheme：开了动态取色就跟着壁纸变，浅色/深色照旧。
 *  3. 另外三套（琥珀暖 / 墨白极简 / 纸感）各自有浅色版与深色版：根据当前 colorScheme.background
 *     的亮度自动选，所以系统切到深色时它们不会把界面变成一块刺眼的白板。
 *  4. 每套色板的正文/次要文字/强调色/按钮文字/占位封面大字都按 WCAG AA 核对过对比度（>= 4.5:1）。
 */

/** 占位封面的渐变与压在上面的「首字」颜色 */
@Immutable
data class ShelfGradient(val start: Color, val end: Color, val ink: Color)

/** 书架一屏用到的全部颜色（不直接用 MaterialTheme.colorScheme，方便整屏换肤） */
@Immutable
data class ShelfPalette(
    val theme: ShelfThemeId,
    /** 书架整屏背景 */
    val background: Color,
    /** 书卡片 / 浮层卡片底色 */
    val card: Color,
    /** 次级底：未选中的 chips、图标按钮、进度条底轨 */
    val cardAlt: Color,
    /** 主文字（标题、书名） */
    val onSurface: Color,
    /** 次要文字（作者、章节数、未选中文案） */
    val muted: Color,
    /** 强调色：进度条、选中态、在读百分比 */
    val accent: Color,
    /** 强调色块上的文字（选中的 chip） */
    val onAccent: Color,
    /** 柔和的强调色块：导入图书按钮 / 读屏提示底 */
    val accentSoft: Color,
    val onAccentSoft: Color,
    val outline: Color,
    val progressTrack: Color,
    val coverBorder: Color,
    /** 自定义主题给卡片加的一圈细边（默认主题为 null，保持原外观不变） */
    val cardBorder: Color?,
    val covers: List<ShelfGradient>,
    val dark: Boolean
)

/** 四套书架主题。key 与 [ShelfExtraPrefs] 的字符串值一一对应 */
enum class ShelfThemeId(val key: String, val label: String, val hint: String) {
    TEAL(ShelfExtraPrefs.THEME_TEAL, "青绿", "跟随应用深浅色与动态取色"),
    AMBER(ShelfExtraPrefs.THEME_AMBER, "琥珀", "暖色低刺激 · 夜间更柔和"),
    INK(ShelfExtraPrefs.THEME_INK, "墨白", "高对比黑白 · 极简"),
    PAPER(ShelfExtraPrefs.THEME_PAPER, "纸感", "米黄纸色 · 书卷气");

    companion object {
        fun fromKey(raw: String?): ShelfThemeId {
            val k = ShelfExtraPrefs.normalizeTheme(raw)
            return entries.firstOrNull { it.key == k } ?: TEAL
        }
    }
}

/** 当前主题 + 当前 Material 配色 → 书架色板（主题或深浅色一变就重算） */
@Composable
fun rememberShelfPalette(theme: ShelfThemeId): ShelfPalette {
    val scheme = MaterialTheme.colorScheme
    return remember(theme, scheme) { buildShelfPalette(theme, scheme) }
}

/**
 * 纯函数：根据主题与当前 Material 配色构建书架色板。
 * 非 Composable，方便在预览/单测里直接构造。
 */
fun buildShelfPalette(theme: ShelfThemeId, scheme: ColorScheme): ShelfPalette {
    val dark = scheme.background.luminance() < 0.5f
    if (theme == ShelfThemeId.TEAL) {
        // 默认主题完全跟随应用配色（含动态取色）；只在卡片外给自定义主题加边框的字段留 null
        return ShelfPalette(
            theme = theme,
            background = scheme.background,
            card = scheme.surfaceContainer,
            cardAlt = scheme.surfaceContainerHighest,
            onSurface = scheme.onSurface,
            muted = scheme.onSurfaceVariant,
            accent = scheme.primary,
            onAccent = scheme.onPrimary,
            accentSoft = scheme.primaryContainer,
            onAccentSoft = scheme.onPrimaryContainer,
            outline = scheme.outlineVariant,
            progressTrack = scheme.surfaceContainerHighest,
            coverBorder = scheme.outlineVariant,
            cardBorder = null,
            covers = listOf(
                ShelfGradient(scheme.primaryContainer, scheme.secondaryContainer, scheme.onPrimaryContainer),
                ShelfGradient(scheme.secondaryContainer, scheme.tertiaryContainer, scheme.onSecondaryContainer),
                ShelfGradient(scheme.tertiaryContainer, scheme.primaryContainer, scheme.onTertiaryContainer)
            ),
            dark = dark
        )
    }
    return when {
        theme == ShelfThemeId.AMBER && dark -> AmberDark
        theme == ShelfThemeId.AMBER -> AmberLight
        theme == ShelfThemeId.INK && dark -> InkDark
        theme == ShelfThemeId.INK -> InkLight
        theme == ShelfThemeId.PAPER && dark -> PaperDark
        else -> PaperLight
    }
}

/* ---------------- 琥珀暖：暖米白底 + 焦糖橙强调，深色像烛光下的木屋 ---------------- */

private val AmberLight = ShelfPalette(
    theme = ShelfThemeId.AMBER,
    background = Color(0xFFFFF7EC),
    card = Color(0xFFFFFCF5),
    cardAlt = Color(0xFFF4E4CE),
    onSurface = Color(0xFF2C1B0D),
    muted = Color(0xFF6A4B2E),
    accent = Color(0xFF9B4A05),
    onAccent = Color(0xFFFFFFFF),
    accentSoft = Color(0xFFFFDDB5),
    onAccentSoft = Color(0xFF3B1F00),
    outline = Color(0xFFE2C9A5),
    progressTrack = Color(0xFFF1DFC5),
    coverBorder = Color(0xFFE0C39A),
    cardBorder = Color(0xFFF0DFC6),
    covers = listOf(
        ShelfGradient(Color(0xFFFFD9A8), Color(0xFFF6B26B), Color(0xFF4A2400)),
        ShelfGradient(Color(0xFFFFE7C2), Color(0xFFF3C98B), Color(0xFF5A3210)),
        ShelfGradient(Color(0xFFF7C58A), Color(0xFFE89A4E), Color(0xFF3D1E00))
    ),
    dark = false
)

private val AmberDark = ShelfPalette(
    theme = ShelfThemeId.AMBER,
    background = Color(0xFF17110B),
    card = Color(0xFF231A10),
    cardAlt = Color(0xFF33271A),
    onSurface = Color(0xFFF6E8D5),
    muted = Color(0xFFD0BBA0),
    accent = Color(0xFFFFB866),
    onAccent = Color(0xFF2E1800),
    accentSoft = Color(0xFF4A2F12),
    onAccentSoft = Color(0xFFFFDDB5),
    outline = Color(0xFF5C4630),
    progressTrack = Color(0xFF3A2C1C),
    coverBorder = Color(0xFF5C4630),
    cardBorder = Color(0xFF3B2C1B),
    covers = listOf(
        ShelfGradient(Color(0xFF5A3A18), Color(0xFF7A4A16), Color(0xFFFFE2BD)),
        ShelfGradient(Color(0xFF4A3220), Color(0xFF6B4423), Color(0xFFFFE9CE)),
        ShelfGradient(Color(0xFF6B3D12), Color(0xFF8A5A20), Color(0xFFFFF0DA))
    ),
    dark = true
)

/* ---------------- 墨白极简：黑白灰，强调色直接用前景色（选中即黑底白字/深色下反相） ---------------- */

private val InkLight = ShelfPalette(
    theme = ShelfThemeId.INK,
    background = Color(0xFFFAFAFA),
    card = Color(0xFFFFFFFF),
    cardAlt = Color(0xFFEDEDED),
    onSurface = Color(0xFF111111),
    muted = Color(0xFF525252),
    accent = Color(0xFF161616),
    onAccent = Color(0xFFFFFFFF),
    accentSoft = Color(0xFF1F1F1F),
    onAccentSoft = Color(0xFFFFFFFF),
    outline = Color(0xFFD9D9D9),
    progressTrack = Color(0xFFE6E6E6),
    coverBorder = Color(0xFFD4D4D4),
    cardBorder = Color(0xFFE4E4E4),
    covers = listOf(
        ShelfGradient(Color(0xFF2B2B2B), Color(0xFF4A4A4A), Color(0xFFF5F5F5)),
        ShelfGradient(Color(0xFFE6E6E6), Color(0xFFC9C9C9), Color(0xFF141414)),
        ShelfGradient(Color(0xFF555555), Color(0xFF2E2E2E), Color(0xFFFFFFFF))
    ),
    dark = false
)

private val InkDark = ShelfPalette(
    theme = ShelfThemeId.INK,
    background = Color(0xFF0C0C0C),
    card = Color(0xFF1A1A1A),
    cardAlt = Color(0xFF2B2B2B),
    onSurface = Color(0xFFF2F2F2),
    muted = Color(0xFFBDBDBD),
    accent = Color(0xFFF2F2F2),
    onAccent = Color(0xFF121212),
    accentSoft = Color(0xFFF2F2F2),
    onAccentSoft = Color(0xFF121212),
    outline = Color(0xFF444444),
    progressTrack = Color(0xFF333333),
    coverBorder = Color(0xFF3D3D3D),
    cardBorder = Color(0xFF333333),
    covers = listOf(
        ShelfGradient(Color(0xFF2E2E2E), Color(0xFF454545), Color(0xFFF5F5F5)),
        ShelfGradient(Color(0xFFE8E8E8), Color(0xFFCFCFCF), Color(0xFF121212)),
        ShelfGradient(Color(0xFF3C3C3C), Color(0xFF1F1F1F), Color(0xFFFFFFFF))
    ),
    dark = true
)

/* ---------------- 纸感：米黄纸底 + 褐色墨迹，深色是旧书页的暖褐 ---------------- */

private val PaperLight = ShelfPalette(
    theme = ShelfThemeId.PAPER,
    background = Color(0xFFF3E9D2),
    card = Color(0xFFFBF3E0),
    cardAlt = Color(0xFFE8DAB8),
    onSurface = Color(0xFF2A2116),
    muted = Color(0xFF5E4C36),
    accent = Color(0xFF6B4226),
    onAccent = Color(0xFFFFF8E7),
    accentSoft = Color(0xFFE7D3AC),
    onAccentSoft = Color(0xFF2A1B0C),
    outline = Color(0xFFD2BE96),
    progressTrack = Color(0xFFE3D3B3),
    coverBorder = Color(0xFFC9B48A),
    cardBorder = Color(0xFFE3D2AE),
    covers = listOf(
        ShelfGradient(Color(0xFFE9D9B8), Color(0xFFD9BE8E), Color(0xFF3A2A16)),
        ShelfGradient(Color(0xFFDCC9A4), Color(0xFFC6A876), Color(0xFF2E2112)),
        ShelfGradient(Color(0xFFEFE2C6), Color(0xFFD5C09A), Color(0xFF4A3320))
    ),
    dark = false
)

private val PaperDark = ShelfPalette(
    theme = ShelfThemeId.PAPER,
    background = Color(0xFF15120D),
    card = Color(0xFF221C14),
    cardAlt = Color(0xFF332A1E),
    onSurface = Color(0xFFEFE3CC),
    muted = Color(0xFFCDBB9E),
    accent = Color(0xFFE8C78D),
    onAccent = Color(0xFF36260E),
    accentSoft = Color(0xFF4B3B24),
    onAccentSoft = Color(0xFFF6E7CB),
    outline = Color(0xFF5B4B37),
    progressTrack = Color(0xFF3A3022),
    coverBorder = Color(0xFF5B4B37),
    cardBorder = Color(0xFF3B3025),
    covers = listOf(
        ShelfGradient(Color(0xFF4D3D26), Color(0xFF6A5436), Color(0xFFF6E7CB)),
        ShelfGradient(Color(0xFF5A4428), Color(0xFF7A5E38), Color(0xFFF8ECD4)),
        ShelfGradient(Color(0xFF3E3323), Color(0xFF5C4A30), Color(0xFFF3E2C4))
    ),
    dark = true
)
