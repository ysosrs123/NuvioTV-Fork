package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes
import com.nuvio.tv.core.debrid.DirectDebridResolver
import com.nuvio.tv.core.share.FilmShare
import com.nuvio.tv.core.share.FilmShareLink
import com.nuvio.tv.core.share.FilmShareLook
import com.nuvio.tv.core.share.HomeNetwork
import com.nuvio.tv.core.share.NowPlaying
import com.nuvio.tv.core.share.ShareCapacity
import com.nuvio.tv.core.share.ShareChapter
import com.nuvio.tv.core.share.ShareConnection
import com.nuvio.tv.core.share.SharePick
import com.nuvio.tv.core.share.SharePlayer
import com.nuvio.tv.core.share.ShareSource
import com.nuvio.tv.core.share.ShareSubtitle
import com.nuvio.tv.core.share.SharedFile
import com.nuvio.tv.core.share.SharedFilm
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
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
    /** [large]: too much for this box's Wi-Fi while the TV plays too. [copies]: smaller ones for the other device. */
    data class Open(
        val shown: Starting, val link: FilmShareLink, val large: Boolean, val connection: ShareConnection, val copies: List<SmallerCopy> = emptyList()
    ) : WatchElsewherePanel
    /** The list of [Open.copies]. [opening] is the key of the one that is being opened, "" the TV's own file. */
    data class Copies(val open: Open, val opening: String? = null, val failed: Boolean = false) : WatchElsewherePanel
    data object Unavailable : WatchElsewherePanel
    data object Over : WatchElsewherePanel
}

/** The player's side of "Watch on another device". */
internal class WatchElsewhereState {
    val panel = MutableStateFlow<WatchElsewherePanel?>(null)
    var resumeOnClose = false
    var opening: Job? = null
    var picking: Job? = null
    var subtitles: Job? = null
    var following: Job? = null
    var player: SharePlayer? = null
    var shares: FilmShare? = null
    /** The TV's own film and the words of the phone page, for a copy picked later. */
    var film: SharedFilm? = null
    var look: FilmShareLook? = null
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
    val position = currentPlaybackPositionMs() ?: _playbackTimeline.value.currentPosition
    val film = SharedFilm(
        title = (contentName?.takeIf { it.isNotBlank() } ?: title) + episode,
        details = "",
        artworkUrl = _uiState.value.backdrop,
        startSeconds = SharedFilm.startSeconds(position),
        durationMillis = _playbackTimeline.value.duration,
        sizeBytes = currentVideoSize?.takeIf { it > 0 },
        extension = SharedFilm.extensionOf(currentFilename ?: streamFilenameFromUrl(currentStreamUrl)),
        insideBox = PlayerMediaSourceFactory.isLoopbackUrl(currentStreamUrl),
        chapter = ShareChapter.at(position, fileChapterStarts())
    )
    cancelPauseOverlay()
    // A pause here would stop everyone's film in a party.
    state.resumeOnClose = partyBridge?.inParty != true && hasActivePlayIntent()
    if (state.resumeOnClose) pauseForStillWatchingPrompt()
    _uiState.update { it.copy(showMoreDialog = false, showControls = true) }
    state.panel.value = WatchElsewherePanel.Starting(film, _uiState.value.releaseYear.takeIf { episode.isEmpty() }, currentEpisodeTitle)
}

/** Starts the share, or shows the running one with the film's place of now. */
internal fun PlayerRuntimeController.startWatchElsewhere(shown: WatchElsewherePanel.Starting, asked: SharedFilm, look: FilmShareLook) {
    val state = watchElsewhere
    state.look = look
    val playing = nowPlaying()
    val player = state.player ?: SharePlayer(profileId) { askNowPlaying() }.also { state.player = it }
    state.opening?.cancel()
    state.subtitles?.cancel()
    state.opening = scope.launch {
        val shares = withContext(Dispatchers.IO) { FilmShare.of(context) }
        state.shares = shares
        val film = asked.copy(tracks = tracksToShare())
        state.film = film
        val link = playing?.let { shares.start(film, it, look, player) }
        val connection = withContext(Dispatchers.IO) { HomeNetwork.connection(context) }
        if (link == null) {
            state.panel.value = WatchElsewherePanel.Unavailable
            return@launch
        }
        val large = ShareCapacity.strained(film.sizeBytes, film.durationMillis, connection)
        state.panel.value = WatchElsewherePanel.Open(shown, link, large, connection, smallerCopies(_uiState.value.sourceAllStreams))
        if (film.insideBox) followForShare(shares, player)
        launch { offerSmallerCopies() }
        if (film.tracks.subtitle == ShareSubtitle.Unknown) loadSubtitleForShare(film, look, shares, player)
        shares.share.first { now ->
            if (now != null) state.panel.update { it.withLink(now) }
            now == null
        }
        state.picking?.cancel()
        state.panel.value = WatchElsewherePanel.Over
        coroutineContext.cancelChildren()
    }
}

/** Goes on when the panel closes, since a phone may already be on its way. */
private fun PlayerRuntimeController.loadSubtitleForShare(film: SharedFilm, look: FilmShareLook, shares: FilmShare, player: SharePlayer) {
    val addon = addonSubtitleToShare() ?: return
    val state = watchElsewhere
    state.subtitles = scope.launch {
        val text = loadSubtitleToShare(addon)?.takeIf { addonSubtitleToShare()?.url == addon.url } ?: return@launch
        val told = film.copy(tracks = film.tracks.copy(subtitle = text))
        if (state.film === film) state.film = told
        shares.retell(told, look, player)
    }
}

private fun WatchElsewherePanel?.withLink(link: FilmShareLink): WatchElsewherePanel? = when (this) {
    is WatchElsewherePanel.Open -> copy(link = link)
    is WatchElsewherePanel.Copies -> copy(open = open.copy(link = link))
    else -> this
}

/** Keeps the smaller copies up to date while more sources come in. The open list itself stands still. */
private suspend fun PlayerRuntimeController.offerSmallerCopies() {
    _uiState.map { it.sourceAllStreams }.distinctUntilChanged { a, b -> a === b }.collectLatest { streams ->
        val copies = smallerCopies(streams)
        watchElsewhere.panel.update { if (it is WatchElsewherePanel.Open) it.copy(copies = copies) else it }
    }
}

private suspend fun PlayerRuntimeController.smallerCopies(streams: List<Stream>): List<SmallerCopy> {
    val heard = _uiState.value.let { it.audioTracks.getOrNull(it.selectedAudioTrackIndex)?.language }
    val tvBytes = watchElsewhere.film?.sizeBytes
    return withContext(Dispatchers.Default) { SmallerCopies.among(streams, tvBytes, heard) }
}

internal fun PlayerRuntimeController.showSmallerCopies() =
    watchElsewhere.panel.update { if (it is WatchElsewherePanel.Open) WatchElsewherePanel.Copies(it) else it }

internal fun PlayerRuntimeController.leaveSmallerCopies() {
    watchElsewhere.picking?.cancel()
    watchElsewhere.panel.update { if (it is WatchElsewherePanel.Copies) it.open else it }
}

/** [copy] for the other device from now on, or the TV's own file for null. [pick] is how the panel and the phone page name it. */
internal fun PlayerRuntimeController.pickCopy(copy: SmallerCopy?, pick: SharePick?) {
    val state = watchElsewhere
    val open = (state.panel.value as? WatchElsewherePanel.Copies)?.takeIf { it.opening == null }?.open ?: return
    val film = state.film ?: return
    val look = state.look ?: return
    val shares = state.shares ?: return
    if (pick?.key == open.link.pick?.key) return leaveSmallerCopies()
    val season = currentSeason
    val episode = currentEpisode
    val resolver = directDebridResolver
    state.panel.value = WatchElsewherePanel.Copies(open, opening = pick?.key.orEmpty())
    state.picking?.cancel()
    state.picking = scope.launch {
        val known = pick == null || shares.hasOffered(pick.key)
        val source = if (known) null else SmallerCopies.open(requireNotNull(copy).stream, season, episode, resolver)
        val taken = (known || source != null) &&
            shares.offer(film, look, pick, source, copy?.let { renewalOf(it.stream, season, episode, resolver) } ?: { null })
        state.panel.update { shown ->
            when {
                shown !is WatchElsewherePanel.Copies -> shown
                taken -> shown.open.copy(link = shares.share.value ?: shown.open.link)
                else -> shown.copy(opening = null, failed = true)
            }
        }
    }
}

/** Holds nothing of the player, which may be long gone. A web address stays the same, so there is nothing to ask for. */
private fun renewalOf(stream: Stream, season: Int?, episode: Int?, resolver: DirectDebridResolver): () -> ShareSource? =
    if (!stream.getStreamUrl().isNullOrBlank()) ({ null })
    else ({ runBlocking { SmallerCopies.open(stream, season, episode, resolver, again = true) } })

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
    state.picking?.cancel()
    if (stopSharing) {
        state.subtitles?.cancel()
        state.shares?.stop()
    }
    state.panel.value = null
    val resume = state.resumeOnClose
    state.resumeOnClose = false
    if (resume && _uiState.value.error == null && !hasActivePlayIntent()) onEvent(PlayerEvent.OnPlayPause) else showControlsTemporarily()
}

/** The player closes. The share goes on by itself, unless the film was behind an address inside the box. */
internal fun PlayerRuntimeController.leaveWatchElsewhere() {
    val state = watchElsewhere
    state.opening?.cancel()
    state.picking?.cancel()
    state.subtitles?.cancel()
    state.following?.cancel()
    state.panel.value = null
    val player = state.player ?: return
    state.player = null
    state.shares?.playerLeft(player, nowPlaying()) ?: player.leave()
}
