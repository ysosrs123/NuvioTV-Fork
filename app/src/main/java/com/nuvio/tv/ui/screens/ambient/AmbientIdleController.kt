package com.nuvio.tv.ui.screens.ambient

import android.view.KeyEvent
import com.nuvio.tv.core.player.ScreensaverController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** With both on, Ambient Mode runs and the dimmer covers the places Ambient Mode stays out of; false swaps them. */
const val AMBIENT_BEFORE_OLED_DIM = true

/**
 * Show/dismiss state for Ambient Mode. The idle clock is the screensaver's, so Ambient Mode
 * and the OLED dimmer count idle time from the same last input.
 */
class AmbientIdleController(private val idleClock: ScreensaverController, dimPercent: Flow<Int>) {
    val lastInteractionAt: StateFlow<Long>
        get() = idleClock.lastInteractionAt

    private val _isShowing = MutableStateFlow(false)
    val isShowing: StateFlow<Boolean> = _isShowing.asStateFlow()

    /** False in the player, on the profile page and before the first page: the dimmer runs there instead. */
    @Volatile
    var covers: Boolean = false

    /** How much of a pop-up stays visible: all of it, or what the dimmer leaves. */
    val popupAlpha: Flow<Float> = combine(idleClock.overlayVisible, dimPercent) { dimmed, percent ->
        if (dimmed) 1f - percent.coerceIn(0, 100) / 100f else 1f
    }.distinctUntilChanged()

    private var swallowPopupKeysUntilUp = false

    fun setPopupFocused(popup: Any, focused: Boolean) = idleClock.setPopupFocused(popup, focused)

    /** The press that wakes the screen must not also press a button in the pop-up. */
    fun takesPopupKey(action: Int, repeatCount: Int): Boolean {
        val down = action == KeyEvent.ACTION_DOWN
        if (idleClock.overlayVisible.value) {
            if (down) {
                idleClock.notifyWake()
                swallowPopupKeysUntilUp = true
            }
            return true
        }
        if (!swallowPopupKeysUntilUp) return false
        if (down && repeatCount == 0) {
            swallowPopupKeysUntilUp = false
            return false
        }
        if (action == KeyEvent.ACTION_UP) swallowPopupKeysUntilUp = false
        return true
    }

    fun onInteraction() {
        idleClock.notifyInteraction()
    }

    fun show() {
        _isShowing.value = true
    }

    fun dismiss() {
        _isShowing.value = false
        onInteraction()
    }
}
