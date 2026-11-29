package com.nuvio.tv.ui.v2.atmosphere

import com.nuvio.tv.core.atmosphere.motion.AtmosMotions
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.LayoutDirection
import com.nuvio.tv.R
import com.nuvio.tv.core.atmosphere.AtmosphereBudget
import com.nuvio.tv.core.atmosphere.AtmosphereResolver
import com.nuvio.tv.core.atmosphere.AtmosphereSurroundings
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import java.time.LocalDateTime

/**
 * A decoration on a profile avatar, in units of the avatar: the hat is [widthOfAvatar] of the avatar wide, its left
 * edge [leftFactor] hat widths left of the avatar's centre and its top [topFactor] hat widths above the avatar's top.
 */
internal data class AvatarDecorationSpec(
    @DrawableRes val drawable: Int,
    val viewBoxWidth: Float,
    val viewBoxHeight: Float,
    val widthOfAvatar: Float,
    val leftFactor: Float,
    val topFactor: Float,
    val rotateDeg: Float,
    val pivotX: Float,
    val pivotY: Float
)

/** Where to draw it, relative to the avatar's top left corner, in the avatar's own units. */
internal data class AvatarDecorationPlacement(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val rotateDeg: Float,
    val pivotX: Float,
    val pivotY: Float,
    val mirrored: Boolean
)

internal object AvatarDecorations {
    private val table = mapOf(
        AtmosphereTheme.CHRISTMAS to AvatarDecorationSpec(R.drawable.atmosphere_santa_hat, 200f, 170f, 0.84f, 0.72f, 0.47f, -17f, 0.5f, 0.8f),
        AtmosphereTheme.NEW_YEAR to AvatarDecorationSpec(R.drawable.atmosphere_party_hat, 160f, 190f, 0.56f, 0.78f, 0.86f, -15f, 0.5f, 0.85f),
        AtmosphereTheme.SPOOKY to AvatarDecorationSpec(R.drawable.atmosphere_witch_hat, 200f, 190f, 0.86f, 0.70f, 0.62f, -14f, 0.5f, 0.85f),
        AtmosphereTheme.EASTER to AvatarDecorationSpec(R.drawable.atmosphere_bunny_ears, 200f, 190f, 0.66f, 0.50f, 0.80f, 0f, 0.5f, 1f)
    )

    val themes: Set<AtmosphereTheme> get() = table.keys

    fun forTheme(theme: AtmosphereTheme): AvatarDecorationSpec? = table[theme]

    private val hatSurroundings = AtmosphereSurroundings(
        v2Interface = true, budget = AtmosphereBudget.STATIC, reducedMotion = true, calmDisplay = false,
        introAnimation = false, introSound = false, southern = true
    )

    /** The theme whose decoration a profile's own settings put on its avatar at [now], or null for none. */
    fun hatTheme(settings: AtmosphereSettings, now: LocalDateTime): AtmosphereTheme? {
        if (!settings.avatarDecorations) return null
        val theme = AtmosphereResolver.resolve(settings, now, hatSurroundings)?.theme ?: return null
        return theme.takeIf { it in table }
    }

    /** Only the profiles that get a decoration. */
    fun hatThemes(settingsByProfile: Map<Int, AtmosphereSettings>, now: LocalDateTime): Map<Int, AtmosphereTheme> =
        buildMap { settingsByProfile.forEach { (id, settings) -> hatTheme(settings, now)?.let { put(id, it) } } }

    /** Right to left mirrors the whole picture across the avatar's centre line. */
    fun place(spec: AvatarDecorationSpec, avatarSize: Float, rtl: Boolean): AvatarDecorationPlacement {
        val width = spec.widthOfAvatar * avatarSize
        val height = width * spec.viewBoxHeight / spec.viewBoxWidth
        val left = avatarSize / 2f - spec.leftFactor * width
        val top = -spec.topFactor * width
        return if (rtl) {
            AvatarDecorationPlacement(avatarSize - left - width, top, width, height, -spec.rotateDeg, 1f - spec.pivotX, spec.pivotY, true)
        } else {
            AvatarDecorationPlacement(left, top, width, height, spec.rotateDeg, spec.pivotX, spec.pivotY, false)
        }
    }
}

/** The last placement, worked out again only when the avatar's width changes, so a redraw allocates nothing. */
internal class AvatarDecorationCache(private val spec: AvatarDecorationSpec, private val rtl: Boolean) {
    private var width = Float.NaN
    private var placement: AvatarDecorationPlacement? = null

    fun placementFor(avatarSize: Float): AvatarDecorationPlacement {
        val last = placement
        if (last != null && avatarSize == width) return last
        return AvatarDecorations.place(spec, avatarSize, rtl).also {
            placement = it
            width = avatarSize
        }
    }
}

/**
 * [theme]'s decoration as a draw step for [com.nuvio.tv.ui.v2.components.NuvioAvatar], drawn inside the
 * avatar's focus layer so it scales and lifts with it. Null when nothing should be drawn.
 */
@Composable
fun rememberAvatarDecoration(theme: AtmosphereTheme?): (DrawScope.() -> Unit)? {
    if (theme == null || !AtmosMotions.decorationsReady()) return null
    val spec = AvatarDecorations.forTheme(theme) ?: return null
    val painter = rememberVectorPainter(ImageVector.vectorResource(spec.drawable))
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return remember(spec, painter, rtl) {
        val cache = AvatarDecorationCache(spec, rtl)
        val decoration: DrawScope.() -> Unit = {
            val p = cache.placementFor(size.width)
            withTransform({
                translate(p.left, p.top)
                rotate(p.rotateDeg, Offset(p.pivotX * p.width, p.pivotY * p.height))
                if (p.mirrored) scale(-1f, 1f, Offset(p.width / 2f, p.height / 2f))
            }) {
                with(painter) { draw(Size(p.width, p.height)) }
            }
        }
        decoration
    }
}
