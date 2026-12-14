package com.nuvio.tv.ui.screens.player

import android.util.Log
import com.nuvio.tv.R
import com.nuvio.tv.core.player.thumbnail.SeekThumbnails
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The start-up watchdog is armed only once the player is built. A start that stops before that (a step that never
 * returns, a start dropped on the way) would leave "Preparing" on screen for ever, so this limit covers the steps
 * from "preparing" up to the build. The steps before the build are each capped well below it (frame rate preflight
 * 15 s, Blu-ray playlist probe 8 s, sound return after a switch ~3 s, old player 4 s; the format and Dolby Vision
 * checks read nothing from the network). While the thumbnails screen is up or Arc is in the background the limit
 * waits; it counts a full minute again each time either ends.
 */
internal object PreparingLimit {
    const val LIMIT_MS = 60_000L
    private const val PAUSE_POLL_MS = 500L

    fun shouldFire(
        sameStart: Boolean,
        firstFrame: Boolean,
        errorShown: Boolean,
        inBackground: Boolean,
    ): Boolean = sameStart && !firstFrame && !errorShown && !inBackground

    fun thumbnailsScreenShown(): Boolean = SeekThumbnails.prepareUi.value !is SeekThumbnails.PrepareUi.Hidden

    suspend fun awaitWhile(paused: () -> Boolean) {
        while (paused()) delay(PAUSE_POLL_MS)
    }
}

/** Which start the limit ended, so that start, if it wakes up later, does not build a player behind the error. */
internal class PreparingLimitMark {
    private var armed: Long? = null
    private var fired: Long? = null

    fun arm(generation: Long) {
        armed = generation
        fired = null
    }

    /** True when the limit may end [generation]: it is the start armed and nothing ended it yet. */
    fun fire(generation: Long): Boolean {
        if (armed != generation || fired != null) return false
        fired = generation
        return true
    }

    /** At the player build: true when the limit already ended this start. */
    fun passBuild(generation: Long): Boolean {
        val endedThisStart = fired == generation
        armed = null
        return endedThisStart
    }
}

internal fun PlayerRuntimeController.armPreparingLimit(generation: Long) {
    preparingLimitJob?.cancel()
    preparingLimitMark.arm(generation)
    preparingLimitJob = scope.launch {
        val paused = { PreparingLimit.thumbnailsScreenShown() || isInBackground }
        delay(PreparingLimit.LIMIT_MS)
        while (isActive && paused()) {
            PreparingLimit.awaitWhile(paused)
            delay(PreparingLimit.LIMIT_MS)
        }
        if (!isActive) return@launch
        val state = _uiState.value
        val fire = PreparingLimit.shouldFire(
            sameStart = generation == playbackRecoveryGate.generation,
            firstFrame = hasRenderedFirstFrame,
            errorShown = state.error != null || state.errorCardBeforeSources != null,
            inBackground = isInBackground,
        )
        if (!fire || !preparingLimitMark.fire(generation)) return@launch
        val step = StartSteps.lastStep() ?: "none"
        Log.w(
            PlayerRuntimeController.TAG,
            "PREPARING_LIMIT: no player ${PreparingLimit.LIMIT_MS}ms after preparing, last step=$step " +
                "engine=$currentInternalPlayerEngine phase=$currentLoadingPhase"
        )
        finishStartSteps("preparing_limit $step", failed = true)
        _uiState.update {
            it.copy(
                error = context.getString(R.string.player_error_initialize_failed),
                showLoadingOverlay = false,
                loadingIssueReportVisible = false,
                loadingIssueElapsedMs = 0L
            )
        }
    }
}

/** Stops the limit at the player build; true when it already ended this start, so the build must not go ahead. */
internal fun PlayerRuntimeController.preparingLimitPassed(generation: Long): Boolean {
    preparingLimitJob?.cancel()
    preparingLimitJob = null
    return preparingLimitMark.passBuild(generation)
}

/** A start that gives way to a newer one says where, so a start that just stops can be told from one replaced. */
internal fun PlayerRuntimeController.startSuperseded(generation: Long, where: String): Boolean {
    if (generation == playbackRecoveryGate.generation) return false
    val line = "START_SUPERSEDED: at=$where gen=$generation now=${playbackRecoveryGate.generation}"
    Log.i(PlayerRuntimeController.TAG, line)
    queuePlaybackRawEventLine(line)
    return true
}

internal fun PlayerRuntimeController.startStopped(where: String) {
    val line = "START_STOPPED: at=$where"
    Log.i(PlayerRuntimeController.TAG, line)
    queuePlaybackRawEventLine(line)
}
