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
        assertEquals(PostPlayMode.AutoPlayStatusLine.PlayingInFinding(3), line())
        advanceTimeBy(1_000); runCurrent()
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
        advanceTimeBy(3_000); runCurrent()
        assertTrue(clock.isCompleted)
        assertEquals(PostPlayMode.AutoPlayStatusLine.PlayingVia("Torz 4k", 1), line())
    }

    @Test
    fun `out of time with no source the card is getting it ready`() = runTest {
        val clock = startClock()
        advanceTimeBy(2_999); runCurrent()
        assertFalse(clock.isCompleted)
        advanceTimeBy(1); runCurrent()
        assertTrue(clock.isCompleted)
        assertEquals(PostPlayMode.AutoPlayStatusLine.GettingReady, line())
        val autoPlay = mode.value as PostPlayMode.AutoPlay
        assertTrue(autoPlay.searching)
        assertTrue(autoPlay.blocksNaturalCompletion())
    }

    @Test
    fun `the full window to cancel is never shorter than three seconds`() = runTest {
        val clock = startClock()
        runCurrent()
        mode.update { NextEpisodeCountdown.sourceReady(it, "Torz 4k") }
        advanceTimeBy(2_999); runCurrent()
        assertFalse(clock.isCompleted)
    }

    @Test
    fun `cancelling stops the clock`() = runTest {
        val clock = startClock()
        advanceTimeBy(1_500); runCurrent()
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
