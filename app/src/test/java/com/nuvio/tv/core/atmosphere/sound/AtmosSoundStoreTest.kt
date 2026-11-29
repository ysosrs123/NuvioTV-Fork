package com.nuvio.tv.core.atmosphere.sound

import android.content.Context
import io.mockk.mockk
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ShortBuffer

class AtmosSoundStoreTest {
    private val film = Any()
    private val small = 4L * 1024L * 1024L
    private val large = 10L * 1024L * 1024L

    private fun pcm(seconds: Float) = AtmosPcm(ShortBuffer.allocate(0), (seconds * 48_000f).toInt())

    private fun fill(store: AtmosSoundStore) {
        store.layersWanted(true)
        assertTrue(store.putLayer("storm/bed_drizzle.ogg", pcm(31.36f)))
        assertTrue(store.putLayer("storm/bed_downpour.ogg", pcm(20.48f)))
        assertTrue(store.putClip("storm/thunder_near.ogg", pcm(14.8f)))
    }

    @Before
    fun clean() = AtmosSoundGate.resetForTest()

    @After
    fun tidy() {
        AtmosSoundGate.drop(film)
    }

    @Test
    fun `nothing is taken in before Home is in front`() {
        val store = AtmosSoundStore(large, small)
        assertFalse(store.putLayer("storm/bed_drizzle.ogg", pcm(31.36f)))
        assertFalse(store.putClip("storm/thunder_near.ogg", pcm(14.8f)))
        assertEquals(0L, store.bytes)
    }

    @Test
    fun `a rain mood with a thunder stays near fourteen megabytes`() {
        val store = AtmosSoundStore(large, small).apply { open() }
        fill(store)
        assertEquals(9_953_280L + 2_841_600L, store.bytes)
        for (thunder in AtmosSoundCatalog.thunder) {
            val next = pcm(thunder.seconds)
            store.makeRoomForClip(next.frames * 4L)
            store.putClip(thunder.file, next)
            assertTrue("${store.bytes}", store.bytes <= 9_953_280L + small)
        }
        assertEquals(3, store.files.size)
    }

    @Test
    fun `leaving Home gives every decoded sound back at once and takes none until Home is back`() {
        val store = AtmosSoundStore(large, small).apply { open() }
        fill(store)
        store.close()
        assertEquals(0L, store.bytes)
        assertNull(store.layer("storm/bed_drizzle.ogg"))
        assertNull(store.clip("storm/thunder_near.ogg"))
        assertFalse("a decode that finishes late is not kept", store.putLayer("storm/bed_drizzle.ogg", pcm(31.36f)))
        assertFalse(store.putClip("storm/thunder_near.ogg", pcm(14.8f)))
        assertEquals(0L, store.bytes)
        store.open()
        assertTrue(store.putLayer("storm/bed_drizzle.ogg", pcm(31.36f)))
    }

    @Test
    fun `a player holding the gate gets the memory and nothing is decoded into it meanwhile`() {
        var held = false
        val store = AtmosSoundStore(large, small) { held }.apply { open() }
        fill(store)
        assertFalse(store.yieldToPlayer())
        assertTrue(store.bytes > 0L)
        held = true
        assertFalse(store.taking)
        assertTrue(store.yieldToPlayer())
        assertEquals(0L, store.bytes)
        assertFalse(store.putLayer("storm/bed_drizzle.ogg", pcm(31.36f)))
        assertFalse(store.putClip("storm/thunder_near.ogg", pcm(14.8f)))
        assertEquals(0L, store.bytes)
        held = false
        assertTrue(store.putLayer("storm/bed_drizzle.ogg", pcm(31.36f)))
    }

    @Test
    fun `layers that are no longer wanted are let go and the one-shot cache grows back`() {
        val store = AtmosSoundStore(large, small).apply { open() }
        fill(store)
        store.keepLayers { it == "storm/bed_drizzle.ogg" }
        assertEquals(setOf("storm/bed_drizzle.ogg", "storm/thunder_near.ogg"), store.files)
        store.keepLayers { false }
        store.layersWanted(false)
        store.putClip("storm/thunder_mid.ogg", pcm(13.3f))
        store.putClip("storm/thunder_distant.ogg", pcm(16f))
        assertEquals(3, store.files.size)
    }

    @Test
    fun `the engine drops its sound the moment a film or trailer takes the gate, and on a deep silence`() {
        val engine = AtmosSoundEngine(mockk<Context>(relaxed = true))
        try {
            engine.store.open()
            fill(engine.store)
            AtmosSoundGate.hold(film, mainThread = true)
            assertEquals(0L, engine.store.bytes)
            assertFalse(engine.store.putLayer("storm/bed_drizzle.ogg", pcm(31.36f)))
            AtmosSoundGate.drop(film)

            fill(engine.store)
            assertTrue(engine.store.bytes > 0L)
            engine.silence(deep = true)
            assertEquals(0L, engine.store.bytes)
            assertFalse(engine.store.putClip("storm/thunder_near.ogg", pcm(14.8f)))

            engine.store.open()
            fill(engine.store)
            engine.silence(deep = false)
            assertTrue("a short fade keeps its sound", engine.store.bytes > 0L)
        } finally {
            engine.release()
        }
        assertEquals(0L, engine.store.bytes)
        engine.store.open()
        fill(engine.store)
        AtmosSoundGate.hold(film, mainThread = true)
        assertTrue("a released engine no longer listens to the gate", engine.store.bytes > 0L)
    }

    @Test
    fun `every box may have background layers, and a memory line can be set again`() {
        assertEquals(0L, AtmosSoundRoom.LAYERS_FROM_BYTES)
        assertTrue(AtmosSoundRoom.layersAllowed(0L))
        assertTrue(AtmosSoundRoom.layersAllowed(950_000_000L))
        assertTrue(AtmosSoundRoom.layersAllowed(1_900_000_000L))
        assertTrue(AtmosSoundRoom.layersAllowed(7_600_000_000L))

        val line = 2_560L * 1024L * 1024L
        assertFalse(AtmosSoundRoom.layersAllowed(0L, line))
        assertFalse(AtmosSoundRoom.layersAllowed(1_900_000_000L, line))
        assertFalse(AtmosSoundRoom.layersAllowed(line - 1L, line))
        assertTrue(AtmosSoundRoom.layersAllowed(line, line))
        assertTrue(AtmosSoundRoom.layersAllowed(2_900_000_000L, line))
    }
}
