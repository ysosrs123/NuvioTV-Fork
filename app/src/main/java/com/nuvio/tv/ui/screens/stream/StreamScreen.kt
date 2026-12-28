@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.ui.components.PageDialog
import com.nuvio.tv.ui.v2.components.arcControlLine
import com.nuvio.tv.ui.v2.components.arcSurfaceColor
import com.nuvio.tv.ui.v2.components.ArcOwnCard
import coil3.request.transformations
import com.nuvio.tv.ui.util.RoundedKeepSizeTransformation
import com.nuvio.tv.core.util.TtffTrace
import com.nuvio.tv.ui.util.towardEnd
import com.nuvio.tv.ui.util.isRtlLayout
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import android.view.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.clearAndSetSemantics
import coil3.request.ImageRequest
import coil3.request.crossfade
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.toAbsoluteAlignment
import com.nuvio.tv.ui.util.localizeEpisodeTitle
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.core.streams.StreamBadgePlacement
import com.nuvio.tv.core.streams.StreamBadgeSettings
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.components.SourceChipItem
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.components.P2pConsentDialog
import com.nuvio.tv.ui.components.RewatchPromptOverlay
import com.nuvio.tv.ui.components.StreamBadgeChips
import com.nuvio.tv.ui.components.StreamsSkeletonList
import com.nuvio.tv.ui.screens.player.LoadingOverlay
import com.nuvio.tv.ui.screens.player.AddonFilterChips
import com.nuvio.tv.ui.screens.player.focusChip
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.GlassRole
import com.nuvio.tv.ui.v2.components.nuvioGlass
import com.nuvio.tv.ui.v2.components.nuvioV2Focus
import com.nuvio.tv.ui.v2.components.v2GlassSource
import com.nuvio.tv.ui.v2.components.nuvioRemoteClick
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay as coroutineDelay
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch as coroutineLaunch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import android.util.Log
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import com.nuvio.tv.ui.v2.components.arcSurface
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.ArcLook


@Composable
fun StreamScreen(
    viewModel: StreamScreenViewModel = hiltViewModel(),
    startFromBeginning: Boolean = false,
    restoreSourceSelection: Boolean = false,
    onSourceSelectionRestoreHandled: () -> Unit = {},
    onBackPress: () -> Unit,
    onStreamSelected: (StreamPlaybackInfo) -> Unit,
    onAutoPlayResolved: (StreamPlaybackInfo) -> Unit
) {
    com.nuvio.tv.ui.v2.OutsidePlayerLook {
        StreamPage(
            viewModel = viewModel,
            startFromBeginning = startFromBeginning,
            restoreSourceSelection = restoreSourceSelection,
            onSourceSelectionRestoreHandled = onSourceSelectionRestoreHandled,
            onBackPress = onBackPress,
            onStreamSelected = onStreamSelected,
            onAutoPlayResolved = onAutoPlayResolved
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun StreamPage(
    viewModel: StreamScreenViewModel,
    startFromBeginning: Boolean,
    restoreSourceSelection: Boolean,
    onSourceSelectionRestoreHandled: () -> Unit,
    onBackPress: () -> Unit,
    onStreamSelected: (StreamPlaybackInfo) -> Unit,
    onAutoPlayResolved: (StreamPlaybackInfo) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val mixHasNoSources by viewModel.mixHasNoSources.collectAsStateWithLifecycle()
    LaunchedEffect(mixHasNoSources) { if (mixHasNoSources) onBackPress() }
    val pluginSearchSummary by viewModel.pluginSearchSummary.collectAsStateWithLifecycle()
    val pluginNames by viewModel.pluginNames.collectAsStateWithLifecycle()
    var showPluginBreakdown by remember { mutableStateOf(false) }
    var showSortDialog by remember { mutableStateOf(false) }
    var showFilterDialog by remember { mutableStateOf(false) }
    var longPressed by remember { mutableStateOf<com.nuvio.tv.core.streamrules.RankedStream?>(null) }
    val watchProgress by viewModel.watchProgress.collectAsStateWithLifecycle()
    val resumeProgress = streamResumeProgress(watchProgress, startFromBeginning)
    val resumePositionMs = resumeProgress?.position?.takeIf { it > 0L }
    val resumePercent = resumeProgress?.progressPercentage?.takeIf { it > 0f }
    val resumeText = when {
        resumePositionMs != null -> stringResource(
            R.string.stream_resume_from_time,
            com.nuvio.tv.ui.screens.detail.formatPlaybackTime(resumePositionMs)
        )
        resumePercent != null -> stringResource(R.string.stream_resume_from_percent, (resumePercent * 100).toInt())
        else -> null
    }
    val playerPreference by viewModel.playerPreference.collectAsStateWithLifecycle(
        initialValue = null
    )
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    var focusedStreamIndex by rememberSaveable { mutableStateOf(0) }
    var leftOnPlayBest by rememberSaveable { mutableStateOf(false) }
    var restoreFocusedStream by rememberSaveable { mutableStateOf(false) }
    var pendingRestoreOnResume by rememberSaveable { mutableStateOf(false) }
    var showPlayerChoiceDialog by remember { mutableStateOf(false) }
    var pendingPlaybackInfo by remember { mutableStateOf<StreamPlaybackInfo?>(null) }
    var showP2pConsentDialog by remember { mutableStateOf(false) }
    var pendingTorrentPlaybackInfo by remember { mutableStateOf<StreamPlaybackInfo?>(null) }
    val p2pEnabled by viewModel.p2pEnabled.collectAsStateWithLifecycle(initialValue = false)
    val savedBadgeSettings by viewModel.savedBadgeSettings.collectAsStateWithLifecycle()
    val streamBadgeSettings = savedBadgeSettings ?: remember { StreamBadgeSettings() }
    val scope = rememberCoroutineScope()
    var streamSelectJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val streamHazeState = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) HazeState() else null
    }

    LaunchedEffect(restoreSourceSelection) {
        if (restoreSourceSelection) {
            pendingRestoreOnResume = false
            restoreFocusedStream = true
        }
    }

    fun launchExternalPlayer(playbackInfo: StreamPlaybackInfo) {
        val url = playbackInfo.url ?: if (playbackInfo.isTorrent) "torrent://${playbackInfo.infoHash}" else return
        scope.coroutineLaunch {
            viewModel.launchExternalPlayer(
                playbackInfo = playbackInfo,
                url = url,
                startFromBeginning = startFromBeginning,
                context = context
            )
        }
    }

    fun openExternalInBrowser(playbackInfo: StreamPlaybackInfo): Boolean {
        if (!playbackInfo.isExternal) return false
        val url = playbackInfo.url?.takeIf { it.isNotBlank() } ?: return false
        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val openedInBrowser = runCatching {
            context.startActivity(browserIntent)
        }.isSuccess
        if (!openedInBrowser) {
            // The external player records the provider after its own launch succeeds.
            launchExternalPlayer(playbackInfo)
            return true
        }
        viewModel.showList()
        viewModel.rememberPlayedPlugin(playbackInfo.bingeGroup)
        return true
    }

    fun launchInternalPlayer(playbackInfo: StreamPlaybackInfo) {
        viewModel.onInternalPlayerLaunching(playbackInfo)
        onStreamSelected(playbackInfo)
    }

    fun askWhichPlayer(playbackInfo: StreamPlaybackInfo) {
        viewModel.showList()
        pendingPlaybackInfo = playbackInfo
        showPlayerChoiceDialog = true
    }

    suspend fun routeFor(playbackInfo: StreamPlaybackInfo): PlayRoute = playRoute(
        playbackInfo,
        awaitPlayerPreference(playerPreference, viewModel.playerPreference),
        p2pEnabled
    )

    suspend fun routePlayback(playbackInfo: StreamPlaybackInfo) {
        if (openExternalInBrowser(playbackInfo)) {
            return
        }
        val route = routeFor(playbackInfo)
        if (!route.keepsCover) viewModel.showList()
        when (route) {
            PlayRoute.ARC_PLAYER -> launchInternalPlayer(playbackInfo)
            PlayRoute.OTHER_PLAYER -> launchExternalPlayer(playbackInfo)
            PlayRoute.WHICH_PLAYER -> askWhichPlayer(playbackInfo)
            PlayRoute.TORRENT_CONSENT -> {
                pendingTorrentPlaybackInfo = playbackInfo
                showP2pConsentDialog = true
            }
            PlayRoute.NOWHERE -> Unit
        }
    }

    suspend fun routeAutoPlay(playbackInfo: StreamPlaybackInfo) {
        if (openExternalInBrowser(playbackInfo)) {
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
            return
        }
        // Always check P2P consent for torrents, even in direct auto-play flow
        if (playbackInfo.isTorrent && !p2pEnabled) {
            pendingTorrentPlaybackInfo = playbackInfo
            showP2pConsentDialog = true
            return
        }
        val preference = if (playbackInfo.forcesInternalPlayer) {
            PlayerPreference.INTERNAL
        } else {
            awaitPlayerPreference(playerPreference, viewModel.playerPreference)
        }
        if (uiState.isDirectAutoPlayFlow) {
            // Respect player preference even in direct autoplay flow
            when (preference) {
                PlayerPreference.EXTERNAL -> {
                    val url = playbackInfo.url ?: if (playbackInfo.isTorrent) "torrent://${playbackInfo.infoHash}" else null
                    url?.let { urlString ->
                        scope.coroutineLaunch {
                            viewModel.launchExternalPlayer(
                                playbackInfo = playbackInfo,
                                url = urlString,
                                startFromBeginning = startFromBeginning,
                                autoLaunch = true,
                                context = context
                            )
                            // Delay pop so external player appears on top
                            coroutineDelay(1000)
                            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                            onBackPress()
                        }
                    }
                }
                PlayerPreference.ASK_EVERY_TIME -> {
                    askWhichPlayer(playbackInfo)
                    viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                }
                else -> {
                    scope.coroutineLaunch {
                        viewModel.onInternalPlayerLaunching(playbackInfo)
                        onAutoPlayResolved(playbackInfo)
                    }
                }
            }
            return
        } else {
            pendingRestoreOnResume = true
            routePlayback(playbackInfo)
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
        }
    }

    fun onSourcePressed(stream: Stream, onPlayBest: Boolean = false) {
        if (streamSelectJob?.isActive == true || viewModel.uiState.value.covered) return
        TtffTrace.begin("press_manual")
        leftOnPlayBest = onPlayBest
        val currentIndex = uiState.filteredStreams.indexOfFirst {
            it.url == stream.url &&
                it.infoHash == stream.infoHash &&
                it.ytId == stream.ytId &&
                it.serverTarget == stream.serverTarget &&
                it.addonName == stream.addonName
        }
        if (currentIndex >= 0) {
            focusedStreamIndex = currentIndex
        }
        streamSelectJob = scope.coroutineLaunch {
            val playbackInfo = viewModel.resolveStreamForPlayback(
                stream = stream,
                progressPercent = (resumePercent?.toDouble() ?: 0.0) * 100.0
            )
            if (playbackInfo != null) {
                viewModel.persistBingeGroupForStream(stream)
                // Warm the connection while the player is built.
                viewModel.prewarmSelectedPlayback(playbackInfo)
                pendingRestoreOnResume = true
                routePlayback(playbackInfo)
                viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
            } else {
                viewModel.showList()
            }
        }
    }

    fun ifListInFront(action: () -> Unit) {
        if (!viewModel.uiState.value.covered) action()
    }

    val currentSourcePressed by rememberUpdatedState<(Stream) -> Unit>({ onSourcePressed(it) })
    val selectStream: (Stream) -> Unit = remember { { stream -> currentSourcePressed(stream) } }
    val currentPlayBestPressed by rememberUpdatedState<(Stream) -> Unit>({ onSourcePressed(it, onPlayBest = true) })
    val selectPlayBest: (Stream) -> Unit = remember { { stream -> currentPlayBestPressed(stream) } }

    BackHandler {
        onBackPress()
    }

    LaunchedEffect(uiState.autoPlayStream) {
        val stream = uiState.autoPlayStream ?: return@LaunchedEffect
        // User aborted the auto-next chain that navigated here — don't auto-launch; show the list.
        if (viewModel.isAutoNextContinuationAborted()) {
            viewModel.consumeAbortedAutoNextContinuation()
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
            return@LaunchedEffect
        }
        val playbackInfo = viewModel.resolveStreamForPlayback(
            stream = stream,
            progressPercent = (resumePercent?.toDouble() ?: 0.0) * 100.0
        )
        if (playbackInfo == null) {
            viewModel.showList()
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
            return@LaunchedEffect
        }
        // Warm the connection while the player is built. Placed after the
        // abort check above so a cancelled auto-next chain fires no request.
        viewModel.prewarmSelectedPlayback(playbackInfo)
        // Torrent streams have url == null but carry an infoHash; navigation
        // builds a torrent:// sentinel URL downstream.
        if (playbackInfo.url != null || (playbackInfo.isTorrent && playbackInfo.infoHash != null)) {
            viewModel.awaitStreamLinkCacheSave()
            routeAutoPlay(playbackInfo)
        } else {
            viewModel.showList()
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
        }
    }

    LaunchedEffect(uiState.playbackErrorMessage) {
        val message = uiState.playbackErrorMessage ?: return@LaunchedEffect
        com.nuvio.tv.ui.components.ArcNotice.makeText(context, message, Toast.LENGTH_SHORT).show()
        viewModel.onPlaybackErrorShown()
    }

    // Once streams are resolved, release the MainActivity auto-next loader so it doesn't
    // mask this screen (whether it auto-launches a player or shows the manual list).
    LaunchedEffect(uiState.isLoading) {
        if (!uiState.isLoading) {
            viewModel.dismissExternalAutoNextOverlay(
                forceRelease = !uiState.isDirectAutoPlayFlow ||
                    playerPreference != PlayerPreference.EXTERNAL
            )
        }
    }

    LaunchedEffect(uiState.autoPlayPlaybackInfo) {
        val playbackInfo = uiState.autoPlayPlaybackInfo ?: return@LaunchedEffect
        // User aborted the auto-next chain that navigated here — don't auto-launch; show the list.
        if (viewModel.isAutoNextContinuationAborted()) {
            viewModel.consumeAbortedAutoNextContinuation()
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
            return@LaunchedEffect
        }
        if (playbackInfo.url != null || (playbackInfo.isTorrent && playbackInfo.infoHash != null)) {
            // Torrent cached links still need P2P consent
            if (playbackInfo.isTorrent && !p2pEnabled) {
                pendingTorrentPlaybackInfo = playbackInfo
                showP2pConsentDialog = true
                return@LaunchedEffect
            }
            // Cached last links do not pass through resolveStreamForPlayback, so ask here too.
            if (!playbackInfo.isServerStream && !viewModel.isPartyJoin) {
                viewModel.preparePlayback(
                    playbackInfo,
                    (resumePercent?.toDouble() ?: 0.0) * 100.0
                )
            }
            // Respect player preference for cached links too
            val cachedPreference = if (playbackInfo.forcesInternalPlayer) {
                PlayerPreference.INTERNAL
            } else {
                awaitPlayerPreference(playerPreference, viewModel.playerPreference)
            }
            when (cachedPreference) {
                PlayerPreference.EXTERNAL -> {
                    val url = playbackInfo.url ?: if (playbackInfo.isTorrent) "torrent://${playbackInfo.infoHash}" else null
                    url?.let { urlString ->
                        Log.d("StreamScreen", "autoPlayPlaybackInfo EXTERNAL: launching player, will pop after 800ms")
                        viewModel.launchExternalPlayer(
                            playbackInfo = playbackInfo,
                            url = urlString,
                            startFromBeginning = startFromBeginning,
                            autoLaunch = true,
                            context = context
                        )
                    }
                    // Delay pop so external player appears on top, keep overlay visible
                    coroutineDelay(1000)
                    Log.d("StreamScreen", "autoPlayPlaybackInfo EXTERNAL: popping now")
                    viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                    onBackPress()
                }
                PlayerPreference.ASK_EVERY_TIME -> {
                    askWhichPlayer(playbackInfo)
                    viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                }
                else -> {
                    viewModel.onInternalPlayerLaunching(playbackInfo)
                    onAutoPlayResolved(playbackInfo)
                    viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                }
            }
        } else {
            viewModel.showList()
            viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                // Always dismiss overlay and stop tracking on resume
                // covers both ActivityResult path and fire-and-forget path.
                viewModel.stopExternalPlayerTracking()
                viewModel.onPageInFront()
                viewModel.onEvent(StreamScreenEvent.OnResume)
                if (pendingRestoreOnResume) {
                    restoreFocusedStream = true
                    pendingRestoreOnResume = false
                }
            } else if (event == Lifecycle.Event.ON_STOP) {
                // Backgrounded by the external player: playback behind it is healthy,
                // so the stuck-loader timeout must not treat it as stuck.
                viewModel.onHostStopped()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.abandonPendingUsenetPlayback()
            viewModel.abandonPendingServerPlayback()
            viewModel.onPageGone()
        }
    }

    val partyBlocked by viewModel.partyBlocked.collectAsState()
    partyBlocked?.let { request ->
        Box(modifier = Modifier.fillMaxSize().background(NuvioTheme.colors.Background)) {
            RatingLimitPartyDialog(request = request, title = uiState.title, onDismiss = onBackPress)
        }
        return
    }
    val ratingPin by viewModel.ratingPin.collectAsState()
    ratingPin?.let { request ->
        val ratingPinError by viewModel.ratingPinError.collectAsState()
        val ratingPinWorking by viewModel.ratingPinWorking.collectAsState()
        val shownTitle = uiState.title.ifBlank { request.profileName }
        if (!request.ownerHasPin) {
            Box(modifier = Modifier.fillMaxSize().background(NuvioTheme.colors.Background)) {
                RatingLimitNotice(
                    heading = stringResource(R.string.rating_limit_play_heading, request.owner.name),
                    text = stringResource(R.string.rating_limit_play_no_pin, request.owner.name, request.profileName),
                    onDismiss = onBackPress
                )
            }
            return
        }
        val support = when {
            request.certification != null -> stringResource(
                R.string.rating_limit_play_rated, shownTitle, request.certification, request.profileName, request.limit.label
            )
            else -> stringResource(R.string.rating_limit_play_unrated, shownTitle, request.profileName, request.limit.label)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(NuvioTheme.colors.Background)
        ) {
            com.nuvio.tv.ui.screens.profile.ProfilePinOverlay(
                state = com.nuvio.tv.ui.screens.profile.ProfilePinOverlayState.Ask(
                    profile = request.owner,
                    heading = stringResource(R.string.rating_limit_play_heading, request.owner.name),
                    support = support
                ),
                isWorking = ratingPinWorking,
                errorMessage = ratingPinError,
                onClearError = viewModel::clearRatingPinError,
                onDismiss = onBackPress,
                onSubmit = viewModel::submitRatingPin
            )
        }
        return
    }

    // The question is shown by this screen, over the source list, while it is the one on screen.
    DisposableEffect(viewModel.rewatchConsentRepository) {
        viewModel.rewatchConsentRepository.setLocalHostActive(true)
        onDispose {
            viewModel.rewatchConsentRepository.setLocalHostActive(false)
            if (viewModel.rewatchConsentRepository.question.value != null) {
                viewModel.rewatchConsentRepository.dismiss()
            }
        }
    }

    val showOverlay = uiState.covered
    val listInFront = uiState.autoPlayDecided && !showOverlay
    // Once shown, the list stays under the cover, so its place and highlight are there when the cover goes.
    var listWasShown by remember { mutableStateOf(false) }
    androidx.compose.runtime.SideEffect { if (listInFront) listWasShown = true }
    val listOnPage = listInFront || listWasShown
    val coverKeys = remember { CoverKeys() }
    val page = heldUnder(showOverlay, uiState)
    val pageReturning = heldUnder(showOverlay, restoreFocusedStream || pendingRestoreOnResume || restoreSourceSelection)
    val pagePluginSearch = heldUnder(showOverlay, pluginSearchSummary)
    val pageFocusedIndex = heldUnder(showOverlay, focusedStreamIndex)
    val pageLeftOnPlayBest = heldUnder(showOverlay, leftOnPlayBest)
    val highlightedSource = remember { mutableStateOf<HighlightedSource?>(null) }
    val savedOwnText by viewModel.ownSourceText.collectAsStateWithLifecycle()
    // Once the viewer has chosen, their choice counts for every source.
    val own = savedOwnText.takeIf { streamBadgeSettings.tidyCards == null }
    var settledTidy by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val pageTidy = settledTidy ?: remember(own, page.allStreams, page.sourceChips) { own?.let { pageHasTidyCards(it, page.allStreams, page.sourceChips) } }
    if (settledTidy == null && pageTidy != null) androidx.compose.runtime.SideEffect { settledTidy = pageTidy }
    // The plain list is for viewers who want the page as it was, add-on text included.
    val tidyCards = streamBadgeSettings.showsTidyCards && !page.listView.plain &&
        // Until the sources are known: with a layout of the viewer's own they will most likely keep their text.
        (own == null || pageTidy ?: !own.layout.set)
    val ownText = remember(own) { { stream: Stream -> own?.keeps(stream) == true } }

    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        // Full screen backdrop
        StreamBackdrop(
            backdrop = uiState.backdrop ?: uiState.poster,
            isLoading = uiState.isLoading,
            modifier = if (streamHazeState != null && listOnPage) {
                Modifier.hazeSource(state = streamHazeState)
            } else {
                Modifier
            }
        )

        if (!uiState.autoPlayDecided) {
            LoadingOverlay(
                visible = true,
                backdropUrl = uiState.backdrop ?: uiState.poster,
                logoUrl = uiState.logo,
                title = uiState.title,
                message = stringResource(R.string.stream_finding_source),
                modifier = Modifier.fillMaxSize()
            )
        } else if (listOnPage) {
            // Content overlay
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent {
                        coverKeys.takes(
                            down = it.type == KeyEventType.KeyDown,
                            repeat = it.nativeKeyEvent.repeatCount > 0,
                            key = it.key,
                            covered = viewModel.uiState.value.covered
                        )
                    }
                    .then(if (showOverlay) Modifier.underCover() else Modifier)
            ) {
                // Left side - Title/Logo (centered vertically)
                LeftContentSection(
                    title = page.title,
                    logo = page.logo,
                    isEpisode = page.isEpisode,
                    season = page.season,
                    episode = page.episode,
                    episodeName = page.episodeName,
                    runtime = page.runtime,
                    genres = page.genres,
                    year = page.year,
                    highlighted = highlightedSource.takeIf { tidyCards },
                    modifier = Modifier
                        .weight(0.4f)
                        .fillMaxHeight()
                )

                // Right side - Streams container
                RightStreamSection(
                    runtimeMinutes = page.runtime,
                    pluginFooter = pagePluginSearch?.takeIf { it.total > 0 }?.let { summary ->
                        { PluginSearchSummaryRow(summary = summary, onClick = { showPluginBreakdown = true }) }
                    },
                    // No card before it is known whose text stays, or it would change in front of the viewer.
                    isLoading = page.isLoading || savedOwnText == null || savedBadgeSettings == null,
                    resumeText = resumeText,
                    error = page.error,
                    streams = page.filteredStreams,
                    listView = page.listView,
                    still = showOverlay,
                    onOpenSort = { ifListInFront { showSortDialog = true } },
                    onOpenFilter = { ifListInFront { showFilterDialog = true } },
                    onShowMore = { tier -> ifListInFront { viewModel.showMore(tier) } },
                    onStreamLongPress = if (StreamCardLongPress.menu == null) null else { ranked -> ifListInFront { longPressed = ranked } },
                    partyFingerprint = viewModel.partyFingerprint,
                    availableAddons = page.availableAddons,
                    sourceChips = page.sourceChips,
                    selectedAddonFilter = page.selectedAddonFilter,
                    showFileSizeBadges = streamBadgeSettings.showFileSizeBadges,
                    showAddonLogo = streamBadgeSettings.showAddonLogo,
                    tidyCards = tidyCards,
                    ownText = ownText,
                    onHighlighted = { highlightedSource.value = it },
                    badgePlacement = streamBadgeSettings.badgePlacement,
                    hasBadgeRules = streamBadgeSettings.rules.hasImport,
                    onAddonFilterSelected = { addon -> ifListInFront { viewModel.onEvent(StreamScreenEvent.OnAddonFilterSelected(addon)) } },
                    onRefresh = { ifListInFront { viewModel.onEvent(StreamScreenEvent.OnRefresh) } },
                    onStreamSelected = selectStream,
                    onPlayBestSelected = selectPlayBest,
                    // Focus is not playback consent. Even direct URLs may trigger a grab.
                    onStreamFocused = {},
                    focusedStreamIndex = pageFocusedIndex,
                    leftOnPlayBest = pageLeftOnPlayBest,
                    shouldRestoreFocusedStream = restoreFocusedStream,
                    returning = pageReturning,
                    onRestoreFocusedStreamHandled = {
                        restoreFocusedStream = false
                        if (restoreSourceSelection) {
                            onSourceSelectionRestoreHandled()
                        }
                    },
                    onRetry = { ifListInFront { viewModel.onEvent(StreamScreenEvent.OnRetry) } },
                    onExpandStreams = { viewModel.expandFilteredStreamsIfNeeded() },
                    hazeState = streamHazeState,
                    modifier = Modifier
                        .weight(0.6f)
                        .fillMaxHeight()
                )
            }
        }

        if (uiState.autoPlayDecided && showOverlay) {
            LoadingOverlay(
                visible = true,
                backdropUrl = uiState.backdrop ?: uiState.poster,
                logoUrl = uiState.logo,
                title = uiState.title,
                message = uiState.directAutoPlayMessage,
                progress = uiState.directAutoPlayProgress,
                modifier = Modifier.fillMaxSize()
            )
        }

        RewatchPromptOverlay(
            repository = viewModel.rewatchConsentRepository,
            isLocalHost = true
        )

        // Player choice dialog for "Ask every time" preference
        if (showPlayerChoiceDialog && pendingPlaybackInfo != null) {
            PlayerChoiceDialog(
                onInternalSelected = {
                    showPlayerChoiceDialog = false
                    pendingPlaybackInfo?.let { launchInternalPlayer(it) }
                    pendingPlaybackInfo = null
                },
                onExternalSelected = {
                    showPlayerChoiceDialog = false
                    pendingPlaybackInfo?.let { info ->
                        if (info.url != null || info.isTorrent) {
                            launchExternalPlayer(info)
                        }
                    }
                    pendingPlaybackInfo = null
                },
                onDismiss = {
                    viewModel.abandonPendingUsenetPlayback()
                    showPlayerChoiceDialog = false
                    pendingPlaybackInfo = null
                }
            )
        }

        if (showP2pConsentDialog && pendingTorrentPlaybackInfo != null) {
            P2pConsentDialog(
                onEnableP2p = {
                    viewModel.enableP2p()
                    showP2pConsentDialog = false
                    val info = pendingTorrentPlaybackInfo!!
                    pendingTorrentPlaybackInfo = null
                    scope.coroutineLaunch { routePlayback(info) }
                },
                onDismiss = {
                    showP2pConsentDialog = false
                    pendingTorrentPlaybackInfo = null
                    // Cancelled P2P consent — fall back to manual stream selection
                    viewModel.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                }
            )
        }

        if (showSortDialog) {
            StreamSortDialog(
                view = uiState.listView,
                styled = uiState.listView.style != com.nuvio.tv.core.streamrules.ViewingStyle.CUSTOM,
                onSelected = { viewModel.setListSort(it) },
                onDismiss = { showSortDialog = false }
            )
        }
        if (showFilterDialog) {
            val wordsUsed by viewModel.wordsUsedBefore.collectAsStateWithLifecycle(emptyList())
            StreamFilterDialog(
                view = uiState.listView,
                wordsUsed = wordsUsed,
                actions = remember(viewModel) {
                    StreamFilterActions(
                        cycle = viewModel::cycleFilter,
                        cycleGroup = viewModel::cycleReleaseGroup,
                        clearGroups = viewModel::clearReleaseGroups,
                        findWord = viewModel::findWord,
                        rememberWord = viewModel::rememberWord,
                        clear = viewModel::clearFilters
                    )
                },
                onDismiss = { showFilterDialog = false }
            )
        }
        longPressed?.let { ranked ->
            StreamCardLongPress.menu?.invoke(ranked) { longPressed = null }
        }

        val breakdown = pluginSearchSummary
        if (showPluginBreakdown && breakdown != null) {
            PluginSearchBreakdownDialog(
                summary = breakdown,
                names = pluginNames,
                onDismiss = { showPluginBreakdown = false }
            )
        }

    }
}

internal suspend fun awaitPlayerPreference(
    current: PlayerPreference?,
    source: Flow<PlayerPreference>
): PlayerPreference = current ?: source.first()

@Composable
private fun StreamBackdrop(
    backdrop: String?,
    isLoading: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val backgroundColor = NuvioTheme.colors.Background
    val backdropModel = remember(context, backdrop) {
        backdrop?.let { image ->
            ImageRequest.Builder(context)
                .data(image)
                .crossfade(false)
                .build()
        }
    }
    val imageAlpha by animateFloatAsState(
        targetValue = if (isLoading) 0.7f else 0.5f,
        animationSpec = tween(500),
        label = "backdrop_image_alpha"
    )
    val oneDraw = remember { com.nuvio.tv.ui.v2.appearance.ArtScrim.on() }
    var art by remember(backdropModel) { mutableStateOf<android.graphics.Bitmap?>(null) }
    val folded = oneDraw && (backdropModel == null || art != null)
    val foldPaint = remember { android.graphics.Paint() }
    val pageArgb = backgroundColor.toArgb()

    Box(modifier = modifier
        .fillMaxSize()
        .v2GlassSource()
        .then(
            if (folded) {
                Modifier.drawWithCache {
                    val shown = art
                    if (shown != null) {
                        com.nuvio.tv.ui.v2.appearance.ArtScrim.sources(
                            foldPaint, shown, pageArgb, imageAlpha, size.width, size.height,
                            layoutDirection == LayoutDirection.Rtl
                        )
                    }
                    onDrawBehind {
                        if (shown == null) {
                            drawRect(backgroundColor)
                        } else {
                            drawContext.canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, foldPaint)
                        }
                    }
                }
            } else {
                Modifier
                    .background(backgroundColor)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            }
        )
    ) {
        // Backdrop image
        if (backdropModel != null) {
            AsyncImage(
                model = backdropModel,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (folded) Modifier.drawWithContent { } else Modifier.graphicsLayer { alpha = imageAlpha }
                    ),
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopEnd,
                onSuccess = { success -> if (oneDraw) art = (success.result.image as? coil3.BitmapImage)?.bitmap }
            )
        }

        if (!folded) {
            StreamGradientLayer(
                bgColor = backgroundColor,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun StreamGradientLayer(
    bgColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .drawWithCache {
                val stops = com.nuvio.tv.ui.v2.appearance.ArtScrim.SOURCES_STOPS
                val shade = com.nuvio.tv.ui.v2.appearance.ArtScrim.SOURCES_SHADE
                val combinedGradient = Brush.horizontalGradient(
                    colorStops = Array(stops.size) { stops[it] to bgColor.copy(alpha = shade[it]) },
                    startX = 0f,
                    endX = size.width
                )
                onDrawBehind {
                    drawRect(brush = combinedGradient)
                }
            }
    )
}

@Composable
private fun LeftContentSection(
    title: String,
    logo: String?,
    isEpisode: Boolean,
    season: Int?,
    episode: Int?,
    episodeName: String?,
    runtime: Int?,
    genres: String?,
    year: String?,
    /** With tidy source cards: the source whose own text stands under the title. */
    highlighted: State<HighlightedSource?>? = null,
    modifier: Modifier = Modifier
) {
    val tidy = highlighted != null
    val side = if (tidy) Alignment.Start else Alignment.CenterHorizontally
    val textAlign = if (tidy) TextAlign.Start else TextAlign.Center
    val context = LocalContext.current
    var logoLoadFailed by remember(logo) { mutableStateOf(false) }
    val density = LocalDensity.current
    val logoModel = remember(context, logo) {
        logo?.let { image ->
            ImageRequest.Builder(context)
                .data(image)
                .crossfade(false)
                .build()
        }
    }
    val infoText = remember(genres, year) {
        listOfNotNull(genres, year).joinToString(" • ")
    }
    val titleBlock: @Composable () -> Unit = {
        Column(
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = side,
            modifier = Modifier.fillMaxWidth(if (tidy) 1f else 0.8f)
        ) {
            if (logoModel != null && !logoLoadFailed && !com.nuvio.tv.ui.components.titlesAsText()) {
                AsyncImage(
                    model = logoModel,
                    contentDescription = title,
                    onError = { logoLoadFailed = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (tidy) 96.dp else 120.dp),
                    contentScale = ContentScale.Fit,
                    alignment = if (tidy) Alignment.BottomStart else Alignment.Center
                )
            } else {
                Text(
                    text = title,
                    style = com.nuvio.tv.ui.components.titleStyle(MaterialTheme.typography.displaySmall),
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = if (tidy) 2 else 3,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = textAlign
                )
            }

            // Show episode info or movie info
            if (isEpisode && season != null && episode != null) {
                // Episode info
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
                Text(
                    text = stringResource(R.string.stream_episode_label, season, episode),
                    style = MaterialTheme.typography.titleLarge,
                    color = NuvioTheme.extendedColors.textSecondary,
                    textAlign = textAlign
                )
                if (episodeName != null) {
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                    val localizedEpisodeName = episodeName.localizeEpisodeTitle(LocalContext.current)
                    Text(
                        text = localizedEpisodeName,
                        style = MaterialTheme.typography.bodyLarge.copy(textDirection = localizedEpisodeName.contentTextDirection()),
                        color = NuvioTheme.colors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = textAlign
                    )
                }
                if (runtime != null) {
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                    val runtimeText = if (runtime >= 60) {
                        val hours = runtime / 60
                        val mins = runtime % 60
                        if (mins > 0) "${hours}h ${mins}m" else "${hours}h"
                    } else {
                        "${runtime}m"
                    }
                    Text(
                        text = runtimeText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.extendedColors.textSecondary,
                        textAlign = textAlign
                    )
                }
            } else {
                // Movie info - genres and year
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
                if (infoText.isNotEmpty()) {
                    Text(
                        text = infoText,
                        style = MaterialTheme.typography.bodyLarge,
                        color = NuvioTheme.extendedColors.textSecondary,
                        textAlign = textAlign
                    )
                }
            }
        }
    }
    if (highlighted == null) {
        Box(
            modifier = modifier.padding(start = NuvioTheme.spacing.xxxl, end = NuvioTheme.spacing.xl),
            contentAlignment = Alignment.CenterStart
        ) { titleBlock() }
        return
    }
    // The title ends at one height and the add-on's text starts there, so no source moves either of them.
    BoxWithConstraints(modifier = modifier.padding(start = NuvioTheme.spacing.xxxl, end = NuvioTheme.spacing.xl)) {
        val titleHeight = maxHeight * TITLE_PART
        Column(modifier = Modifier.fillMaxHeight().padding(top = NuvioTheme.spacing.xl, bottom = NuvioTheme.spacing.xxxl)) {
            Box(modifier = Modifier.heightIn(min = titleHeight - NuvioTheme.spacing.xl).fillMaxWidth(), contentAlignment = Alignment.BottomStart) { titleBlock() }
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) { SourceDetails(highlighted, Modifier.fillMaxSize()) }
        }
    }
}

/** The share of the page's height that holds the logo and the facts of the title, beside tidy source cards. */
private const val TITLE_PART = 0.42f

private const val FOCUS_WARM_SETTLE_MS = 500L

/** Coming back takes well under this; after it the buttons above the list get the focus. */
private const val PLACE_WAIT_MS = 2_000L

@Composable
private fun <T> heldUnder(covered: Boolean, value: T): T = remember { Held(value) }.next(value, covered)

/** Still in place, but neither painted nor read out. */
private fun Modifier.underCover(): Modifier = this.drawWithContent { }.clearAndSetSemantics { }

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RightStreamSection(
    isLoading: Boolean,
    resumeText: String?,
    error: String?,
    streams: List<Stream>,
    listView: StreamListView = StreamListView(),
    /** Under the cover: nothing here may keep moving. */
    still: Boolean = false,
    onOpenSort: () -> Unit = {},
    onOpenFilter: () -> Unit = {},
    onShowMore: (com.nuvio.tv.core.streamrules.Tier) -> Unit = {},
    onStreamLongPress: ((com.nuvio.tv.core.streamrules.RankedStream) -> Unit)? = null,
    partyFingerprint: com.nuvio.tv.core.party.PartyFingerprint? = null,
    availableAddons: List<String>,
    sourceChips: List<SourceChipItem>,
    selectedAddonFilter: String?,
    showFileSizeBadges: Boolean,
    showAddonLogo: Boolean,
    tidyCards: Boolean = false,
    ownText: (Stream) -> Boolean = { false },
    onHighlighted: (HighlightedSource?) -> Unit = {},
    badgePlacement: StreamBadgePlacement,
    hasBadgeRules: Boolean = false,
    onAddonFilterSelected: (String?) -> Unit,
    onRefresh: () -> Unit,
    onStreamSelected: (Stream) -> Unit,
    onPlayBestSelected: (Stream) -> Unit,
    // Fired when a row has held focus past the settle debounce.
    onStreamFocused: (Stream) -> Unit = {},
    focusedStreamIndex: Int,
    leftOnPlayBest: Boolean,
    shouldRestoreFocusedStream: Boolean,
    // Back on the page from the player: the row the viewer left takes the focus.
    returning: Boolean,
    onRestoreFocusedStreamHandled: () -> Unit,
    onRetry: () -> Unit,
    onExpandStreams: () -> Unit = {},
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    runtimeMinutes: Int? = null,
    pluginFooter: (@Composable () -> Unit)? = null
) {
    val isRtl = isRtlLayout()
    var enter by remember { mutableStateOf(returning) }
    var openedAt by remember { mutableStateOf(android.os.SystemClock.uptimeMillis()) }
    var cameBack by remember { mutableStateOf(returning) }
    val listToReturnTo = !isLoading && error == null && streams.isNotEmpty()
    // Opened again after the player: nothing here takes the focus before the row the viewer left does.
    val placeAwaited = remember { mutableStateOf(returning && listToReturnTo) }
    val scope = rememberCoroutineScope()
    var focusJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val orderedAddonNames = remember(availableAddons, sourceChips) {
        buildList {
            addAll(availableAddons)
            sourceChips.forEach { if (it.name !in this) add(it.name) }
        }
    }
    val refreshFocusRequester = remember { FocusRequester() }
    val allFocusRequester = remember { FocusRequester() }
    val addonFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val chipFocusRequesters = remember(orderedAddonNames) {
        // Remove stale entries for addons that no longer exist
        addonFocusRequesters.keys.retainAll(orderedAddonNames.toSet())
        buildList {
            add(refreshFocusRequester)
            add(allFocusRequester)
            orderedAddonNames.forEach { addon ->
                add(addonFocusRequesters.getOrPut(addon) { FocusRequester() })
            }
        }
    }
    val chipListState = rememberLazyListState()
    val filterFocusRequester = remember { FocusRequester() }
    val listButtons = if (isLoading || listView.plain || (streams.isEmpty() && listView.filterCount == 0)) emptyList() else listOf(
        com.nuvio.tv.ui.screens.player.TabRowButton(sortTitle(listView.sort), listView.sortChanged, Icons.Default.SwapVert, onOpenSort),
        com.nuvio.tv.ui.screens.player.TabRowButton(
            if (listView.filterCount > 0) stringResource(R.string.stream_list_filter_on, listView.filterCount)
            else stringResource(R.string.stream_list_filter),
            listView.filterCount > 0,
            Icons.Default.FilterList,
            onOpenFilter,
            filterFocusRequester
        )
    )
    LaunchedEffect(Unit) {
        // Back on a page whose filter leaves no source to go to: the way out is the Filter button.
        if (streams.isNotEmpty() || listView.filterCount == 0) return@LaunchedEffect
        withFrameNanos { }
        chipListState.scrollToItem(FILTER_ITEM)
        withFrameNanos { }
        runCatching { filterFocusRequester.requestFocus() }
    }
    fun onAddonFilterSelectedGuarded(addon: String?) {
        val targetRequester = if (addon == null) {
            chipFocusRequesters.getOrNull(1)
        } else {
            addonFocusRequesters[addon]
        }
        focusJob?.cancel()
        // Focus the chip before the results change: once the focused card is gone,
        // Compose would otherwise park focus on another chip first.
        focusJob = scope.coroutineLaunch(start = CoroutineStart.UNDISPATCHED) {
            chipListState.focusChip(chipFocusRequesters.indexOf(targetRequester), chipFocusRequesters, listButtons.size)
        }
        onAddonFilterSelected(addon)
    }

    LaunchedEffect(Unit) {
        enter = true
    }
    LaunchedEffect(returning) {
        if (returning) cameBack = true
    }
    fun requestChipFocus(index: Int) {
        if (index !in chipFocusRequesters.indices) return
        focusJob?.cancel()
        focusJob = scope.coroutineLaunch {
            withFrameNanos { }
            chipListState.focusChip(index, chipFocusRequesters, listButtons.size)
        }
    }
    fun placeNotFound() {
        placeAwaited.value = false
        requestChipFocus(1)
    }
    LaunchedEffect(listToReturnTo) {
        if (!placeAwaited.value) return@LaunchedEffect
        if (listToReturnTo) coroutineDelay(PLACE_WAIT_MS)
        if (placeAwaited.value) placeNotFound()
    }

    Column(
        modifier = modifier
            .focusProperties { onEnter = { if (placeAwaited.value) cancelFocusChange() } }
            .focusGroup()
            .padding(top = NuvioTheme.spacing.xxxl, end = NuvioTheme.spacing.xxxl, bottom = NuvioTheme.spacing.xxxl)
    ) {
        resumeText?.let { text ->
            StreamResumePill(text = text, modifier = Modifier.padding(bottom = NuvioTheme.spacing.sm))
        }
        val chipRowHeight = NuvioTheme.spacing.huge

        // Addon filter chips
        Box(modifier = Modifier.height(chipRowHeight)) {
            androidx.compose.animation.AnimatedVisibility(
                visible = sourceChips.isNotEmpty() || (!isLoading && availableAddons.isNotEmpty()),
                enter = fadeIn(animationSpec = tween(300)),
                exit = fadeOut(animationSpec = tween(300))
            ) {
                AddonFilterChips(
                    addons = availableAddons,
                    sourceChips = sourceChips,
                    selectedAddon = selectedAddonFilter,
                    isStillFetching = !still && sourceChips.any { it.status == SourceChipStatus.LOADING },
                    onRefresh = {
                        cameBack = false
                        openedAt = android.os.SystemClock.uptimeMillis()
                        onRefresh()
                    },
                    onAddonSelected = { onAddonFilterSelected(it) },
                    externalFocusRequesters = chipFocusRequesters,
                    externalOrderedNames = orderedAddonNames,
                    chipListState = chipListState,
                    debugTag = "StreamScreen",
                    buttons = listButtons
                )
            }
        }

        Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))

        androidx.compose.animation.AnimatedVisibility(
            visible = enter,
            enter = fadeIn(animationSpec = tween(260)) +
                slideInHorizontally(
                    animationSpec = tween(260),
                    initialOffsetX = { fullWidth -> (fullWidth * 0.06f).toInt().towardEnd(isRtl) }
                ),
            exit = fadeOut(animationSpec = tween(120))
        ) {
            // Content area
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(NuvioTheme.radii.xl))
                    .then(if (LocalV2Appearance.current != null) Modifier.nuvioGlass(GlassRole.PANEL, shape = RoundedCornerShape(NuvioTheme.radii.xl), stoneCard = true)
                    else if (arcLook() != ArcLook.STANDARD) Modifier.arcSurface(SurfaceKind.PANEL, RoundedCornerShape(NuvioTheme.radii.xl), NuvioTheme.colors.BackgroundCard)
                    else Modifier
                    .then(
                        if (hazeState != null) {
                            Modifier.hazeEffect(state = hazeState) {
                                blurRadius = NuvioTheme.effects.blurPanel
                                noiseFactor = 0.04f
                                inputScale = HazeInputScale.Fixed(0.66f)
                            }
                        } else {
                            Modifier
                        }
                    )
                    .background(
                        arcSurfaceColor(
                            if (hazeState != null) {
                                Color(0xFF1C1C1E).copy(alpha = 0.65f)
                            } else {
                                NuvioTheme.colors.BackgroundCard.copy(alpha = 0.5f)
                            }
                        )
                    )                    ),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isLoading -> {
                        LoadingState(showAddonLogo = showAddonLogo, tidyCards = tidyCards)
                    }
                    error != null -> {
                        ErrorState(
                            message = error,
                            onRetry = onRetry
                        )
                    }
                    streams.isEmpty() && listView.hiddenByStyle.isEmpty() && listView.hiddenForTv.isEmpty() -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            EmptyState(filtered = listView.filterCount > 0)
                            if (pluginFooter != null) {
                                Box(modifier = Modifier.widthIn(max = 640.dp).padding(horizontal = NuvioTheme.spacing.lg)) {
                                    pluginFooter()
                                }
                            }
                        }
                    }
                    else -> {
                        StreamsList(
                            streams = streams,
                            listView = listView,
                            onShowMore = onShowMore,
                            onStreamLongPress = onStreamLongPress,
                            partyFingerprint = partyFingerprint,
                            onStreamSelected = onStreamSelected,
                            onPlayBestSelected = onPlayBestSelected,
                            onStreamFocused = onStreamFocused,
                            focusedStreamIndex = focusedStreamIndex,
                            leftOnPlayBest = leftOnPlayBest,
                            placeAwaited = placeAwaited,
                            onPlaceNotFound = { placeNotFound() },
                            shouldRestoreFocusedStream = shouldRestoreFocusedStream,
                            onRestoreFocusedStreamHandled = onRestoreFocusedStreamHandled,
                            openedAt = openedAt,
                            mayTakeFocus = { !returning && !cameBack && com.nuvio.tv.ui.v2.components.FocusArrival.pressedAt <= openedAt },
                            availableAddons = availableAddons,
                            selectedAddonFilter = selectedAddonFilter,
                            showFileSizeBadges = showFileSizeBadges,
                            showAddonLogo = showAddonLogo,
                            tidyCards = tidyCards,
                            ownText = ownText,
                            onHighlighted = onHighlighted,
                            badgePlacement = badgePlacement,
                            hasBadgeRules = hasBadgeRules,
                            onAddonFilterSelected = { onAddonFilterSelectedGuarded(it) },
                            orderedAddonNames = orderedAddonNames,
                            onRequestChipFocus = { requestChipFocus(it) },
                            onExpandStreams = onExpandStreams,
                            runtimeMinutes = runtimeMinutes,
                            footer = pluginFooter
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamResumePill(text: String, modifier: Modifier = Modifier) {
    if (LocalV2Appearance.current != null) {
        val shape = remember { RoundedCornerShape(12.dp) }
        Box(
            modifier = modifier
                .nuvioGlass(GlassRole.CONTROL, shape = shape)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text = text, style = MaterialTheme.typography.labelLarge, color = NuvioTheme.colors.TextPrimary)
        }
        return
    }
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(shape)
            .arcSurface(SurfaceKind.PLAIN, shape, NuvioTheme.colors.BackgroundCard)
            .border(NuvioTheme.spacing.hairline, arcControlLine(NuvioTheme.colors.Border), shape)
            .padding(horizontal = NuvioTheme.spacing.lg),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = NuvioTheme.colors.TextPrimary
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LoadingState(showAddonLogo: Boolean = true, tidyCards: Boolean = false) {
    StreamsSkeletonList(showAddonLogo = showAddonLogo, textHeight = if (tidyCards) sourceCardTextHeight() else null)
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ErrorState(
    message: String,
    onRetry: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.padding(NuvioTheme.spacing.xxl)
    ) {
        Icon(
            imageVector = Icons.Default.Warning,
            contentDescription = null,
            modifier = Modifier.size(NuvioTheme.spacing.xxxl),
            tint = NuvioTheme.colors.Error
        )

        Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))

        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.extendedColors.textSecondary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))

        if (LocalV2Appearance.current != null) {
            com.nuvio.tv.ui.v2.components.NuvioFilterPill(onClick = onRetry) {
                Text(stringResource(R.string.stream_retry), color = if (com.nuvio.tv.ui.v2.components.LocalFilterPillOnPill.current) com.nuvio.tv.ui.v2.appearance.PureBlackLook.PillText else NuvioTheme.colors.TextPrimary)
            }
        } else {
        var isFocused by remember { mutableStateOf(false) }
        ArcOwnCard(
            onClick = onRetry,
            modifier = Modifier.onFocusChanged { isFocused = it.isFocused },
            rest = NuvioTheme.colors.BackgroundCard,
            focusedRest = NuvioTheme.colors.Secondary,
            border = CardDefaults.border(
                focusedBorder = Border(
                    border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                    shape = RoundedCornerShape(NuvioTheme.radii.sm)
                )
            ),
            shape = RoundedCornerShape(NuvioTheme.radii.sm),
            scale = 1.02f
        ) { focusedInk ->
            Text(
                text = stringResource(R.string.stream_retry),
                style = MaterialTheme.typography.labelLarge,
                color = focusedInk ?: (if (isFocused) NuvioTheme.colors.OnSecondary else NuvioTheme.colors.TextPrimary),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
            )
        }
        }
    }
}

/** Refresh, Sort, Filter: its place in the row above the list. */
private const val FILTER_ITEM = 2

@Composable
private fun EmptyState(filtered: Boolean = false) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.padding(NuvioTheme.spacing.xxl)
    ) {
        Text(
            text = stringResource(if (filtered) R.string.stream_filter_nothing else R.string.stream_no_streams),
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.extendedColors.textSecondary,
            textAlign = TextAlign.Center
        )

        if (filtered) return@Column
        Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))

        Text(
            text = stringResource(R.string.stream_no_streams_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = NuvioTheme.extendedColors.textSecondary,
            textAlign = TextAlign.Center
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun StreamsList(
    streams: List<Stream>,
    listView: StreamListView = StreamListView(),
    onShowMore: (com.nuvio.tv.core.streamrules.Tier) -> Unit = {},
    onStreamLongPress: ((com.nuvio.tv.core.streamrules.RankedStream) -> Unit)? = null,
    partyFingerprint: com.nuvio.tv.core.party.PartyFingerprint? = null,
    onStreamSelected: (Stream) -> Unit,
    onPlayBestSelected: (Stream) -> Unit = onStreamSelected,
    onStreamFocused: (Stream) -> Unit = {},
    focusedStreamIndex: Int = 0,
    leftOnPlayBest: Boolean = false,
    /** True from coming back from the player until the row left there takes the focus. */
    placeAwaited: MutableState<Boolean> = remember { mutableStateOf(false) },
    onPlaceNotFound: () -> Unit = {},
    shouldRestoreFocusedStream: Boolean = false,
    onRestoreFocusedStreamHandled: () -> Unit = {},
    openedAt: Long = 0L,
    mayTakeFocus: () -> Boolean = { false },
    availableAddons: List<String> = emptyList(),
    selectedAddonFilter: String? = null,
    showFileSizeBadges: Boolean = true,
    showAddonLogo: Boolean = true,
    tidyCards: Boolean = false,
    /** Sources whose card keeps the text its viewer set up; nothing is repeated beside the list for them. */
    ownText: (Stream) -> Boolean = { false },
    onHighlighted: (HighlightedSource?) -> Unit = {},
    badgePlacement: StreamBadgePlacement = StreamBadgePlacement.BOTTOM,
    hasBadgeRules: Boolean = false,
    onAddonFilterSelected: (String?) -> Unit = {},
    orderedAddonNames: List<String> = emptyList(),
    onRequestChipFocus: (Int) -> Unit = {},
    onExpandStreams: () -> Unit = {},
    runtimeMinutes: Int? = null,
    footer: (@Composable () -> Unit)? = null
) {
    val isRtl = isRtlLayout()
    val formatRulesContext = LocalContext.current
    val formatRules by remember { com.nuvio.tv.core.formatcheck.FormatCheckStore.rules(formatRulesContext) }
        .collectAsState(initial = emptyMap())
    val lastKeyRepeatDispatchRef = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    val restoreFocusRequester = remember { FocusRequester() }
    val streamListState = rememberLazyListState()
    val streamKeys = remember(streams) {
        val seen = mutableMapOf<String, Int>()
        streams.map { stream ->
            val base = stream.stableKey(0)
            val occurrence = seen.getOrDefault(base, 0)
            seen[base] = occurrence + 1
            stream.stableKey(occurrence)
        }
    }
    val warnedStreamKeys = remember(streamKeys, formatRules) {
        if (formatRules.isEmpty()) emptySet() else streams.indices.filter {
            com.nuvio.tv.core.formatcheck.FormatCheckStreamRules.actionFor(streams[it], formatRules) ==
                com.nuvio.tv.core.formatcheck.StreamAction.WARN
        }.mapTo(HashSet()) { streamKeys[it] }
    }
    val smallBox = remember { LargeFileNote.isSmallBox(formatRulesContext) }
    val largeFileKinds = remember(streamKeys, runtimeMinutes, smallBox) {
        if (!smallBox) emptyMap() else streams.indices.mapNotNull { index ->
            LargeFileNote.kindFor(streams[index], runtimeMinutes)?.let { streamKeys[index] to it }
        }.toMap()
    }
    val firstStreamKey = streamKeys.firstOrNull()
    val streamFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    remember(streamKeys) {
        val validKeys = streamKeys.toHashSet()
        streamFocusRequesters.keys.retainAll(validKeys)
    }
    val playBest = listView.playBest
    val playBestFocus = remember { FocusRequester() }
    val rowFocus = remember { RowFocus() }
    val listChange = remember(openedAt, firstStreamKey, playBest != null, selectedAddonFilter) {
        rowFocus.onListChange(firstStreamKey, selectedAddonFilter, com.nuvio.tv.ui.v2.components.FocusArrival.pressedAt, android.os.SystemClock.uptimeMillis())
    }
    var expandedHidden by remember { mutableStateOf(emptySet<Boolean>()) }
    var focusAfterMore by remember { mutableStateOf<Stream?>(null) }
    var moreOpenedAt by remember { mutableStateOf(0L) }
    var listHasFocus by remember { mutableStateOf(false) }
    val listRes = LocalContext.current.resources

    var focusedStreamKey by remember { mutableStateOf<String?>(null) }
    val badgeRow = tidyCards && (hasBadgeRules || remember(streams) { streams.any { it.badges.isNotEmpty() } })

    fun highlighted(index: Int): HighlightedSource? = streams.getOrNull(index)?.let {
        HighlightedSource(it, listView.rows.getOrNull(index), streamKeys[index] in warnedStreamKeys, largeFileKinds[streamKeys[index]])
    }
    fun best(best: PlayBest): HighlightedSource {
        val key = best.stream.stableKey(0)
        return playBestSource(best, highlighted(streamKeys.indexOf(key)))
    }
    if (tidyCards) {
        // The same source again after a new ranking or a badge: its row may have more to say now.
        LaunchedEffect(streams, listView, warnedStreamKeys, largeFileKinds, ownText) {
            val key = focusedStreamKey
            val returnTo = if (placeAwaited.value) returnRow(leftOnPlayBest, playBest != null, focusedStreamIndex, streams.size) else null
            when {
                returnTo != null -> onHighlighted(if (returnTo.playBest && playBest != null) best(playBest) else highlighted(returnTo.index))
                rowFocus.row == PLAY_BEST_ROW && playBest != null -> onHighlighted(best(playBest))
                key != null && (listHasFocus || key in streamKeys) -> onHighlighted(highlighted(streamKeys.indexOf(key)))
                // The highlight is on the buttons above, and the filter took the source shown so far.
                !listHasFocus && !shouldRestoreFocusedStream -> onHighlighted(playBest?.let(::best))
            }
        }
        DisposableEffect(Unit) { onDispose { onHighlighted(null) } }
    }
    val prevStreamKeysRef = remember { mutableStateOf(streamKeys) }

    LaunchedEffect(streamKeys) {
        val prevKeys = prevStreamKeysRef.value
        prevStreamKeysRef.value = streamKeys
        val key = focusedStreamKey
        if (key != null && prevKeys !== streamKeys) {
            val oldIndex = prevKeys.indexOf(key)
            val newIndex = streamKeys.indexOf(key)
            if (oldIndex >= 0 && newIndex >= 0 && oldIndex != newIndex && oldIndex > 0) {
                val shift = newIndex - oldIndex
                val correctedFirst = (streamListState.firstVisibleItemIndex + shift)
                    .coerceIn(0, (streamKeys.size - 1).coerceAtLeast(0))
                try {
                    streamListState.scrollToItem(correctedFirst, streamListState.firstVisibleItemScrollOffset)
                } catch (_: Exception) { }
                withFrameNanos { }
                runCatching { streamFocusRequesters[key]?.requestFocus() }
            }
        }
    }

    // The first link a "Show more" row opened takes focus from the row, which is gone.
    LaunchedEffect(streamKeys) {
        val target = focusAfterMore ?: return@LaunchedEffect
        val index = openedLinkIndex(streams, target)
        if (index < 0) return@LaunchedEffect
        focusAfterMore = null
        val key = streamKeys[index]
        // It sorts in further up, usually off screen, where nothing can take the focus yet.
        streamListState.scrollToItem(index)
        repeat(30) {
            withFrameNanos { }
            if (focusedStreamKey == key || com.nuvio.tv.ui.v2.components.FocusArrival.pressedAt > moreOpenedAt) return@LaunchedEffect
            runCatching { streamFocusRequesters.getValue(key).requestFocus() }
        }
    }

    // Reset scroll position to the top when the addon filter changes (#2538).
    LaunchedEffect(selectedAddonFilter) {
        if (!placeAwaited.value) streamListState.scrollToItem(0)
    }

    // Links that sort in above the first one push the list down while nobody is on it; bring the top back.
    LaunchedEffect(firstStreamKey) {
        if (!listHasFocus && !shouldRestoreFocusedStream && !placeAwaited.value) streamListState.scrollToItem(0)
    }

    val currentMayTakeFocus by rememberUpdatedState(mayTakeFocus)
    LaunchedEffect(openedAt, firstStreamKey, playBest != null, selectedAddonFilter) {
        val opening = currentMayTakeFocus()
        if (!opening && listChange.held == null) return@LaunchedEffect
        if (opening) streamListState.scrollToItem(0)
        var scrolled = opening
        var settled = 0
        repeat(30) {
            withFrameNanos { }
            val held = listChange.held.takeIf { com.nuvio.tv.ui.v2.components.FocusArrival.pressedAt <= listChange.at }
            val next = rowToFocus(currentMayTakeFocus(), held, streamKeys, playBest != null, rowFocus.row.takeIf { listHasFocus })
            if (next == null) {
                if (++settled == 2) return@LaunchedEffect
                return@repeat
            }
            if (!scrolled) {
                scrolled = true
                streamListState.scrollToItem(streamKeys.indexOf(next).coerceAtLeast(0))
            }
            runCatching { (if (next == PLAY_BEST_ROW) playBestFocus else streamFocusRequesters.getValue(next)).requestFocus() }
        }
    }

    LaunchedEffect(shouldRestoreFocusedStream, focusedStreamIndex, streams.size) {
        if (!shouldRestoreFocusedStream) return@LaunchedEffect
        val target = returnRow(leftOnPlayBest, playBest != null, focusedStreamIndex, streams.size)
        if (target == null) {
            onRestoreFocusedStreamHandled()
            return@LaunchedEffect
        }
        val awaited = placeAwaited.value
        repeat(2) { withFrameNanos { } }
        // The list comes back where it was; it only moves if the row is out of sight.
        if (streamListState.layoutInfo.visibleItemsInfo.none { it.index == target.index }) {
            streamListState.scrollToItem(target.index)
            withFrameNanos { }
        }
        placeAwaited.value = false
        val taken = runCatching { (if (target.playBest) playBestFocus else restoreFocusRequester).requestFocus() }.getOrDefault(false)
        if (awaited && !taken) onPlaceNotFound()
        onRestoreFocusedStreamHandled()
    }

    // Load more streams when scrolling near the bottom of the current page.
    val currentOnExpandStreams by rememberUpdatedState(onExpandStreams)
    LaunchedEffect(streamListState, streams.size) {
        snapshotFlow {
            streamListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        }.collect { lastVisibleIndex ->
            if (lastVisibleIndex >= streams.size - 20) {
                currentOnExpandStreams()
            }
        }
    }

    LazyColumn(
        state = streamListState,
        modifier = Modifier
            .fillMaxSize()
            .padding(NuvioTheme.spacing.lg)
            .onFocusChanged { listHasFocus = it.hasFocus }
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onKeyEvent false

                // Throttle rapid key repeats (long-press)
                if (event.nativeKeyEvent.repeatCount > 0) {
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastKeyRepeatDispatchRef.get() < 112L) return@onKeyEvent true
                    lastKeyRepeatDispatchRef.set(now)
                }
                if (orderedAddonNames.isEmpty()) return@onKeyEvent false
                val allOptions = listOf<String?>(null) + orderedAddonNames
                val currentIdx = allOptions.indexOf(selectedAddonFilter)
                when (event.key) {
                    Key.DirectionLeft -> {
                        if (isRtl) {
                            if (currentIdx < allOptions.lastIndex) { onAddonFilterSelected(allOptions[currentIdx + 1]); true } else true
                        } else {
                            if (currentIdx > 0) { onAddonFilterSelected(allOptions[currentIdx - 1]); true }
                            else { true }
                        }
                    }
                    Key.DirectionRight -> {
                        if (isRtl) {
                            if (currentIdx > 0) { onAddonFilterSelected(allOptions[currentIdx - 1]); true }
                            else { true }
                        } else {
                            if (currentIdx < allOptions.lastIndex) { onAddonFilterSelected(allOptions[currentIdx + 1]); true } else true
                        }
                    }
                    else -> false
                }
            },
        verticalArrangement = Arrangement.spacedBy(if (tidyCards) NuvioTheme.spacing.xs else NuvioTheme.spacing.md),
        contentPadding = PaddingValues(start = NuvioTheme.spacing.sm, end = NuvioTheme.spacing.sm, top = NuvioTheme.spacing.sm, bottom = NuvioTheme.spacing.xxl)
    ) {
        itemsIndexed(streams, key = { index, _ ->
            streamKeys[index]
        }) { index, stream ->
            val info = listView.rows.getOrNull(index)
            Column(modifier = Modifier.padding(vertical = NuvioTheme.spacing.xs)) {
                if (index == 0 && playBest != null) {
                    PlayBestRow(
                        best = playBest,
                        showSize = showFileSizeBadges,
                        nameAddon = tidyCards,
                        onClick = { onPlayBestSelected(playBest.stream) },
                        focusRequester = playBestFocus,
                        onFocusChanged = {
                            rowFocus.onFocus(PLAY_BEST_ROW, it)
                            if (it) {
                                focusedStreamKey = null
                                if (tidyCards) onHighlighted(best(playBest))
                            }
                        },
                        onUpKey = {
                            rowFocus.row = null
                            val idx = if (selectedAddonFilter == null) 1 else orderedAddonNames.indexOf(selectedAddonFilter) + 2
                            onRequestChipFocus(idx)
                        },
                        modifier = Modifier.padding(bottom = NuvioTheme.spacing.sm)
                    )
                }
                val heading = headingAt(listView, index)
                if (heading != null) {
                    StreamTierHeading(
                        title = headingTitle(listView, index, heading),
                        end = headingEnd(listView, index),
                        modifier = Modifier.padding(bottom = NuvioTheme.spacing.sm)
                    )
                }
                StreamCard(
                    stream = stream,
                    info = info,
                    onLongPress = info?.item?.let { item -> onStreamLongPress?.let { handler -> { handler(item.copy(stream = stream)) } } },
                    partyLabel = partyFingerprint?.let { partyMatchLabel(it, stream) },
                    showFileSizeBadges = showFileSizeBadges,
                    showAddonLogo = showAddonLogo,
                    badgePlacement = badgePlacement,
                    reserveBadgeSpace = hasBadgeRules && stream.badges.isEmpty(),
                    tidy = tidyCards && !ownText(stream),
                    besideTidy = tidyCards,
                    badgeRow = badgeRow,
                    speedInHeading = info?.tier == com.nuvio.tv.core.streamrules.Tier.MAY_BUFFER && info.section == null && listView.ranked && !listView.flat,
                    formatCheckWarning = streamKeys[index] in warnedStreamKeys,
                    largeFile = largeFileKinds[streamKeys[index]],
                    onClick = { onStreamSelected(stream) },
                    onFocusSettled = { onStreamFocused(stream) },
                    focusRequester = when {
                        shouldRestoreFocusedStream && index == focusedStreamIndex.coerceIn(0, (streams.lastIndex).coerceAtLeast(0)) -> restoreFocusRequester
                        else -> streamFocusRequesters.getOrPut(streamKeys[index]) { FocusRequester() }
                    },
                    onFocusChanged = { focused ->
                        if (focused) {
                            focusedStreamKey = streamKeys.getOrNull(index)
                            if (tidyCards) onHighlighted(highlighted(index))
                        }
                        streamKeys.getOrNull(index)?.let { rowFocus.onFocus(it, focused) }
                    },
                    onUpKey = if (index == 0 && playBest == null) {{
                        rowFocus.row = null
                        val idx = if (selectedAddonFilter == null) 1
                                  else orderedAddonNames.indexOf(selectedAddonFilter) + 2
                        onRequestChipFocus(idx)
                    }} else null
                )
                val more = info?.takeIf { it.section == null }?.let { listView.more[it.tier] }
                if (more != null && info != null && listView.rows.getOrNull(index + 1)?.tier != info.tier) {
                    val pairs = remember(more, listRes) { morePairsText(listRes, more) }
                    HiddenStreamsRow(
                        title = pluralStringResource(R.plurals.stream_list_show_more, more.count, more.count),
                        reasons = pairs,
                        expanded = false,
                        toggleLabel = false,
                        onClick = {
                            focusAfterMore = more.first
                            moreOpenedAt = android.os.SystemClock.uptimeMillis()
                            focusedStreamKey = null
                            onShowMore(info.tier)
                        },
                        modifier = Modifier.padding(top = NuvioTheme.spacing.md)
                    )
                }
            }
        }
        if (streams.isEmpty() && listView.filterCount > 0) {
            item(key = "filter_nothing") {
                Text(
                    text = stringResource(R.string.stream_filter_nothing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.extendedColors.textSecondary,
                    modifier = Modifier.padding(vertical = NuvioTheme.spacing.sm)
                )
            }
        }
        val folds = listOf(
            true to (listView.hiddenByStyle to listView.hiddenByStyleRows),
            false to (listView.hiddenForTv to listView.hiddenForTvRows)
        ).filter { it.second.first.isNotEmpty() && streams.size >= streamListFullSize(listView) }
        for ((byStyle, hidden) in folds) {
            val (hiddenStreams, hiddenRows) = hidden
            item(key = "hidden_$byStyle") {
                val title = if (byStyle) {
                    if (listView.style != com.nuvio.tv.core.streamrules.ViewingStyle.CUSTOM) com.nuvio.tv.ui.streamchoice.ReasonText.tier(listRes, com.nuvio.tv.core.streamrules.Tier.HIDDEN_BY_STYLE, hiddenStreams.size)
                    else stringResource(R.string.stream_list_hidden_rules, hiddenStreams.size)
                } else com.nuvio.tv.ui.streamchoice.ReasonText.tier(listRes, com.nuvio.tv.core.streamrules.Tier.HIDDEN_FOR_TV, hiddenStreams.size)
                val why = remember(hiddenRows, listRes) { hiddenSummary(listRes, hiddenRows) }
                Box(modifier = Modifier.padding(vertical = NuvioTheme.spacing.xs)) {
                    HiddenStreamsRow(
                        title = title,
                        reasons = why,
                        expanded = byStyle in expandedHidden,
                        onClick = { expandedHidden = if (byStyle in expandedHidden) expandedHidden - byStyle else expandedHidden + byStyle }
                    )
                }
            }
            if (byStyle in expandedHidden) {
                itemsIndexed(hiddenStreams, key = { i, s -> "hidden_${byStyle}_${s.stableKey(i)}" }) { i, stream ->
                    Box(modifier = Modifier.padding(vertical = NuvioTheme.spacing.xs)) {
                        StreamCard(
                            stream = stream,
                            info = hiddenRows.getOrNull(i),
                            showFileSizeBadges = showFileSizeBadges,
                            showAddonLogo = showAddonLogo,
                            badgePlacement = badgePlacement,
                            tidy = tidyCards && !ownText(stream),
                            besideTidy = tidyCards,
                            badgeRow = badgeRow,
                            onClick = { onStreamSelected(stream) },
                            onFocusChanged = { focused ->
                                if (focused && tidyCards) {
                                    focusedStreamKey = null
                                    rowFocus.row = null
                                    onHighlighted(HighlightedSource(stream, hiddenRows.getOrNull(i)))
                                }
                            }
                        )
                    }
                }
            }
        }
        if (footer != null) {
            item(key = "plugin_search_summary") {
                Box(modifier = Modifier.padding(vertical = NuvioTheme.spacing.xs)) { footer() }
            }
        }
    }
}

@Composable
private fun StreamCard(
    stream: Stream,
    info: StreamRowInfo? = null,
    onLongPress: (() -> Unit)? = null,
    partyLabel: String? = null,
    showFileSizeBadges: Boolean,
    showAddonLogo: Boolean,
    badgePlacement: StreamBadgePlacement,
    reserveBadgeSpace: Boolean = false,
    formatCheckWarning: Boolean = false,
    largeFile: LargeFileKind? = null,
    tidy: Boolean = false,
    /** Tidy cards are on, so what isn't on this card is said on the left. */
    besideTidy: Boolean = false,
    /** Tidy cards: every card of the list keeps the room of a badge row once one of them has badges. */
    badgeRow: Boolean = false,
    speedInHeading: Boolean = false,
    onClick: () -> Unit,
    onFocusSettled: () -> Unit = {},
    focusRequester: FocusRequester? = null,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    onUpKey: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val unknownStreamLabel = stringResource(R.string.stream_unknown)
    val streamName = remember(stream, unknownStreamLabel) { stream.getDisplayNameOrNull() ?: unknownStreamLabel }
    val streamDescription = remember(stream) { stream.getDisplayDescription() }
    val decimalFileSize = remember(stream, showFileSizeBadges) {
        showFileSizeBadges && stream.behaviorHints?.videoSize?.let {
            com.nuvio.tv.core.debrid.StreamTextSizeParser.writesDecimalSize(stream, it)
        } == true
    }
    val hasBadges = stream.badges.isNotEmpty() || (showFileSizeBadges && stream.behaviorHints?.videoSize != null) || reserveBadgeSpace
    val cardShape = RoundedCornerShape(NuvioTheme.radii.md)

    var isFocused by remember { mutableStateOf(false) }

    // When this row holds focus past the settle debounce, warm its
    // connection. The effect is keyed on isFocused, so moving focus away
    // cancels the pending delay before it fires -- arrowing through the list
    // warms nothing; settling on a row for 500 ms warms it. The warm itself
    // (and its direct-only scoping) is decided by the screen-level handler.
    LaunchedEffect(isFocused) {
        if (isFocused) {
            kotlinx.coroutines.delay(FOCUS_WARM_SETTLE_MS)
            onFocusSettled()
        }
    }

    // Track whether badges transitioned from empty to non-empty while this
    // card was composed. If they did, we animate. If the card enters
    // composition with badges already present (tab switch), no animation.
    val hadBadgesOnFirstComposition = remember { stream.badges.isNotEmpty() }
    val shouldAnimateBadges = stream.badges.isNotEmpty() && !hadBadgesOnFirstComposition
    // Pre-upscale: decode at 2× target pixels so the hardware compositor
    // has enough pixel data for smooth edges inside Card RenderNodes.
    val logoDecodeSize = remember(density) {
        with(density) { NuvioTheme.spacing.xxl.roundToPx() } * 2
    }
    val addonLogoModel = remember(context, stream.addonLogo, logoDecodeSize) {
        stream.addonLogo?.let { logo ->
            ImageRequest.Builder(context)
                .data(logo)
                .size(width = logoDecodeSize, height = logoDecodeSize)
                .transformations(RoundedKeepSizeTransformation(logoDecodeSize / 8f))
                .memoryCacheKey("${logo}_${logoDecodeSize}x${logoDecodeSize}_r")
                .crossfade(false)
                .build()
        }
    }

    StreamResultSurface(
        onClick = onClick,
        focused = isFocused,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .streamLongPress(onLongPress)
            .onFocusChanged {
                isFocused = it.isFocused
                onFocusChanged?.invoke(it.isFocused)
            }
            .then(if (onUpKey != null) Modifier.onKeyEvent { event ->
                if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN && event.key == Key.DirectionUp) {
                    onUpKey(); true
                } else false
            } else Modifier)
    ) {
        if (tidy) SourceCardBody(
            stream = stream,
            info = info,
            focused = isFocused,
            partyLabel = partyLabel,
            showSize = showFileSizeBadges,
            showAddon = showAddonLogo,
            addonLogo = addonLogoModel,
            badgePlacement = badgePlacement,
            badgeRow = badgeRow,
            animateBadges = shouldAnimateBadges,
            formatWarning = formatCheckWarning,
            largeFile = largeFile,
            speedInHeading = speedInHeading
        ) else if (besideTidy) OwnSourceCardBody(
            stream = stream,
            info = info,
            focused = isFocused,
            partyLabel = partyLabel,
            showSize = showFileSizeBadges,
            showAddon = showAddonLogo,
            addonLogo = addonLogoModel,
            badgePlacement = badgePlacement,
            badgeRow = badgeRow,
            animateBadges = shouldAnimateBadges,
            formatWarning = formatCheckWarning,
            largeFile = largeFile
        ) else Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(NuvioTheme.spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
            ) {
                if (partyLabel != null) {
                    Text(
                        text = partyLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = NuvioTheme.extendedColors.textSecondary
                    )
                }
                if (hasBadges && badgePlacement == StreamBadgePlacement.TOP) {
                    if (stream.badges.isNotEmpty() || (showFileSizeBadges && stream.behaviorHints?.videoSize != null)) {
                        StreamBadgeChips(
                            badges = stream.badges,
                            fileSizeBytes = stream.behaviorHints?.videoSize,
                            showFileSizeBadge = showFileSizeBadges,
                            decimalFileSize = decimalFileSize,
                            animate = shouldAnimateBadges,
                            focused = isFocused
                        )
                    } else {
                        Spacer(modifier = Modifier.height(20.dp))
                    }
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
                }

                Text(
                    text = streamName,
                    modifier = Modifier.align(streamName.contentTextDirection().toAbsoluteAlignment()),
                    style = MaterialTheme.typography.titleMedium.copy(
                        textDirection = streamName.contentTextDirection()
                    ),
                    color = NuvioTheme.colors.TextPrimary
                )

                stream.pluginSourceName?.takeIf { it.isNotBlank() && it != stream.addonName }?.let { sourceName ->
                    Text(
                        text = sourceName,
                        modifier = Modifier.align(sourceName.contentTextDirection().toAbsoluteAlignment()),
                        style = MaterialTheme.typography.labelSmall.copy(
                            textDirection = sourceName.contentTextDirection()
                        ),
                        color = NuvioTheme.extendedColors.textSecondary
                    )
                }

                if (formatCheckWarning) WarningLine(stringResource(R.string.format_check_stream_warning))

                if (largeFile != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(14.dp),
                            tint = NuvioTheme.colors.Warning
                        )
                        Text(
                            text = stringResource(
                                when {
                                    !isFocused -> R.string.stream_large_file_short
                                    largeFile == LargeFileKind.Uhd -> R.string.stream_large_file_uhd
                                    else -> R.string.stream_large_file_other
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.Warning
                        )
                    }
                }

                streamDescription?.let { description ->
                    if (description.isNotBlank() && description != streamName) {
                        com.nuvio.tv.ui.components.EmojiHeavyText(
                            text = description,
                            modifier = Modifier.align(description.contentTextDirection().toAbsoluteAlignment()),
                            style = MaterialTheme.typography.bodySmall.copy(
                                textDirection = description.contentTextDirection()
                            ),
                            color = NuvioTheme.extendedColors.textSecondary
                        )
                    }
                }

                if (hasBadges && badgePlacement == StreamBadgePlacement.BOTTOM) {
                    if (stream.badges.isNotEmpty() || (showFileSizeBadges && stream.behaviorHints?.videoSize != null)) {
                        StreamBadgeChips(
                            badges = stream.badges,
                            fileSizeBytes = stream.behaviorHints?.videoSize,
                            showFileSizeBadge = showFileSizeBadges,
                            decimalFileSize = decimalFileSize,
                            animate = shouldAnimateBadges,
                            focused = isFocused,
                            modifier = Modifier.padding(top = NuvioTheme.spacing.xxs)
                        )
                    } else {
                        Spacer(modifier = Modifier.height(22.dp))
                    }
                }

                StreamReasonLine(info, isFocused)
            }

            if (showAddonLogo) {
                Column(
                    horizontalAlignment = Alignment.End
                ) {
                    if (addonLogoModel != null) {
                        AsyncImage(
                            model = addonLogoModel,
                            // Decorative: the addon name is announced by the sibling Text below,
                            // so naming the logo too would duplicate it in the merged card.
                            contentDescription = null,
                            modifier = Modifier.size(NuvioTheme.spacing.xxl),
                            contentScale = ContentScale.Fit
                        )
                    }

                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))

                    Text(
                        text = stream.addonName,
                        style = MaterialTheme.typography.labelSmall.copy(
                            textDirection = stream.addonName.contentTextDirection()
                        ),
                        color = NuvioTheme.extendedColors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 96.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun StreamResultSurface(
    onClick: () -> Unit,
    focused: Boolean,
    modifier: Modifier,
    content: @Composable () -> Unit
) {
    if (LocalV2Appearance.current != null) {
        val shape = remember { RoundedCornerShape(18.dp) }
        Box(
            modifier.nuvioV2Focus(focused, shape, stationary = true)
                // Everything in a result row sits inside its padding, so only the rim needs the outline.
                .nuvioGlass(GlassRole.CONTROL, focused, shape, clipContent = false)
                .nuvioRemoteClick(onClick)
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        ) { content() }
    } else {
        val shape = RoundedCornerShape(NuvioTheme.radii.md)
        val body = arcSurfaceColor(NuvioTheme.colors.BackgroundElevated)
        val line = arcControlLine(Color.Transparent)
        val cutRing = com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing()
        Card(
            onClick = onClick,
            modifier = modifier.then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalCutRing(shape, { focused }, cutRing) }),
            colors = CardDefaults.colors(containerColor = body, focusedContainerColor = body),
            border = CardDefaults.border(
                border = Border(BorderStroke(NuvioTheme.spacing.hairline, line), shape = shape),
                focusedBorder = if (cutRing) {
                    Border(BorderStroke(NuvioTheme.spacing.hairline, line), shape = shape)
                } else {
                    Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape)
                }
            ),
            shape = CardDefaults.shape(shape = shape),
            scale = CardDefaults.scale(focusedScale = 1f)
        ) { content() }
    }
}

@Composable
internal fun PlayerChoiceDialog(
    onInternalSelected: () -> Unit,
    onExternalSelected: () -> Unit,
    onDismiss: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    if (LocalV2Appearance.current != null) {
        PageDialog(onDismissRequest = onDismiss) {
            Column(
                Modifier.width(400.dp).nuvioGlass(GlassRole.MODAL).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    stringResource(R.string.stream_player_picker_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = NuvioTheme.colors.TextPrimary
                )
                com.nuvio.tv.ui.components.PanelActionRow(
                    label = stringResource(R.string.stream_player_internal),
                    onClick = onInternalSelected,
                    focusRequester = focusRequester
                )
                com.nuvio.tv.ui.components.PanelActionRow(
                    label = stringResource(R.string.stream_player_external),
                    onClick = onExternalSelected
                )
            }
        }
        return
    }

    PageDialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(NuvioTheme.radii.xl))
                .then(Modifier.arcSurface(SurfaceKind.POPUP, RoundedCornerShape(NuvioTheme.radii.xl), NuvioTheme.colors.BackgroundCard))
        ) {
            Column(
                modifier = Modifier
                    .width(400.dp)
                    .padding(NuvioTheme.spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(R.string.stream_player_picker_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = NuvioTheme.colors.TextPrimary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    var internalFocused by remember { mutableStateOf(false) }
                    ArcOwnCard(
                        onClick = onInternalSelected,
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                            .onFocusChanged { internalFocused = it.isFocused },
                        rest = NuvioTheme.colors.BackgroundElevated,
                        focusedRest = NuvioTheme.colors.Secondary,
                        border = CardDefaults.border(
                            focusedBorder = Border(
                                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                                shape = RoundedCornerShape(NuvioTheme.radii.md)
                            )
                        ),
                        shape = RoundedCornerShape(NuvioTheme.radii.md),
                        scale = 1.05f
                    ) { focusedInk ->
                        Text(
                            text = stringResource(R.string.stream_player_internal),
                            style = MaterialTheme.typography.titleMedium,
                            color = focusedInk ?: (if (internalFocused) NuvioTheme.colors.OnSecondary else NuvioTheme.colors.TextPrimary),
                            modifier = Modifier
                                .padding(horizontal = NuvioTheme.spacing.lg, vertical = 14.dp)
                                .fillMaxWidth(),
                            textAlign = TextAlign.Center
                        )
                    }

                    var externalFocused by remember { mutableStateOf(false) }
                    ArcOwnCard(
                        onClick = onExternalSelected,
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { externalFocused = it.isFocused },
                        rest = NuvioTheme.colors.BackgroundElevated,
                        focusedRest = NuvioTheme.colors.Secondary,
                        border = CardDefaults.border(
                            focusedBorder = Border(
                                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                                shape = RoundedCornerShape(NuvioTheme.radii.md)
                            )
                        ),
                        shape = RoundedCornerShape(NuvioTheme.radii.md),
                        scale = 1.05f
                    ) { focusedInk ->
                        Text(
                            text = stringResource(R.string.stream_player_external),
                            style = MaterialTheme.typography.titleMedium,
                            color = focusedInk ?: (if (externalFocused) NuvioTheme.colors.OnSecondary else NuvioTheme.colors.TextPrimary),
                            modifier = Modifier
                                .padding(horizontal = NuvioTheme.spacing.lg, vertical = 14.dp)
                                .fillMaxWidth(),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

/** The hidden rows go under the last page, once every shown stream is on screen. */
private fun streamListFullSize(view: StreamListView): Int = view.rows.size
