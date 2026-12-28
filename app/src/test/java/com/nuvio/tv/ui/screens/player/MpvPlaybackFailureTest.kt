package com.nuvio.tv.ui.screens.player

import `is`.xyz.mpv.MPVNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvPlaybackFailureTest {
    @Test fun `explicit stream failure exposes the engine error`() {
        assertEquals("loading failed", mpvPlaybackFailure(MPVNode.MapNode(mapOf(
            "reason" to MPVNode.StringNode("error"), "error" to MPVNode.StringNode("loading failed")
        ))))
    }

    @Test fun `normal completion stop and redirects never trigger another stream`() {
        for (reason in listOf("eof", "stop", "quit", "redirect", "unknown")) {
            assertNull(mpvPlaybackFailure(MPVNode.MapNode(mapOf("reason" to MPVNode.StringNode(reason)))))
        }
        assertNull(mpvPlaybackFailure(MPVNode.None))
    }

    @Test fun `a link refused in the middle is not the end of the film`() {
        assertTrue(mpvFilmCutShort(positionMs = 121_000, durationMs = 720_000, linkRefused = true))
        assertFalse(mpvFilmCutShort(positionMs = 700_000, durationMs = 720_000, linkRefused = true))
    }

    @Test fun `without a refusal the end of the file stays the end`() {
        assertFalse(mpvFilmCutShort(positionMs = 121_000, durationMs = 720_000, linkRefused = false))
        assertFalse(mpvFilmCutShort(positionMs = 121_000, durationMs = 0, linkRefused = true))
    }

    @Test fun `a refused subtitle is not a refused film`() {
        val film = "https://example.com/film.mkv"
        fun refusals(vararg lines: String) = lines.fold(MpvRefusals()) { seen, line -> seen.after(line, film) }.film
        val refused = "https: HTTP error 403 Forbidden"
        val subtitle = "Failed to open https://example.com/subs/en.srt."
        assertEquals(0, refusals(refused, subtitle))
        assertEquals(1, refusals(refused))
        assertEquals(1, refusals(refused, "Failed to open $film."))
        assertEquals(1, refusals(refused, refused, subtitle))
        assertEquals(1, refusals(refused, "https: Connection refused", subtitle))
    }
}
