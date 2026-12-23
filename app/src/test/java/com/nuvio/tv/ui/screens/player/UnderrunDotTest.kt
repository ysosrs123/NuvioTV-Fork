package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class UnderrunDotTest {
    @Test
    fun `a direct track that reports none carries no warning`() {
        assertEquals(StatsDot.NONE, underrunDot(42, 0, directTrack = true, recency = StatsDot.BAD))
        assertEquals(StatsDot.NONE, underrunDot(42, 0, directTrack = true, recency = StatsDot.WARN))
    }

    @Test
    fun `a direct track stays green with nothing counted`() {
        assertEquals(StatsDot.GOOD, underrunDot(0, 0, directTrack = true, recency = StatsDot.GOOD))
    }

    @Test
    fun `underruns the track reports still warn`() {
        assertEquals(StatsDot.BAD, underrunDot(42, 3, directTrack = true, recency = StatsDot.BAD))
        assertEquals(StatsDot.WARN, underrunDot(1, 5, directTrack = true, recency = StatsDot.GOOD))
    }

    @Test
    fun `an unread track and decoded sound keep the count's own colour`() {
        assertEquals(StatsDot.BAD, underrunDot(42, null, directTrack = true, recency = StatsDot.BAD))
        assertEquals(StatsDot.BAD, underrunDot(42, 0, directTrack = false, recency = StatsDot.BAD))
    }
}
