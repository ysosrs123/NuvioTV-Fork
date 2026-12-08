package com.nuvio.tv.core.aitranslate

import com.nuvio.tv.core.scout.ask.AskHttpRequest
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class TranslateHttpTransportTest {
    private lateinit var server: MockWebServer

    @Before
    fun start() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stop() {
        server.shutdown()
    }

    @Test
    fun `a redirect is not followed, so the key never goes to another address`() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/elsewhere").toString()))
        val response = TranslateHttpTransport().send(AskHttpRequest(server.url("/v1/chat").toString(), mapOf("Authorization" to "Bearer k"), "{}"))
        assertEquals(302, response.code)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a reply is read up to one megabyte`() = runTest {
        server.enqueue(MockResponse().setBody("x".repeat(1_500_000)))
        val response = TranslateHttpTransport().send(AskHttpRequest(server.url("/v1/chat").toString(), emptyMap(), "{}"))
        assertEquals(1024 * 1024, response.body.length)
    }
}
