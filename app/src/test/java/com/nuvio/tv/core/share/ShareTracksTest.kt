package com.nuvio.tv.core.share

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTracksTest {
    @Test fun `what VLC is told`() {
        assertEquals(listOf("sub-track=0", "audio-language=en"), ShareTracks(ShareSubtitle.Track(0, null), "en-US").vlcOptions())
        assertEquals(listOf("sub-language=ger"), ShareTracks(ShareSubtitle.Language("ger")).vlcOptions())
        assertEquals(listOf("sub-language=none"), ShareTracks(ShareSubtitle.Off).vlcOptions())
        assertEquals(emptyList<String>(), ShareTracks().vlcOptions())
        assertEquals(emptyList<String>(), ShareTracks(ShareSubtitle.Text("1", "srt")).vlcOptions())
    }

    @Test fun `a language can't bring anything else into the playlist`() {
        listOf("en\n#EXTVLCOPT:sout=file", "e", "english", "", " ", "und", null, "12").forEach { assertNull(it, ShareTracks.language(it)) }
        assertEquals("pt", ShareTracks.language("pt-BR"))
        assertEquals("zh", ShareTracks.language("zh_Hans"))
        assertEquals("deu", ShareTracks.language(" DEU "))
    }

    @Test fun `another copy is told languages, never numbers`() {
        assertEquals(ShareSubtitle.Language("de"), ShareTracks(ShareSubtitle.Track(4, "de-AT")).forOtherCopy().subtitle)
        assertEquals(ShareSubtitle.Unknown, ShareTracks(ShareSubtitle.Track(4, null)).forOtherCopy().subtitle)
        assertEquals(ShareSubtitle.Off, ShareTracks(ShareSubtitle.Off).forOtherCopy().subtitle)
        val text = ShareSubtitle.Text("secret line", "srt")
        assertEquals(text, ShareTracks(text).forOtherCopy().subtitle)
        assertFalse(ShareTracks(text).toString().contains("secret"))
    }

    private val first = ShareSource("https://example.com/1", emptyMap())
    private val next = ShareSource("https://example.com/2", emptyMap())

    @Test fun `a picked copy asks for a new address only after a failure, and never takes a refused one`() {
        var asked = 0
        val copy = PickedCopy(first) { asked++; next }
        repeat(3) { assertEquals(first, copy.current()) }
        assertEquals(0, asked)
        assertEquals(next, copy.insteadOf(first))
        assertEquals("an old address says nothing about the new one", next, copy.insteadOf(first))
        assertEquals(1, asked)
        val stays = PickedCopy(first) { next }
        stays.refuse(next)
        assertEquals(first, stays.insteadOf(first))
        assertEquals(first, PickedCopy(first) { error("no answer") }.insteadOf(first))
    }

    @Test fun `a service without an answer is left alone for ten seconds`() {
        var asked = 0
        var clock = Long.MAX_VALUE - 5
        val copy = PickedCopy(first, { clock }) { asked++; null }
        repeat(3) { assertEquals(first, copy.insteadOf(first)) }
        assertEquals(1, asked)
        clock += 9_999_999_999
        copy.insteadOf(first)
        assertEquals(1, asked)
        clock += 1
        copy.insteadOf(first)
        assertEquals(2, asked)
    }

    @Test fun `one renewal at a time, and only a reader that failed too waits for it`() {
        val asked = AtomicInteger()
        val begun = CountDownLatch(1)
        val answer = CountDownLatch(1)
        val copy = PickedCopy(first) { asked.incrementAndGet(); begun.countDown(); answer.await(5, TimeUnit.SECONDS); next }
        val got = CopyOnWriteArrayList<ShareSource?>()
        val readers = List(3) { thread { got += copy.insteadOf(first) } }
        assertTrue(begun.await(5, TimeUnit.SECONDS))
        val free = CompletableFuture.supplyAsync { copy.refuse(ShareSource("https://example.com/3", emptyMap())); copy.current() }
        assertEquals("nobody else is held up", first, free.get(1, TimeUnit.SECONDS))
        assertTrue(got.isEmpty())
        answer.countDown()
        readers.forEach { it.join(5_000) }
        assertEquals(listOf(next, next, next), got.toList())
        assertEquals(1, asked.get())
    }
}
