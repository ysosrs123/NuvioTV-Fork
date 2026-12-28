package com.nuvio.tv.ui.screens.stream

import androidx.compose.ui.input.key.Key
import com.nuvio.tv.data.local.PlayerPreference

/** Where a chosen source is between the press and the player. */
enum class WayToPlayer { NONE, LOADING, OPENED }

internal val StreamScreenUiState.covered: Boolean
    get() = showDirectAutoPlayOverlay || externalPlayerOverlayVisible

/** A source is being made ready. The cover stays up until the player is on screen or the way ends elsewhere. */
internal fun StreamScreenUiState.coverForPlayer(message: String?) = copy(
    showDirectAutoPlayOverlay = true,
    directAutoPlayMessage = message,
    playbackErrorMessage = null,
    wayToPlayer = WayToPlayer.LOADING
)

/** Arc's own player opens now, over this page. */
internal fun StreamScreenUiState.playerOpened() = copy(
    wayToPlayer = if (showDirectAutoPlayOverlay) WayToPlayer.OPENED else WayToPlayer.NONE
)

/** The way ended without the player: an error, a question, another app. */
internal fun StreamScreenUiState.coverDown() = copy(
    showDirectAutoPlayOverlay = false,
    directAutoPlayMessage = null,
    directAutoPlayProgress = null,
    wayToPlayer = WayToPlayer.NONE
)

/** The page is in front again. A source still loading keeps its cover. */
internal fun StreamScreenUiState.pageInFront() = if (wayToPlayer == WayToPlayer.OPENED) coverDown() else this

/** The page has left the screen, and whatever was loading for it has stopped. */
internal fun StreamScreenUiState.pageGone() = if (wayToPlayer != WayToPlayer.NONE) coverDown() else this

/** Nothing plays by itself, so the list shows, unless a source from it is already on its way. */
internal fun StreamScreenUiState.pickEnded() = copy(
    isDirectAutoPlayFlow = false,
    showDirectAutoPlayOverlay = wayToPlayer != WayToPlayer.NONE,
    directAutoPlayMessage = directAutoPlayMessage.takeIf { wayToPlayer != WayToPlayer.NONE }
)

internal fun StreamScreenUiState.autoPlayConsumed(externalPlayerActive: Boolean) = pickEnded().copy(
    autoPlayStream = null,
    autoPlayPlaybackInfo = null,
    showDirectAutoPlayOverlay = externalPlayerActive || wayToPlayer != WayToPlayer.NONE
)

/** Where a source that is ready goes. Only a player keeps the cover up; for the rest the list shows. */
internal enum class PlayRoute(val keepsCover: Boolean) {
    ARC_PLAYER(true),
    OTHER_PLAYER(true),
    WHICH_PLAYER(false),
    TORRENT_CONSENT(false),
    NOWHERE(false)
}

internal fun playRoute(playbackInfo: StreamPlaybackInfo, preference: PlayerPreference, p2pEnabled: Boolean): PlayRoute = when {
    playbackInfo.isTorrent && !p2pEnabled -> PlayRoute.TORRENT_CONSENT
    playbackInfo.url == null && !playbackInfo.isTorrent -> PlayRoute.NOWHERE
    playbackInfo.forcesInternalPlayer -> PlayRoute.ARC_PLAYER
    else -> when (preference) {
        PlayerPreference.INTERNAL -> PlayRoute.ARC_PLAYER
        PlayerPreference.EXTERNAL -> PlayRoute.OTHER_PLAYER
        PlayerPreference.ASK_EVERY_TIME -> PlayRoute.WHICH_PLAYER
    }
}

private val LIST_KEYS = setOf(
    Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight,
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Menu
)

/**
 * What the cover keeps from the list. A key pressed under the cover is kept until it is let go, even if the cover
 * goes first: Arc's light card takes a release alone for a click. A key pressed before the cover came gets its release.
 */
internal class CoverKeys {
    private val taken = mutableSetOf<Key>()

    fun takes(down: Boolean, repeat: Boolean, key: Key, covered: Boolean): Boolean = when {
        !down -> taken.remove(key)
        covered && key in LIST_KEYS -> { taken += key; true }
        repeat && key in taken -> true
        else -> { taken -= key; false }
    }
}

/** Keeps the last value it was given while the list was in front, so nothing is rebuilt under the cover. */
internal class Held<T>(private var last: T) {
    fun next(value: T, covered: Boolean): T {
        if (!covered) last = value
        return last
    }
}
