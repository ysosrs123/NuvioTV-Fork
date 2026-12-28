package com.nuvio.tv.core.image

import coil3.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The clearing of Home's pictures, started when the player is opened so it runs beside the loading of the player page.
 * The player's build waits for what is left of it, and clears in full itself when there was none or it no longer counts.
 */
internal class EarlyPictureClearing(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    /** Clears everything but the pictures of these addresses, and collects. */
    private val clearAll: (keep: Set<String>) -> Unit,
    /** Drops what was loaded since, without a collection. */
    private val clearRest: (keep: Set<String>) -> Unit,
    /** Bytes in the cache besides the pictures of these addresses. */
    private val heldBesides: (keep: Set<String>) -> Long,
    private val manyOpenFiles: () -> Boolean,
    /** As [clearAll] between two films, where a collection is always worth it: the last film's buffer waits for one. */
    private val clearBetweenFilms: (keep: Set<String>) -> Unit = clearAll,
) {
    enum class Outcome { NONE, JOINED, STILL_RUNNING, AGAIN, LEFT }

    private class Started(val atMs: Long, val keep: Set<String>, val work: Deferred<Unit>)

    @Volatile private var started: Started? = null
    @Volatile private var leftAtMs: Long? = null

    fun start(keep: Set<String>) {
        leftAtMs = null
        started = Started(now(), keep, scope.async { clearAll(keep) })
    }

    /**
     * The last film was stopped for the next one. A collection finds its buffer only once the player has let go of it,
     * so it waits until [bufferBytes] is next to nothing, [LET_GO_MS] at most.
     */
    fun startBetweenFilms(keep: Set<String>, bufferBytes: () -> Long) {
        leftAtMs = null
        started = Started(now(), keep, scope.async {
            withTimeoutOrNull(LET_GO_MS) { while (bufferBytes() > LET_GO_BYTES) delay(LET_GO_STEP_MS) }
            clearBetweenFilms(keep)
        })
    }

    /** The player page closed before its build. */
    fun leave() {
        if (started == null) return
        started = null
        leftAtMs = now()
    }

    /** At the player's build. It counts for one build only; waits [waitMs] at most in all. */
    suspend fun finish(waitMs: Long): Outcome {
        val early = started
        val left = leftAtMs
        started = null
        leftAtMs = null
        if (left != null && now() - left in 0..LEAVING_MS) return Outcome.LEFT
        if (early == null || now() - early.atMs !in 0..COUNTS_FOR_MS) {
            clearInFull(waitMs)
            return Outcome.NONE
        }
        return withTimeoutOrNull(waitMs) {
            early.work.await()
            if (heldBesides(early.keep) > PictureMemoryRelease.FEW_PICTURES_BYTES || manyOpenFiles()) {
                scope.async { clearAll(early.keep) }.await()
                Outcome.AGAIN
            } else {
                clearRest(early.keep)
                Outcome.JOINED
            }
        } ?: Outcome.STILL_RUNNING
    }

    private suspend fun clearInFull(waitMs: Long) {
        val work = scope.async { clearAll(emptySet()) }
        withTimeoutOrNull(waitMs) { work.await() }
    }

    companion object {
        /** A start that takes longer to reach the build clears again: Home may have been back in between. */
        const val COUNTS_FOR_MS = 10_000L
        /** A build of the page just left can still be under way for this long. */
        const val LEAVING_MS = 1_000L
        const val LET_GO_BYTES = 1024L * 1024L
        const val LET_GO_MS = 400L
        const val LET_GO_STEP_MS = 20L
    }
}

internal fun MemoryCache.bytesBesides(keep: Set<String>): Long =
    size - keys.filter { it.key in keep }.sumOf { get(it)?.image?.size ?: 0L }

/** Clears the cache but for the pictures of these addresses. */
internal fun MemoryCache.clearBut(keep: Set<String>) {
    if (keep.isEmpty()) clear() else keys.forEach { if (it.key !in keep) remove(it) }
}
