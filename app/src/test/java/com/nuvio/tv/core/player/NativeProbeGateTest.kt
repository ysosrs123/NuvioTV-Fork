package com.nuvio.tv.core.player

import java.io.File
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NativeProbeGateTest {
    private val proven = mutableSetOf<String>()

    @Before
    @After
    fun clear() {
        NativeProbeGate.clearForTest()
    }

    private fun address(url: String): String? = NativeProbeGate.checkedAddress(url) { it in proven }

    /** Arc's own request for the first address, answered by the last one after redirects through the others. */
    private fun ask(vararg hops: String, code: Int = 206) {
        val client = OkHttpClient.Builder().addInterceptor(NativeProbeGate.recorder).addInterceptor {
            hops.fold<String, Response?>(null) { prior, hop ->
                val last = hop == hops.last()
                Response.Builder().request(Request.Builder().url(hop).build()).protocol(Protocol.HTTP_1_1).message("")
                    .code(if (last) code else 302).priorResponse(prior)
                    .apply { if (last) body(ByteArray(0).toResponseBody()) }
                    .build()
            }!!
        }.build()
        client.newCall(Request.Builder().url(hops.first()).build()).execute().close()
    }

    @Test
    fun aFilmsAddressStaysClosedUntilArcsOwnRequestWasAnswered() {
        proven += "films.example"
        assertNull(address("https://films.example/a.mkv"))
        ask("https://films.example/a.mkv", code = 404)
        assertNull(address("https://films.example/a.mkv"))
        ask("https://films.example/a.mkv")
        assertEquals("https://films.example/a.mkv", address("https://films.example/a.mkv"))
        assertNull(address("https://films.example/b.mkv"))
    }

    @Test
    fun aRequestThatFailedOpensNothing() {
        val client = OkHttpClient.Builder().addInterceptor(NativeProbeGate.recorder)
            .addInterceptor { throw IOException("refused") }.build()
        runCatching { client.newCall(Request.Builder().url("https://films.example/a.mkv").build()).execute() }
        proven += "films.example"
        assertNull(address("https://films.example/a.mkv"))
    }

    @Test
    fun aServerThatDidNotProveItselfStaysClosedAndClosesAgainAfterARefusal() {
        ask("https://films.example/a.mkv")
        assertNull(address("https://films.example/a.mkv"))
        proven += "films.example"
        assertEquals("https://films.example/a.mkv", address("https://films.example/a.mkv"))
        proven -= "films.example"
        assertNull(address("https://films.example/a.mkv"))
    }

    @Test
    fun afterARedirectTheServerThatIsReallyAskedCounts() {
        proven += "films.example"
        ask("https://films.example/a.mkv", "https://cdn.example/x")
        assertNull(address("https://films.example/a.mkv"))
        ask("http://plain.example/a.mkv", "https://cdn.example/y")
        assertNull(address("http://plain.example/a.mkv"))

        proven += "cdn.example"
        assertEquals("https://cdn.example/x", address("https://films.example/a.mkv"))
        assertEquals("https://cdn.example/y", address("http://plain.example/a.mkv"))
    }

    @Test
    fun filesAndTheBoxsOwnAddressesAreAlwaysOpen() {
        listOf("/sdcard/a.mkv", "content://x/1", "file:///a.mkv", "http://127.0.0.1:9000/a.mkv", "http://localhost:9000/a")
            .forEach { assertEquals(it, address(it)) }
    }

    @Test
    fun aSecureAddressArcCannotReadOrOnTheBoxItselfStaysClosed() {
        listOf(
            "https://films.example:99999/a.mkv", "HTTPS://films example/a.mkv", "hls+https://films.example/a.mkv",
            "tls://films.example/a.mkv", "https://127.0.0.1:8443/a.mkv", "https://localhost:8443/a.mkv"
        ).forEach { assertNull(it, address(it)) }
    }

    @Test
    fun nextLibNeverGetsASecureAddress() {
        fun forNextLib(url: String) = NativeProbeGate.addressForNextLib(url) { it in proven }
        proven += listOf("films.example", "cdn.example")
        ask("https://films.example/a.mkv")
        ask("http://plain.example/b.mkv", "https://cdn.example/b")
        ask("https://films.example/c.mkv", "http://plain.example/c")
        ask("http://plain.example/d.mkv")

        assertEquals("https://films.example/a.mkv", address("https://films.example/a.mkv"))
        assertNull(forNextLib("https://films.example/a.mkv"))
        assertNull(forNextLib("HTTPS://films.example/a.mkv"))
        assertNull(forNextLib("http://plain.example/b.mkv"))
        assertEquals("http://plain.example/c", forNextLib("https://films.example/c.mkv"))
        assertEquals("http://plain.example/d.mkv", forNextLib("http://plain.example/d.mkv"))
        assertNull(forNextLib("http://plain.example/e.mkv"))
        listOf("/sdcard/a.mkv", "content://x/1", "http://127.0.0.1:9000/a.mkv").forEach { assertEquals(it, forNextLib(it)) }
    }

    @Test
    fun bothNativeReadersAskBeforeTheyOpenAnAddress() {
        val source = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
            .resolve("com/nuvio/tv/core/player/FrameRateUtils.kt").readText()
        val nextLib = source.substringAfter("private fun detectFrameRateWithNextLib(")
        assertTrue(nextLib.indexOf("NativeProbeGate.addressForNextLib(candidateUrl)") in 1 until nextLib.indexOf("MediaInfoBuilder()"))
        val extractor = source.substringAfter("private fun detectFrameRateWithExtractor(")
        assertTrue(extractor.indexOf("NativeProbeGate.checkedAddress(sourceUrl) == null") in 1 until extractor.indexOf("MediaExtractor()"))
        assertTrue("add(0, NativeProbeGate.recorder)" in source.substringAfter("private val probeHttpClient").substringBefore(".build()"))
    }
}
