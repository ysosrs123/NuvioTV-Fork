package com.nuvio.tv.ui.v2.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import com.nuvio.tv.domain.model.GlassPreset
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.v2.appearance.LiquidTint
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.appearance.liquidGlassTint

/**
 * Arc's Frosted Glass and Liquid Glass over a bright film: plain dark bands behind the player's text while the controls
 * show, and denser buttons and stats. The film is never read or blurred.
 */
internal object ReadablePlayerControls {
    /** The seek bar's usual distance from the bottom, until it has been measured. */
    const val BAR_TOP_DP = 137f
    /** The lower band starts this far above the seek bar. */
    const val REACH_DP = 183f
    const val UPPER_BAND_DP = 150f

    val UpperBand = listOf(0f to .64f, .41f to .60f, 1f to 0f)
    /** Skipping with the controls hidden: the bar and its times only, over the height of that block. */
    val SeekBand = listOf(0f to 0f, .5f to .58f, 1f to .62f)
    /** The pause screen: the whole picture, so its long lines and the clock read wherever they end. */
    const val PAUSE = .70f
    val PauseShade = listOf(0f to PAUSE, 1f to PAUSE)
    /** The pause screen slides in from this share of the width; the shade reaches that far past the start of the slide. */
    const val PAUSE_SLIDE = 1f / 8f

    /** The white reflection along a button's top edge. */
    const val CONTROL_SHEEN = .12f
    private const val LIQUID_CONTROL = .56f
    private const val LIQUID_LABEL = .72f
    private const val LIQUID_LABEL_LIGHT = .96f
    /** The stats are set smaller than the side panels' small text. */
    private const val LABEL_LIFT = .06f

    /** `adb shell setprop debug.arc.playercontrols 0` brings the thin controls back, for comparing on a box. */
    val switchedOff: Boolean by lazy { switch == "0" }
    private val switch: String? by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.playercontrols") as? String
        }.getOrNull()
    }

    fun on(appearance: V2AppearancePreferences?, off: Boolean = switchedOff): Boolean =
        !off && appearance?.visualStyle?.blursPage == true

    /**
     * The lower band as distance above the bottom to strength, for a seek bar [barTop] dp up. The player draws subtitles
     * under its controls, right above the bar, so with [subtitles] the band stays light there.
     */
    fun lowerBand(barTop: Float, subtitles: Boolean): List<Pair<Float, Float>> =
        if (subtitles) listOf(barTop + REACH_DP to 0f, barTop + 20f to .41f, barTop - 14f to .58f, 0f to .64f)
        else listOf(barTop + REACH_DP to 0f, barTop + 70f to .54f, barTop - 28f to .58f, 0f to .64f)

    /** The body of a button or of text over the film; null where the look keeps its own. */
    fun body(role: GlassRole, appearance: V2AppearancePreferences?, off: Boolean = switchedOff): Float? {
        if (appearance == null || !on(appearance, off)) return null
        val liquid = appearance.visualStyle == VisualStyle.LIQUID_GLASS
        return when (role) {
            GlassRole.CONTROL -> if (liquid) LIQUID_CONTROL else when (appearance.glassPreset) {
                GlassPreset.CLEAR -> .50f
                GlassPreset.LIGHT_FROST -> .53f
                GlassPreset.BALANCED -> .56f
                GlassPreset.FROSTED -> .62f
            }
            GlassRole.HUD -> if (liquid) LiquidTint.PLAYER_ALPHA else FrostedPlayerPanel.bodyAlpha(appearance.glassPreset)
            else -> null
        }
    }

    /** White's strength for the stats' labels; a light Glass colour gives a lighter body, so its labels are stronger. */
    fun label(appearance: V2AppearancePreferences, tint: Color?): Float =
        if (appearance.visualStyle == VisualStyle.LIQUID_GLASS) {
            val glass = tint ?: LiquidTint.NeutralSmoke
            val light = ((LiquidTint.luma(glass.red, glass.green, glass.blue) - .45f) / .50f).coerceIn(0f, 1f)
            LIQUID_LABEL + (LIQUID_LABEL_LIGHT - LIQUID_LABEL) * light
        } else (FrostedPlayerPanel.smallText(appearance.glassPreset) + LABEL_LIFT).coerceAtMost(1f)
}

@Composable
@ReadOnlyComposable
internal fun readablePlayerControls(): Boolean = ReadablePlayerControls.on(LocalV2Appearance.current)

/** A stats label in white of strength [alpha], lifted to what the stats body needs in the glass looks. */
@Composable
internal fun playerStatsLabel(alpha: Float): Color {
    val appearance = LocalV2Appearance.current
    val lifted = if (appearance != null && ReadablePlayerControls.on(appearance))
        ReadablePlayerControls.label(appearance, liquidGlassTint(appearance)) else 0f
    return Color.White.copy(alpha = maxOf(alpha, lifted))
}

/** A soft shadow for the title over the band; null in every other look. */
@Composable
@ReadOnlyComposable
internal fun playerTitleShadow(): Shadow? = if (!readablePlayerControls()) null else {
    val dp = LocalDensity.current.density
    Shadow(Color.Black.copy(alpha = .75f), Offset(0f, dp), 3f * dp)
}

internal fun playerShadeBrush(stops: List<Pair<Float, Float>>, top: Float, bottom: Float): Brush = Brush.verticalGradient(
    *stops.map { (at, alpha) -> at to Color.Black.copy(alpha = alpha) }.toTypedArray(), startY = top, endY = bottom
)

/** The two bands behind the controls. [barTopPx] is the seek bar's distance from the bottom, read while drawing only. */
@Composable
internal fun PlayerControlsShade(barTopPx: IntState, subtitles: Boolean, upper: Boolean) {
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val bar = barTopPx.intValue.takeIf { it > 0 }?.toDp()?.value ?: ReadablePlayerControls.BAR_TOP_DP
        val reach = (bar + ReadablePlayerControls.REACH_DP) * density
        val stops = ReadablePlayerControls.lowerBand(bar, subtitles)
            .map { (above, alpha) -> (1f - above * density / reach).coerceIn(0f, 1f) to alpha }
        val lower = playerShadeBrush(stops, size.height - reach, size.height)
        val upperHeight = ReadablePlayerControls.UPPER_BAND_DP * density
        val upperBrush = if (upper) playerShadeBrush(ReadablePlayerControls.UpperBand, 0f, upperHeight) else null
        onDrawBehind {
            drawRect(lower, Offset(0f, size.height - reach), Size(size.width, reach))
            if (upperBrush != null) drawRect(upperBrush, size = Size(size.width, upperHeight))
        }
    })
}

/** The pause screen's shade, covering the edge it slides away from too. */
internal fun Modifier.pauseShade(): Modifier = drawWithCache {
    val more = size.width * ReadablePlayerControls.PAUSE_SLIDE
    val shade = playerShadeBrush(ReadablePlayerControls.PauseShade, 0f, size.height)
    onDrawBehind { drawRect(shade, Offset(-more, 0f), Size(size.width + more, size.height)) }
}

/** The band of the seek bar that shows without the controls; draws nothing in the other looks. */
@Composable
internal fun Modifier.seekBarShade(): Modifier = if (!readablePlayerControls()) this else drawWithCache {
    val shade = playerShadeBrush(ReadablePlayerControls.SeekBand, 0f, size.height)
    onDrawBehind { drawRect(shade) }
}
