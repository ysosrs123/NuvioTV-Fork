package com.nuvio.tv.ui.screens.player

import android.util.Log
import com.nuvio.tv.data.mediaserver.ServerLink
import com.nuvio.tv.data.mediaserver.ServerLinkSource
import com.nuvio.tv.data.mediaserver.ServerLinks
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.io.InterruptedIOException

/**
 * Keeps a film from a media server running when the server closed its session, for example after a long pause: the
 * refused request is sent once more to a new session's link for the same file. The player keeps its own address and
 * never sees the change. A file of another length is refused as before, so the player starts over with it.
 */
internal class ServerLinkInterceptor(
    /** Reads the viewer does not wait for, such as thumbnails. */
    private val background: Boolean = false,
    private val source: () -> ServerLinkSource? = { ServerLinks.source }
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val links = source() ?: return chain.proceed(request)
        links.subtitleLink(request.url)?.let { return chain.proceed(request.sentTo(it)) }
        val link = links.link(request.url) ?: return chain.proceed(request)
        val response = chain.proceed(request.sentTo(link))
        if (response.code !in CLOSED_CODES) return links.checked(request, link, response)

        val refused = response.use { it.newBuilder().body(it.peekBody(REFUSAL_BYTES)).build() }
        val next = links.renewed(link) ?: return refused
        if (chain.call().isCanceled()) throw IOException("Canceled")
        return links.checked(request, next, chain.proceed(request.sentTo(next)))
    }

    /** OkHttp lets only an IOException out of a request safely. */
    private fun ServerLinkSource.renewed(link: ServerLink): ServerLink? = try {
        runBlocking { renewedLink(link, background) }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        throw InterruptedIOException("Interrupted while asking the media server")
    } catch (error: Exception) {
        Log.w(TAG, "No new session: ${error.javaClass.simpleName}")
        null
    }

    private fun ServerLinkSource.checked(request: Request, link: ServerLink, response: Response): Response {
        val total = if (response.isSuccessful) totalLength(response) else null
        val sameFile = total == null || onLength(link, total)
        if (!link.replaced) return response
        if (!sameFile) {
            response.close()
            return response.newBuilder().code(CHANGED_FILE_CODE).message("Changed file").body(ByteArray(0).toResponseBody()).build()
        }
        // The new link is not a redirect: nothing further up may remember it in place of the player's address.
        return if (response.request.url == link.url) response.newBuilder().request(request).build() else response
    }

    private fun Request.sentTo(link: ServerLink): Request {
        if (!link.replaced) return this
        return newBuilder()
            .url(link.url)
            .tag(Headers::class.java, Headers(link.headers))
            .apply { link.headers.forEach { (name, value) -> header(name, value) } }
            .build()
    }

    private fun totalLength(response: Response): Long? =
        if (response.code == 206) {
            response.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
        } else {
            response.body.contentLength().takeIf { it > 0L }
        }

    /** The new session's own headers, for the clients that put a stream's headers back on every hop. */
    internal class Headers(private val values: Map<String, String>) {
        operator fun get(name: String): String? = values.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    private companion object {
        const val TAG = "ServerLink"
        val CLOSED_CODES = setOf(404, 410)
        const val CHANGED_FILE_CODE = 410
        const val REFUSAL_BYTES = 8L * 1024L
    }
}
