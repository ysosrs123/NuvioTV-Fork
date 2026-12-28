package com.nuvio.tv.ui.v2

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.nuvio.tv.domain.model.InterfaceExperience
import com.nuvio.tv.ui.theme.glassTokensOf
import com.nuvio.tv.ui.v2.appearance.LocalResolvedAppearance
import com.nuvio.tv.ui.v2.appearance.ResolvedAppearance
import com.nuvio.tv.ui.v2.quality.LocalGlassTokens
import com.nuvio.tv.ui.v2.quality.LocalVisualQuality

/**
 * For a page that shows while the player still leaves the screen: it has its own look from the first frame, not the
 * player's until the player is gone.
 */
@Composable
internal fun OutsidePlayerLook(content: @Composable () -> Unit) {
    val look = LocalAppWideLook.current.outsidePlayer()
    val pageLook = remember(look) { look }
    val shown = LocalResolvedAppearance.current?.outsidePlayer()
    val pageShown = remember(shown) { shown }
    val quality = LocalVisualQuality.current
    val tokens = remember(quality, pageShown) {
        glassTokensOf(quality, false, pageShown?.appearance?.takeIf { pageShown.device.interfaceExperience == InterfaceExperience.NUVIO_V2 })
    }
    CompositionLocalProvider(
        LocalAppWideLook provides pageLook,
        LocalResolvedAppearance provides pageShown,
        LocalGlassTokens provides tokens,
        content = content
    )
}

internal fun AppWideLook.outsidePlayer(): AppWideLook = if (inPlayer) copy(inPlayer = false) else this

internal fun ResolvedAppearance.outsidePlayer(): ResolvedAppearance = if (playbackActive) copy(playbackActive = false) else this
