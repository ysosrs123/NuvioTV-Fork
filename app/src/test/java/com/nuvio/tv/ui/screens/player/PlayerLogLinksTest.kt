package com.nuvio.tv.ui.screens.player

import android.net.Uri
import android.util.Log
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException

/** The player's own readers write a link to the log when something fails; none may show a login. */
class PlayerLogLinksTest {
    private val written = ArrayList<String>()

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } answers { written += secondArg<String>(); 0 }
        every { Log.i(any(), any()) } answers { written += secondArg<String>(); 0 }
        every { Log.e(any(), any(), any()) } answers { written += secondArg<String>() + " " + thirdArg<Throwable>().message; 0 }
    }

    @After
    fun tearDown() = unmockkAll()

    private fun assertNoLogin() {
        assertTrue(written.isNotEmpty())
        written.forEach { assertFalse(it, "fake" in it) }
    }

    @Test
    fun `a clip that does not open is logged without the login, in the link and in the error`() {
        val link = "http://tv.example.org/movie/fake%2Fuser/fake%20pass/7.m2ts"
        val address = mockk<Uri> {
            every { scheme } returns "http"
            every { host } returns "tv.example.org"
            every { encodedPath } returns "/movie/fake%2Fuser/fake%20pass/7.m2ts"
        }
        val upstream = mockk<DataSource>(relaxed = true)
        every { upstream.open(any()) } throws IOException("could not read $link")
        assertThrows(IOException::class.java) { BdavM2tsDataSource(upstream).open(DataSpec(address)) }
        assertNoLogin()
        assertTrue(written.toString(), written.any { "/movie/REDACTED/REDACTED/7.m2ts" in it })
    }

    @Test
    fun `a Blu-ray check over http names only the server`() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(404))
            val link = server.url("/fakeuser/fakepass/12").toString()
            assertEquals(null, BlurayPlaylistResolver.probeHttp(link, emptyMap(), OkHttpClient()))
        } finally {
            server.shutdown()
        }
        assertNoLogin()
        assertTrue(written.toString(), written.any { "code=404 host=" in it })
    }

    @Test
    fun `the HLS reader writes no address at all`() {
        val source = File("src/main/java/com/nuvio/tv/ui/screens/player/HlsParameterSetInitDataSource.kt").readText()
        val lines = Regex("""Log\.[a-z]\([^\n]*""").findAll(source).map { it.value }.toList()
        assertTrue(lines.size >= 2)
        lines.forEach { assertFalse(it, Regex("""[uU]ri|, e\)""").containsMatchIn(it)) }
    }
}
