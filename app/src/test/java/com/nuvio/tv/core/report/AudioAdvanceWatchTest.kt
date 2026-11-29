package com.nuvio.tv.core.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioAdvanceWatchTest {
    @Test fun `a moving position is reported once`() {
        val watch = AudioAdvanceWatch()
        assertNull(watch.update(1_000L, true, 10_000))
        assertEquals("audioAdvancing=true audioPositionMs=11000", watch.update(2_000L, true, 11_000))
        assertNull(watch.update(3_000L, true, 12_000))
    }

    @Test fun `a position standing still while playing is reported after two samples`() {
        val watch = AudioAdvanceWatch()
        watch.update(1_000L, true, 10_000)
        watch.update(2_000L, true, 11_000)
        assertNull(watch.update(3_000L, true, 11_000))
        assertEquals("audioAdvancing=false audioPositionMs=11000", watch.update(4_000L, true, 11_000))
        assertNull(watch.update(5_000L, true, 11_000))
        assertEquals("audioAdvancing=true audioPositionMs=11500", watch.update(6_000L, true, 11_500))
    }

    @Test fun `buffering, unknown positions and long gaps start over`() {
        val watch = AudioAdvanceWatch()
        watch.update(1_000L, true, 10_000)
        assertNull(watch.update(2_000L, false, 10_000))
        assertNull(watch.update(3_000L, true, 10_000))
        assertNull(watch.update(4_000L, true, RECORDER_UNKNOWN))
        assertNull(watch.update(5_000L, true, 10_000))
        assertNull(watch.update(60_000L, true, 10_000))
        assertNull(watch.update(61_000L, true, 10_000))
        assertEquals("audioAdvancing=false audioPositionMs=10000", watch.update(62_000L, true, 10_000))
    }

    @Test fun `a new film reports again`() {
        val watch = AudioAdvanceWatch()
        watch.update(1_000L, true, 10_000)
        watch.update(2_000L, true, 11_000)
        watch.reset()
        watch.update(3_000L, true, 0)
        assertEquals("audioAdvancing=true audioPositionMs=900", watch.update(4_000L, true, 900))
    }
}
