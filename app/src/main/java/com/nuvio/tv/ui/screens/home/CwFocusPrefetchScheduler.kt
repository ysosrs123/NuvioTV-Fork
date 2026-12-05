package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Continue watching focus pre-fetch timing. A card is searched only after focus rests on it for
 * [restMs]. One search runs at a time and is never cancelled by a focus move; a card that settles
 * meanwhile becomes the single pending target and starts when the running search ends.
 * Main-thread confined, like the Home focus callbacks.
 */
internal class CwFocusPrefetchScheduler<T : Any>(
    private val scope: CoroutineScope,
    private val restMs: Long,
    private val search: suspend (T) -> Unit
) {
    private var lastFocused: T? = null
    private var restJob: Job? = null
    private var runner: Job? = null
    private var running: T? = null
    private var pending: T? = null

    fun onFocused(target: T) {
        if (target == lastFocused) return
        lastFocused = target
        restJob?.cancel()
        restJob = scope.launch {
            delay(restMs)
            settle(target)
        }
    }

    /** Leaving Home: forget the resting card and the pending target; a started search is left alone. */
    fun clearPending() {
        restJob?.cancel()
        restJob = null
        lastFocused = null
        pending = null
    }

    private fun settle(target: T) {
        if (runner?.isActive == true) {
            pending = if (target == running) null else target
            return
        }
        runner = scope.launch {
            var next: T? = target
            try {
                while (next != null) {
                    running = next
                    try {
                        search(next)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                    next = pending
                    pending = null
                }
            } finally {
                running = null
            }
        }
    }
}
