package com.nuvio.tv.core.player

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.nuvio.tv.core.player.FrameRateUtils.DisplayModeSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoInterlaceTest {

    private val ntsc30 = 30000f / 1001f

    private val tv = listOf(
        DisplayModeSpec(1, 1920, 1080, 59.94f),
        DisplayModeSpec(2, 1920, 1080, 60f),
        DisplayModeSpec(3, 1920, 1080, 50f),
        DisplayModeSpec(4, 1920, 1080, 29.97f),
        DisplayModeSpec(5, 1920, 1080, 25f),
        DisplayModeSpec(6, 1920, 1080, 23.976f)
    )

    private class Bits {
        private val bits = ArrayList<Int>()
        fun u(value: Int, count: Int) { for (i in count - 1 downTo 0) bits += (value shr i) and 1 }
        fun ue(value: Int) {
            val v = value + 1
            val length = 32 - Integer.numberOfLeadingZeros(v)
            u(0, length - 1)
            u(v, length)
        }
        fun bytes(): ByteArray {
            bits += 1
            while (bits.size % 8 != 0) bits += 0
            return ByteArray(bits.size / 8) { i -> (0 until 8).fold(0) { acc, b -> (acc shl 1) or bits[i * 8 + b] }.toByte() }
        }
    }

    private fun escape(rbsp: ByteArray): ByteArray {
        val out = ArrayList<Byte>()
        var zeros = 0
        for (b in rbsp) {
            if (zeros >= 2 && (b.toInt() and 0xFF) <= 3) { out += 3; zeros = 0 }
            out += b
            zeros = if (b.toInt() == 0) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    /** Main profile 1920x1080 SPS NAL (header included), coded as fields or as frames. */
    private fun sps(interlaced: Boolean): ByteArray {
        val w = Bits()
        w.u(77, 8)
        w.u(0, 8)
        w.u(40, 8)
        w.ue(0)
        w.ue(0)
        w.ue(0)
        w.ue(0)
        w.ue(4)
        w.u(0, 1)
        w.ue(119)
        w.ue(if (interlaced) 33 else 67)
        w.u(if (interlaced) 0 else 1, 1)
        if (interlaced) w.u(1, 1)
        w.u(1, 1)
        w.u(1, 1)
        w.ue(0)
        w.ue(0)
        w.ue(0)
        w.ue(if (interlaced) 2 else 4)
        w.u(0, 1)
        return byteArrayOf(0x67) + escape(w.bytes())
    }

    private val start4 = byteArrayOf(0, 0, 0, 1)
    private val start3 = byteArrayOf(0, 0, 1)
    private val pps = byteArrayOf(0x68, 0xEE.toByte(), 0x3C, 0x80.toByte())

    private fun h264(vararg initData: ByteArray): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.VIDEO_H264)
        .setWidth(1920)
        .setHeight(1080)
        .setFrameRate(ntsc30)
        .setInitializationData(initData.toList())
        .build()

    /** Sequence header for 1920x1080 then a sequence extension with the given progressive_sequence bit. */
    private fun mpeg2(progressive: Boolean): ByteArray = byteArrayOf(
        0, 0, 1, 0xB3.toByte(), 0x78, 0x04, 0x38, 0x34, 0xFF.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x18,
        0, 0, 1, 0xB5.toByte(), 0x14, if (progressive) 0x8A.toByte() else 0x82.toByte(), 0x00, 0x01, 0x00, 0x00
    )

    @Test
    fun `an H264 SPS coded as fields is interlaced`() {
        assertTrue(VideoInterlace.isInterlaced(h264(start4 + sps(true), start4 + pps)))
        assertTrue(VideoInterlace.isInterlaced(h264(start3 + sps(true), start3 + pps)))
        assertTrue(VideoInterlace.isInterlaced(h264(sps(true))))
    }

    @Test
    fun `an H264 SPS coded as frames is progressive`() {
        assertFalse(VideoInterlace.isInterlaced(h264(start4 + sps(false), start4 + pps)))
        assertFalse(VideoInterlace.isInterlaced(h264(sps(false))))
    }

    @Test
    fun `SPS and PPS in one buffer are read`() {
        assertTrue(VideoInterlace.isInterlaced(h264(start4 + sps(true) + start4 + pps)))
        assertFalse(VideoInterlace.isInterlaced(h264(start4 + pps + start4 + sps(false))))
    }

    @Test
    fun `MPEG-2 follows progressive_sequence`() {
        assertTrue(VideoInterlace.isInterlaced(MimeTypes.VIDEO_MPEG2, listOf(mpeg2(progressive = false))))
        assertFalse(VideoInterlace.isInterlaced(MimeTypes.VIDEO_MPEG2, listOf(mpeg2(progressive = true))))
    }

    @Test
    fun `missing or broken set-up data and other codecs count as progressive`() {
        assertFalse(VideoInterlace.isInterlaced(h264()))
        assertFalse(VideoInterlace.isInterlaced(h264(byteArrayOf(0, 0, 0, 1, 0x67))))
        assertFalse(VideoInterlace.isInterlaced(MimeTypes.VIDEO_H265, listOf(start4 + sps(true))))
        assertFalse(VideoInterlace.isInterlaced(MimeTypes.VIDEO_MPEG2, listOf(byteArrayOf(0, 0, 1, 0xB3.toByte()))))
    }

    @Test
    fun `interlaced 29_97 takes 59_94 Hz even with 25 and 30 Hz allowed`() {
        FrameRateUtils.allowLowRates = true
        try {
            assertEquals(59.94f, pick(ntsc30, interlaced = true), 0.01f)
            assertEquals(50f, pick(25f, interlaced = true), 0.01f)
        } finally {
            FrameRateUtils.allowLowRates = false
        }
    }

    @Test
    fun `progressive 25 and 29_97 keep their own rate with 25 and 30 Hz allowed`() {
        FrameRateUtils.allowLowRates = true
        try {
            assertEquals(29.97f, pick(ntsc30, interlaced = false), 0.01f)
            assertEquals(25f, pick(25f, interlaced = false), 0.01f)
        } finally {
            FrameRateUtils.allowLowRates = false
        }
    }

    @Test
    fun `with the setting off both take the double rate`() {
        assertEquals(59.94f, pick(ntsc30, interlaced = false), 0.01f)
        assertEquals(59.94f, pick(ntsc30, interlaced = true), 0.01f)
    }

    @Test
    fun `interlaced without a double rate on the display keeps the field-pair rate`() {
        val low = listOf(DisplayModeSpec(1, 1920, 1080, 29.97f), DisplayModeSpec(2, 1920, 1080, 23.976f))
        FrameRateUtils.allowLowRates = true
        try {
            val id = FrameRateUtils.selectDisplayMode(low, low[1], ntsc30, 1920, 1080, false, interlaced = true)?.modeId
            assertEquals(1, id)
        } finally {
            FrameRateUtils.allowLowRates = false
        }
    }

    @Test
    fun `the double rate rule`() {
        assertTrue(FrameRateUtils.wantsDoubleRate(ntsc30, interlaced = true, allowLowRates = true))
        assertFalse(FrameRateUtils.wantsDoubleRate(ntsc30, interlaced = false, allowLowRates = true))
        assertTrue(FrameRateUtils.wantsDoubleRate(25f, interlaced = false, allowLowRates = false))
        assertFalse(FrameRateUtils.wantsDoubleRate(24000f / 1001f, interlaced = true, allowLowRates = true))
        assertFalse(FrameRateUtils.wantsDoubleRate(50f, interlaced = true, allowLowRates = false))
    }

    private fun pick(fps: Float, interlaced: Boolean): Float {
        val id = FrameRateUtils.selectDisplayMode(tv, tv[5], fps, 1920, 1080, false, interlaced = interlaced)?.modeId
        return tv.first { it.modeId == id }.refreshRate
    }
}
