package com.nuvio.tv.core.sync.androidtv

import org.junit.Assert.assertEquals
import org.junit.Test

class TvChannelRefreshJobTimingTest {

    @Test
    fun `boot and install refresh waits out the first half minute`() {
        assertEquals(ImmediateJobTiming(30_000L, 60_000L), immediateJobTiming(afterAppStart = true))
    }

    @Test
    fun `refresh on exit keeps its short deadline`() {
        assertEquals(ImmediateJobTiming(0L, 5_000L), immediateJobTiming(afterAppStart = false))
    }
}
