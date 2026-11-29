package com.nuvio.tv.ui.screens.player

import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * One thread for libmpv calls that wait on mpv's core: tearing an instance down, reading track lists and
 * sending playback commands such as pause, seek and track changes.
 * On a stream that stopped delivering those calls can wait many seconds, so they never run on the main thread.
 * Work runs in order, so a new instance created after [awaitIdle] never overlaps the one released before it.
 */
internal class MpvWorker(
    /** Must run its tasks one at a time, in the order given. */
    private val executor: Executor
) {

    private val pending = AtomicInteger(0)
    private val onWorker = ThreadLocal<Boolean>()

    /** True on the worker thread itself, where waiting for the worker would wait on itself. */
    val isWorkerThread: Boolean get() = onWorker.get() == true

    private fun runMarked(task: Runnable) {
        onWorker.set(true)
        try {
            task.run()
        } finally {
            onWorker.remove()
        }
    }

    private val counting = Executor { task ->
        pending.incrementAndGet()
        try {
            executor.execute {
                try {
                    runMarked(task)
                } finally {
                    pending.decrementAndGet()
                }
            }
        } catch (error: Throwable) {
            pending.decrementAndGet()
            throw error
        }
    }

    val dispatcher: CoroutineDispatcher = counting.asCoroutineDispatcher()

    /** True while earlier work, such as a release, has not finished. */
    val isBusy: Boolean get() = pending.get() > 0

    @Volatile private var hungRelease = false

    /**
     * A wait for earlier work ran out: the next MPV start goes elsewhere at once until that work has finished. A marker
     * queued behind it clears the mark, so later healthy work on the worker never counts as the hung release.
     */
    fun noteHungRelease() {
        hungRelease = true
        try {
            executor.execute { hungRelease = false }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    /** True while work a start already gave up waiting for is still running. */
    val stillHung: Boolean get() = hungRelease

    fun release(block: () -> Unit) {
        counting.execute {
            runCatching(block).onFailure { Log.w(TAG, "libmpv release failed: ${it.message}") }
        }
    }

    /** Queues a call to mpv behind everything sent so far; a failure is logged, never thrown. */
    fun post(what: String, block: () -> Unit) {
        counting.execute {
            runCatching(block).onFailure { Log.w(TAG, "libmpv $what failed: ${it.message}") }
        }
    }

    /**
     * Runs [block] on the worker and waits at most [timeoutMs] for it. Null when it failed or was not done in
     * time; it still runs later, so it must not depend on the caller still waiting.
     */
    fun <T : Any> callOrNull(timeoutMs: Long, block: () -> T?): T? {
        if (isWorkerThread) return runCatching(block).getOrNull()
        val task = FutureTask(Callable { block() })
        return try {
            counting.execute(task)
            task.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            null
        } catch (_: ExecutionException) {
            null
        } catch (_: RejectedExecutionException) {
            null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
    }

    /** Queues [answer] behind the work already waiting, uncounted, so [isBusy] does not change; false if refused. */
    fun probe(answer: Runnable): Boolean = runCatching { executor.execute(answer) }.isSuccess

    /** Blocks until everything queued so far has run. Never waits on the worker thread itself. */
    fun awaitIdle() {
        awaitIdle(timeoutMs = Long.MAX_VALUE)
    }

    /** False when the wait ran out first. */
    fun awaitIdle(timeoutMs: Long): Boolean {
        if (!isBusy || isWorkerThread) return true
        val done = CountDownLatch(1)
        executor.execute { done.countDown() }
        return done.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    /**
     * Suspends until everything queued so far has run, at most [timeoutMs]; false when the wait ran out. The marker
     * is completed by the worker but awaited here, so a worker stuck in a release cannot hold the timeout up.
     */
    suspend fun awaitIdleSuspending() {
        awaitIdleSuspending(Long.MAX_VALUE)
    }

    suspend fun awaitIdleSuspending(timeoutMs: Long): Boolean {
        if (!isBusy || isWorkerThread) return true
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        try {
            executor.execute { done.complete(Unit) }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            return false
        }
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { done.await() } != null
    }

    companion object {
        private const val TAG = "MpvWorker"

        val shared: MpvWorker by lazy {
            MpvWorker(Executors.newSingleThreadExecutor { task -> Thread(task, "mpv-worker").apply { isDaemon = true } })
        }
    }
}
