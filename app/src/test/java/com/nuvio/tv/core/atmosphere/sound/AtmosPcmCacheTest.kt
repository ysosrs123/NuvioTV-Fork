package com.nuvio.tv.core.atmosphere.sound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ShortBuffer

class AtmosPcmCacheTest {
    private val cap = 10L * 1024L * 1024L

    private fun clip(seconds: Float) = AtmosPcm(ShortBuffer.allocate(0), (seconds * 48_000f).toInt())

    private fun AtmosPcmCache.decode(file: String, seconds: Float): AtmosPcm {
        get(file)?.let { return it }
        val pcm = clip(seconds)
        makeRoom(pcm.frames * 4L)
        assertTrue("$file: $bytes", bytes + pcm.frames * 4L <= cap)
        put(file, pcm)
        return pcm
    }

    @Test
    fun `every firework sound stays decoded`() {
        val cache = AtmosPcmCache(cap)
        val clips = AtmosSoundCatalog.bursts + AtmosSoundCatalog.crackles
        val first = clips.map { cache.decode(it.file, it.seconds) }
        assertEquals(3_648_000L, cache.bytes)
        clips.forEachIndexed { index, it -> assertSame(first[index], cache.decode(it.file, it.seconds)) }
        assertEquals(clips.map { it.file }.toSet(), cache.files)
    }

    @Test
    fun `three thunders stay decoded and the one played longest ago makes room for a fourth`() {
        val cache = AtmosPcmCache(cap)
        val thunder = AtmosSoundCatalog.thunder.sortedByDescending { it.seconds }
        thunder.take(3).forEach { cache.decode(it.file, it.seconds) }
        assertEquals(3, cache.files.size)
        cache.decode(thunder[0].file, thunder[0].seconds)
        cache.decode(thunder[3].file, thunder[3].seconds)
        assertEquals(setOf(thunder[0].file, thunder[2].file, thunder[3].file), cache.files)
        cache.decode(thunder[4].file, thunder[4].seconds)
        assertEquals(setOf(thunder[0].file, thunder[3].file, thunder[4].file), cache.files)
        assertTrue(cache.bytes <= cap)
        assertEquals(8_563_200L, cache.bytes)
    }

    @Test
    fun `a storm never holds more than the cap however the thunder falls`() {
        val cache = AtmosPcmCache(cap)
        val random = kotlin.random.Random(3)
        repeat(500) {
            val pick = AtmosSoundCatalog.thunder[random.nextInt(AtmosSoundCatalog.thunder.size)]
            cache.decode(pick.file, pick.seconds)
            assertTrue(cache.bytes <= cap)
        }
        assertTrue("${cache.files}", cache.files.size in 3..4)
    }

    @Test
    fun `with layers playing the cache shrinks to one thunder and the layers and cache stay near fourteen megabytes`() {
        val cache = AtmosPcmCache(cap)
        AtmosSoundCatalog.thunder.sortedBy { it.seconds }.take(3).forEach { cache.put(it.file, clip(it.seconds)) }
        assertEquals(3, cache.files.size)
        val small = 4L * 1024L * 1024L
        cache.capBytes = small
        assertEquals(1, cache.files.size)
        for (thunder in AtmosSoundCatalog.thunder) {
            val pcm = clip(thunder.seconds)
            cache.makeRoom(pcm.frames * 4L)
            cache.put(thunder.file, pcm)
            assertEquals(setOf(thunder.file), cache.files)
            assertTrue(cache.bytes <= small)
        }
        val layers = ((31.36f + 20.48f) * 48_000f).toLong() * 4L
        assertEquals(9_953_280L, layers)
        assertTrue(layers + small <= 14_200_000L)
        cache.capBytes = cap
        cache.put("storm/thunder_near.ogg", clip(14.8f))
        assertEquals(2, cache.files.size)
    }

    @Test
    fun `a sound larger than the cap is not kept and clearing gives everything back`() {
        val small = AtmosPcmCache(1_000_000L)
        small.put("a", clip(1f))
        small.put("big", clip(20f))
        assertEquals(setOf("a"), small.files)
        assertNull(small.get("big"))
        small.clear()
        assertEquals(0L, small.bytes)
        assertNull(small.get("a"))
    }
}
