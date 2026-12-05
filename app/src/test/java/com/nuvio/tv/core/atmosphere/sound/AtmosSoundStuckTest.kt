package com.nuvio.tv.core.atmosphere.sound

import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ShortBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AtmosSoundStuckTest {
    /** Like a track on an output nobody drains: the write does not come back until the track is let go. */
    private class Held : AtmosLine {
        val entered = CountDownLatch(1)
        private val let = CountDownLatch(1)
        val closed: Boolean get() = let.count == 0L

        override fun write(data: ShortArray, offset: Int, count: Int): Int {
            entered.countDown()
            let.await()
            return -1
        }

        override fun close() = let.countDown()
    }

    /** Takes nothing, ever, and says so at once. */
    private class Dead : AtmosLine {
        @Volatile var closed = false
        override fun write(data: ShortArray, offset: Int, count: Int): Int = 0
        override fun close() {
            closed = true
        }
    }

    private class Good : AtmosLine {
        val wrote = CountDownLatch(1)
        @Volatile var closed = false

        override fun write(data: ShortArray, offset: Int, count: Int): Int {
            if (closed) return -1
            wrote.countDown()
            Thread.sleep(count / 96L)
            return count
        }

        override fun close() {
            closed = true
        }
    }

    private val film = Any()
    private val clock = { System.nanoTime() / 1_000_000L }
    private val logs = CopyOnWriteArrayList<String>()
    private val lines = ConcurrentLinkedQueue<AtmosLine>()
    private val opened = AtomicInteger(0)
    private val engines = ArrayList<AtmosSoundEngine>()

    private fun engine(patience: AtmosSoundPatience = AtmosSoundPatience()): AtmosSoundEngine = AtmosSoundEngine(
        decodeFile = { _, _ -> AtmosPcm(ShortBuffer.wrap(ShortArray(48_000 * 2 * 3) { 1_000 }), 48_000 * 3) },
        opener = {
            opened.incrementAndGet()
            lines.poll() ?: Good()
        },
        otherSound = { false },
        now = clock,
        patience = patience,
        log = { logs.add(it) }
    ).also { engines += it }

    private fun thunder(engine: AtmosSoundEngine) {
        engine.wake()
        engine.play("storm/thunder_near.ogg", 0f, 0L)
    }

    private fun until(ms: Long, done: () -> Boolean): Boolean {
        val end = clock() + ms
        while (clock() < end) {
            if (done()) return true
            Thread.sleep(5L)
        }
        return done()
    }

    private fun stuck(engine: AtmosSoundEngine): Held {
        val held = Held()
        lines += held
        thunder(engine)
        assertTrue("the sound thread never reached the output", held.entered.await(10, TimeUnit.SECONDS))
        assertEquals(1, AtmosSoundGate.openOutputs)
        assertFalse(held.closed)
        return held
    }

    private fun opensAFreshOne(engine: AtmosSoundEngine) {
        val good = Good()
        lines += good
        thunder(engine)
        assertTrue("no fresh output", good.wrote.await(10, TimeUnit.SECONDS))
        assertEquals(1, AtmosSoundGate.openOutputs)
    }

    @Before
    fun clean() = AtmosSoundGate.resetForTest()

    @After
    fun tidy() {
        AtmosSoundGate.drop(film)
        engines.forEach { it.release() }
        until(2_000L) { AtmosSoundGate.openOutputs == 0 }
        while (AtmosSoundGate.openOutputs > 0) AtmosSoundGate.closed()
    }

    @Test
    fun `a film starting off the main thread closes an output the sound thread is held in`() {
        val engine = engine()
        val held = stuck(engine)
        val started = clock()
        AtmosSoundGate.hold(film, mainThread = false)
        val waited = clock() - started
        assertTrue(held.closed)
        assertEquals(0, AtmosSoundGate.openOutputs)
        assertTrue("waited $waited ms", waited in 50L..3_000L)
        assertTrue(logs.toString(), logs.any { "forced" in it })

        AtmosSoundGate.drop(film)
        opensAFreshOne(engine)
    }

    @Test
    fun `a film starting on the main thread does not wait and the output is closed for it all the same`() {
        val engine = engine()
        val held = stuck(engine)
        AtmosSoundGate.hold(film, mainThread = true)
        assertTrue(until(5_000L) { held.closed })
        assertTrue(until(1_000L) { AtmosSoundGate.openOutputs == 0 })
        assertTrue(logs.toString(), logs.any { "forced" in it })

        AtmosSoundGate.drop(film)
        opensAFreshOne(engine)
    }

    @Test
    fun `a deep silence closes an output the sound thread is held in`() {
        val engine = engine()
        val held = stuck(engine)
        engine.silence(deep = true)
        assertTrue(until(5_000L) { held.closed })
        assertEquals(0, AtmosSoundGate.openOutputs)
        assertEquals(0L, engine.store.bytes)
        assertTrue(logs.toString(), logs.any { "forced" in it })

        opensAFreshOne(engine)
    }

    @Test
    fun `switching Atmosphere off ends with the output released even when the sound thread is held`() {
        val engine = engine()
        val held = stuck(engine)
        engine.release()
        assertTrue(until(5_000L) { held.closed })
        assertEquals(0, AtmosSoundGate.openOutputs)
        engine.wake()
        engine.play("storm/thunder_near.ogg", 0f, 0L)
        Thread.sleep(150L)
        assertEquals("a released engine opens nothing", 1, opened.get())

        opensAFreshOne(engine())
    }

    @Test
    fun `an output that takes no data is given up after the bound and left alone for a while`() {
        val dead = Dead()
        lines += dead
        val engine = engine(AtmosSoundPatience(stallMs = 150L, stallRestMs = 700L))
        val started = clock()
        thunder(engine)
        assertTrue(until(10_000L) { dead.closed })
        assertTrue("given up after ${clock() - started} ms", clock() - started >= 150L)
        assertEquals(0, AtmosSoundGate.openOutputs)
        assertTrue(logs.toString(), until(2_000L) { logs.any { "took no data" in it } })
        assertFalse(logs.any { "forced" in it })

        val givenUpAt = clock()
        engine.play("storm/thunder_near.ogg", 0f, 0L)
        Thread.sleep(200L)
        if (clock() - givenUpAt < 600L) assertEquals("nothing opens during the rest", 1, opened.get())

        until(2_000L) { clock() - givenUpAt > 800L }
        opensAFreshOne(engine)
        assertEquals(2, opened.get())
    }

    @Test
    fun `a healthy output is closed by the sound thread itself, with no forcing`() {
        val good = Good()
        lines += good
        val engine = engine(AtmosSoundPatience(forceMs = 5_000L))
        thunder(engine)
        assertTrue(good.wrote.await(10, TimeUnit.SECONDS))
        AtmosSoundGate.hold(film, waitMs = 5_000L, mainThread = false)
        assertTrue(good.closed)
        assertEquals(0, AtmosSoundGate.openOutputs)
        assertTrue(logs.toString(), logs.none { "forced" in it })

        AtmosSoundGate.drop(film)
        opensAFreshOne(engine)
        engine.silence(deep = true)
        assertTrue(until(2_000L) { AtmosSoundGate.openOutputs == 0 })
        assertTrue(logs.toString(), logs.none { "forced" in it })
    }

    @Test
    fun `an output that was built but will not start is let go and never counted as open`() {
        class WillNotStart : AtmosLine {
            var closes = 0
            override fun start(): Unit = throw IllegalStateException("play() called on uninitialized AudioTrack")
            override fun write(data: ShortArray, offset: Int, count: Int): Int = count
            override fun close() {
                closes++
            }
        }
        val broken = WillNotStart()
        val output = AtmosOutput({ broken }, { logs.add(it) })
        assertEquals(null, output.open())
        assertEquals(1, broken.closes)
        assertEquals(null, output.line)
        assertEquals(0, AtmosSoundGate.openOutputs)
        assertTrue(logs.toString(), logs.any { "did not start" in it })
        assertFalse(output.close())
        assertEquals(0, AtmosSoundGate.openOutputs)

        lines += broken
        val engine = engine()
        thunder(engine)
        assertTrue(until(10_000L) { broken.closes == 2 })
        assertEquals(0, AtmosSoundGate.openOutputs)
        opensAFreshOne(engine)
    }

    @Test
    fun `the holder counts each output once however many threads close it`() {
        val line = Good()
        val output = AtmosOutput({ line }, { logs.add(it) })
        assertTrue(output.open() === line)
        assertEquals(1, AtmosSoundGate.openOutputs)
        output.closeWithin(20L, wait = true)
        assertTrue(line.closed)
        assertEquals(0, AtmosSoundGate.openOutputs)
        assertFalse(output.close())
        output.closeWithin(20L, wait = false)
        Thread.sleep(80L)
        assertEquals(0, AtmosSoundGate.openOutputs)
        assertEquals(1, logs.count { "forced" in it })

        AtmosSoundGate.hold(film, mainThread = true)
        assertEquals(null, output.open())
        assertEquals(0, AtmosSoundGate.openOutputs)
    }
}
