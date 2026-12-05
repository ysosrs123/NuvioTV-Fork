package com.nuvio.tv.core.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.DefaultAllocator

/**
 * Hands an allocator's idle memory back when its player stops or is released, as media3 does with trimOnReset on.
 * The allocator is built with trimOnReset off so this class decides where that happens: with [deferred] set, the
 * player's teardown calls [trimInBackground] instead, and the main thread no longer waits while the playback thread
 * frees a buffer of up to a gigabyte.
 */
@UnstableApi
class AllocatorStopTrim(
    private val allocator: DefaultAllocator,
    private val background: (Runnable) -> Unit = { work ->
        Thread(work, "AllocatorTrim").apply { isDaemon = true }.start()
    },
    private val settleMs: Long = SETTLE_MS,
    private val stepBytes: Int = STEP_BYTES,
    // A monitor is not fair: without a pause the loop takes the lock straight back before a waiting loader gets it.
    private val betweenSteps: () -> Unit = {
        try {
            Thread.sleep(1L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
) {
    @Volatile var deferred = false

    /** Counts [holdForRelease] calls: a trim started before the latest hold leaves the pool to the trim after it. */
    @Volatile private var holds = 0

    fun onPlayerGone() {
        if (!deferred) allocator.setTargetBufferSize(0)
    }

    /**
     * Before stop() and release() when the screen is left. When the loader lets go of its queues it trims the pool
     * down to the target, holding the allocator lock, and the playback thread then waits on that lock in
     * reset() while the main thread waits for the playback thread. With the target out of reach that trim
     * frees nothing; [trimInBackground] frees the whole pool afterwards.
     */
    fun holdForRelease() {
        synchronized(allocator) {
            deferred = true
            holds++
            allocator.setTargetBufferSize(holdTarget())
        }
    }

    // Media3's trim rounds the target up with (target + piece - 1) / piece: Int.MAX_VALUE would wrap negative and
    // free the whole pool.
    private fun holdTarget(): Int = Int.MAX_VALUE - allocator.individualAllocationLength

    /** Pieces a cancelled load gives back after the first pass are freed by the second. */
    fun trimInBackground() {
        val since = holds
        freeing(allocator)
        try {
            background(Runnable {
                try {
                    freeInSteps(since)
                    if (settleMs > 0L) {
                        try {
                            Thread.sleep(settleMs)
                        } catch (_: InterruptedException) {
                            return@Runnable
                        }
                    }
                    freeInSteps(since)
                } finally {
                    freed(allocator)
                }
            })
        } catch (error: Throwable) {
            // No thread for the trim (a box out of memory): it is not counted as still freeing for ever.
            freed(allocator)
            throw error
        }
    }

    /** Leaving the app: frees what the teardown hands back as it arrives instead of once after a settle. */
    fun trimUntilEmpty(stepMs: Long = EMPTY_STEP_MS, steps: Int = EMPTY_STEPS, pause: (Long) -> Unit = Thread::sleep) {
        freeing(allocator)
        try {
            background(Runnable {
                try {
                    for (step in 0 until steps) {
                        freeInSteps()
                        if (allocator.totalBytesAllocated == 0 && allocator.memoryFootprint.toLong() == 0L) return@Runnable
                        try {
                            pause(stepMs)
                        } catch (_: InterruptedException) {
                            return@Runnable
                        }
                    }
                    freeInSteps()
                } finally {
                    freed(allocator)
                }
            })
        } catch (error: Throwable) {
            // No thread for the trim (a box out of memory): it is not counted as still freeing for ever.
            freed(allocator)
            throw error
        }
    }

    /**
     * Frees the idle pool [stepBytes] at a time, letting go of the allocator lock between steps, and leaves the
     * target at 0. Lowering the target to 0 in one go frees the whole pool under the lock, most of a second for a big
     * buffer, and a loader handing pieces back waits that long. Returns the number of steps.
     * A [holdForRelease] after [since] stops it and puts the hold back: the release that asked for it is running.
     */
    internal fun freeInSteps(since: Int = holds): Int {
        var steps = 0
        while (true) {
            val freed = synchronized(allocator) {
                if (holds != since) return@synchronized 0L
                val idle = allocator.availableBytes
                if (idle <= 0) return@synchronized 0L
                val drop = minOf(idle, stepBytes)
                val before = allocator.memoryFootprint.toLong()
                allocator.setTargetBufferSize(allocator.totalBytesAllocated + idle - drop)
                allocator.trim()
                before - allocator.memoryFootprint.toLong()
            }
            if (freed <= 0L) break
            steps++
            betweenSteps()
        }
        synchronized(allocator) { allocator.setTargetBufferSize(if (holds != since) holdTarget() else 0) }
        return steps
    }

    companion object {
        // Counted: the trim started at Back and the one after the release can run on the same allocator at once.
        private val stillFreeing = java.util.IdentityHashMap<DefaultAllocator, Int>()

        private fun freeing(allocator: DefaultAllocator) {
            synchronized<Unit>(stillFreeing) { stillFreeing[allocator] = (stillFreeing[allocator] ?: 0) + 1 }
        }

        private fun freed(allocator: DefaultAllocator) {
            synchronized<Unit>(stillFreeing) {
                val left = (stillFreeing[allocator] ?: 1) - 1
                if (left <= 0) {
                    stillFreeing.remove(allocator)
                } else {
                    stillFreeing[allocator] = left
                }
            }
        }

        /**
         * Buffer memory a released player is still giving back on its trim thread. The next player counts it as free
         * when it sizes its buffer, as it would the memory of a player it takes over.
         */
        fun stillFreeingBytes(except: DefaultAllocator? = null): Long = synchronized(stillFreeing) {
            stillFreeing.keys.filter { it !== except }.sumOf { it.memoryFootprint.toLong() }
        }

        private const val SETTLE_MS = 2_000L
        /** 256 pieces of 64 KB, as the keeper's own idle trim. */
        private const val STEP_BYTES = 16 * 1024 * 1024
        private const val EMPTY_STEP_MS = 250L
        private const val EMPTY_STEPS = 12
    }
}
