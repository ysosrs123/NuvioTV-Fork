package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.ParagraphIntrinsics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.resolveDefaults
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.MaterialTheme
import com.nuvio.tv.ui.components.titleStyle
import com.nuvio.tv.ui.util.contentTextDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
internal fun heroTitleTextStyle(portraitMode: Boolean): TextStyle =
    scaledHeroStyle(MaterialTheme.typography.headlineLarge, if (portraitMode) 0.92f else 1f)

@Composable
internal fun heroDescriptionTextStyle(portraitMode: Boolean): TextStyle =
    scaledHeroStyle(NuvioTheme.textStyles.synopsis, if (portraitMode) 0.90f else 1f)

@Composable
private fun scaledHeroStyle(style: TextStyle, scale: Float): TextStyle =
    remember(style, scale) { style.copy(fontSize = style.fontSize * scale, lineHeight = style.lineHeight * scale) }

/** Whether text in [direction] starts on the side the page starts on, so a wider box leaves it where it was. */
internal fun startsWithPage(direction: TextDirection, page: LayoutDirection): Boolean =
    (direction == TextDirection.Rtl) == (page == LayoutDirection.Rtl)

/**
 * Shapes the next title's words off the main thread while its picture loads. Android keeps the words it has shaped, so
 * the frame that swaps the hero finds a long description ready instead of shaping all of it.
 */
@Composable
internal fun ShapeHeroTextAhead(requested: () -> HeroPreview?, portraitMode: Boolean) {
    val latestRequested by rememberUpdatedState(requested)
    val base = LocalTextStyle.current
    val title = base.merge(titleStyle(heroTitleTextStyle(portraitMode)))
    val description = base.merge(heroDescriptionTextStyle(portraitMode))
    val density = LocalDensity.current
    val fonts = LocalFontFamilyResolver.current
    val page = LocalLayoutDirection.current
    LaunchedEffect(title, description, density, fonts, page) {
        snapshotFlow { latestRequested() }
            .map { it?.title to it?.description }
            .distinctUntilChanged()
            .collectLatest { (name, plot) ->
                withContext(Dispatchers.Default) {
                    listOf(name to title, plot to description).forEach { (text, style) ->
                        if (text.isNullOrBlank()) return@forEach
                        val drawn = resolveDefaults(style.copy(textDirection = text.contentTextDirection()), page)
                        // Asking for the width is what shapes the words.
                        ParagraphIntrinsics(text, drawn, emptyList(), density, fonts, emptyList()).maxIntrinsicWidth
                    }
                }
            }
    }
}
