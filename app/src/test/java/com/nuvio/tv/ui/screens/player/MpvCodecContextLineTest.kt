package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MpvCodecContextLineTest {

    @Test
    fun `values read on the worker make the line`() {
        val values = mapOf(
            "file-format" to "mpegts",
            "current-vo" to "gpu",
            "video-codec" to "h264 (H.264 / AVC)",
            "width" to "1920",
            "height" to "1080",
            "container-fps" to "23.976024",
            "audio-codec" to "truehd",
            "audio-params/samplerate" to "48000",
            "audio-params/channel-count" to "8",
            "hwdec-current" to "mediacodec"
        )
        assertEquals(
            "mpegts, vo gpu, video h264, 1920x1080, 23.976fps, audio truehd, 48000Hz, 8ch, hwdec mediacodec",
            mpvCodecContextLine("", values::get)
        )
    }

    @Test
    fun `nothing read in time gives no line`() {
        assertNull(mpvCodecContextLine("", emptyMap<String, String?>()::get))
    }

    @Test
    fun `unknown and missing fields are left out`() {
        val values = mapOf(
            "file-format" to "mpegts",
            "video-codec" to "unknown",
            "width" to "0",
            "height" to "1080",
            "hwdec-current" to "no",
            "hwdec" to "auto-safe"
        )
        assertEquals("mpegts, hwdec auto-safe", mpvCodecContextLine("", values::get))
    }

    @Test
    fun `details already in the log line are not repeated`() {
        val values = mapOf("file-format" to "mpegts", "audio-codec" to "truehd")
        assertEquals("mpegts", mpvCodecContextLine("[ao] truehd output failed", values::get))
    }

    @Test
    fun `the line asks for every property it shows`() {
        val asked = mutableListOf<String>()
        mpvCodecContextLine("") { name -> asked += name; null }
        assertEquals(MPV_CODEC_CONTEXT_PROPERTIES.toSet(), asked.toSet())
    }
}
