package com.nuvio.tv.ui.screens.player

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.ByteBufferDataReader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference

/**
 * Pins the resolved HTTP(S) target after a progressive stream follows a redirect so subsequent
 * byte-range opens (e.g. MKV Cues, MP4 moov, resume/user seeks) go straight to the serving CDN
 * instead of repeating the redirector round-trip on every open.
 *
 * If a pinned open fails with a non-cancellation [IOException] (e.g. expired signed URL, 403/410,
 * CDN edge error, or socket timeout), the pin is cleared and the open transparently falls back to
 * [requestedUrl], re-pinning the fresh redirect target if one is returned.
 */
@OptIn(UnstableApi::class)
internal class RedirectPinningDataSource private constructor(
    private val upstream: DataSource,
    private val requestedUrl: String,
    private val requestedHttpUrl: HttpUrl?,
    private val hasSensitiveAuthHeaders: Boolean,
    private val pinnedUri: AtomicReference<Uri?>,
    private val askOnceWhenLimited: Boolean
) : DataSource by upstream, ByteBufferDataReader {

    // Interface delegation only covers DataSource, so forward ByteBufferDataReader explicitly
    // for downstream callers (e.g. VOD cache / buffered readers).
    override fun supportsByteBufferRead(): Boolean =
        upstream is ByteBufferDataReader && upstream.supportsByteBufferRead()

    override fun read(buffer: ByteBuffer, length: Int): Int =
        (upstream as ByteBufferDataReader).read(buffer, length)

    override fun open(dataSpec: DataSpec): Long {
        if (!matchesRequestedUrl(dataSpec.uri)) {
            return upstream.open(dataSpec)
        }

        val candidate = pinnedUri.get()
        if (candidate != null) {
            val pinnedSpec = dataSpec.buildUpon().setUri(candidate).setCustomData(PINNED).build()
            try {
                val length = upstream.open(pinnedSpec)
                maybePinResolvedUri(upstream.uri)
                return length
            } catch (e: IOException) {
                if (isOpenCancellation(e)) throw e
                pinnedUri.compareAndSet(candidate, null)
                if (askOnceWhenLimited && isLimit(e)) throw e
                runCatching { upstream.close() }
                Log.w(TAG, "Pinned redirect open failed (${e.javaClass.simpleName}); falling back to requested URL")
            }
        }

        val length = upstream.open(dataSpec)
        maybePinResolvedUri(upstream.uri)
        return length
    }

    private fun matchesRequestedUrl(uri: Uri): Boolean {
        val uriString = uri.toString()
        if (uriString == requestedUrl) return true
        val canonicalRequested = requestedHttpUrl?.toString() ?: return false
        return uriString.toHttpUrlOrNull()?.toString() == canonicalRequested
    }

    private fun maybePinResolvedUri(resolvedUri: Uri?) {
        if (resolvedUri != null && mayPin(resolvedUri, requestedUrl, requestedHttpUrl, hasSensitiveAuthHeaders)) {
            pinnedUri.set(resolvedUri)
        }
    }

    /** [askOnceWhenLimited]: a server that says "too many requests" isn't asked again at once through the link. */
    class Factory(
        private val upstream: DataSource.Factory,
        private val requestedUrl: String,
        requestHeaders: Map<String, String> = emptyMap(),
        private val askOnceWhenLimited: Boolean = false
    ) : DataSource.Factory {
        private val requestedHttpUrl: HttpUrl? = requestedUrl.toHttpUrlOrNull()
        private val hasSensitiveAuthHeaders: Boolean = requestHeaders.keys.any { key ->
            key.equals("Authorization", ignoreCase = true) || key.equals("Cookie", ignoreCase = true)
        }
        private val pinnedUri = AtomicReference<Uri?>(null)

        /** The address the early fetch was served from; an address found since then stays. */
        fun startAt(servedFrom: Uri) {
            if (mayPin(servedFrom, requestedUrl, requestedHttpUrl, hasSensitiveAuthHeaders)) {
                pinnedUri.compareAndSet(null, servedFrom)
            }
        }

        override fun createDataSource(): DataSource =
            RedirectPinningDataSource(
                upstream = upstream.createDataSource(),
                requestedUrl = requestedUrl,
                requestedHttpUrl = requestedHttpUrl,
                hasSensitiveAuthHeaders = hasSensitiveAuthHeaders,
                pinnedUri = pinnedUri,
                askOnceWhenLimited = askOnceWhenLimited
            )
    }

    companion object {
        private const val TAG = "RedirectPinningDS"

        /** Marks a request to a pinned address, which stays out of the log. */
        val PINNED = Any()

        private fun isLimit(e: IOException): Boolean =
            generateSequence<Throwable>(e) { it.cause }.take(16)
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                .any { it.responseCode == 429 || it.responseCode == 503 }

        private fun mayPin(resolved: Uri, requestedUrl: String, requested: HttpUrl?, sensitive: Boolean): Boolean {
            val target = resolved.toString().toHttpUrlOrNull() ?: return false
            if (requested != null && target.toString() == requested.toString()) return false
            if (resolved.toString() == requestedUrl) return false
            return !sensitive || sameOrigin(requested, target)
        }

        internal fun isHttpUrl(url: String): Boolean {
            val scheme = url.toHttpUrlOrNull()?.scheme ?: return false
            return scheme == "http" || scheme == "https"
        }

        private fun sameOrigin(a: HttpUrl?, b: HttpUrl): Boolean =
            a != null && a.scheme == b.scheme && a.host == b.host && a.port == b.port

        internal fun isOpenCancellation(throwable: Throwable): Boolean {
            if (Thread.currentThread().isInterrupted) return true
            var current: Throwable? = throwable
            var depth = 0
            while (current != null && depth < 16) {
                if (current is InterruptedException) return true
                if (current is InterruptedIOException && current !is SocketTimeoutException) return true
                if (current is IOException && current.message.equals("Canceled", ignoreCase = true)) return true
                current = current.cause
                depth++
            }
            return false
        }
    }
}
