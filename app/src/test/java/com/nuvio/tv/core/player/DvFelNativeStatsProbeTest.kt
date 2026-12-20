package com.nuvio.tv.core.player

import android.util.Log
import androidx.media3.common.util.UnstableApi
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@UnstableApi
class DvFelNativeStatsProbeTest {

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private fun dvcc(profile: Int) = ByteArray(24).also {
        it[0] = 0x01
        it[2] = (profile shl 1).toByte()
        it[3] = 0x30
    }

    private fun nal(type: Int, layerId: Int = 0, size: Int = 6): ByteArray {
        val out = ByteArray(size) { 0x11 }
        out[0] = (((type and 0x3F) shl 1) or ((layerId shr 5) and 0x01)).toByte()
        out[1] = (((layerId and 0x1F) shl 3) or 0x01).toByte()
        return out
    }

    private fun lengthDelimited(vararg nals: ByteArray): ByteArray =
        nals.fold(ByteArray(0)) { acc, n ->
            acc + byteArrayOf((n.size ushr 24).toByte(), (n.size ushr 16).toByte(), (n.size ushr 8).toByte(), n.size.toByte()) + n
        }

    private fun annexB(vararg nals: ByteArray): ByteArray =
        nals.fold(ByteArray(0)) { acc, n -> acc + byteArrayOf(0, 0, 0, 1) + n }

    private fun observing() = DolbyVisionMatroskaTransformer(
        config = DolbyVisionConversionConfig(active = false, observeProfile7 = true, stats = DolbyVisionStatsSession())
    )

    @Test
    fun `off mode probe engages only for profile 7`() {
        val t = observing()
        assertTrue(t.shouldTransform("dvhe.07.06", dvcc(7)))
        assertFalse(t.shouldTransform("dvhe.08.06", dvcc(8)))
        assertFalse(t.shouldTransform("dvhe.05.06", dvcc(5)))
        assertFalse(t.shouldTransform("hvc1.2.4.L153", null))
    }

    @Test
    fun `without the probe flag an inactive config still leaves profile 7 alone`() {
        val t = DolbyVisionMatroskaTransformer(config = DolbyVisionConversionConfig(active = false))
        assertFalse(t.shouldTransform("dvhe.07.06", dvcc(7)))
    }

    @Test
    fun `off mode probe hands every byte on untouched`() {
        val t = observing()
        val sample = lengthDelimited(nal(35, size = 3), nal(1, size = 120), nal(63, size = 40), nal(1, layerId = 1, size = 30), nal(62, size = 60))
        val original = sample.copyOf()
        val out = t.transformHevcSample(sample, sample.size, 4, null, dvcc(7))!!
        assertEquals(sample.size, t.lastTransformedSampleLength())
        assertArrayEquals(original, out.copyOf(t.lastTransformedSampleLength()))
        assertNull(t.onDolbyVisionCodecString("dvhe.07.06", dvcc(7)))
    }

    @Test
    fun `enhancement layer is found in length delimited samples`() {
        val withWrapper = lengthDelimited(nal(1), nal(63), nal(62))
        val withLayer = lengthDelimited(nal(1), nal(1, layerId = 1), nal(62))
        val baseOnly = lengthDelimited(nal(35), nal(1), nal(62))
        assertTrue(HevcDvRpuStripper.hasEnhancementLayerLengthDelimited(withWrapper, withWrapper.size, 4))
        assertTrue(HevcDvRpuStripper.hasEnhancementLayerLengthDelimited(withLayer, withLayer.size, 4))
        assertFalse(HevcDvRpuStripper.hasEnhancementLayerLengthDelimited(baseOnly, baseOnly.size, 4))
        assertFalse(HevcDvRpuStripper.hasEnhancementLayerLengthDelimited(withWrapper, withWrapper.size, 0))
    }

    @Test
    fun `enhancement layer is found in annex b samples`() {
        val withWrapper = annexB(nal(1), nal(63), nal(62))
        val withLayer = annexB(nal(1), nal(1, layerId = 1))
        val baseOnly = annexB(nal(35), nal(1), nal(62))
        assertTrue(HevcDvRpuStripper.hasEnhancementLayerAnnexB(withWrapper, withWrapper.size))
        assertTrue(HevcDvRpuStripper.hasEnhancementLayerAnnexB(withLayer, withLayer.size))
        assertFalse(HevcDvRpuStripper.hasEnhancementLayerAnnexB(baseOnly, baseOnly.size))
    }

    @Test
    fun `fel module is read from the process map`() {
        assertTrue(DvFelModule.mapsShowModule(sequenceOf(
            "7f00000000-7f00001000 r-xp 00000000 00:01 123 /system/lib64/libc.so",
            "7f10000000-7f10100000 r-xp 00000000 00:05 456 /memfd:libdvfelplay.so (deleted)"
        )))
        assertTrue(DvFelModule.mapsShowModule(sequenceOf(
            "7f10000000-7f10100000 r-xp 00000000 fd:03 789 /data/user/0/com.nuvio.tv.test/code_cache/.dvfelplay.so"
        )))
        assertFalse(DvFelModule.mapsShowModule(sequenceOf(
            "7f00000000-7f00001000 r-xp 00000000 00:01 123 /system/lib64/libc.so",
            "7f20000000-7f20001000 r-xp 00000000 00:01 124 /vendor/lib64/libstagefright_soft_dolby.so"
        )))
        assertFalse(DvFelModule.mapsShowModule(emptySequence()))
    }

    @Test
    fun `el layer state resets with the session`() {
        val stats = DolbyVisionStatsSession()
        stats.recordElPresent(true)
        assertEquals(true, stats.getElPresent())
        stats.reset()
        assertEquals(null, stats.getElPresent())
    }
}
