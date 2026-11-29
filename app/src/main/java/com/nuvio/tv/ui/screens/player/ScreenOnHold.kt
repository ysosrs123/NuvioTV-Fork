package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.delay

internal const val KEEP_SCREEN_ON_RELEASE_DELAY_MS = 15_000L

/**
 * Each change of keepScreenOn makes the window relayout through a blocking WindowManager call on the main thread.
 * Setting it is immediate; clearing waits, so pauses, seeks and track switches shorter than the delay never touch it.
 * Run inside a LaunchedEffect keyed on the playing state, so a new state cancels a pending clear.
 */
internal suspend fun holdScreenOn(
    active: Boolean,
    isOn: () -> Boolean,
    setOn: (Boolean) -> Unit,
    releaseDelayMs: Long = KEEP_SCREEN_ON_RELEASE_DELAY_MS
) {
    if (active) {
        if (!isOn()) setOn(true)
    } else if (isOn()) {
        delay(releaseDelayMs)
        setOn(false)
    }
}
