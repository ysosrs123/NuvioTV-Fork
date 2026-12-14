package com.nuvio.tv.ui.v2.appearance

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * Pure Black: black page, black panels separated by a fine line, and the item you are on as a solid pale pill with
 * dark text. The pill is the accent when it is light enough to carry dark text, otherwise near-white.
 */
object PureBlackLook {
    /** The fine line between black panels, rows and the page. */
    val Line = Color.White.copy(alpha = .12f)
    /** Player side panels and pop-ups: black let through a little, as Obsidian's smoked stone is. */
    const val PLAYER_ALPHA = .92f
    val PillText = Color(0xFF0B0B0C)
    private val NearWhite = Color(0xFFE6E8EB)
    private const val LIGHT_ENOUGH = .5f

    fun pill(accent: Color): Color = if (accent.luminance() >= LIGHT_ENOUGH) accent.copy(alpha = 1f) else NearWhite
}

@Composable
@ReadOnlyComposable
fun usesPureBlackLook(): Boolean = LocalV2Appearance.current?.visualStyle == VisualStyle.PURE_BLACK

/** Nuvio Original's Pure Black Look (its Obsidian Look has its own pop-ups and ring). */
@Composable
@ReadOnlyComposable
fun usesOriginalPureBlack(): Boolean = LocalV2Appearance.current == null && NuvioTheme.colors.isPureBlack &&
    LocalResolvedAppearance.current?.appearance?.originalObsidian != true

@Composable
@ReadOnlyComposable
fun pureBlackPill(): Color = PureBlackLook.pill(NuvioTheme.colors.Secondary)
