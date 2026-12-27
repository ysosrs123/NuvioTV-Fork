package com.nuvio.tv.ui.screens.settings

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.player.reportButtonSwitchedOn
import com.nuvio.tv.core.torrent.TorrentCacheClearResult
import com.nuvio.tv.core.torrent.TorrentSettingsData
import com.nuvio.tv.core.torrent.TorrentState
import com.nuvio.tv.data.local.PlayerControlLayoutSnapshot
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.RemoteButtonMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.withFrameNanos

@Composable
fun PlaybackSettingsScreen(
    viewModel: PlaybackSettingsViewModel = hiltViewModel(),
    onBackPress: () -> Unit = {},
    showResolutionMatching: Boolean = false
) {
    BackHandler { onBackPress() }

    val jump = remember { SettingsJumpState() }
    if (showResolutionMatching) {
        val title = stringResource(R.string.playback_resolution_matching)
        LaunchedEffect(Unit) {
            jump.start(RESOLUTION_MATCHING_ENTRY, title)
            delay(VIDEO_JUMP_TIMEOUT_MS)
            jump.giveUp()
        }
        LaunchedEffect(jump.landedTitle) {
            if (jump.landedTitle == null) return@LaunchedEffect
            delay(VIDEO_JUMP_GLOW_MS)
            jump.clearLanded()
        }
    }
    CompositionLocalProvider(LocalSettingsJump provides jump.takeIf { showResolutionMatching }) {
        SettingsStandaloneScaffold(
            title = stringResource(R.string.playback_title),
            subtitle = stringResource(R.string.playback_subtitle)
        ) {
            PlaybackSettingsContent(viewModel = viewModel)
        }
    }
}

private val RESOLUTION_MATCHING_ENTRY = SettingsSearchEntry(
    R.string.playback_resolution_matching, 0, SettingsCategory.PLAYBACK, playback = PlaybackSection.VIDEO
)
private const val VIDEO_JUMP_TIMEOUT_MS = 6_000L
private const val VIDEO_JUMP_GLOW_MS = 1_600L

private const val PLAYBACK_ENTRY_FOCUS_FRAMES = 10

@Composable
internal fun PlaybackSettingsContent(
    viewModel: PlaybackSettingsViewModel = hiltViewModel(),
    initialFocusRequester: FocusRequester? = null,
    onOpenConnectedServices: (() -> Unit)? = null,
    returnToQualityRules: Boolean = false,
    /** The sections of this page; one alone stands open, without its own row. Null shows all. */
    only: List<PlaybackSection>? = null,
    title: String = stringResource(R.string.playback_title),
    subtitle: String = stringResource(R.string.playback_subtitle),
    after: (@Composable () -> Unit)? = null,
    /** The highlight returns to one of the rows in [after], so the list starts there. */
    startAtEnd: Boolean = false,
    /** Used by that row; the page holds the highlight for it until the settings are read. */
    returnFocusRequester: FocusRequester? = null
) {
    val entryFocus = initialFocusRequester ?: returnFocusRequester
    val loadedSettings by viewModel.playerSettings.collectAsStateWithLifecycle(initialValue = null)
    val playerSettings = loadedSettings ?: PlayerSettings()
    // The sections wait for the saved settings, so they never show defaults first; a holder keeps the
    // page's entry focus until then and hands it on.
    var entryPending by remember { mutableStateOf(false) }
    LaunchedEffect(loadedSettings != null) {
        if (loadedSettings == null || !entryPending) return@LaunchedEffect
        entryPending = false
        repeat(PLAYBACK_ENTRY_FOCUS_FRAMES) {
            withFrameNanos { }
            if (runCatching { entryFocus?.requestFocus() == true }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    val transparentLetterbox by viewModel.transparentLetterbox.collectAsStateWithLifecycle(initialValue = false)
    val remoteButtons by viewModel.remoteButtons.collectAsStateWithLifecycle(initialValue = RemoteButtonMap.DEFAULT)
    val menuButton by viewModel.menuButton.collectAsStateWithLifecycle(initialValue = null)
    val viewingStyle by viewModel.viewingStyle.collectAsStateWithLifecycle(initialValue = null)
    val zeroDoviLevel5 by viewModel.zeroDoviLevel5.collectAsStateWithLifecycle(initialValue = false)
    val releaseDecoderOnBackground by viewModel.releaseDecoderOnBackground.collectAsStateWithLifecycle(initialValue = false)
    val torrentSettings by viewModel.torrentSettingsFlow.collectAsStateWithLifecycle(initialValue = TorrentSettingsData())
    val torrentCacheState by viewModel.torrentCacheState.collectAsStateWithLifecycle()
    val torrentState by viewModel.torrentState.collectAsStateWithLifecycle()
    var torrentCacheClearResult by remember { mutableStateOf<TorrentCacheClearResult?>(null) }
    var torrentCacheClearFailed by remember { mutableStateOf(false) }
    val torrentCacheClearAvailable = torrentState !is TorrentState.Connecting &&
        torrentState !is TorrentState.Streaming &&
        !torrentCacheState.isClearing
    val p2p = P2pSettingsUi(
        enabled = torrentSettings.p2pEnabled,
        hideStats = torrentSettings.hideTorrentStats,
        profile = torrentSettings.torrentProfile,
        cacheSize = torrentSettings.cacheSize,
        cacheSummary = torrentCacheSummary(
            cacheState = torrentCacheState,
            clearAvailable = torrentCacheClearAvailable,
            clearResult = torrentCacheClearResult,
            clearFailed = torrentCacheClearFailed
        ),
        cacheClearEnabled = torrentCacheClearAvailable
    )
    val installedAddonNames by viewModel.installedAddonNames.collectAsStateWithLifecycle(initialValue = emptyList())
    val enabledPluginNames by viewModel.enabledPluginNames.collectAsStateWithLifecycle(initialValue = emptyList())
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    var openDialog by remember { mutableStateOf<PlaybackDialog?>(null) }
    var memoryUsageTrigger by remember { mutableIntStateOf(0) }
    var showMemoryUsage by remember { mutableStateOf(false) }
    val onUpdate: PlaybackSettingsUpdate = remember(viewModel, coroutineScope) {
        { block -> coroutineScope.launch { viewModel.block() } }
    }
    val layoutSnapshot by viewModel.controlLayoutSnapshot.collectAsStateWithLifecycle(initialValue = null)
    var editorSnapshot by remember { mutableStateOf<PlayerControlLayoutSnapshot?>(null) }
    var openingLayoutEditor by remember { mutableStateOf(false) }

    val iecProbeChecking = stringResource(R.string.audio_surround_iec_probe_checking)
    val iecProbeAvailable = stringResource(R.string.audio_surround_iec_probe_available)
    val iecProbeUnavailable = stringResource(R.string.audio_surround_iec_probe_unavailable)
    LaunchedEffect(Unit) {
        viewModel.iecProbeFeedback.collect { feedback ->
            val message = when (feedback) {
                IecProbeFeedback.STARTED -> iecProbeChecking
                IecProbeFeedback.AVAILABLE -> iecProbeAvailable
                IecProbeFeedback.UNAVAILABLE -> iecProbeUnavailable
            }
            com.nuvio.tv.ui.components.ArcNotice.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(memoryUsageTrigger) {
        if (memoryUsageTrigger == 0) return@LaunchedEffect
        showMemoryUsage = true
        delay(2200)
        showMemoryUsage = false
    }

    editorSnapshot?.let { captured ->
        PlayerControlLayoutEditor(
            captured,
            layoutSnapshot?.profileId,
            reportSwitchOn = reportButtonSwitchedOn(playerSettings.playbackIssueReportsEnabled),
            save = viewModel::saveControlLayout,
            onDismiss = { editorSnapshot = null }
        )
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SettingsDetailHeader(title = title, subtitle = subtitle)

        SettingsGroupCard(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (loadedSettings == null) {
                if (entryFocus != null) {
                    SettingsEntryHolder(entryFocus) { entryPending = it }
                }
            } else PlaybackSettingsSections(
                playerSettings = playerSettings,
                p2p = p2p,
                transparentLetterbox = transparentLetterbox,
                remoteButtons = remoteButtons,
                menuButton = menuButton,
                zeroDoviLevel5 = zeroDoviLevel5,
                releaseDecoderOnBackground = releaseDecoderOnBackground,
                onUpdate = onUpdate,
                onOpenDialog = { openDialog = it },
                onMemorySettingChanged = { memoryUsageTrigger++ },
                onClearTorrentCache = {
                    torrentCacheClearResult = null
                    torrentCacheClearFailed = false
                    coroutineScope.launch {
                        runCatching { viewModel.clearTorrentCache() }
                            .onSuccess { torrentCacheClearResult = it }
                            .onFailure { torrentCacheClearFailed = true }
                    }
                },
                initialFocusRequester = initialFocusRequester,
                onOpenConnectedServices = onOpenConnectedServices,
                returnToQualityRules = returnToQualityRules,
                viewingStyle = viewingStyle,
                only = only,
                after = after,
                startAtEnd = startAtEnd,
                onShowControlLayoutEditor = if (layoutSnapshot == null || openingLayoutEditor) null else ({
                    openDialog = null
                    openingLayoutEditor = true
                    coroutineScope.launch {
                        try {
                            editorSnapshot = viewModel.captureControlLayoutSnapshot()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            com.nuvio.tv.ui.components.ArcNotice.makeText(
                                context,
                                context.getString(R.string.player_layout_load_failed),
                                Toast.LENGTH_SHORT
                            ).show()
                        } finally {
                            openingLayoutEditor = false
                        }
                    }
                })
            )
        }

        AnimatedVisibility(
            visible = showMemoryUsage && (
                playerSettings.bufferEngineEnabled ||
                    playerSettings.parallelNetworkEnabled ||
                    playerSettings.nuvioPerformanceModeEnabled
                ),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            PlaybackMemoryUsageCard(settings = playerSettings)
        }
    }

    PlaybackSettingsDialogs(
        dialog = openDialog,
        settings = playerSettings,
        p2p = p2p,
        installedAddonNames = installedAddonNames,
        enabledPluginNames = enabledPluginNames,
        onUpdate = onUpdate,
        onDismiss = { openDialog = null }
    )
}
