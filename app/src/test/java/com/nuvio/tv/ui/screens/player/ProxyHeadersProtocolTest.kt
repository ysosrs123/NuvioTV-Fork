package com.nuvio.tv.ui.screens.player

import okhttp3.Protocol
import org.junit.Assert.assertEquals
import org.junit.Test

class ProxyHeadersProtocolTest {

    private val baseInterceptors = PlayerPlaybackNetworking.createHttpClient().interceptors.size

    @Test
    fun `clients without proxy headers stay on http 1_1 with no retry interceptor`() {
        val client = PlayerPlaybackNetworking.createHttpClient()
        assertEquals(listOf(Protocol.HTTP_1_1), client.protocols)
        assertEquals(baseInterceptors, client.interceptors.size)
    }

    @Test
    fun `a range only header does not add the http 2 retry`() {
        val client = PlayerPlaybackNetworking.createHttpClient(mapOf("Range" to "bytes=0-"))
        assertEquals(listOf(Protocol.HTTP_1_1), client.protocols)
        assertEquals(baseInterceptors, client.interceptors.size)
    }

    @Test
    fun `the playback stream client with proxy headers stays on http 1_1 and adds exactly one retry interceptor`() {
        val client = PlayerPlaybackNetworking.createPlaybackStreamClient(mapOf("Referer" to "https://example.com/"))
        assertEquals(listOf(Protocol.HTTP_1_1), client.protocols)
        assertEquals(1, client.interceptors.count { it.javaClass.simpleName == "Http2On403Interceptor" })
    }

    @Test
    fun `the playback stream client without proxy headers has no retry interceptor`() {
        val client = PlayerPlaybackNetworking.createPlaybackStreamClient(emptyMap())
        assertEquals(baseInterceptors, client.interceptors.size)
    }

    @Test
    fun `a general client with proxy headers has no retry interceptor`() {
        val client = PlayerPlaybackNetworking.createHttpClient(mapOf("Referer" to "https://example.com/"))
        assertEquals(listOf(Protocol.HTTP_1_1), client.protocols)
        assertEquals(0, client.interceptors.count { it.javaClass.simpleName == "Http2On403Interceptor" })
    }

    @Test
    fun `a client built on a general client inherits no retry interceptor`() {
        val derived = PlayerPlaybackNetworking.createHttpClient(mapOf("Cookie" to "a=b")).newBuilder().build()
        assertEquals(0, derived.interceptors.count { it.javaClass.simpleName == "Http2On403Interceptor" })
    }

    @Test
    fun `clients without proxy headers have no retry interceptor`() {
        val client = PlayerPlaybackNetworking.createHttpClient()
        assertEquals(0, client.interceptors.count { it.javaClass.simpleName == "Http2On403Interceptor" })
    }

    @Test
    fun `withHttp2On403Fallback keeps http 1_1 primary protocol and adds retry interceptor`() {
        val base = PlayerPlaybackNetworking.playbackHttpClient
        val wrapped = PlayerPlaybackNetworking.withHttp2On403Fallback(base)
        assertEquals(listOf(Protocol.HTTP_1_1), wrapped.protocols)
        assertEquals(base.interceptors.size + 1, wrapped.interceptors.size)
    }
}
