package com.nuvio.tv.ui.brand

import com.nuvio.tv.ui.v2.profile.EntryIdentPolicy
import com.nuvio.tv.ui.v2.profile.EntryStartGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntroPaceTest {
    private val nan = Float.NaN

    @Test
    fun `without a sound the picture runs on its own`() {
        val pace = IntroPace()
        assertEquals(0f, pace.clock(0f, null), 0f)
        assertEquals(1.2f, pace.clock(1.2f, null), 1e-6f)
    }

    @Test
    fun `the picture holds its first frame until the sound is heard`() {
        val pace = IntroPace()
        assertEquals(0f, pace.clock(0f, nan), 0f)
        assertEquals(0f, pace.clock(0.4f, nan), 0f)
        assertEquals(0.02f, pace.clock(0.45f, 0.02f), 1e-6f)
    }

    @Test
    fun `a late sound pulls the picture back to where the sound is`() {
        // Cold start: the sound is heard 0.6 s after the first frame and then plays from its start.
        val pace = IntroPace()
        pace.clock(0f, nan)
        pace.clock(0.6f, nan)
        assertEquals(0.1f, pace.clock(0.7f, 0.1f), 1e-6f)
        assertEquals(3.7f, pace.clock(4.3f, 3.7f), 1e-6f)
    }

    @Test
    fun `the picture never runs backwards`() {
        val pace = IntroPace()
        pace.clock(0f, 1.0f)
        assertEquals(1.0f, pace.clock(0.02f, 0.99f), 0f)
        assertEquals(1.0f, pace.clock(0.04f, nan), 0f)
    }

    @Test
    fun `a sound that never comes is let go after the wait`() {
        val pace = IntroPace(waitLimit = 1.5f)
        assertEquals(0f, pace.clock(1.4f, nan), 0f)
        assertEquals(0f, pace.clock(1.5f, nan), 0f)
        assertEquals(0.5f, pace.clock(2.0f, nan), 1e-6f)
        // Once on its own it stays on its own, also if the sound turns up late.
        assertEquals(1.0f, pace.clock(2.5f, 0.1f), 1e-6f)
    }

    @Test
    fun `a sound that fails is let go at once, from the frame the picture is on`() {
        val waiting = IntroPace()
        waiting.clock(0f, nan)
        waiting.clock(0.4f, nan)
        assertEquals(0f, waiting.clock(0.5f, null), 0f)
        assertEquals(0.2f, waiting.clock(0.7f, null), 1e-6f)

        val playing = IntroPace()
        playing.clock(0f, nan)
        playing.clock(0.6f, 0.1f)
        assertEquals(0.1f, playing.clock(0.7f, null), 1e-6f)
        assertEquals(0.2f, playing.clock(0.8f, null), 1e-6f)
    }

    @Test
    fun `the exit waits as long as the picture waited for its sound, never longer than that wait`() {
        assertEquals(0L, EntryIdentPolicy.soundWaitMs(-40L))
        assertEquals(600L, EntryIdentPolicy.soundWaitMs(600L))
        assertEquals(1_500L, EntryIdentPolicy.soundWaitMs(4_000L))
    }

    @Test
    fun `the start gate passes the sound's clock on, and none for a silent entrance`() {
        val silent = EntryStartGate().apply { open(null) }
        assertNull(silent.heard(0L))
        val withSound = EntryStartGate().apply { open({}, { nanos -> nanos / 1_000_000_000f }) }
        assertEquals(2f, withSound.heard(2_000_000_000L)!!, 1e-6f)
        withSound.silence()
        assertTrue(withSound.heard(1_000_000_000L)!! > 0f)
    }
}
