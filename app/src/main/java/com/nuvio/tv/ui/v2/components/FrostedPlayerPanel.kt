package com.nuvio.tv.ui.v2.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.nuvio.tv.domain.model.GlassPreset
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance

/**
 * Frosted Glass's side panels in the player. The film under them is never blurred, so the body alone has to carry white
 * text over a white picture: a contrast of 4.5 for the small text too, in every Frost step.
 */
internal object FrostedPlayerPanel {
    val Top = Color(0xFF1C2024)
    val Bottom = Color(0xFF101418)
    /** The white reflection along the top edge. */
    const val SHEEN = .07f
    /** The fill of the chosen row while the focus is elsewhere. */
    const val CHOSEN_FILL = .08f
    /** Small text on a filled row is this much stronger than on the bare panel. */
    private const val ON_FILL = .08f

    /** `adb shell setprop debug.arc.frostpanel 0` brings the thin panels back, for comparing on a box. */
    val switchedOff: Boolean by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.frostpanel") as? String
        }.getOrNull() == "0"
    }

    fun bodyAlpha(preset: GlassPreset): Float = when (preset) {
        GlassPreset.CLEAR -> .66f
        GlassPreset.LIGHT_FROST -> .70f
        GlassPreset.BALANCED -> .75f
        GlassPreset.FROSTED -> .80f
    }

    /** White's strength for small text and headings; a clearer panel needs more. */
    fun smallText(preset: GlassPreset, onFill: Boolean = false): Float {
        val bare = when (preset) {
            GlassPreset.CLEAR -> .92f
            GlassPreset.LIGHT_FROST -> .84f
            GlassPreset.BALANCED -> .76f
            GlassPreset.FROSTED -> .69f
        }
        return if (onFill) (bare + ON_FILL).coerceAtMost(1f) else bare
    }

    /** [grey] as white of the same lightness, lifted to [smallText] where it is weaker. */
    fun grey(grey: Color, preset: GlassPreset, onFill: Boolean = false): Color {
        val lightness = grey.alpha * (grey.red + grey.green + grey.blue) / 3f
        return Color.White.copy(alpha = maxOf(lightness, smallText(preset, onFill)))
    }

    /** The Frost step when [appearance] draws these panels, null in every other look. */
    fun preset(appearance: V2AppearancePreferences?, off: Boolean = switchedOff): GlassPreset? =
        appearance?.takeIf { !off && it.visualStyle == VisualStyle.CINEMATIC_GLASS }?.glassPreset
}

private val LocalInPlayerPanel = staticCompositionLocalOf { false }

/** The content of a player panel, so rows and text shared with the pop-ups know which body they sit on. */
@Composable
internal fun PlayerPanelContent(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalInPlayerPanel provides true, content = content)

@Composable
@ReadOnlyComposable
private fun frostedPanelPreset(): GlassPreset? =
    if (LocalInPlayerPanel.current) FrostedPlayerPanel.preset(LocalV2Appearance.current) else null

/** Small or grey text inside a player panel; [grey] unchanged anywhere else and in every look but Frosted Glass. */
@Composable
@ReadOnlyComposable
internal fun playerPanelGrey(grey: Color, onFill: Boolean = false): Color =
    frostedPanelPreset()?.let { FrostedPlayerPanel.grey(grey, it, onFill) } ?: grey

/** The fill of the chosen, unfocused row; [fill] outside Frosted Glass's player panels. */
@Composable
@ReadOnlyComposable
internal fun playerPanelChosenFill(fill: Color): Color =
    if (frostedPanelPreset() != null) Color.White.copy(alpha = FrostedPlayerPanel.CHOSEN_FILL) else fill
