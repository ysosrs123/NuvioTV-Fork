package com.nuvio.tv.core.atmosphere.sound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ShortBuffer
import kotlin.math.abs

class AtmosMixerTest {
    private fun pcm(frames: Int, left: (Int) -> Int, right: (Int) -> Int = left): AtmosPcm {
        val data = ShortArray(frames * 2)
        for (i in 0 until frames) {
            data[i * 2] = left(i).toShort()
            data[i * 2 + 1] = right(i).toShort()
        }
        return AtmosPcm(ShortBuffer.wrap(data), frames)
    }

    private fun open(): AtmosMixer = AtmosMixer().apply { setMaster(1f, 0f) }

    private fun AtmosMixer.take(frames: Int): ShortArray = ShortArray(frames * 2).also { mix(it, frames) }

    @Test
    fun `a layer goes round without a gap or a repeat at the join`() {
        val mixer = open()
        mixer.layer("bed", pcm(100, { it + 1 }, { -(it + 1) }), 1f, 0f)
        val out = mixer.take(64) + mixer.take(64) + mixer.take(122)
        for (i in 0 until 250) {
            assertEquals("frame $i", i % 100 + 1, out[i * 2].toInt())
            assertEquals("frame $i", -(i % 100 + 1), out[i * 2 + 1].toInt())
        }
        assertEquals(1, mixer.layerCount)
    }

    @Test
    fun `layers add up at their own levels and a layer can start anywhere in its period`() {
        val mixer = open()
        mixer.layer("a", pcm(50, { 10_000 }), AtmosMixer.level(0f), 0f)
        mixer.layer("b", pcm(70, { 10_000 }), AtmosMixer.level(-4f), 0f)
        val out = mixer.take(200)
        for (i in 0 until 200) assertEquals(16_309.0, out[i * 2].toDouble(), 2.0)
        assertEquals(0.501f, AtmosMixer.level(-6f), 0.001f)

        val offset = open()
        offset.layer("c", pcm(100, { it }), 1f, 0f, startFrame = 130)
        assertEquals(30, offset.take(1)[0].toInt())
    }

    @Test
    fun `silence is a quick ramp to nothing and stays nothing`() {
        val mixer = open()
        mixer.layer("bed", pcm(480, { 20_000 }), 1f, 0f)
        mixer.play(pcm(48_000, { 5_000 }), 1f)
        assertEquals(25_000, mixer.take(10)[0].toInt())
        assertFalse(mixer.silent)

        mixer.setMaster(0f, 0.25f)
        val fade = mixer.take(12_100)
        assertTrue(fade[0] in 24_990..25_000)
        for (i in 1 until 12_100) assertTrue("frame $i", fade[i * 2] <= fade[(i - 1) * 2])
        assertTrue(abs(fade[6_000 * 2] - 12_500) < 50)
        assertEquals(0, fade[12_099 * 2].toInt())
        assertTrue(mixer.silent)
        assertTrue(mixer.take(4_800).all { it.toInt() == 0 })

        mixer.clear()
        assertTrue(mixer.empty)
        mixer.setMaster(1f, 1.2f)
        assertFalse(mixer.silent)
    }

    @Test
    fun `a one-shot waits out its delay, plays once and goes`() {
        val mixer = open()
        mixer.play(pcm(100, { 1_000 + it }), 0.5f, delayFrames = 480)
        assertEquals(1, mixer.oneShotCount)
        val out = mixer.take(700)
        for (i in 0 until 480) assertEquals(0, out[i * 2].toInt())
        for (i in 0 until 100) assertEquals((1_000 + i) / 2, out[(480 + i) * 2].toInt())
        for (i in 580 until 700) assertEquals(0, out[i * 2].toInt())
        assertEquals(0, mixer.oneShotCount)
        assertTrue(mixer.empty)
    }

    @Test
    fun `a layer that is no longer wanted fades away while the next one comes in`() {
        val mixer = open()
        mixer.layer("old", pcm(100, { 10_000 }), 1f, 0f)
        mixer.take(10)
        mixer.keepLayers(setOf("new"), 0.1f)
        mixer.layer("new", pcm(130, { 10_000 }, { 0 }), 1f, 0.1f)
        assertTrue(mixer.hasLayer("old"))
        val cross = mixer.take(4_900)
        for (i in 0 until 4_900) assertEquals("frame $i", 10_000.0, cross[i * 2].toDouble(), 3.0)
        assertTrue(cross[2_400 * 2 + 1] in 4_990..5_010)
        assertEquals(0, cross[4_899 * 2 + 1].toInt())
        assertFalse(mixer.hasLayer("old"))
        assertTrue(mixer.hasLayer("new"))

        mixer.layer("new", pcm(130, { 0 }), 0.5f, 0f)
        assertEquals(5_000, mixer.take(1)[0].toInt())
        assertEquals(1, mixer.layerCount)
    }

    @Test
    fun `loud sums are held at full scale and empty sound is refused`() {
        val mixer = open()
        mixer.layer("a", pcm(10, { 30_000 }, { -30_000 }), 1f, 0f)
        mixer.layer("b", pcm(10, { 30_000 }, { -30_000 }), 1f, 0f)
        val out = mixer.take(10)
        assertEquals(32_767, out[0].toInt())
        assertEquals(-32_768, out[1].toInt())

        val nothing = open()
        nothing.layer("none", AtmosPcm(ShortBuffer.allocate(0), 0), 1f, 0f)
        nothing.play(AtmosPcm(ShortBuffer.allocate(0), 0), 1f)
        assertTrue(nothing.empty)
        assertTrue(nothing.take(100).all { it.toInt() == 0 })
    }
}
