package com.nuvio.tv.core.plugin

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginCallsTest {
    private val client = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()

    @Test
    fun `a cancelled plugin stops at once although its request blocks`() = MockWebServer().use { server ->
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val url = server.url("/slow")
        runBlocking {
            val calls = PluginCalls()
            val job = launch(Dispatchers.IO) {
                calls.stoppedWhenCancelled {
                    val call = client.newCall(Request.Builder().url(url).build())
                    calls.add(call)
                    runCatching { call.execute().close() }
                }
            }
            server.takeRequest(5, TimeUnit.SECONDS)
            delay(50)
            job.cancel()
            withTimeout(5_000) { job.join() }
        }
    }

    @Test
    fun `a request made after the stop is cancelled too`() {
        val calls = PluginCalls()
        calls.stop()
        val late = client.newCall(Request.Builder().url("https://example.com/").build())
        calls.add(late)
        assertTrue(late.isCanceled())
    }

    @Test
    fun `a plugin that finishes returns its result`() = runBlocking {
        val calls = PluginCalls()
        val running = client.newCall(Request.Builder().url("https://example.com/").build())
        val result = calls.stoppedWhenCancelled {
            calls.add(running)
            assertFalse(running.isCanceled())
            "done"
        }
        assertEquals("done", result)
    }
}
