package com.nuvio.tv.ui.screens.player

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.ByteBufferDataReader
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.nuvio.tv.core.player.dvmkv.IndexJumpWatch
import com.nuvio.tv.core.util.findCause
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The MKV index jump to the far end of the file gets a short wait for its first byte. A server that
 * holds that request would otherwise keep the start waiting for the whole read timeout before the
 * extractor gives up on the index. Every other open and read goes straight through.
 */
@OptIn(UnstableApi::class)
internal class IndexJumpDeadlineDataSource(
    private val upstreamFactory: DataSource.Factory,
    private val deadlineMs: Long,
    private val executor: ExecutorService = workers
) : DataSource, ByteBufferDataReader {

    private val transferListeners = mutableListOf<TransferListener>()
    private var upstream: DataSource = upstreamFactory.createDataSource()
    private var head: ByteArray? = null
    private var headOffset = 0
    private var headLength = 0

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners += transferListener
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        head = null
        if (!IndexJumpWatch.takeExpected(dataSpec.position)) return upstream.open(dataSpec)
        val source = upstream
        val startNs = System.nanoTime()
        val length = withinDeadline(source, dataSpec.position, startNs) { source.open(dataSpec) }
        val buffer = ByteArray(HEAD_BYTES)
        val read = withinDeadline(source, dataSpec.position, startNs) { source.read(buffer, 0, buffer.size) }
        head = buffer
        headOffset = 0
        headLength = read
        return length
    }

    private fun <T> withinDeadline(source: DataSource, position: Long, startNs: Long, work: () -> T): T {
        val state = AtomicInteger(RUNNING)
        val closeLock = Any()
        val task = executor.submit(Callable {
            try {
                work()
            } finally {
                // Given up meanwhile: the caller's close may have come before the open finished and
                // done nothing, so the source is closed here once its open or read has returned.
                if (!state.compareAndSet(RUNNING, DONE)) closeGuarded(source, closeLock)
            }
        })
        val leftMs = deadlineMs - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
        try {
            return task.get(leftMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            if (!state.compareAndSet(RUNNING, ABANDONED)) return finished(task, position)
            task.cancel(true)
            // A read stuck on the socket ignores the interrupt; closing drops the connection now
            // instead of holding it, and a slot of the server's connection limit, until the read timeout.
            closeGuarded(source, closeLock)
            replaceUpstream()
            IndexJumpWatch.gaveUp(position)
            Log.w(TAG, "index jump to byte $position: no data after $deadlineMs ms, giving up")
            throw IndexJumpGivenUpException(
                "index jump: no data after $deadlineMs ms",
                SocketTimeoutException("index jump: no data after $deadlineMs ms")
            )
        } catch (e: InterruptedException) {
            if (state.compareAndSet(RUNNING, ABANDONED)) {
                task.cancel(true)
                closeGuarded(source, closeLock)
                replaceUpstream()
            }
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        } catch (e: ExecutionException) {
            throw refused(e, position)
        }
    }

    private fun <T> finished(task: java.util.concurrent.Future<T>, position: Long): T =
        try {
            task.get()
        } catch (e: ExecutionException) {
            throw refused(e, position)
        }

    /** A far end that fails outright gives no index either: the film starts by estimate. */
    private fun refused(e: ExecutionException, position: Long): Throwable {
        val cause = asIoException(e)
        IndexJumpWatch.gaveUp(position)
        Log.w(TAG, "index jump to byte $position failed: ${cause.javaClass.simpleName}, giving up")
        return if (cause is IOException) IndexJumpGivenUpException("index jump failed: ${cause.message}", cause) else cause
    }

    private fun asIoException(e: ExecutionException): Throwable = when (val cause = e.cause) {
        is IOException, is RuntimeException, is Error -> cause
        else -> IOException(cause)
    }

    /** The old source may still be busy on a worker and is never used again. */
    private fun replaceUpstream() {
        upstream = upstreamFactory.createDataSource().also { fresh ->
            transferListeners.forEach(fresh::addTransferListener)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val held = head ?: return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (headLength == C.RESULT_END_OF_INPUT) {
            head = null
            return C.RESULT_END_OF_INPUT
        }
        val n = minOf(length, headLength - headOffset)
        System.arraycopy(held, headOffset, buffer, offset, n)
        consumeHead(n)
        return n
    }

    override fun supportsByteBufferRead(): Boolean =
        upstream.let { it is ByteBufferDataReader && it.supportsByteBufferRead() }

    override fun read(buffer: ByteBuffer, length: Int): Int {
        val held = head ?: return (upstream as ByteBufferDataReader).read(buffer, length)
        if (length == 0) return 0
        if (headLength == C.RESULT_END_OF_INPUT) {
            head = null
            return C.RESULT_END_OF_INPUT
        }
        val n = minOf(length, headLength - headOffset)
        buffer.put(held, headOffset, n)
        consumeHead(n)
        return n
    }

    private fun consumeHead(n: Int) {
        headOffset += n
        if (headOffset >= headLength) head = null
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        head = null
        upstream.close()
    }

    class Factory(
        private val upstream: DataSource.Factory,
        private val deadlineMs: Long
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = IndexJumpDeadlineDataSource(upstream, deadlineMs)
    }

    companion object {
        private const val TAG = "IndexJumpDeadline"
        private const val RUNNING = 0
        private const val DONE = 1
        private const val ABANDONED = 2
        private const val HEAD_BYTES = 16 * 1024
        const val PUBLIC_DEADLINE_MS = 15_000L
        const val HOME_DEADLINE_MS = 5_000L
        const val USENET_DEADLINE_MS = 10_000L

        private val workers: ExecutorService = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "IndexJumpOpen").apply { isDaemon = true }
        }

        /**
         * Public servers (Debrid) keep the 15 s of their read timeout: a cold far end can take that long and
         * still bring the real index. Servers on the home network answer at once when they answer at all.
         * Loopback engines (torrents, the built-in Usenet engine) keep their long wait: a piece or an article
         * at the end of the file can take a while to arrive and still be on its way.
         */
        fun deadlineMsFor(url: String): Long? {
            if (PlayerMediaSourceFactory.isLoopbackUrl(url)) return null
            if (SlowStartServer.isUsenet(url)) return USENET_DEADLINE_MS
            if (!SlowStartServer.matches(url)) return PUBLIC_DEADLINE_MS
            val host = url.trim().toHttpUrlOrNull()?.host
            // The rest of the slow-start servers are links named as Usenet by their add-on.
            return if (host != null && SlowStartServer.isLocalHost(host)) HOME_DEADLINE_MS else USENET_DEADLINE_MS
        }

        const val GIVEN_UP_RETRY_DELAY_MS = 750L

        /**
         * The first failure of a load on a given-up index jump is retried, even for a refusal the policy
         * would otherwise end the playback on: the retry goes back to the start of the file, not to the
         * far end. Later failures of that load follow the normal policy.
         */
        fun retryDelayMsAfterGiveUp(error: Throwable, errorCount: Int): Long? =
            if (errorCount == 1 && error.findCause<IndexJumpGivenUpException>() != null) GIVEN_UP_RETRY_DELAY_MS else null

        /**
         * The caller (on give-up) and the worker (when its open or read returns) both close an abandoned
         * source: never at the same time, and the worker's close still comes after a caller's close that
         * found nothing open yet.
         */
        private fun closeGuarded(source: DataSource, lock: Any) {
            synchronized(lock) { closeQuietly(source) }
        }

        private fun closeQuietly(source: DataSource) {
            try {
                source.close()
            } catch (_: Exception) {
            }
        }
    }
}

/**
 * The far end of an MKV index jump gave nothing in time or failed: the extractor starts by estimate
 * on the next attempt, so the load is retried once whatever the cause says.
 */
internal class IndexJumpGivenUpException(message: String, cause: IOException) : IOException(message, cause)
