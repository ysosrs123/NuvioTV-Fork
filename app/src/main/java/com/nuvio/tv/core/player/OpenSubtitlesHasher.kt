package com.nuvio.tv.core.player

import android.os.SystemClock
import com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * OpenSubtitles file hash: file size plus the little-endian 64-bit word sums of the first and last 64 KB,
 * wrapping at 64 bits. Read from a playback URL with two range requests.
 */
object OpenSubtitlesHasher {

    const val CHUNK_BYTES = 65536
    private const val CACHE_SIZE = 32
    private const val FAILURE_HOLD_MS = 120_000L
    private const val CONNECT_TIMEOUT_MS = 3_000L
    private const val READ_TIMEOUT_MS = 3_000L
    private const val CALL_TIMEOUT_MS = 6_000L
    private val CONTENT_RANGE = Regex("""bytes\s+(\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)

    data class Result(val hash: String, val fileSize: Long)

    internal var clockMs: () -> Long = { SystemClock.elapsedRealtime() }

    private val cache = object : LinkedHashMap<String, Deferred<Result?>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Deferred<Result?>>) = size > CACHE_SIZE
    }
    private val failedAt = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>) = size > CACHE_SIZE
    }

    fun hashOf(fileSize: Long, head: ByteArray, tail: ByteArray): String =
        "%016x".format(fileSize + wordSum(head) + wordSum(tail))

    internal fun wordSum(bytes: ByteArray): Long {
        var sum = 0L
        var i = 0
        while (i < bytes.size) {
            var word = 0L
            for (b in 0 until 8) {
                val at = i + b
                if (at < bytes.size) word = word or ((bytes[at].toLong() and 0xFF) shl (8 * b))
            }
            sum += word
            i += 8
        }
        return sum
    }

    /** Plain http(s) files only: no playlists, no local sidecars (torrent, Usenet) that would fetch the tail first. */
    fun canHash(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        val host = parsed.host.lowercase()
        if (host == "localhost" || host.startsWith("127.") || host == "::1" || host == "0.0.0.0") return false
        val path = parsed.encodedPath.lowercase()
        return !(path.endsWith(".m3u8") || path.endsWith(".m3u") || path.endsWith(".mpd"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun cached(url: String): Result? = synchronized(cache) { cache[url] }
        ?.takeIf { it.isCompleted && !it.isCancelled }
        ?.getCompleted()

    /**
     * Starts the hash in [scope] (or joins one already running for this URL) and waits at most [waitMs]. A hash
     * that arrives later stays in the cache for the next subtitle fetch of the same link; a link that gave no hash
     * is not tried again for two minutes. Closing [scope] cancels the requests.
     */
    suspend fun computeWithin(
        url: String,
        headers: Map<String, String>,
        waitMs: Long,
        scope: CoroutineScope,
        clientFactory: () -> OkHttpClient = { PlayerPlaybackNetworking.createHttpClient(headers) }
    ): Result? {
        if (url.toHttpUrlOrNull() == null) return null
        val job = synchronized(cache) {
            cached(url)?.let { return it }
            val failed = failedAt[url]
            if (failed != null && clockMs() - failed < FAILURE_HOLD_MS) return null
            val known = cache[url]
            if (known != null && !known.isCompleted && !known.isCancelled) {
                known
            } else {
                scope.async(Dispatchers.IO) {
                    compute(url, headers, clientFactory).also { result ->
                        if (result == null) synchronized(cache) { failedAt[url] = clockMs() }
                    }
                }.also { cache[url] = it }
            }
        }
        return try {
            withTimeoutOrNull(waitMs) { job.await() }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    internal fun clearCache() = synchronized(cache) {
        cache.clear()
        failedAt.clear()
    }

    internal suspend fun compute(url: String, headers: Map<String, String>, clientFactory: () -> OkHttpClient): Result? {
        if (refusesRanges(url, headers)) return null
        return try {
            val client = clientFactory().newBuilder()
                .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .callTimeout(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build()
            val (head, fileSize) = readRange(client, url, headers, 0L) ?: return null
            val tailStart = maxOf(0L, fileSize - CHUNK_BYTES)
            val tail = if (tailStart == 0L) head else readRange(client, url, headers, tailStart)
                ?.takeIf { it.second == fileSize }?.first ?: return null
            Result(hashOf(fileSize, head, tail), fileSize)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun refusesRanges(url: String, headers: Map<String, String>): Boolean = try {
        PlayerMediaSourceFactory.getProbeInfo(url, headers)?.acceptsRanges == false
    } catch (_: Throwable) {
        false
    }

    /** One 64 KB window starting at [start]; null unless the server answers 206 for exactly that window. */
    private suspend fun readRange(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String>,
        start: Long
    ): Pair<ByteArray, Long>? {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> if (!k.equals("Range", ignoreCase = true)) builder.header(k, v) }
        if (headers.none { it.key.equals("User-Agent", ignoreCase = true) }) {
            builder.header("User-Agent", PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
        }
        builder.header("Range", "bytes=$start-${start + CHUNK_BYTES - 1}")
        builder.header("Accept-Encoding", "identity")
        val call = client.newCall(builder.build())
        return call.await { response ->
            if (response.code != 206) return@await null
            val range = CONTENT_RANGE.find(response.header("Content-Range").orEmpty()) ?: return@await null
            val first = range.groupValues[1].toLong()
            val total = range.groupValues[3].toLong()
            if (first != start || total <= 0L) return@await null
            val expected = minOf(CHUNK_BYTES.toLong(), total - start).toInt()
            val stream = response.body?.byteStream() ?: return@await null
            val bytes = ByteArray(expected)
            var read = 0
            while (read < expected) {
                val n = stream.read(bytes, read, expected - read)
                if (n < 0) return@await null
                read += n
            }
            bytes to total
        }
    }

    /** Runs the call and reads its reply off the caller's thread; cancelling the coroutine cancels the call. */
    private suspend fun <T> Call.await(read: (Response) -> T): T = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val value = try {
                    response.use(read)
                } catch (e: Exception) {
                    cont.resumeWithException(e)
                    return
                }
                cont.resume(value)
            }
        })
    }
}
