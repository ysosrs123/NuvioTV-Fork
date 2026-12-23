package com.nuvio.tv.core.player

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RangeIgnoringLinksTest {
    @After
    fun tearDown() = RangeIgnoringLinks.clear()

    @Test
    fun `a whole file for a range past the start proves the server ignores ranges`() {
        assertTrue(RangeIgnoringLinks.answerIgnoresRange("bytes=18705964835-18706030370", 200, 18_706_030_371L, null))
        assertTrue(RangeIgnoringLinks.answerIgnoresRange("bytes=500-", 200, -1L, null))
    }

    @Test
    fun `a whole file for a head range longer than asked proves it`() {
        assertTrue(RangeIgnoringLinks.answerIgnoresRange("bytes=0-262143", 200, 18_706_030_371L, null))
    }

    @Test
    fun `a refused range from the end proves nothing`() {
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=-4194304", 200, 18_706_030_371L, null))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=-4194304", 200, 18_706_030_371L, "none"))
    }

    @Test
    fun `a server that serves the start but refuses the end can be jumped in, whichever answer is last`() {
        val link = "https://host.example/film.mkv"
        val head = { RangeIgnoringLinks.onAnswer(link, link, "bytes=0-262143", 206, 262_144L, "bytes") }
        val tail = { RangeIgnoringLinks.onAnswer(link, link, "bytes=-4194304", 200, 7_564_716_002L, "bytes") }
        head(); tail()
        assertFalse(RangeIgnoringLinks.contains(link))
        tail(); head()
        assertFalse(RangeIgnoringLinks.contains(link))
    }

    @Test
    fun `a server that ignores both early requests is still marked`() {
        val link = "https://host.example/film.mkv"
        RangeIgnoringLinks.onAnswer(link, link, "bytes=0-262143", 200, 7_564_716_002L, null)
        RangeIgnoringLinks.onAnswer(link, link, "bytes=-4194304", 200, 7_564_716_002L, null)
        assertTrue(RangeIgnoringLinks.contains(link))
    }

    @Test
    fun `a short file sent whole for its range is a correct answer`() {
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=0-262143", 200, 100_000L, null))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=-4194304", 200, 4_000_000L, null))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=0-262143", 200, -1L, null))
    }

    @Test
    fun `partial answers, open ranges from zero and other codes prove nothing`() {
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=500-", 206, 1_000L, null))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=0-", 200, 18_706_030_371L, null))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange(null, 200, 18_706_030_371L, null))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=500-", 416, -1L, null))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=500-", 302, -1L, null))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=0-10,20-30", 200, 1_000_000L, null))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("items=5-9", 200, 1_000_000L, null))
    }

    @Test
    fun `a server that says it takes no ranges is believed`() {
        assertTrue(RangeIgnoringLinks.answerIgnoresRange(null, 200, 1_000L, "none"))
        assertTrue(RangeIgnoringLinks.answerIgnoresRange("bytes=0-", 200, 1_000L, " None "))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange(null, 200, 1_000L, "bytes"))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=5-", 206, 1_000L, "none"))
    }

    @Test
    fun `noted links are found again, other links are not`() {
        RangeIgnoringLinks.note("https://host.example/film.mkv?t=1")
        assertTrue(RangeIgnoringLinks.contains("https://host.example/film.mkv?t=1"))
        assertTrue(RangeIgnoringLinks.contains("HTTPS://HOST.example/film.mkv?t=1"))
        assertFalse(RangeIgnoringLinks.contains("https://host.example/other.mkv"))
        assertFalse(RangeIgnoringLinks.contains(null))
    }

    @Test
    fun `arc's own servers on the box are never noted`() {
        RangeIgnoringLinks.note("http://127.0.0.1:8090/stream/1", "http://localhost:8090/x")
        assertFalse(RangeIgnoringLinks.contains("http://127.0.0.1:8090/stream/1"))
        assertFalse(RangeIgnoringLinks.contains("http://localhost:8090/x"))
    }

    @Test
    fun `the list keeps only the latest links`() {
        RangeIgnoringLinks.note("https://host.example/first.mkv")
        repeat(40) { RangeIgnoringLinks.note("https://host.example/$it.mkv") }
        assertFalse(RangeIgnoringLinks.contains("https://host.example/first.mkv"))
        assertTrue(RangeIgnoringLinks.contains("https://host.example/39.mkv"))
    }

    @Test
    fun `a compressed body's length proves nothing about the file`() {
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=0-262143", 200, 18_706_030_371L, null, "gzip"))
        assertFalse(RangeIgnoringLinks.answerIgnoresRange("bytes=-4194304", 200, 18_706_030_371L, null, "br"))
        assertTrue(RangeIgnoringLinks.answerIgnoresRange("bytes=0-262143", 200, 18_706_030_371L, null, "identity"))
        assertTrue(RangeIgnoringLinks.answerIgnoresRange("bytes=500-", 200, -1L, null, "gzip"))
    }

    @Test
    fun `a redirect marks both the resolve link and the server it led to`() {
        val resolve = "https://addon.example/resolve/abc"
        val mirror = "https://mirror.example/film.mkv"
        RangeIgnoringLinks.onAnswer(resolve, resolve, "bytes=0-262143", 302, -1L, null)
        assertFalse(RangeIgnoringLinks.contains(resolve))
        RangeIgnoringLinks.onAnswer(resolve, mirror, "bytes=0-262143", 200, 18_706_030_371L, null)
        assertTrue(RangeIgnoringLinks.contains(resolve))
        assertTrue(RangeIgnoringLinks.contains(mirror))
    }

    @Test
    fun `a partial answer later takes the mark away`() {
        val resolve = "https://addon.example/resolve/abc"
        val mirror = "https://mirror.example/film.mkv"
        val goodCdn = "https://cdn.example/film.mkv"
        RangeIgnoringLinks.onAnswer(resolve, mirror, "bytes=0-262143", 200, 18_706_030_371L, null)
        RangeIgnoringLinks.onAnswer(resolve, goodCdn, "bytes=0-262143", 206, 262_144L, "bytes")
        assertFalse(RangeIgnoringLinks.contains(resolve))
        assertFalse(RangeIgnoringLinks.contains(goodCdn))
        assertTrue(RangeIgnoringLinks.contains(mirror))
        RangeIgnoringLinks.onAnswer(mirror, mirror, "bytes=100-", 206, 1_000L, null)
        assertFalse(RangeIgnoringLinks.contains(mirror))
    }

    @Test
    fun `the card waits until a reader really went for the index`() {
        val link = "https://host.example/film.mkv"
        RangeIgnoringLinks.note(link)
        assertTrue(RangeIgnoringLinks.indexJumpTried(link))
        RangeIgnoringLinks.noteIndexSkipped(link)
        assertFalse(RangeIgnoringLinks.indexJumpTried(link))
        RangeIgnoringLinks.note(link)
        assertFalse(RangeIgnoringLinks.indexJumpTried(link))
        assertFalse(RangeIgnoringLinks.indexJumpTried("https://host.example/other.mkv"))
    }

    @Test
    fun `accept-ranges none on the reader's first answer counts only for a whole file from another server`() {
        val link = "https://host.example/film.mkv"
        assertTrue(RangeIgnoringLinks.firstAnswerSaysNoRanges(link, mapOf("accept-ranges" to listOf("none"))))
        assertFalse(
            RangeIgnoringLinks.firstAnswerSaysNoRanges(
                link, mapOf("Accept-Ranges" to listOf("none"), "Content-Range" to listOf("bytes 0-99/1000"))
            )
        )
        assertFalse(RangeIgnoringLinks.firstAnswerSaysNoRanges(link, mapOf("Accept-Ranges" to listOf("bytes"))))
        assertFalse(RangeIgnoringLinks.firstAnswerSaysNoRanges(link, emptyMap()))
        assertFalse(
            RangeIgnoringLinks.firstAnswerSaysNoRanges("http://127.0.0.1:8090/x", mapOf("Accept-Ranges" to listOf("none")))
        )
    }
}
