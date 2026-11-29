@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.atmosphere.AtmosphereClock
import com.nuvio.tv.core.atmosphere.AtmosphereSamples
import com.nuvio.tv.core.atmosphere.AtmosphereTryOut
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.atmosphere.AtmosphereEffectLayer
import com.nuvio.tv.ui.v2.atmosphere.AtmosphereGreeting
import com.nuvio.tv.ui.v2.atmosphere.LocalAtmosphere
import com.nuvio.tv.ui.v2.atmosphere.rememberAtmosphere
import com.nuvio.tv.ui.v2.atmosphere.rememberAtmosphereGrade

@StringRes
internal fun AtmosphereTheme.aboutRes(southern: Boolean): Int = when (this) {
    AtmosphereTheme.CHRISTMAS -> R.string.atmosphere_about_christmas
    AtmosphereTheme.NEW_YEAR -> R.string.atmosphere_about_new_year
    AtmosphereTheme.SPOOKY -> R.string.atmosphere_about_spooky
    AtmosphereTheme.LUNAR_NEW_YEAR -> R.string.atmosphere_about_lunar_new_year
    AtmosphereTheme.VALENTINES -> R.string.atmosphere_about_valentines
    AtmosphereTheme.EASTER -> if (southern) R.string.atmosphere_about_easter else R.string.atmosphere_about_easter_north
    AtmosphereTheme.STORM -> R.string.atmosphere_about_storm
    AtmosphereTheme.COSY -> R.string.atmosphere_about_cosy
    AtmosphereTheme.CINEMA -> R.string.atmosphere_about_cinema
    AtmosphereTheme.SAKURA -> R.string.atmosphere_about_sakura
    AtmosphereTheme.NEON -> R.string.atmosphere_about_neon
}

/**
 * One theme over a plain sample Home, drawn as a miniature of the real screen so the viewer's font, UI scale
 * and colours carry over. [running] false or [paused] true leaves the tint and greeting and moves nothing; until [effects] the
 * moving layer is not there at all, so a page that is only passed through loads no artwork.
 */
@Composable
internal fun AtmosphereSamplePreview(
    settings: AtmosphereSettings,
    theme: AtmosphereTheme,
    profileName: String,
    effects: Boolean,
    running: () -> Boolean,
    paused: () -> Boolean,
    modifier: Modifier = Modifier
) {
    val today = remember { AtmosphereClock.now().toLocalDate() }
    val scene = rememberAtmosphere(
        AtmosphereTryOut.settingsFor(settings, theme), profileName, at = AtmosphereSamples.moment(theme, today)
    )
    val southern = scene?.active?.southern ?: true
    val shape = settingsGroupShape()
    val ground = NuvioTheme.colors.Background
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(ground)
            .border(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border, shape)
    ) {
        val screen = LocalDensity.current
        val screenWidth = LocalWindowInfo.current.containerSize.width.coerceAtLeast(1)
        val miniature = Density(screen.density * constraints.maxWidth / screenWidth, screen.fontScale)
        CompositionLocalProvider(LocalAtmosphere provides scene, LocalDensity provides miniature) {
            SampleHomePicture()
            if (effects) key(theme, southern) {
                AtmosphereEffectLayer(
                    home = true,
                    paused = { false },
                    stopped = { atmosphereSampleStopped(running(), paused()) },
                    modifier = Modifier.fillMaxSize(),
                    countsForSession = false,
                    sound = false,
                    stepsDown = false
                )
            }
            SampleHomePage()
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, ground.copy(alpha = 0.85f))))
                .padding(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(modifier = Modifier.weight(1.4f)) {
                Text(
                    text = stringResource(theme.titleRes()),
                    style = MaterialTheme.typography.labelLarge,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(theme.aboutRes(southern)),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = stringResource(R.string.atmosphere_try_hint, AtmosphereTryOut.SECONDS),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** A plain, evenly lit surface in place of artwork, tinted by the theme, under the fades Home lays over its backdrop. */
@Composable
private fun SampleHomePicture() {
    val grade = rememberAtmosphereGrade()
    val colors = NuvioTheme.colors
    val picture = lerp(colors.Background, colors.TextPrimary, 0.22f)
    val ground = colors.Background
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.fillMaxSize()) {
        drawRect(picture, colorFilter = grade)
        val textSide = listOf(ground.copy(alpha = 0.7f), Color.Transparent)
        drawRect(
            Brush.horizontalGradient(
                if (rtl) textSide.reversed() else textSide,
                startX = if (rtl) size.width * 0.4f else 0f,
                endX = if (rtl) size.width else size.width * 0.6f
            )
        )
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, ground.copy(alpha = 0.85f)), startY = size.height * 0.45f))
    }
}

@Composable
private fun SampleHomePage() {
    val ink = NuvioTheme.colors.TextPrimary
    val ring = NuvioTheme.focusRing.brush()
    val ringWidth = NuvioTheme.strokes.focus
    val cardRadius = NuvioTheme.radii.md
    val barRadius = NuvioTheme.radii.sm
    val edge = NuvioTheme.spacing.screen.horizontal
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    BoxWithConstraints(Modifier.fillMaxSize()) {
        AtmosphereGreeting(
            Modifier
                .fillMaxWidth(0.55f)
                .padding(start = edge, top = maxHeight * 0.19f)
        )
        Canvas(Modifier.fillMaxSize()) {
            val start = edge.toPx()
            val bar = CornerRadius(barRadius.toPx())
            val card = CornerRadius(cardRadius.toPx())
            fun block(x: Float, y: Float, w: Float, h: Float, alpha: Float, radius: CornerRadius) = drawRoundRect(
                color = ink.copy(alpha = alpha),
                topLeft = Offset(if (rtl) size.width - x - w else x, y),
                size = Size(w, h),
                cornerRadius = radius
            )
            block(start, size.height * 0.27f, size.width * 0.19f, size.height * 0.022f, 0.55f, bar)
            block(start, size.height * 0.315f, size.width * 0.33f, size.height * 0.042f, 0.9f, bar)
            block(start, size.height * 0.385f, size.width * 0.25f, size.height * 0.016f, 0.35f, bar)
            block(start, size.height * 0.413f, size.width * 0.22f, size.height * 0.016f, 0.25f, bar)
            val cardWidth = size.width * 0.15f
            val cardHeight = cardWidth * 9f / 16f
            val step = cardWidth + size.width * 0.014f
            repeat(6) { block(start + it * step, size.height * 0.58f, cardWidth, cardHeight, if (it == 0) 0.3f else 0.16f, card) }
            repeat(6) { block(start + it * step, size.height * 0.8f, cardWidth, cardHeight, 0.1f, card) }
            focusedCard(ring, ringWidth.toPx(), if (rtl) size.width - start - cardWidth else start, size.height * 0.58f, cardWidth, cardHeight, card)
        }
    }
}

private fun DrawScope.focusedCard(ring: Brush, width: Float, x: Float, y: Float, w: Float, h: Float, radius: CornerRadius) =
    drawRoundRect(brush = ring, topLeft = Offset(x, y), size = Size(w, h), cornerRadius = radius, style = Stroke(width))
