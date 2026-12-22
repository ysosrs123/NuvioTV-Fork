package com.nuvio.tv.core.player.thumbnail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FilmDropRateTest {
    private val s = 1_000L

    @Test fun noRateUntilAMinuteOfCleanPlaying() {
        val r = FilmDropRate()
        for (t in 1L..59L) r.note(t * s, if (t % 10 == 0L) 1 else 0, decodeNear = false)
        assertNull(r.perMinute())
        for (t in 60L..61L) r.note(t * s, 0, decodeNear = false)
        assertEquals(5.0, r.perMinute()!!, 0.2)
    }

    @Test fun secondsNearADecodeAreLeftOut() {
        val r = FilmDropRate()
        for (t in 1L..121L) r.note(t * s, if (t % 2 == 0L) 3 else 0, decodeNear = t % 2 == 0L)
        assertEquals(0.0, r.perMinute()!!, 0.01)
        assertEquals(60_000L, r.nearMs(Long.MIN_VALUE))
    }

    @Test fun anExcludedStretchIsNotCountedAsPlaying() {
        val r = FilmDropRate()
        for (t in 1L..40L) r.note(t * s, 0, decodeNear = false)
        r.gap(200 * s)
        for (t in 201L..230L) r.note(t * s, 1, decodeNear = false)
        assertEquals(26.1, r.perMinute()!!, 0.1)
    }

    @Test fun expectedDropsNearDecodesFollowTheOwnRate() {
        val r = FilmDropRate()
        for (t in 1L..61L) r.note(t * s, if (t % 15 == 0L) 1 else 0, decodeNear = false)
        for (t in 62L..121L) r.note(t * s, 0, decodeNear = true)
        assertEquals(6L, r.expectedNear(61 * s, 1.5))
    }
}
