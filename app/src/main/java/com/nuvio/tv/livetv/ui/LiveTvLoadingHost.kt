package com.nuvio.tv.livetv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.ondemand.OnDemandRepository
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LoadingEntryPoint {
    fun sportsRepository(): com.nuvio.tv.livetv.sports.SportsRepository
    fun liveTvRepository(): LiveTvRepository
    fun onDemandRepository(): OnDemandRepository
}

/**
 * A plain status line at the top-right edge, anywhere in Nuvio, while playlists,
 * TV guides or On Demand catalogs are downloading, with what's happening and a running count.
 * Hidden while something is playing full screen.
 */
@Composable
fun LiveTvLoadingHost(navController: NavController, topInset: Dp = 0.dp) {
    val context = LocalContext.current
    val entry = remember {
        runCatching { EntryPointAccessors.fromApplication(context.applicationContext, LoadingEntryPoint::class.java) }.getOrNull()
    } ?: return
    val live by entry.liveTvRepository().status.collectAsState()
    val vod by entry.onDemandRepository().status.collectAsState()
    val guideNotice by entry.liveTvRepository().guideUpdateNotice.collectAsState()
    val guideBuilding by com.nuvio.tv.livetv.data.BackgroundWork.guideBuilding.collectAsState()
    val sportsWork by entry.sportsRepository().visibleWork.collectAsState()
    val sportsProblem by entry.sportsRepository().problem.collectAsState()
    val nuvioPlaying by com.nuvio.tv.core.player.PlayerSessionTracker.playbackActive.collectAsState(false)
    val livePlayback by com.nuvio.tv.core.player.PlayerSessionTracker.livePlayback.collectAsState()
    val route = navController.currentBackStackEntryAsState().value?.destination?.route.orEmpty()
    val liveFullscreen by LiveTvFullscreen.active.collectAsState()
    val playing = route == Screen.LiveTvPlayer.route || route.startsWith("player/") || liveFullscreen || nuvioPlaying || livePlayback
    val progress = when {
        live.loading && !live.quiet -> live.message ?: "Updating Live TV…"
        vod.loading -> vod.message ?: "Importing movies and series…"
        sportsWork != null -> sportsWork
        else -> null
    }
    val waiting = guideNotice?.takeIf { it.waiting }?.message
    val error = guideNotice?.takeUnless { it.waiting }?.message ?: live.error ?:
        vod.message?.takeIf { !vod.loading } ?: sportsProblem
    val updating = progress != null || guideBuilding
    var wasUpdating by remember { mutableStateOf(false) }
    var sawVisibleUpdate by remember { mutableStateOf(false) }
    var lastError by remember { mutableStateOf<String?>(null) }
    var retainedError by remember { mutableStateOf<String?>(null) }
    var completed by remember { mutableStateOf(false) }
    LaunchedEffect(updating, progress != null, waiting, error, playing) {
        if (updating && !wasUpdating) retainedError = null
        if (error != lastError) {
            lastError = error
            if (error != null) retainedError = error
        }
        wasUpdating = updating
        if (updating || waiting != null) {
            completed = false
            if (!playing && (progress != null || waiting != null)) sawVisibleUpdate = true
        } else if (sawVisibleUpdate) {
            sawVisibleUpdate = false
            completed = retainedError == null
        }
        if (retainedError != null) completed = false
    }
    val line = loadingStatusLine(waiting, progress, retainedError, completed)
    // Expire only the presentation. A pending guide retry and its diagnostics stay intact.
    var expired by remember(line) { mutableStateOf(false) }
    LaunchedEffect(line) {
        val timeout = line?.timeoutMs ?: return@LaunchedEffect
        kotlinx.coroutines.delay(timeout)
        expired = true
    }
    // How long it's been working, so a long first load reads as busy rather than stuck.
    val busy = progress != null && waiting == null
    val visible = line != null && !expired && !playing
    val startedAt = androidx.compose.runtime.remember(busy) { System.currentTimeMillis() }
    val elapsedSec by androidx.compose.runtime.produceState(0L, busy, visible) {
        value = 0L
        while (busy && visible) {
            kotlinx.coroutines.delay(1_000)
            value = (System.currentTimeMillis() - startedAt) / 1000
        }
    }
    val elapsed = if (busy && elapsedSec >= 20) " · " + "%d:%02d".format(elapsedSec / 60, elapsedSec % 60) else ""
    // Recording messages (set, started, missed, a clash), for a few seconds, wherever you are.
    val notice by com.nuvio.tv.livetv.record.LiveTvNotice.current.collectAsState()
    androidx.compose.runtime.LaunchedEffect(notice) {
        val n = notice ?: return@LaunchedEffect
        kotlinx.coroutines.delay(if (n.text.length > 60) 6_000 else 4_000)
        com.nuvio.tv.livetv.record.LiveTvNotice.clear(n)
    }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
        AnimatedVisibility(
            visible = notice != null && !playing,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            LiveText(
                notice?.text.orEmpty(),
                modifier = Modifier
                    .padding(bottom = 64.dp, start = 48.dp, end = 48.dp)
                    .background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(14.dp))
                    .border(1.dp, NuvioTheme.colors.Border, RoundedCornerShape(14.dp))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                color = Color.White,
                size = 15.sp,
                maxLines = 3
            )
        }
        AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
            LiveText(
                line?.text.orEmpty() + elapsed,
                modifier = Modifier.padding(top = topInset + 2.dp, end = 32.dp, start = 32.dp),
                color = NuvioTheme.colors.TextSecondary.let { color ->
                    if (topInset > 0.dp && line?.error != true) color.copy(alpha = color.alpha * 0.65f) else color
                },
                size = 12.sp,
                maxLines = 1
            )
        }
    }
}

internal data class LoadingStatusLine(val text: String, val timeoutMs: Long?, val error: Boolean = false)

internal fun loadingStatusLine(
    waiting: String?,
    progress: String?,
    retainedError: String?,
    completed: Boolean
): LoadingStatusLine? = when {
    waiting != null -> LoadingStatusLine(waiting, 30_000L)
    progress != null -> LoadingStatusLine(progress, null)
    retainedError != null -> LoadingStatusLine(retainedError, 30_000L, error = true)
    completed -> LoadingStatusLine("Up to date", 3_000L)
    else -> null
}

/** The same spinner, for use next to a status line in settings. */
@Composable
internal fun LoadingSpinner(modifier: Modifier = Modifier) {
    CircularProgressIndicator(modifier = modifier.size(16.dp), color = NuvioTheme.colors.Secondary, strokeWidth = 2.dp)
}
