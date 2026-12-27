package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class NextEpisodeCountdownTest {

    private val episode = NextEpisodeInfo("e", 1, 4, "Deserts", null, null, null, true, unairedMessage = null)
    private val searching = PostPlayMode.AutoPlay(nextEpisode = episode, searching = true)
    private val mode = MutableStateFlow<PostPlayMode?>(searching)

    private fun line() = (mode.value as PostPlayMode.AutoPlay).statusLine

    private fun kotlinx.coroutines.CoroutineScope.startClock() = launch {
        NextEpisodeCountdown.run(
            onSecond = { s -> mode.update { NextEpisodeCountdown.tick(it, s) } },
            onRunOut = { mode.update { NextEpisodeCountdown.runOut(it) } }
        )
    }

    @Test
    fun `the clock counts from the card while the source is found`() = runTest {
        startClock()
        runCurrent()
        assertEquals(PostPlayMode.AutoPlayStatusLine.PlayingInFinding(5), line())
        advanceTimeBy(3_000); runCurrent()
        assertEquals(PostPlayMode.AutoPlayStatusLine.PlayingInFinding(2), line())
        mode.update { NextEpisodeCountdown.sourceReady(it, "Torz 4k") }
        assertEquals(PostPlayMode.AutoPlayStatusLine.PlayingVia("Torz 4k", 2), line())
        advanceTimeBy(1_000); runCurrent()
        assertEquals(PostPlayMode.AutoPlayStatusLine.PlayingVia("Torz 4k", 1), line())
    }

    @Test
    fun `a ready source keeps its last second until the switch`() = runTest {
        val clock = startClock()
        runCurrent()
        mode.update { NextEpisodeCountdown.sourceReady(it, "Torz 4k") }
        advanceTimeBy(5_000); runCurrent()
        assertTrue(clock.isCompleted)
        assertEquals(PostPlayMode.AutoPlayStatusLine.PlayingVia("Torz 4k", 1), line())
    }

    @Test
    fun `out of time with no source the card is getting it ready`() = runTest {
        val clock = startClock()
        advanceTimeBy(4_999); runCurrent()
        assertFalse(clock.isCompleted)
        advanceTimeBy(1); runCurrent()
        assertTrue(clock.isCompleted)
        assertEquals(PostPlayMode.AutoPlayStatusLine.GettingReady, line())
        val autoPlay = mode.value as PostPlayMode.AutoPlay
        assertTrue(autoPlay.searching)
        assertTrue(autoPlay.blocksNaturalCompletion())
    }

    @Test
    fun `five seconds, fewer near the end of the episode, never under three`() {
        fun left(ms: Long) = NextEpisodeCountdown.secondsFor(positionMs = 1_200_000L - ms, durationMs = 1_200_000L)
        assertEquals(5, left(60_000L))
        assertEquals(5, left(4_001L))
        assertEquals(4, left(3_500L))
        assertEquals(3, left(1_000L))
        assertEquals("the episode has ended", 3, left(0L))
        assertEquals(3, left(-500L))
        assertEquals("length not known", 5, NextEpisodeCountdown.secondsFor(0L, 0L))
    }

    @Test
    fun `while the server opens the episode the card stays and can be cancelled until the switch`() = runTest {
        var switched = false
        val job = launch {
            launch { NextEpisodeCountdown.run(onSecond = { s -> mode.update { NextEpisodeCountdown.tick(it, s) } }, onRunOut = {}) }.join()
            mode.update { NextEpisodeCountdown.openingOnServer(NextEpisodeCountdown.sourceReady(it, "Silo")) }
            kotlinx.coroutines.delay(1_200)
            switched = true
        }
        advanceTimeBy(6_100); runCurrent()
        assertEquals(PostPlayMode.AutoPlayStatusLine.GettingReady, line())
        assertTrue((mode.value as PostPlayMode.AutoPlay).blocksNaturalCompletion())
        job.cancel()
        advanceTimeBy(5_000); runCurrent()
        assertFalse(switched)
        assertNull(NextEpisodeCountdown.openingOnServer(null))
    }

    @Test
    fun `cancelling stops the clock`() = runTest {
        val clock = startClock()
        advanceTimeBy(3_500); runCurrent()
        clock.cancel()
        advanceTimeBy(5_000); runCurrent()
        assertEquals(PostPlayMode.AutoPlayStatusLine.PlayingInFinding(2), line())
    }

    @Test
    fun `a dismissed card stays dismissed`() {
        assertNull(NextEpisodeCountdown.tick(null, 2))
        assertNull(NextEpisodeCountdown.runOut(null))
        assertNull(NextEpisodeCountdown.sourceReady(null, "x"))
    }

    @Test
    fun `a name over several lines goes on one`() {
        assertEquals("[TB] Torrentio 4k", NextEpisodeCountdown.onOneLine("[TB]\nTorrentio\r\n  4k "))
    }

    @Test
    fun `the seconds stand apart from the name in every word order`() {
        val name = NextEpisodeCountdown.NAME
        assertEquals("Playing via\u00A0" to "\u00A0in 5s", NextEpisodeCountdown.aroundName("Playing via $name in 5s"))
        assertEquals("" to "\u00A0is up in 5s", NextEpisodeCountdown.aroundName("$name is up in 5s"))
        assertEquals("In 5s:\u00A0" to "", NextEpisodeCountdown.aroundName("In 5s: $name"))
    }

    @Test
    fun `every translation keeps the seconds outside the name`() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val line = Regex("<string name=\"next_episode_playing_via\">([^<]*)</string>")
        val sentences = res.listFiles().orEmpty().filter { it.name.startsWith("values") }
            .flatMap { it.listFiles().orEmpty().filter { file -> file.extension == "xml" } }
            .flatMap { file -> line.findAll(file.readText()).map { "${file.parentFile?.name}" to it.groupValues[1] } }
        assertTrue(sentences.size > 10)
        sentences.forEach { (language, sentence) ->
            val (before, after) = NextEpisodeCountdown.aroundName(sentence.replace("%1\$s", NextEpisodeCountdown.NAME).replace("%2\$d", "5"))
            assertTrue(language, "5" in before + after)
            assertFalse(language, "%" in before + after)
        }
    }

    @Test
    fun `status lines`() {
        assertEquals(PostPlayMode.AutoPlayStatusLine.Finding, searching.statusLine)
        assertEquals(PostPlayMode.AutoPlayStatusLine.None, PostPlayMode.AutoPlay(nextEpisode = episode).statusLine)
        assertEquals(
            PostPlayMode.AutoPlayStatusLine.None,
            PostPlayMode.AutoPlay(nextEpisode = episode, sourceName = " ", countdownSec = 2).statusLine
        )
        val ready = PostPlayMode.AutoPlay(nextEpisode = episode, searching = true, gettingReady = true)
        assertEquals(PostPlayMode.AutoPlayStatusLine.GettingReady, ready.statusLine)
        assertEquals(PostPlayMode.AutoPlayStatusLine.PlayingInFinding(3), NextEpisodeCountdown.tick(ready, 3)?.let { (it as PostPlayMode.AutoPlay).statusLine })
    }
}
