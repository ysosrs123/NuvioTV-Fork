package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvDropMeterTest {
    private val film = "film"

    private fun MpvDropMeter.play(key: String, fromMs: Long, toMs: Long, dropsAtEnd: Int, playing: Boolean = true) {
        for (at in fromMs..toMs step 1_000L) {
            val share = if (toMs == fromMs) 1.0 else (at - fromMs).toDouble() / (toMs - fromMs)
            note(key, at, playing, MpvFrameDrops((dropsAtEnd * share).toInt(), 0))
        }
    }

    @Test
    fun `a box that loses a third of the frames is too slow`() {
        val meter = MpvDropMeter()
        meter.play(film, 0L, 24_000L, dropsAtEnd = 211)
        val percent = meter.droppedPercent(film, 23.976)
        assertEquals(36, percent)
        assertTrue(SoftwareDecodeCheck.tooSlow(software = true, hardwareDecoderExists = false, droppedPercent = percent))
    }

    @Test
    fun `a box that keeps up is not`() {
        val meter = MpvDropMeter()
        meter.play(film, 0L, 60_000L, dropsAtEnd = 12)
        assertFalse(SoftwareDecodeCheck.tooSlow(true, false, meter.droppedPercent(film, 23.976)))
    }

    @Test
    fun `no answer before enough frames were due or without a frame rate`() {
        val meter = MpvDropMeter()
        meter.play(film, 0L, 10_000L, dropsAtEnd = 200)
        assertNull(meter.droppedPercent(film, 23.976))
        meter.play(film, 11_000L, 40_000L, dropsAtEnd = 400)
        assertNull(meter.droppedPercent(film, 0.0))
        assertNull(meter.droppedPercent(film, null))
        assertNull(meter.droppedPercent("another", 23.976))
    }

    @Test
    fun `a pause adds no frames that were due`() {
        val meter = MpvDropMeter()
        meter.note(film, 0L, true, MpvFrameDrops(0, 0))
        meter.note(film, 20_000L, true, MpvFrameDrops(240, 0))
        meter.note(film, 21_000L, false, MpvFrameDrops(240, 0))
        meter.note(film, 600_000L, false, MpvFrameDrops(240, 0))
        meter.note(film, 601_000L, true, MpvFrameDrops(240, 0))
        assertEquals(50, meter.droppedPercent(film, 24.0))
    }

    @Test
    fun `another film or a fresh count starts again`() {
        val meter = MpvDropMeter()
        meter.play(film, 0L, 30_000L, dropsAtEnd = 400)
        meter.play("next", 31_000L, 61_000L, dropsAtEnd = 0)
        assertEquals(0, meter.droppedPercent("next", 24.0))
        meter.play("next", 62_000L, 92_000L, dropsAtEnd = 360)
        meter.note("next", 93_000L, true, MpvFrameDrops(2, 0))
        assertNull(meter.droppedPercent("next", 24.0))
    }

    @Test
    fun `frames skipped before decoding count too`() {
        val meter = MpvDropMeter()
        meter.note(film, 0L, true, MpvFrameDrops(0, null))
        meter.note(film, 20_000L, true, MpvFrameDrops(60, 60))
        assertEquals(25, meter.droppedPercent(film, 24.0))
    }
}
