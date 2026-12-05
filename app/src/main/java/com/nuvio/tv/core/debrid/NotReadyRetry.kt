package com.nuvio.tv.core.debrid

import kotlinx.coroutines.delay

/**
 * A cached title a Debrid service has only just added can answer with no files or no link for a moment. One budget
 * per resolve, shared by every step that may ask again, so a source that is really gone costs at most
 * [RETRIES] x [DELAY_MS]. The pause is cancellable: a resolve nobody waits for any more stops here.
 */
internal class NotReadyRetry(private var left: Int = RETRIES, private val delayMs: Long = DELAY_MS) {

    /** Waits and returns true while the budget lasts. */
    suspend fun again(): Boolean {
        if (left <= 0) return false
        left--
        delay(delayMs)
        return true
    }

    companion object {
        const val RETRIES = 2
        const val DELAY_MS = 1_200L
    }
}
