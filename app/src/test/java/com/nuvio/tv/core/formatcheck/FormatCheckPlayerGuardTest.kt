package com.nuvio.tv.core.formatcheck

import com.nuvio.tv.core.formatcheck.FormatCheckPlayerGuard.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatCheckPlayerGuardTest {

    @Test
    fun `no player left goes straight to the next clip`() {
        assertEquals(Step.NEXT_CLIP, FormatCheckPlayerGuard.step(playersLeft = 0, waitedMs = 0))
        assertEquals(Step.NEXT_CLIP, FormatCheckPlayerGuard.step(playersLeft = 0, waitedMs = FormatCheckPlayerGuard.MAX_WAIT_MS))
    }

    @Test
    fun `a player still closing is waited for until the limit`() {
        assertEquals(Step.WAIT, FormatCheckPlayerGuard.step(playersLeft = 1, waitedMs = 0))
        assertEquals(Step.WAIT, FormatCheckPlayerGuard.step(playersLeft = 5, waitedMs = FormatCheckPlayerGuard.MAX_WAIT_MS - 100))
    }

    @Test
    fun `after the wait a few slow players let the run go on`() {
        assertEquals(Step.NEXT_CLIP, FormatCheckPlayerGuard.step(playersLeft = 1, waitedMs = FormatCheckPlayerGuard.MAX_WAIT_MS))
        assertEquals(Step.NEXT_CLIP, FormatCheckPlayerGuard.step(playersLeft = FormatCheckPlayerGuard.MAX_LEFT, waitedMs = FormatCheckPlayerGuard.MAX_WAIT_MS))
    }

    @Test
    fun `after the wait a pile of players stops the run`() {
        assertEquals(Step.STOP_RUN, FormatCheckPlayerGuard.step(playersLeft = FormatCheckPlayerGuard.MAX_LEFT + 1, waitedMs = FormatCheckPlayerGuard.MAX_WAIT_MS))
        assertEquals(Step.STOP_RUN, FormatCheckPlayerGuard.step(playersLeft = 8, waitedMs = 20_000))
    }

    @Test
    fun `leftover MPV players count with the ExoPlayer ones`() {
        assertEquals(0, FormatCheckPlayerGuard.playersLeft(exoThreads = 0, mpvCores = 0))
        assertEquals(3, FormatCheckPlayerGuard.playersLeft(exoThreads = 2, mpvCores = 1))
        assertEquals(1, FormatCheckPlayerGuard.playersLeft(exoThreads = 0, mpvCores = 1))
        assertEquals(Step.WAIT, FormatCheckPlayerGuard.step(FormatCheckPlayerGuard.playersLeft(0, 1), waitedMs = 0))
        val piled = FormatCheckPlayerGuard.playersLeft(exoThreads = FormatCheckPlayerGuard.MAX_LEFT, mpvCores = 1)
        assertEquals(Step.STOP_RUN, FormatCheckPlayerGuard.step(piled, FormatCheckPlayerGuard.MAX_WAIT_MS))
        assertEquals(Step.STOP_RUN, FormatCheckPlayerGuard.step(FormatCheckPlayerGuard.playersLeft(0, 3), FormatCheckPlayerGuard.MAX_WAIT_MS))
        assertEquals(
            "PLAYER_STRAYS format check stopped left=3 exo=2 mpv=1",
            FormatCheckPlayerGuard.stoppedLine(exoThreads = 2, mpvCores = 1)
        )
    }

    @Test
    fun `the breadcrumb names the clip and the engine`() {
        assertEquals("format_check clip=fc02 engine=exo", FormatCheckPlayerGuard.breadcrumb("fc02", mpv = false))
        assertEquals("format_check clip=fc02 engine=mpv", FormatCheckPlayerGuard.breadcrumb("fc02", mpv = true))
    }
}
