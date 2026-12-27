package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes
import com.nuvio.tv.core.share.FilmShare
import com.nuvio.tv.core.share.FilmShareLink
import com.nuvio.tv.core.share.FilmShareLook
import com.nuvio.tv.core.share.HomeNetwork
import com.nuvio.tv.core.share.NowPlaying
import com.nuvio.tv.core.share.ShareCapacity
import com.nuvio.tv.core.share.SharePlayer
import com.nuvio.tv.core.share.ShareSource
import com.nuvio.tv.core.share.SharedFile
import com.nuvio.tv.core.share.SharedFilm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal sealed interface WatchElsewherePanel {
    data class Starting(val film: SharedFilm, val year: String?, val episodeTitle: String?) : WatchElsewherePanel
    /** [large]: too much for this box's Wi-Fi while the TV plays too. */
    data class Open(val link: FilmShareLink, val large: Boolean) : WatchElsewherePanel
    data object Unavailable : WatchElsewherePanel
    data object Over : WatchElsewherePanel
}

/** The player's side of "Watch on another device". */
internal class WatchElsewhereState {
    val panel = MutableStateFlow<WatchElsewherePanel?>(null)
    var resumeOnClose = false
    var opening: Job? = null
    var following: Job? = null
    var player: SharePlayer? = null
    var shares: FilmShare? = null
}

private const val PLAYER_ANSWER_MS = 1_000L
private val PLAYLIST_TYPES = setOf(MimeTypes.APPLICATION_M3U8, MimeTypes.APPLICATION_MPD, MimeTypes.APPLICATION_SS)
private val PLAYLIST_FILES = setOf("m3u8", "m3u", "mpd", "ism", "isml")

/** One plain file over http. A playlist or an encrypted stream can't be handed on as one. */
internal fun filmCanBeShared(url: String, mimeType: String?, encrypted: Boolean, inParts: Boolean): Boolean {
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return false
    if (encrypted || inParts || mimeType in PLAYLIST_TYPES) return false
    val extension = url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "")
    return extension.lowercase() !in PLAYLIST_FILES
}

internal fun PlayerRuntimeController.canWatchElsewhere(): Boolean {
    val timeline = _playbackTimeline.value
    if (timeline.isLive || timeline.duration <= 0L || LivePlaybackUiPolicy.isLiveContentType(contentType)) return false
    if (partyBridge?.let { it.inParty && !it.hostsParty } == true) return false
    // Only a playlist has one, whatever the link is called.
    if (_exoPlayer?.currentManifest != null) return false
    return filmCanBeShared(currentStreamUrl, currentStreamMimeType, !currentClearKeys.isNullOrBlank(), currentStreamBluray != null)
}

private fun PlayerRuntimeController.nowPlaying(): NowPlaying? {
    val url = currentStreamUrl
    if (!filmCanBeShared(url, currentStreamMimeType, !currentClearKeys.isNullOrBlank(), currentStreamBluray != null)) return null
    val headers = currentHeaders.mapNotNull { (key, value) ->
        (key.trim() to value.trim()).takeIf { (name, text) -> name.isNotEmpty() && text.isNotEmpty() && !name.equals("Range", ignoreCase = true) }
    }.toMap()
    return NowPlaying(
        SharedFile(currentVideoId ?: contentId, currentSeason, currentEpisode, currentFilename ?: streamFilenameFromUrl(url), currentVideoSize?.takeIf { it > 0 }),
        ShareSource(url, headers)
    )
}

/** Called for every transfer, on the server's own thread. */
private fun PlayerRuntimeController.askNowPlaying(): NowPlaying? = runBlocking {
    withTimeout(PLAYER_ANSWER_MS) { withContext(Dispatchers.Main) { nowPlaying() } }
}

internal fun PlayerRuntimeController.openWatchElsewhere() {
    val state = watchElsewhere
    if (state.panel.value != null || !canWatchElsewhere()) return
    val episode = if (currentSeason != null && currentEpisode != null) " S$currentSeason E$currentEpisode" else ""
    val film = SharedFilm(
        title = (contentName?.takeIf { it.isNotBlank() } ?: title) + episode,
        details = "",
        artworkUrl = _uiState.value.backdrop,
        startSeconds = SharedFilm.startSeconds(currentPlaybackPositionMs() ?: _playbackTimeline.value.currentPosition),
        durationMillis = _playbackTimeline.value.duration,
        sizeBytes = currentVideoSize?.takeIf { it > 0 },
        extension = SharedFilm.extensionOf(currentFilename ?: streamFilenameFromUrl(currentStreamUrl)),
        insideBox = PlayerMediaSourceFactory.isLoopbackUrl(currentStreamUrl)
    )
    cancelPauseOverlay()
    // A pause here would stop everyone's film in a party.
    state.resumeOnClose = partyBridge?.inParty != true && hasActivePlayIntent()
    if (state.resumeOnClose) pauseForStillWatchingPrompt()
    _uiState.update { it.copy(showMoreDialog = false, showControls = true) }
    state.panel.value = WatchElsewherePanel.Starting(film, _uiState.value.releaseYear.takeIf { episode.isEmpty() }, currentEpisodeTitle)
}

/** Starts the share, or shows the running one with the film's place of now. */
internal fun PlayerRuntimeController.startWatchElsewhere(film: SharedFilm, look: FilmShareLook) {
    val state = watchElsewhere
    val playing = nowPlaying()
    val player = state.player ?: SharePlayer(profileId) { askNowPlaying() }.also { state.player = it }
    state.opening?.cancel()
    state.opening = scope.launch {
        val shares = withContext(Dispatchers.IO) { FilmShare.of(context) }
        state.shares = shares
        val link = playing?.let { shares.start(film, it, look, player) }
        val large = withContext(Dispatchers.IO) { ShareCapacity.strained(film.sizeBytes, film.durationMillis, HomeNetwork.connection(context)) }
        if (link == null) {
            state.panel.value = WatchElsewherePanel.Unavailable
            return@launch
        }
        state.panel.value = WatchElsewherePanel.Open(link, large)
        if (film.insideBox) followForShare(shares, player)
        shares.share.first { it == null }
        state.panel.value = WatchElsewherePanel.Over
    }
}

/** A film inside the box ends for the other device as soon as the player goes on to something else. */
private fun PlayerRuntimeController.followForShare(shares: FilmShare, player: SharePlayer) {
    watchElsewhere.following?.cancel()
    watchElsewhere.following = scope.launch {
        _uiState.map { Triple(it.currentStreamUrl, it.currentVideoId, it.currentStreamName) }.distinctUntilChanged().drop(1)
            .collect { shares.playerMoved(player) }
    }
}

internal fun PlayerRuntimeController.closeWatchElsewhere(stopSharing: Boolean = false) {
    val state = watchElsewhere
    if (state.panel.value == null) return
    state.opening?.cancel()
    if (stopSharing) state.shares?.stop()
    state.panel.value = null
    val resume = state.resumeOnClose
    state.resumeOnClose = false
    if (resume && _uiState.value.error == null && !hasActivePlayIntent()) onEvent(PlayerEvent.OnPlayPause) else showControlsTemporarily()
}

/** The player closes. The share goes on by itself, unless the film was behind an address inside the box. */
internal fun PlayerRuntimeController.leaveWatchElsewhere() {
    val state = watchElsewhere
    state.opening?.cancel()
    state.following?.cancel()
    state.panel.value = null
    val player = state.player ?: return
    state.player = null
    state.shares?.playerLeft(player, nowPlaying()) ?: player.leave()
}
