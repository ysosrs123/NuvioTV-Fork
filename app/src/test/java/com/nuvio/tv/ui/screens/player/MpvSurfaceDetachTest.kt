package com.nuvio.tv.ui.screens.player

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MpvSurfaceDetachTest {

    private val executor = Executors.newSingleThreadExecutor()
    private val worker = MpvWorker(executor)
    private val detach = MpvSurfaceDetach(worker)

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    @Test
    fun `a healthy detach runs on the worker and finishes before returning`() {
        val caller = Thread.currentThread()
        var ranOn: Thread? = null
        assertTrue(detach.detach(1_000L) { ranOn = Thread.currentThread() })
        assertNotEquals(caller, ranOn)
        assertFalse(detach.pending)
        assertFalse(worker.stillHung)
    }

    @Test
    fun `a stuck core costs the caller only the short wait and marks mpv hung`() {
        val stuck = CountDownLatch(1)
        worker.post("deinterlace") { stuck.await(10, TimeUnit.SECONDS) }
        var detached = false
        val started = System.nanoTime()
        assertFalse(detach.detach(150L) { detached = true })
        val waitedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("waited $waitedMs ms", waitedMs < 2_000)
        assertFalse(detached)
        assertTrue(detach.pending)
        assertTrue(worker.stillHung)

        stuck.countDown()
        assertEquals(true, worker.callOrNull(5_000L) { true })
        assertTrue(detached)
        assertFalse(detach.pending)
        assertFalse(worker.stillHung)
    }

    @Test
    fun `a new surface is attached only after the late detach`() {
        val order = Collections.synchronizedList(mutableListOf<String>())
        val stuck = CountDownLatch(1)
        worker.post("deinterlace") { stuck.await(10, TimeUnit.SECONDS) }
        assertFalse(detach.detach(100L) { order += "detach" })
        detach.afterDetach("surface attach") { order += "attach" }
        detach.afterDetach("surface size") { order += "size" }
        assertTrue(order.isEmpty())

        stuck.countDown()
        assertTrue(worker.awaitIdle(5_000L))
        assertEquals(listOf("detach", "attach", "size"), order)
        assertFalse(detach.pending)
    }

    @Test
    fun `surface work runs at once when no detach is waiting`() {
        val caller = Thread.currentThread()
        var ranOn: Thread? = null
        detach.afterDetach("surface attach") { ranOn = Thread.currentThread() }
        assertEquals(caller, ranOn)
    }

    @Test
    fun `a failing detach is not taken for a stuck core`() {
        assertTrue(detach.detach(1_000L) { error("surface already gone") })
        assertFalse(detach.pending)
        assertFalse(worker.stillHung)
    }

    @Test
    fun `a detach from the worker itself runs in place`() {
        var result: Boolean? = null
        worker.post("surface") { result = detach.detach(1_000L) { } }
        assertTrue(worker.awaitIdle(5_000L))
        assertEquals(true, result)
        assertFalse(detach.pending)
    }
}
