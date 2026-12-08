package com.nuvio.tv.updater

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ApkDownloader @Inject constructor(
    okHttpClient: OkHttpClient
) {
    // The shared client's HTTP cache would write the whole APK a second time on slow TV storage.
    private val client: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .cache(null)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    private class State(var total: Long?, var validator: String? = null)

    suspend fun download(
        url: String,
        destinationFile: File,
        expectedSize: Long? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit
    ): Result<File> {
        return runCatching {
            destinationFile.parentFile?.mkdirs()
            if (destinationFile.exists()) destinationFile.delete()

            val state = State(total = expectedSize?.takeIf { it > 0 })
            var furthest = 0L
            var failures = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                var from = destinationFile.length()
                val total = state.total
                if (total != null && from > total) {
                    destinationFile.delete()
                    from = 0L
                }
                if (total != null && from == total && from > 0) break
                try {
                    fetch(url, from, destinationFile, state, onProgress)
                    break
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    val reached = destinationFile.length()
                    if (reached > furthest) {
                        furthest = reached
                        failures = 0
                    }
                    failures++
                    if (failures >= MAX_ATTEMPTS) throw e
                    delay(RETRY_DELAY_MS * failures)
                }
            }
            val length = destinationFile.length()
            check(state.total == null || length == state.total) { "Incomplete update download" }
            onProgress(length, state.total)
            destinationFile
        }.onFailure {
            destinationFile.delete()
            if (it is CancellationException) throw it
        }
    }

    private suspend fun fetch(
        url: String,
        from: Long,
        destinationFile: File,
        state: State,
        onProgress: (Long, Long?) -> Unit
    ) {
        val request = Request.Builder()
            .url(url)
            .apply {
                if (from > 0) {
                    header("Range", "bytes=$from-")
                    state.validator?.let { header("If-Range", it) }
                }
            }
            .build()

        val call = client.newCall(request)
        val cancelOnStop = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { response ->
                val code = response.code
                if (code == 416) {
                    if (state.total != null && from == state.total) return
                    destinationFile.delete()
                    throw IOException("Update download range refused, starting again")
                }
                if (code == 408 || code == 429 || code >= 500) {
                    throw IOException("Update download failed: HTTP $code")
                }
                if (!response.isSuccessful) {
                    error("Download failed: HTTP $code")
                }
                val resumed = from > 0 && code == 206
                if (resumed && contentRangeStart(response.header("Content-Range")) != from) {
                    destinationFile.delete()
                    throw IOException("Update download resumed at the wrong place, starting again")
                }
                if (!resumed) {
                    state.validator = (response.header("ETag")?.takeUnless { it.startsWith("W/") }
                        ?: response.header("Last-Modified"))
                }
                val body = response.body ?: error("Empty download body")
                val start = if (resumed) from else 0L
                val total = if (resumed) {
                    contentRangeTotal(response.header("Content-Range")) ?: state.total
                } else {
                    body.contentLength().takeIf { it > 0 } ?: state.total
                }
                state.total = total

                var downloaded = start
                var reported = start
                body.byteStream().use { input ->
                    FileOutputStream(destinationFile, resumed).use { output ->
                        val buffer = ByteArray(BUFFER_BYTES)
                        try {
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                if (downloaded - reported >= PROGRESS_STEP_BYTES) {
                                    reported = downloaded
                                    onProgress(downloaded, total)
                                }
                            }
                        } catch (e: IOException) {
                            onProgress(downloaded, total)
                            throw e
                        }
                        output.flush()
                    }
                }
                if (total != null && downloaded < total) {
                    onProgress(downloaded, total)
                    throw IOException("Update download stopped at $downloaded of $total bytes")
                }
            }
        } finally {
            cancelOnStop?.dispose()
        }
    }

    companion object {
        private const val BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_STEP_BYTES = 256L * 1024
        private const val READ_TIMEOUT_SECONDS = 30L
        private const val MAX_ATTEMPTS = 6
        private const val RETRY_DELAY_MS = 2_000L

        internal fun contentRangeTotal(header: String?): Long? =
            header?.substringAfterLast('/', "")?.trim()?.toLongOrNull()?.takeIf { it > 0 }

        internal fun contentRangeStart(header: String?): Long? =
            header?.trim()?.removePrefix("bytes")?.trim()?.substringBefore('-')?.trim()?.toLongOrNull()
    }
}
