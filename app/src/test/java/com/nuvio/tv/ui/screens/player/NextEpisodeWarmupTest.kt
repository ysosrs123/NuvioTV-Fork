package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextEpisodeWarmupTest {

    private val started = mutableListOf<Pair<String, Map<String, String>>>()
    private val stopped = mutableListOf<Pair<String, Map<String, String>>>()
    private val warmup = NextEpisodeWarmup(
        start = { url, headers -> started += url to headers },
        stop = { url, headers -> stopped += url to headers }
    )

    private fun stream(
        url: String? = "https://cdn.example.com/show/S01E03.mkv",
        nzbUrl: String? = null,
        ytId: String? = null,
        externalUrl: String? = null
    ) = Stream(
        name = "Source",
        title = null,
        description = null,
        url = url,
        ytId = ytId,
        infoHash = null,
        fileIdx = null,
        externalUrl = externalUrl,
        behaviorHints = null,
        addonName = "Add-on",
        addonLogo = null,
        nzbUrl = nzbUrl
    )

    @Test
    fun `a web link is warmed with its headers`() {
        val headers = mapOf("Authorization" to "Bearer x")
        assertTrue(warmup.begin(stream(), headers))
        assertEquals(listOf("https://cdn.example.com/show/S01E03.mkv" to headers), started)
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun `cancelling the card stops the warm-up`() {
        warmup.begin(stream(), emptyMap())
        warmup.cancel()
        assertEquals(started, stopped)
    }

    @Test
    fun `the hand-over keeps the warmed bytes for the player`() {
        warmup.begin(stream(), emptyMap())
        warmup.handOver()
        warmup.cancel()
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun `cancel without a warm-up does nothing`() {
        warmup.cancel()
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun `the same stream is not warmed twice`() {
        warmup.begin(stream(), emptyMap())
        warmup.begin(stream(), emptyMap())
        assertEquals(1, started.size)
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun `another stream replaces the earlier warm-up`() {
        warmup.begin(stream(), emptyMap())
        warmup.begin(stream(url = "https://cdn.example.com/show/S01E04.mkv"), emptyMap())
        assertEquals(listOf("https://cdn.example.com/show/S01E03.mkv" to emptyMap<String, String>()), stopped)
        assertEquals(2, started.size)
    }

    @Test
    fun `links that open their own way are not warmed`() {
        assertFalse(warmup.begin(stream(url = "http://127.0.0.1:8090/stream/1"), emptyMap()))
        assertFalse(warmup.begin(stream(url = "http://localhost:11470/abc/0"), emptyMap()))
        assertFalse(warmup.begin(stream(url = "magnet:?xt=urn:btih:abc"), emptyMap()))
        assertFalse(warmup.begin(stream(url = null, nzbUrl = "https://indexer.example.com/get.nzb"), emptyMap()))
        assertFalse(warmup.begin(stream(url = null, externalUrl = "https://example.com/watch"), emptyMap()))
        assertFalse(warmup.begin(stream(url = "https://youtube.example.com/v", ytId = "abc"), emptyMap()))
        assertFalse(warmup.begin(stream(url = "  "), emptyMap()))
        assertTrue(started.isEmpty())
    }

    @Test
    fun `auto-play always warms, a press only where the player joins the running fetch`() {
        assertTrue(NextEpisodeWarmup.applies(pressed = false, warmsOnPress = false))
        assertFalse(NextEpisodeWarmup.applies(pressed = true, warmsOnPress = false))
        assertTrue(NextEpisodeWarmup.applies(pressed = true, warmsOnPress = true))
    }

    @Test
    fun `target url is trimmed`() {
        assertEquals("https://cdn.example.com/a.mkv", NextEpisodeWarmup.targetUrl(stream(url = " https://cdn.example.com/a.mkv ")))
        assertNull(NextEpisodeWarmup.targetUrl(stream(url = "ftp://example.com/a.mkv")))
    }
}
