package com.nuvio.tv.core.player

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * State machine for the OLED idle screensaver (dim overlay) and the idle clock it shares
 * with Ambient Mode.
 *
 * - [notifyInteraction] records user input; it never engages or wakes by itself.
 * - [notifyWake] hides the overlay, lifts trailer suppression and restarts the idle clock.
 * - [setPlaybackActive] blocks engagement while playing or buffering; resuming wakes,
 *   pausing restarts the idle clock.
 * - [setTrailerWatched] blocks engagement while a trailer opened with the Trailer button fills the screen.
 * - [setWindowFocused] pauses eligibility while another window (e.g. a dialog) has focus,
 *   unless that window reports its own keys through [setPopupFocused].
 * - [maybeEngage] is the only entry point that can show the overlay, called from a 1 Hz ticker.
 * - [lastInteractionAt] is the idle clock (elapsed realtime), read by Ambient Mode too.
 *
 * On engage the trailer pool is stopped and suppressed, so a hero trailer cannot hold the
 * screen on or keep playing under the overlay.
 */
@Singleton
class ScreensaverController @Inject constructor(
    private val trailerPlayerPool: TrailerPlayerPool
) {

    private val _overlayVisible = MutableStateFlow(false)
    val overlayVisible: StateFlow<Boolean> = _overlayVisible.asStateFlow()

    private val _playbackActive = MutableStateFlow(false)
    val playbackActive: StateFlow<Boolean> = _playbackActive.asStateFlow()

    /** Counts the times the player stopped playing, so a page can tell whether something was watched while it was away. */
    private val _playbackStops = MutableStateFlow(0)
    val playbackStops: StateFlow<Int> = _playbackStops.asStateFlow()

    private val _lastInteractionAt = MutableStateFlow(SystemClock.elapsedRealtime())
    val lastInteractionAt: StateFlow<Long> = _lastInteractionAt.asStateFlow()

    @Volatile
    private var windowFocused: Boolean = true

    @Volatile
    private var focusedPopup: Any? = null

    /** Record user input. Timer bookkeeping only; wake/consume decisions live with the caller. */
    fun notifyInteraction() {
        _lastInteractionAt.value = SystemClock.elapsedRealtime()
    }

    /** Hide the overlay (if shown), lift trailer suppression, restart the idle clock. */
    fun notifyWake() {
        notifyInteraction()
        if (_overlayVisible.value) {
            _overlayVisible.value = false
            trailerPlayerPool.setScreensaverSuppressed(false)
        }
    }

    fun setWindowFocused(focused: Boolean) {
        windowFocused = focused
        if (focused) {
            notifyInteraction()
        }
    }

    /** A pop-up that passes its keys on keeps the idle clock honest, so the dimmer may run over it. */
    fun setPopupFocused(popup: Any, focused: Boolean) {
        if (focused) {
            focusedPopup = popup
            notifyInteraction()
        } else if (focusedPopup === popup) {
            focusedPopup = null
        }
    }

    fun setPlaybackActive(active: Boolean) {
        val was = _playbackActive.value
        if (was == active) return
        _playbackActive.value = active
        if (!active) _playbackStops.value += 1
        com.nuvio.tv.data.repository.ArcBreadcrumbs.note(if (active) "playing" else "not playing")
        if (active) {
            // Resume can arrive via MediaSession without a key ever reaching the Activity.
            notifyWake()
        } else {
            // Pausing starts a fresh idle count; without this a two-hour film would dim
            // the moment it is paused (the last key press was hours ago).
            notifyInteraction()
        }
    }

    private val _trailerWatched = MutableStateFlow(false)

    /**
     * A full-screen trailer the viewer opened with the Trailer button is watched like a film: it holds the dim off,
     * and closing it starts a fresh idle count. Previews that start on their own do not call this.
     */
    fun setTrailerWatched(watched: Boolean) {
        if (_trailerWatched.value == watched) return
        _trailerWatched.value = watched
        if (watched) notifyWake() else notifyInteraction()
    }

    /** Called at ~1 Hz. Engages the overlay only when every condition holds. */
    fun maybeEngage(timeoutMs: Long) {
        if (!screensaverMayEngage(
                overlayVisible = _overlayVisible.value,
                windowFocused = windowFocused || focusedPopup != null,
                playbackActive = _playbackActive.value,
                trailerWatched = _trailerWatched.value,
                idleMs = SystemClock.elapsedRealtime() - _lastInteractionAt.value,
                timeoutMs = timeoutMs
            )
        ) return
        _overlayVisible.value = true
        trailerPlayerPool.setScreensaverSuppressed(true)
        trailerPlayerPool.stop()
    }
}

internal fun screensaverMayEngage(
    overlayVisible: Boolean,
    windowFocused: Boolean,
    playbackActive: Boolean,
    trailerWatched: Boolean,
    idleMs: Long,
    timeoutMs: Long
): Boolean = !overlayVisible && windowFocused && !playbackActive && !trailerWatched && idleMs >= timeoutMs
