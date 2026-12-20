package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeAudioReadsTest {

    private val queued = ArrayList<Runnable>()
    private var key: Int? = 1
    private var reads = 0

    private val reads0 = NativeAudioReads(
        trackKey = { key },
        read = { reads++; 3 to AudioRouteSnapshot("HDMI", 0) },
        run = { queued += it }
    )

    @Test
    fun `the first tick starts a read and shows nothing yet`() {
        assertNull(reads0.latest())
        assertEquals(1, queued.size)
        assertEquals(0, reads)
    }

    @Test
    fun `a finished read shows on the next tick`() {
        reads0.latest()
        queued.removeAt(0).run()

        val reading = reads0.latest()
        assertEquals(3, reading?.underruns)
        assertEquals("HDMI", reading?.route?.deviceLabel)
    }

    @Test
    fun `a tick while a read still runs starts no second read`() {
        reads0.latest()
        reads0.latest()
        reads0.latest()

        assertEquals(1, queued.size)
    }

    @Test
    fun `a reading from the old track is not shown for the new one`() {
        reads0.latest()
        queued.removeAt(0).run()
        key = 2

        assertNull(reads0.latest())
    }

    @Test
    fun `no track, no reading`() {
        reads0.latest()
        queued.removeAt(0).run()
        key = null

        assertNull(reads0.latest())
    }

    @Test
    fun `a read that throws still frees the next tick`() {
        val failing = NativeAudioReads(trackKey = { 1 }, read = { error("blocked track") }, run = { queued += it })
        failing.latest()
        queued.removeAt(0).run()
        failing.latest()

        assertEquals(1, queued.size)
    }
}
