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
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.components.SoftStill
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
        cinematic = LocalV2Appearance.current?.visualStyle?.blursPage == true,
        playback = LocalResolvedAppearance.current?.playbackActive == true
    )
    val obsidianLive = PopupWarmUp.obsidianLiveEligible(
        onHome = onHome,
        obsidian = LocalV2Appearance.current?.visualStyle == VisualStyle.OBSIDIAN,
        live = ObsidianLive.on(android.os.Build.VERSION.SDK_INT, LocalGlassTokens.current.liveBlur,
            com.nuvio.tv.ui.v2.quality.LocalVisualQuality.current.tier, GlassRole.MODAL,
            LocalResolvedAppearance.current?.playbackActive == true)
    )
    val liquidLens = onHome && arcLook() == ArcLook.LIQUID_GLASS &&
        LiquidLens.on(android.os.Build.VERSION.SDK_INT, LocalGlassTokens.current.liveBlur,
            com.nuvio.tv.ui.v2.quality.LocalVisualQuality.current.tier, GlassRole.MODAL,
            LocalResolvedAppearance.current?.playbackActive == true)
    LaunchedEffect(liquidLens) {
        if (!liquidLens) return@LaunchedEffect
        delay(PopupWarmUp.SETTLE_MS)
        LiquidLens.warmUp()
    }
    val panelRim = onHome && PanelRim.on(android.os.Build.VERSION.SDK_INT, arcLook(), LocalGlassTokens.current.liveBlur,
        com.nuvio.tv.ui.v2.quality.LocalVisualQuality.current.tier, LocalResolvedAppearance.current?.playbackActive == true)
    LaunchedEffect(panelRim) {
        if (!panelRim) return@LaunchedEffect
        delay(PopupWarmUp.SETTLE_MS)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { PanelRim.warmUp() }
    }
    // The look's edge tiles for the pop-up and menu corners, made off the main thread before the first pop-up needs them.
    val style = LocalV2Appearance.current?.visualStyle
    val edgeKind = when (style) {
        VisualStyle.OBSIDIAN -> EdgeKind.BEVEL
        VisualStyle.CINEMATIC_GLASS -> if (GlassLightLine.ENABLED) EdgeKind.LIGHT_LINE else null
        VisualStyle.LIQUID_GLASS -> if (GlassLightLine.ENABLED) ClearGlass.edge() else null
        else -> null
    }
    val cardEdge = if (style == VisualStyle.LIQUID_GLASS && !ClearGlass.on && (GlassFamily.on || LocalGlassTokens.current.liveBlur)) EdgeKind.LIQUID_BEVEL else null
    val density = androidx.compose.ui.platform.LocalDensity.current
    val radii = com.nuvio.tv.ui.theme.NuvioTheme.radii
    val cornersPx = remember(density, radii) {
        with(density) { listOf(radii.xxl, radii.xl, radii.lg, radii.panel).map { it.toPx() }.distinct() }
    }
    LaunchedEffect(edgeKind, cardEdge, cornersPx) {
        val kind = edgeKind ?: return@LaunchedEffect
        delay(PopupWarmUp.SETTLE_MS)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { ObsidianGlass.warmEdgeTiles(cornersPx, kind, density.density) }
            if (cardEdge != null) runCatching { ObsidianGlass.warmEdgeTiles(cornersPx, cardEdge, density.density) }
        }
    }
    LaunchedEffect(obsidianLive) {
        if (!obsidianLive) return@LaunchedEffect
        delay(PopupWarmUp.SETTLE_MS)
        ObsidianLive.warmUp()
    }
    val stillWarmUp = onHome && LocalPopupGlassBackdrop.current != null &&
        LocalResolvedAppearance.current?.playbackActive != true
    val probeLayer = rememberGraphicsLayer()
    val context = LocalContext.current
    LaunchedEffect(stillWarmUp) {
        if (!stillWarmUp) return@LaunchedEffect
        delay(PopupWarmUp.SETTLE_MS)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { SoftStill.warmUp() }
        if (PopupWarmUp.shouldProbe(SoftStill.probed, android.os.Build.VERSION.SDK_INT)) {
            SoftStill.store(context, SoftStill.probeOffScreen(probeLayer, density))
        }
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

    /** Once per device, and only where the window copy can stand in for a blank off-screen render. */
    fun shouldProbe(probed: Boolean, sdk: Int) = !probed && sdk >= android.os.Build.VERSION_CODES.O
}
