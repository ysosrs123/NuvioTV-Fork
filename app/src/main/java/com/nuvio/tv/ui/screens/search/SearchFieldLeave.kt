package com.nuvio.tv.ui.screens.search

/**
 * Closing the on-screen keyboard can drop the search field's focus, which then lands in the recent searches. A focus
 * that went there with no arrow or OK pressed was not the viewer's doing and goes back to the field.
 */
internal class SearchFieldLeave {
    private var focused = false
    private var leftAtMs = NEVER
    private var keyAtMs = NEVER

    fun keyPressed(nowMs: Long) {
        keyAtMs = nowMs
    }

    fun fieldFocusChanged(nowFocused: Boolean, nowMs: Long) {
        if (focused && !nowFocused) leftAtMs = nowMs
        focused = nowFocused
    }

    fun wasNotTheViewer(nowMs: Long): Boolean =
        leftAtMs != NEVER && nowMs - leftAtMs <= WINDOW_MS && (keyAtMs == NEVER || leftAtMs - keyAtMs > WINDOW_MS)

    private companion object {
        const val NEVER = Long.MIN_VALUE
        const val WINDOW_MS = 400L
    }
}
