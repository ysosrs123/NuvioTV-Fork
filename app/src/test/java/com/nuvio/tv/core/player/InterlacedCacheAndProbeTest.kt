package com.nuvio.tv.core.player

import com.nuvio.tv.core.player.FrameRateUtils.FrameRateDetection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InterlacedCacheAndProbeTest {

    private val ntsc30 = 30000f / 1001f

    @After
    fun tearDown() {
        FrameRateUtils.allowLowRates = false
        FrameRateUtils.clearFrameRateCache()
    }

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

    private fun sps(interlaced: Boolean): ByteArray {
        val w = Bits()
        w.u(77, 8); w.u(0, 8); w.u(40, 8)
        w.ue(0); w.ue(0); w.ue(0); w.ue(0); w.ue(4); w.u(0, 1)
        w.ue(119)
        w.ue(if (interlaced) 33 else 67)
        w.u(if (interlaced) 0 else 1, 1)
        if (interlaced) w.u(1, 1)
        w.u(1, 1); w.u(1, 1)
        w.ue(0); w.ue(0); w.ue(0); w.ue(if (interlaced) 2 else 4)
        w.u(0, 1)
        return byteArrayOf(0x67) + escape(w.bytes())
    }

    private val pps = byteArrayOf(0x68, 0xEE.toByte(), 0x3C, 0x80.toByte())

    private fun avcC(sps: ByteArray): ByteArray =
        byteArrayOf(1, 77, 0, 40, 0xFF.toByte(), 0xE1.toByte(), 0, sps.size.toByte()) + sps +
            byteArrayOf(1, 0, pps.size.toByte()) + pps

    private fun el(id: Long, payload: ByteArray) = MatroskaAfrProbe.buildElement(id, payload)

    private fun uintEl(id: Long, value: Long) = el(id, byteArrayOf(value.toByte()))

    private fun mkvHead(codecId: String, codecPrivate: ByteArray?, flagInterlaced: Long?): ByteArray {
        var entry = uintEl(0x83L, 1L) + el(0x86L, codecId.toByteArray(Charsets.US_ASCII))
        if (codecPrivate != null) entry += el(0x63A2L, codecPrivate)
        var video = uintEl(0xB0L, 0x78) + uintEl(0xBAL, 0x44)
        if (flagInterlaced != null) video += uintEl(0x9AL, flagInterlaced)
        entry += el(0xE0L, video)
        val audio = el(0xAEL, uintEl(0x83L, 2L) + el(0x86L, "A_AC3".toByteArray()))
        val ebml = el(MatroskaAfrProbe.ID_EBML, byteArrayOf(0x42.toByte(), 0x86.toByte(), 0x81.toByte(), 0x01))
        val tracks = el(MatroskaAfrProbe.ID_TRACKS, audio + el(0xAEL, entry))
        return ebml + el(MatroskaAfrProbe.ID_SEGMENT, tracks)
    }

    @Test
    fun avcConfigFollowsTheSps() {
        assertTrue(VideoInterlace.avcConfigIsInterlaced(avcC(sps(true))))
        assertFalse(VideoInterlace.avcConfigIsInterlaced(avcC(sps(false))))
        assertFalse(VideoInterlace.avcConfigIsInterlaced(byteArrayOf(1, 77, 0)))
    }

    @Test
    fun matroskaHeadReadsTheSetUpDataFirst() {
        assertTrue(MatroskaAfrProbe.parseVideoInterlaceFromHead(mkvHead("V_MPEG4/ISO/AVC", avcC(sps(true)), null)))
        assertFalse(MatroskaAfrProbe.parseVideoInterlaceFromHead(mkvHead("V_MPEG4/ISO/AVC", avcC(sps(false)), 1L)))
    }

    @Test
    fun matroskaHeadFallsBackToFlagInterlaced() {
        assertTrue(MatroskaAfrProbe.parseVideoInterlaceFromHead(mkvHead("V_MPEGH/ISO/HEVC", null, 1L)))
        assertFalse(MatroskaAfrProbe.parseVideoInterlaceFromHead(mkvHead("V_MPEGH/ISO/HEVC", null, 2L)))
        assertFalse(MatroskaAfrProbe.parseVideoInterlaceFromHead(mkvHead("V_MPEGH/ISO/HEVC", null, null)))
        assertFalse(MatroskaAfrProbe.parseVideoInterlaceFromHead(byteArrayOf(1, 2, 3, 4, 5)))
    }

    @Test
    fun aHeadWithoutACompleteVideoTrackGivesNoAnswer() {
        val ebml = el(MatroskaAfrProbe.ID_EBML, byteArrayOf(0x42.toByte(), 0x86.toByte(), 0x81.toByte(), 0x01))
        val audioOnly = el(MatroskaAfrProbe.ID_TRACKS, el(0xAEL, uintEl(0x83L, 2L) + el(0x86L, "A_AC3".toByteArray())))
        assertNull(MatroskaAfrProbe.videoInterlaceFromHead(ebml + el(MatroskaAfrProbe.ID_SEGMENT, audioOnly)))
        assertNull(MatroskaAfrProbe.videoInterlaceFromHead(ebml + el(MatroskaAfrProbe.ID_SEGMENT, byteArrayOf())))
        assertEquals(false, MatroskaAfrProbe.videoInterlaceFromHead(mkvHead("V_MPEG4/ISO/AVC", avcC(sps(false)), null)))
        assertEquals(true, MatroskaAfrProbe.videoInterlaceFromHead(mkvHead("V_MPEG4/ISO/AVC", avcC(sps(true)), null)))
    }

    @Test
    fun cacheLinesRoundTrip() {
        val interlaced = FrameRateDetection(29.97003f, 29.97003f, 1920, 1080, interlaced = true)
        val progressive = FrameRateDetection(23.976025f, 23.976025f, 3840, 2160)
        val line7 = FrameRateUtils.persistedLine("abc", 1_000L, interlaced)
        val line6 = FrameRateUtils.persistedLine("def", 2_000L, progressive)
        assertTrue(line7.endsWith("|i"))
        assertEquals(6, line6.split('|').size)
        assertEquals(Triple("abc", 1_000L, interlaced), FrameRateUtils.parsePersistedLine(line7))
        assertEquals(Triple("def", 2_000L, progressive), FrameRateUtils.parsePersistedLine(line6))
        assertEquals(false, FrameRateUtils.parsePersistedLine("x|1|29.97|29.97||")?.third?.interlaced)
        assertNull(FrameRateUtils.parsePersistedLine("x|1|29.97"))
    }

    @Test
    fun aProbeWriteKeepsTheInterlacedMark() {
        FrameRateUtils.cacheFrameRate("https://h/a.mkv", emptyMap(), FrameRateDetection(29.97f, ntsc30, interlaced = true), "a.mkv")
        FrameRateUtils.cacheFrameRate("https://h/a.mkv", emptyMap(), FrameRateDetection(29.97f, ntsc30), "a.mkv")
        assertEquals(true, FrameRateUtils.getCachedFrameRate("https://h/a.mkv", emptyMap(), "a.mkv")?.interlaced)
    }

    @Test
    fun aDifferentRateReplacesTheMark() {
        FrameRateUtils.cacheFrameRate("https://h/b.mkv", emptyMap(), FrameRateDetection(29.97f, ntsc30, interlaced = true), "b.mkv")
        FrameRateUtils.cacheFrameRate("https://h/b.mkv", emptyMap(), FrameRateDetection(23.976f, 24000f / 1001f), "b.mkv")
        assertEquals(false, FrameRateUtils.getCachedFrameRate("https://h/b.mkv", emptyMap(), "b.mkv")?.interlaced)
    }

    @Test
    fun seedValidation() {
        FrameRateUtils.allowLowRates = true
        assertTrue(FrameRateUtils.seedMissedFieldRate(trackInterlaced = true, seedInterlaced = false, snappedTrack = ntsc30))
        assertFalse(FrameRateUtils.seedMissedFieldRate(trackInterlaced = true, seedInterlaced = true, snappedTrack = ntsc30))
        assertFalse(FrameRateUtils.seedMissedFieldRate(trackInterlaced = false, seedInterlaced = false, snappedTrack = ntsc30))
        assertFalse(FrameRateUtils.seedMissedFieldRate(trackInterlaced = true, seedInterlaced = false, snappedTrack = 24000f / 1001f))
        FrameRateUtils.allowLowRates = false
        assertFalse(FrameRateUtils.seedMissedFieldRate(trackInterlaced = true, seedInterlaced = false, snappedTrack = ntsc30))
    }
}
