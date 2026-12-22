package com.nuvio.tv.core.usenet

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Built-in Usenet searches per title: how many are running and when the last one ended. A title with
 * no search since a moment has not answered since then, so a list waiting for Usenet keeps waiting.
 */
class UsenetSearchTracker(private val clock: () -> Long) {
    private class State {
        val running = AtomicInteger()
        @Volatile var endedAt = Long.MIN_VALUE
    }

    private val states = ConcurrentHashMap<String, State>()

    fun started(key: String) {
        states.computeIfAbsent(key) { State() }.running.incrementAndGet()
    }

    fun ended(key: String) {
        val state = states[key] ?: return
        state.endedAt = clock()
        state.running.updateAndGet { (it - 1).coerceAtLeast(0) }
    }

    fun running(key: String): Boolean = (states[key]?.running?.get() ?: 0) > 0

    /** A search for [key] ended at or after [sinceMs] and none is still running. */
    fun answeredSince(key: String, sinceMs: Long): Boolean {
        val state = states[key] ?: return false
        return state.running.get() == 0 && state.endedAt >= sinceMs
    }
}
