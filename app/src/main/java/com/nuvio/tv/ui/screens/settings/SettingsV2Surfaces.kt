package com.nuvio.tv.ui.screens.settings

import androidx.tv.material3.Text
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Button
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.drawWithCache
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.arcControlFocusFill
import com.nuvio.tv.ui.v2.components.ObsidianGlass
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.arcSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.appearance.V2Atmosphere
import com.nuvio.tv.ui.v2.components.GlassRole
import com.nuvio.tv.ui.v2.components.nuvioGlass
import com.nuvio.tv.ui.v2.components.nuvioV2Focus

@Composable
@ReadOnlyComposable
internal fun isV2Settings() = LocalV2Appearance.current != null

@Composable
@ReadOnlyComposable
internal fun settingsItemShape(originalRadius: Dp = SettingsPillRadius) =
    RoundedCornerShape(if (isV2Settings()) 12.dp else originalRadius)

/** Nested controls share the enclosing frost without creating a blur layer for every row. */
@Composable
@ReadOnlyComposable
internal fun settingsItemColor(original: Color): Color =
    if (com.nuvio.tv.ui.v2.components.usesClearGlassTheme()) Color.Black.copy(alpha = .025f)
    else if (isV2Settings()) NuvioTheme.colors.TextPrimary.copy(alpha = .055f) else original

@Composable
@ReadOnlyComposable
internal fun settingsItemVerticalPadding(): Dp = if (isV2Settings()) 10.dp else NuvioTheme.spacing.md

@Composable
internal fun Modifier.settingsItemFocus(focused: Boolean): Modifier =
    if (isV2Settings()) nuvioV2Focus(focused, settingsItemShape(), stationary = true) else this

/** True where an Original settings row draws the Obsidian cut ring instead of its focus border. */
@Composable
internal fun settingsCutRingOn(): Boolean = com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing() && !isFlatSettingsStyle()

/** The Obsidian cut ring on an Original settings row that would otherwise draw settingsRowBorder, in the row's own [shape]. */
@Composable
internal fun Modifier.settingsCutRing(focused: () -> Boolean, shape: androidx.compose.ui.graphics.Shape): Modifier =
    with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { originalCutRing(shape, focused, settingsCutRingOn()) }

/** Standalone settings cards need their own material, unlike rows nested in a group panel. */
@Composable
internal fun Modifier.settingsSubmenuSurface(originalRadius: Dp = SettingsPillRadius): Modifier = when {
    !isV2Settings() -> if (arcLook() == ArcLook.STANDARD) this
        else arcSurface(SurfaceKind.PANEL, settingsItemShape(originalRadius), NuvioTheme.colors.BackgroundCard)
    v2SettingsCards() -> nuvioGlass(GlassRole.CONTROL, shape = settingsItemShape())
    else -> arcSurface(SurfaceKind.PLAIN, settingsItemShape(), Color.Black)
}

/** A standalone card's own fill over [settingsSubmenuSurface]: clear where the look has already drawn the card. */
@Composable
internal fun settingsSubmenuCardColor(own: Color): Color =
    if (!isV2Settings() && arcLook() != ArcLook.STANDARD) Color.Transparent else own

/** A standalone card's focused fill: Nuvio Original's other looks light it as they light a settings row. */
@Composable
internal fun settingsSubmenuFocusColor(own: Color): Color = if (isV2Settings()) own else settingsFocusFill(own)

@Composable
internal fun SettingsPageAtmosphere() {
    LocalV2Appearance.current?.let {
        V2Atmosphere(rich = v2SettingsCards(it.visualStyle), background = it.settingsBackground)
    }
}

/** Pure Black: the focused settings row is a solid pale pill with dark text and no ring, and rows are split by fine lines. */
@Composable
@ReadOnlyComposable
internal fun settingsPillOn(): Boolean = isV2Settings() && com.nuvio.tv.ui.v2.appearance.usesPureBlackLook()

/** The focus of a row that takes the pill in Pure Black; every other look keeps its ring, Obsidian on its silver row. */
@Composable
internal fun Modifier.settingsRowFocus(focused: Boolean, shape: Shape? = null): Modifier = when {
    settingsPillOn() -> this
    shape == null -> settingsItemFocus(focused)
    else -> settingsItemFocus(focused).settingsSilverEdge(focused, shape)
}

/**
 * A focused settings control's fill: Obsidian's silver wash on its stone, Liquid Glass's tint-matched row, [own] in the
 * other looks (Pure Black's pill is drawn by the row). Without [own] it is the settings row's usual wash.
 */
@Composable
internal fun settingsFocusFill(own: Color? = null): Color {
    val look = arcLook()
    if (own == null && look != ArcLook.OBSIDIAN && com.nuvio.tv.ui.v2.components.usesClearGlassTheme()) {
        return Color.Black.copy(alpha = .04f)
    }
    val fill = own ?: if (isV2Settings()) NuvioTheme.colors.Secondary.copy(alpha = .20f)
        else NuvioTheme.colors.TextPrimary.copy(alpha = 0.1f)
    return if (look == ArcLook.LIQUID_GLASS || look == ArcLook.OBSIDIAN) arcControlFocusFill(fill) else fill
}

/** A focused colour or picture tile's body. Obsidian marks a tile with the ring alone, so it keeps [rest]. */
@Composable
internal fun settingsFocusFillForTile(rest: Color): Color = if (arcLook() == ArcLook.OBSIDIAN) rest else settingsFocusFill()

/** Obsidian's polished bevel around a focused text control, over its silver fill: a still edge, nothing moves. */
@Composable
internal fun Modifier.settingsSilverEdge(focused: Boolean, shape: Shape): Modifier =
    if (!focused || arcLook() != ArcLook.OBSIDIAN) this else drawWithCache {
        val edge = with(ObsidianGlass) { cutEdge(shape) }
        onDrawWithContent {
            drawContent()
            with(ObsidianGlass) { drawCutEdge(edge) }
        }
    }

/** A row's text colour: dark on the pill, [base] otherwise. [secondary] text is a little lighter on the pill. */
@Composable
@ReadOnlyComposable
internal fun settingsRowText(base: Color, focused: Boolean, secondary: Boolean = false): Color =
    if (focused && settingsPillOn()) com.nuvio.tv.ui.v2.appearance.PureBlackLook.PillText.copy(alpha = base.alpha * (if (secondary) .72f else 1f))
    else base

/** A status colour on the pill: [base] darkened towards the pill text until it reads, so pass, warn and fail stay apart. */
@Composable
@ReadOnlyComposable
internal fun settingsStatusText(base: Color, focused: Boolean, minContrast: Float = 4.5f): Color {
    if (!focused || !settingsPillOn()) return base
    val pill = com.nuvio.tv.ui.v2.appearance.pureBlackPill()
    val solid = base.compositeOver(pill)
    val pillLum = pill.luminance()
    var mix = 0f
    var out = solid
    while (mix < 1f && (pillLum + .05f) / (out.luminance() + .05f) < minContrast) {
        mix += .05f
        out = lerp(solid, com.nuvio.tv.ui.v2.appearance.PureBlackLook.PillText, mix.coerceAtMost(1f))
    }
    return out
}

/** The fine line under a row in Pure Black, inset like the row's text. */
@Composable
internal fun Modifier.settingsRowDivider(): Modifier = if (!settingsPillOn()) this else drawBehind {
    val inset = 16.dp.toPx()
    val y = size.height - 0.5.dp.toPx()
    drawLine(com.nuvio.tv.ui.v2.appearance.PureBlackLook.Line, androidx.compose.ui.geometry.Offset(inset, y),
        androidx.compose.ui.geometry.Offset(size.width - inset, y), 1.dp.toPx())
}

/** Settings cards follow the look: glass cards on the glass looks, stone cards on Obsidian, rows on the page in Pure Black. */
internal fun v2SettingsCards(style: VisualStyle): Boolean = style != VisualStyle.PURE_BLACK

@Composable
@ReadOnlyComposable
internal fun v2SettingsCards(): Boolean = LocalV2Appearance.current?.visualStyle?.let(::v2SettingsCards) == true

/**
 * A pop-up button that a page colours itself in the Standard Look ([rest], and [focused] with [focusedContent] where it
 * has its own); every other look takes the shared pop-up button.
 */
@Composable
internal fun SettingsLookButton(
    text: String,
    onClick: () -> Unit,
    rest: Color,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    focused: Color? = null,
    focusedContent: Color? = null,
    corner: Dp? = null
) {
    if (arcLook() != ArcLook.STANDARD) {
        SettingsDialogActionButton(text = text, onClick = onClick, primary = primary, modifier = modifier)
        return
    }
    val content = NuvioTheme.colors.TextPrimary
    val colors = if (focused != null && focusedContent != null) {
        ButtonDefaults.colors(containerColor = rest, contentColor = content,
            focusedContainerColor = focused, focusedContentColor = focusedContent)
    } else {
        ButtonDefaults.colors(containerColor = rest, contentColor = content)
    }
    if (corner != null) {
        Button(onClick = onClick, modifier = modifier, colors = colors,
            shape = ButtonDefaults.shape(RoundedCornerShape(corner))) { Text(text) }
    } else {
        Button(onClick = onClick, modifier = modifier, colors = colors) { Text(text) }
    }
}
