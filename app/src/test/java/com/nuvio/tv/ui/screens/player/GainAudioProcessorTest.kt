package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.nuvio.tv.data.local.NightModeLevel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class GainAudioProcessorTest {

    private fun processor(
        encoding: Int = C.ENCODING_PCM_16BIT,
        channels: Int = 2,
        gainDb: Int = 0,
        level: NightModeLevel = NightModeLevel.OFF
    ) = GainAudioProcessor().apply {
        setGainDb(gainDb)
        setNightMode(level)
        configure(AudioProcessor.AudioFormat(48_000, channels, encoding))
        flush()
    }

    private fun pcm16(vararg samples: Short): ByteBuffer =
        ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder()).apply {
            samples.forEach { putShort(it) }
            flip()
        }

    private fun GainAudioProcessor.run16(input: ByteBuffer): ShortArray {
        queueInput(input)
        val out = getOutput().order(ByteOrder.nativeOrder())
        return ShortArray(out.remaining() / 2) { out.short }
    }

    private fun floats(vararg samples: Float): ByteBuffer =
        ByteBuffer.allocateDirect(samples.size * 4).order(ByteOrder.nativeOrder()).apply {
            samples.forEach { putFloat(it) }
            flip()
        }

    private fun bytesOf(buffer: ByteBuffer): ByteArray {
        val copy = buffer.duplicate()
        return ByteArray(copy.remaining()).also { copy.get(it) }
    }

    private fun GainAudioProcessor.runBytes(input: ByteBuffer): ByteArray {
        queueInput(input)
        val out = getOutput()
        return ByteArray(out.remaining()).also { out.get(it) }
    }

    @Test
    fun `stays out of the audio path when everything is off`() {
        assertFalse(processor().isActive())
        assertTrue(processor(level = NightModeLevel.MEDIUM).isActive())
        assertTrue(processor(gainDb = 4).isActive())
    }

    @Test
    fun `formats it does not handle are left alone`() {
        for (encoding in listOf(C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_8BIT)) {
            assertFalse("$encoding", processor(encoding = encoding, gainDb = 6, level = NightModeLevel.STRONG).isActive())
        }
    }

    @Test
    fun `16-bit gain keeps the sample count and channel order`() {
        val p = processor(gainDb = 6)
        val out = p.run16(pcm16(1000, -500, 2000, -1000))
        assertEquals(4, out.size)
        // 6 dB is about x2; the first samples are still ramping up from unity
        assertTrue(out[0] in 1000..2000)
        assertTrue(out[1] in -1000..-500)
        assertTrue(out[2] > 0 && out[3] < 0)
    }

    @Test
    fun `16-bit loud input is limited instead of clipped`() {
        val p = processor(gainDb = 10)
        val samples = ShortArray(48_000) { i -> (if (i % 2 == 0) 30_000 else -30_000).toShort() }
        val out = p.run16(pcm16(*samples))
        val ceiling = (PcmDynamics.LIMITER_CEILING * 32768f).toInt() + 1
        assertTrue(out.all { abs(it.toInt()) <= ceiling })
    }

    @Test
    fun `float output stays finite and in range`() {
        val p = processor(encoding = C.ENCODING_PCM_FLOAT, channels = 6, gainDb = 10, level = NightModeLevel.STRONG)
        val input = ByteBuffer.allocateDirect(6 * 4 * 4_800).order(ByteOrder.nativeOrder())
        repeat(6 * 4_800) { i -> input.putFloat(if (i % 7 == 0) 3f else -0.9f) }
        input.flip()
        p.queueInput(input)
        val out = p.getOutput().order(ByteOrder.nativeOrder())
        assertEquals(6 * 4 * 4_800, out.remaining())
        while (out.hasRemaining()) {
            val v = out.float
            assertTrue("$v", v.isFinite() && abs(v) <= 1f)
        }
    }

    @Test
    fun `flush starts the next stream from a clean state`() {
        val p = processor(level = NightModeLevel.STRONG)
        p.run16(pcm16(*ShortArray(9_600) { 29_000 }))
        p.flush()
        val out = p.run16(pcm16(300, 300))
        assertTrue("${out[0]}", abs(out[0] - 300) <= 3)
    }

    @Test
    fun `a new sample rate or channel count is picked up on configure`() {
        val p = processor(level = NightModeLevel.LIGHT)
        p.configure(AudioProcessor.AudioFormat(44_100, 6, C.ENCODING_PCM_16BIT))
        p.flush()
        val out = p.run16(pcm16(*ShortArray(6 * 100) { 100 }))
        assertEquals(600, out.size)
    }

    @Test
    fun `turning everything off takes it out at the next flush`() {
        val p = processor(level = NightModeLevel.MEDIUM)
        assertTrue(p.isActive())
        p.setNightMode(NightModeLevel.OFF)
        assertFalse(p.isProcessingEnabled())
        assertFalse(p.isActive())
    }

    @Test
    fun `16-bit passes through bit-exact once amplification is off and has settled`() {
        val p = processor(gainDb = 10)
        val loud = ShortArray(2 * 4_800) { i -> (if (i % 4 < 2) 31_000 else -31_000).toShort() }
        p.run16(pcm16(*loud))
        p.setGainDb(0)
        repeat(20) { p.run16(pcm16(*loud)) }
        val probe = pcm16(31_000, -32_000, 32_767, -32_768, 29_500, 0, 1, -1)
        val expected = bytesOf(probe)
        assertArrayEquals(expected, p.runBytes(probe))
    }

    @Test
    fun `float passes through bit-exact once night mode is off and has settled`() {
        val p = processor(encoding = C.ENCODING_PCM_FLOAT, gainDb = 4, level = NightModeLevel.STRONG)
        val loud = FloatArray(2 * 4_800) { i -> if (i % 4 < 2) 0.9f else -0.9f }
        p.runBytes(floats(*loud))
        p.setGainDb(0)
        p.setNightMode(NightModeLevel.OFF)
        repeat(60) { p.runBytes(floats(*loud)) }
        val probe = floats(0.5f, -0.999f, 1.25f, -1.5f, 1e-9f, 0f, 0.123456f, -0.75f)
        val expected = bytesOf(probe)
        assertArrayEquals(expected, p.runBytes(probe))
    }

    @Test
    fun `switching amplification off still eases down instead of jumping`() {
        val p = processor(channels = 1, gainDb = 6)
        repeat(3) { p.run16(pcm16(*ShortArray(4_800) { 1_000 })) }
        p.setGainDb(0)
        val ramp = p.run16(pcm16(*ShortArray(4_800) { 1_000 }))
        assertTrue("${ramp.first()}", ramp.first() > 1_900)
        assertTrue("${ramp.last()}", ramp.last() in 1_001..1_100)
        var maxStep = 0
        for (i in 1 until ramp.size) maxStep = maxOf(maxStep, abs(ramp[i] - ramp[i - 1]))
        assertTrue("step $maxStep", maxStep < 20)
    }

    @Test
    fun `turning amplification back on after the pass-through glides up again`() {
        val p = processor(channels = 1, gainDb = 6)
        p.run16(pcm16(*ShortArray(4_800) { 1_000 }))
        p.setGainDb(0)
        repeat(10) { p.run16(pcm16(*ShortArray(4_800) { 1_000 })) }
        val probe = pcm16(31_500, -31_500)
        val expected = bytesOf(probe)
        assertArrayEquals(expected, p.runBytes(probe))

        p.setGainDb(6)
        val ramped = p.run16(pcm16(*ShortArray(9_600) { 1_000 }))
        assertTrue("${ramped.first()}", ramped.first() < 1_010)
        var maxStep = 0
        for (i in 1 until ramped.size) maxStep = maxOf(maxStep, abs(ramped[i] - ramped[i - 1]))
        assertTrue("step $maxStep", maxStep < 20)
        assertTrue("${ramped.last()}", abs(ramped.last() - 1_995) <= 5)
    }
}
