package com.nuvio.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.isSpecified

enum class TitleTextSize(val key: String, val scale: Float) {
    STANDARD("standard", 1f),
    LARGE("large", 1.3f),
    EXTRA_LARGE("extra_large", 1.55f);

    companion object {
        fun fromKey(key: String?): TitleTextSize = entries.firstOrNull { it.key == key } ?: STANDARD
    }
}

/** Titles drawn as text instead of the title's logo artwork, for viewers who find logos hard to read. */
data class TitleTextPrefs(
    val asText: Boolean = false,
    val size: TitleTextSize = TitleTextSize.STANDARD
)

val LocalTitleText = compositionLocalOf { TitleTextPrefs() }

/** True when a title logo should give way to the title as text. */
@Composable
@ReadOnlyComposable
fun titlesAsText(): Boolean = LocalTitleText.current.asText

/** The style for a title shown in place of a logo, at the viewer's chosen size. */
@Composable
@ReadOnlyComposable
fun titleStyle(style: TextStyle): TextStyle {
    val prefs = LocalTitleText.current
    return scaledTitle(style, if (prefs.asText) prefs.size else TitleTextSize.STANDARD)
}

internal fun scaledTitle(style: TextStyle, size: TitleTextSize): TextStyle =
    if (size == TitleTextSize.STANDARD) style
    else style.copy(
        fontSize = if (style.fontSize.isSpecified) style.fontSize * size.scale else style.fontSize,
        lineHeight = if (style.lineHeight.isSpecified) style.lineHeight * size.scale else style.lineHeight
    )
