package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.network.ArcProxy
import com.nuvio.tv.core.network.ProxyKind
import com.nuvio.tv.core.network.ProxyProblem
import com.nuvio.tv.core.network.ProxySettings
import com.nuvio.tv.core.network.withStreamProxy
import com.nuvio.tv.core.player.thumbnail.thumbnailHttpClient
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ProxyRefusalIsNamedTest {
    @After
    fun stop() = ArcProxy.set(ProxySettings(), newPassword = "")

    @Test
    fun anHttpsFilmTheProxyDoesNotOpenIsNotTheSourcesFault() = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { door ->
        thread(isDaemon = true) {
            while (true) {
                val from = runCatching { door.accept() }.getOrNull() ?: break
                runCatching { from.use { it.getInputStream().read(ByteArray(4_096)); it.getOutputStream().write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n".toByteArray()) } }
            }
        }
        ArcProxy.set(ProxySettings(true, ProxyKind.HTTP, "127.0.0.1", door.localPort), newPassword = "")
        val client = OkHttpClient.Builder().withStreamProxy().socketFactory(com.nuvio.tv.core.network.PlaybackSocketFactory)
            .eventListenerFactory(PlaybackConnectionEvents).callTimeout(20, TimeUnit.SECONDS).build()
        assertThrows(IOException::class.java) { thumbnailHttpClient(emptyMap()).newCall(Request.Builder().url("https://pictures.example.test/1.jpg").build()).execute() }
        assertNull("a thumbnail says nothing about the film", ArcProxy.problemSince(0))
        assertThrows(IOException::class.java) { client.newCall(Request.Builder().url("https://films.example.test/film.mkv").build()).execute() }
        assertEquals(ProxyProblem.NOT_OPENED, ArcProxy.problemSince(0))
    }
}
