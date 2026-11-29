package com.nuvio.tv.core.atmosphere.sound

import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

class AtmosSoundGateTest {
    private val film = Any()
    private val trailer = Any()

    @Before
    fun clean() = AtmosSoundGate.resetForTest()

    @After
    fun tidy() {
        AtmosSoundGate.drop(film)
        AtmosSoundGate.drop(trailer)
        while (AtmosSoundGate.openOutputs > 0) AtmosSoundGate.closed()
    }

    @Test
    fun `no output may open while any player holds the gate`() {
        assertTrue(AtmosSoundGate.mayOpen())
        AtmosSoundGate.hold(film, mainThread = false)
        AtmosSoundGate.hold(trailer, mainThread = true)
        assertFalse(AtmosSoundGate.mayOpen())
        AtmosSoundGate.drop(film)
        assertFalse(AtmosSoundGate.mayOpen())
        AtmosSoundGate.drop(trailer)
        assertTrue(AtmosSoundGate.mayOpen())
        AtmosSoundGate.drop(trailer)
        assertTrue(AtmosSoundGate.mayOpen())
    }

    @Test
    fun `a player waits for an open output to close`() {
        AtmosSoundGate.opened()
        val closer = thread {
            while (!AtmosSoundGate.busy) Thread.sleep(1L)
            Thread.sleep(15L)
            AtmosSoundGate.closed()
        }
        val started = System.nanoTime()
        AtmosSoundGate.hold(film, waitMs = 2_000L, mainThread = false)
        val waited = (System.nanoTime() - started) / 1_000_000L
        closer.join()
        assertEquals(0, AtmosSoundGate.openOutputs)
        assertTrue("waited $waited ms", waited in 10L..1_500L)
    }

    @Test
    fun `the wait is capped when an output never closes`() {
        AtmosSoundGate.opened()
        val started = System.nanoTime()
        AtmosSoundGate.hold(film, waitMs = 100L, mainThread = false)
        val waited = (System.nanoTime() - started) / 1_000_000L
        assertTrue("waited $waited ms", waited in 90L..600L)
        assertFalse(AtmosSoundGate.mayOpen())
    }

    @Test
    fun `holding with nothing open returns at once`() {
        val started = System.nanoTime()
        AtmosSoundGate.hold(film, mainThread = false)
        assertTrue((System.nanoTime() - started) / 1_000_000L < 50L)
    }

    @Test
    fun `on the main thread a player never waits, and the gate is shut all the same`() {
        AtmosSoundGate.opened()
        val started = System.nanoTime()
        AtmosSoundGate.hold(film, waitMs = 5_000L, mainThread = true)
        val waited = (System.nanoTime() - started) / 1_000_000L
        assertTrue("waited $waited ms", waited < 50L)
        assertTrue(AtmosSoundGate.busy)
        assertFalse(AtmosSoundGate.mayOpen())
        assertEquals(1, AtmosSoundGate.openOutputs)
        AtmosSoundGate.drop(film)
        assertTrue(AtmosSoundGate.mayOpen())
    }

    private class FakeTrailerPool {
        @Volatile var owner: Any? = Any()
    }

    private class FakePlayerViewModel

    @Test
    fun `a hold ends by itself once its holder says it is no longer playing`() {
        val pool = FakeTrailerPool()
        AtmosSoundGate.hold(pool, mainThread = true, stillHolding = { pool.owner != null })
        assertTrue(AtmosSoundGate.busy)
        assertEquals(1, AtmosSoundGate.holders)
        pool.owner = null
        assertFalse("never dropped, yet let go", AtmosSoundGate.busy)
        assertTrue(AtmosSoundGate.mayOpen())
        assertEquals(0, AtmosSoundGate.holders)

        pool.owner = Any()
        assertFalse("a hold that ended does not come back by itself", AtmosSoundGate.busy)
        AtmosSoundGate.hold(pool, mainThread = true, stillHolding = { pool.owner != null })
        assertTrue(AtmosSoundGate.busy)
        AtmosSoundGate.drop(pool)
        assertFalse(AtmosSoundGate.busy)
    }

    @Test
    fun `a holder whose check fails to answer keeps the gate, and one without a check holds until it drops`() {
        val broken = FakeTrailerPool()
        AtmosSoundGate.hold(broken, mainThread = true, stillHolding = { throw IllegalStateException() })
        assertTrue(AtmosSoundGate.busy)
        AtmosSoundGate.drop(broken)
        AtmosSoundGate.hold(film, mainThread = true)
        assertTrue(AtmosSoundGate.busy)
        AtmosSoundGate.drop(film)
        assertFalse(AtmosSoundGate.busy)
    }

    @Test
    fun `the log says who took the gate, who let go and how many still hold it`() {
        val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
        AtmosSoundGate.log = { lines.add(it) }
        val pool = FakeTrailerPool()
        val viewModel = FakePlayerViewModel()
        AtmosSoundGate.hold(pool, mainThread = true, stillHolding = { pool.owner != null })
        AtmosSoundGate.hold(pool, mainThread = true, stillHolding = { pool.owner != null })
        AtmosSoundGate.hold(viewModel, mainThread = true)
        AtmosSoundGate.drop(viewModel)
        AtmosSoundGate.drop(viewModel)
        pool.owner = null
        assertFalse(AtmosSoundGate.busy)
        assertEquals(
            listOf(
                "gate taken by trailer, holders 1",
                "gate taken by film, holders 2",
                "gate let go by film, holders 1",
                "gate let go by trailer, it is no longer playing, holders 0"
            ),
            lines.toList()
        )
    }
}
