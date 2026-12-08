package com.nuvio.tv.ui.v2.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.v2.appearance.LocalResolvedAppearance
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.quality.LocalGlassTokens
import kotlinx.coroutines.delay

/**
 * The first pop-up after a start or wake pays for the page capture and the blur set-up. Once Home has settled, open
 * that blur on a speck nobody can see, so the first real pop-up finds it ready. Once each time Arc comes back on screen,
 * only where pop-ups blur, never during playback.
 */
@Composable
fun PopupBlurWarmUp(onHome: Boolean) {
    val eligible = PopupWarmUp.eligible(
        onHome = onHome,
        liveBlur = LocalGlassTokens.current.liveBlur,
        cinematic = LocalV2Appearance.current?.visualStyle == VisualStyle.CINEMATIC_GLASS,
        playback = LocalResolvedAppearance.current?.playbackActive == true
    )
    val obsidianLive = PopupWarmUp.obsidianLiveEligible(
        onHome = onHome,
        obsidian = LocalV2Appearance.current?.visualStyle == VisualStyle.OBSIDIAN,
        live = ObsidianLive.gate(android.os.Build.VERSION.SDK_INT, LocalGlassTokens.current.liveBlur,
            com.nuvio.tv.ui.v2.quality.LocalVisualQuality.current.tier, GlassRole.MODAL,
            LocalResolvedAppearance.current?.playbackActive == true)
    )
    LaunchedEffect(obsidianLive) {
        if (!obsidianLive) return@LaunchedEffect
        delay(PopupWarmUp.SETTLE_MS)
        ObsidianLive.warmUp()
    }
    var warming by remember { mutableStateOf(false) }
    var starts by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) PopupWarmUp.done = false
            if (event == Lifecycle.Event.ON_START) starts++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(eligible, starts) {
        if (!eligible || PopupWarmUp.done) return@LaunchedEffect
        delay(PopupWarmUp.SETTLE_MS)
        try {
            warming = true
            repeat(PopupWarmUp.FRAMES) { withFrameNanos { } }
            PopupWarmUp.done = true
        } finally {
            warming = false
        }
    }
    if (warming && eligible) {
        Box(
            Modifier
                .size(2.dp)
                .graphicsLayer { alpha = .01f }
                .nuvioGlass(GlassRole.MODAL, shape = RoundedCornerShape(1.dp))
        )
    }
}

internal object PopupWarmUp {
    const val SETTLE_MS = 3000L
    const val FRAMES = 5
    @Volatile var done = false

    fun eligible(onHome: Boolean, liveBlur: Boolean, cinematic: Boolean, playback: Boolean) =
        onHome && liveBlur && cinematic && !playback

    fun obsidianLiveEligible(onHome: Boolean, obsidian: Boolean, live: Boolean) = onHome && obsidian && live
}
