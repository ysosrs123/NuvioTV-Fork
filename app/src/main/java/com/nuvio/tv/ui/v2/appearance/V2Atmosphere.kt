package com.nuvio.tv.ui.v2.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.nuvio.tv.domain.model.SettingsBackground
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.screens.home.PageHeroArtwork
import com.nuvio.tv.ui.screens.home.HeroBackdropState
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.components.v2GlassSource

/** Shared cached artwork source for bounded frosted panels; no video capture. */
@Composable
fun V2Atmosphere(
    modifier: Modifier = Modifier,
    rich: Boolean = true,
    background: SettingsBackground = SettingsBackground.STYLE_DEFAULT,
    /** The page's picture follows the focused title, so its colour counts as that title's. */
    titlePage: Boolean = false
) {
    val cinematic = when (background) {
        SettingsBackground.STYLE_DEFAULT -> LocalV2Appearance.current?.visualStyle?.blursPage == true
        SettingsBackground.HERO -> true
        else -> false
    }
    val showArtwork = background == SettingsBackground.HERO || (rich && cinematic)
    // Plain is the look's own page without artwork or posters.
    val ownPage = background == SettingsBackground.STYLE_DEFAULT || background == SettingsBackground.PLAIN
    val style = LocalV2Appearance.current?.visualStyle
    val pureBlack = ownPage && (style == VisualStyle.PURE_BLACK || style == VisualStyle.OBSIDIAN)
    val base = if (pureBlack) Color.Black else Color(0xFF040B13)
    val clearGlass = com.nuvio.tv.ui.v2.components.usesClearGlassTheme()
    val accent = if (clearGlass) Color(0xFF899198) else NuvioTheme.colors.Secondary
    val context = LocalContext.current
    // The picture left by the last page is not this page's own: wait until this one has chosen.
    val selectionsAtEntry = remember(titlePage) { Snapshot.withoutReadObservation { HeroBackdropState.pageSelections } }
    val ownPicture by remember(titlePage) { derivedStateOf { HeroBackdropState.pageSelections != selectionsAtEntry } }
    val artwork = HeroBackdropState.pageArtwork
    // Held while the page is up: the picture waits for focus to settle, and the colour must not blink meanwhile.
    if (titlePage && showArtwork && ownPicture) ObserveArtworkAccent(artwork.ownerKey, artwork.url)
    val settledArtwork by produceState<PageHeroArtwork?>(null, artwork, showArtwork) {
        value = null
        if (showArtwork && artwork.url != null) {
            delay(250)
            value = artwork
        }
    }
    val request = remember(context, artwork, settledArtwork, showArtwork) {
        artwork.url?.takeIf { showArtwork && settledArtwork == artwork }?.let {
            ImageRequest.Builder(context).data(it).size(960, 540)
                .memoryCachePolicy(CachePolicy.ENABLED).diskCachePolicy(CachePolicy.ENABLED)
                .build()
        }
    }
    Box(modifier.fillMaxSize().background(base).v2GlassSource().v2StaticBackdrop()) {
        if (background == SettingsBackground.POSTERS) {
            com.nuvio.tv.ui.v2.profile.ProfilePosterWallBackground(pageBackground = true)
        }
        if (showArtwork && request != null) {
            val url = artwork.url
            val accentState = LocalArtworkAccent.current
            key(artwork) {
                AsyncImage(request, contentDescription = null, contentScale = ContentScale.Crop,
                    alpha = .82f, modifier = Modifier.fillMaxSize(), onSuccess = { accentState?.imageLoaded(url) })
            }
        }
        Box(Modifier.fillMaxSize().drawWithCache {
            val ambience = Brush.radialGradient(listOf(accent.copy(alpha = if(rich) .15f else .045f),Color.Transparent),
                center=Offset(size.width*.77f,size.height*.15f), radius=size.width*.8f)
            val shade = Brush.horizontalGradient(if (background == SettingsBackground.POSTERS)
                listOf(Color(0x80000000), Color(0x18000000), Color(0x38000000))
                else if (clearGlass || pureBlack) listOf(Color(0xED000000), Color(0x40000000), Color(0x70000000))
                else listOf(Color(0xED040B13),Color(0x40040B13),Color(0x70040B13)))
            onDrawBehind {
                if (!clearGlass && !pureBlack) drawRect(ambience)
                drawRect(shade)
            }
        })
    }
}

/** Paints a still page background once and reuses it while the page above it moves. Keep it inside
 * [v2GlassSource] so frosted panels sample the same kept layer. */
fun Modifier.v2StaticBackdrop(): Modifier = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
