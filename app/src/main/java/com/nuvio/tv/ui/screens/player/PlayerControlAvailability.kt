package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.build.IssueReports
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.PlayerControlAction

/** One rule for the player and the controls editor: the Report button needs reports in the build and the switch on. */
internal fun reportButtonSwitchedOn(switchOn: Boolean, reportsAvailable: Boolean = IssueReports.available): Boolean =
    reportsAvailable && switchOn

/** Runtime support is separate from saved visibility; shared by rendering and focus recovery. */
internal fun playerControlAvailability(
    state: PlayerUiState,
    timeline: PlaybackTimelineState,
    nativeVideoSelected: Boolean,
    appliedTunneling: Boolean = false,
    reportsAvailable: Boolean = IssueReports.available,
    canWatchElsewhere: Boolean = false
): Set<PlayerControlAction> = buildSet {
    addAll(listOf(PlayerControlAction.PLAY_PAUSE, PlayerControlAction.STATS,
        PlayerControlAction.SOURCES, PlayerControlAction.MORE,
        PlayerControlAction.ENGINE, PlayerControlAction.WATCH_PARTY, PlayerControlAction.INFO,
        PlayerControlAction.SPEED))
    if (!state.isServerStream) add(PlayerControlAction.EXTERNAL)
    if (canWatchElsewhere) add(PlayerControlAction.WATCH_ELSEWHERE)
    if (!timeline.isLive && timeline.duration > 0L) add(PlayerControlAction.RESTART)
    if (state.currentSeason != null && state.currentEpisode != null) add(PlayerControlAction.EPISODES)
    if (state.chapters.isNotEmpty()) add(PlayerControlAction.CHAPTERS)
    if (state.nextEpisode?.hasAired == true && (state.postPlayMode as? PostPlayMode.AutoPlay)?.let {
        !it.searching && it.countdownSec == null
    } != false) add(PlayerControlAction.NEXT_EPISODE)
    if (state.audioTracks.isNotEmpty()) add(PlayerControlAction.AUDIO)
    if (state.subtitleTracks.isNotEmpty() || state.addonSubtitles.isNotEmpty()) add(PlayerControlAction.SUBTITLES)
    // While ExoPlayer tunnels, the aspect button switches the video window between Fit and Fill.
    val exoTunnelFitFill = state.tunnelingEnabled && state.internalPlayerEngine != InternalPlayerEngine.MVP_PLAYER
    if ((!state.tunnelingEnabled && !appliedTunneling) || exoTunnelFitFill) add(PlayerControlAction.ASPECT)
    if (reportButtonSwitchedOn(state.playbackIssueReportsEnabled, reportsAvailable) &&
        !state.playbackIssueReportStatus.isReportBusyOrDone) add(PlayerControlAction.REPORT)
}

/** What the controls editor previews as live; offered buttons outside it are drawn faded. */
internal fun playerControlPreviewAvailable(
    previewEpisode: Boolean,
    reportSwitchOn: Boolean,
    offered: Set<PlayerControlAction> = PlayerControlAction.offered()
): Set<PlayerControlAction> {
    var available = offered
    if (!previewEpisode) available = available - setOf(PlayerControlAction.EPISODES, PlayerControlAction.NEXT_EPISODE)
    if (!reportSwitchOn) available = available - PlayerControlAction.REPORT
    return available
}
