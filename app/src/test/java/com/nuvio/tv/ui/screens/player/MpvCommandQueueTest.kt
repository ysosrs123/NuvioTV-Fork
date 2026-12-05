package com.nuvio.tv.ui.screens.player

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MpvCommandQueueTest {

    private class HeldExecutor : Executor {
        val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) {
            tasks.addLast(command)
        }
        fun runAll() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    private val held = HeldExecutor()
    private var core = 1
    private var media = 1
    private val queue = MpvCommandQueue(MpvWorker(held), { core }, { media })

    private val realExecutor = Executors.newSingleThreadExecutor()

    @After
    fun tearDown() {
        realExecutor.shutdownNow()
    }

    @Test
    fun `pause is only queued, never sent on the calling thread`() {
        val sent = mutableListOf<Boolean>()
        queue.postPause(true) { sent += it }
        assertTrue(sent.isEmpty())
        assertEquals(1, held.tasks.size)
        held.runAll()
        assertEquals(listOf(true), sent)
    }

    @Test
    fun `pause runs on the worker thread`() {
        val worker = MpvWorker(realExecutor)
        val realQueue = MpvCommandQueue(worker, { 1 }, { 1 })
        val caller = Thread.currentThread()
        var sentOn: Thread? = null
        realQueue.postPause(true) { sentOn = Thread.currentThread() }
        worker.awaitIdle()
        assertNotEquals(caller, sentOn)
    }

    @Test
    fun `a key press returns at once while mpv's core is stuck`() {
        val worker = MpvWorker(realExecutor)
        val realQueue = MpvCommandQueue(worker, { 1 }, { 1 })
        val stuck = CountDownLatch(1)
        worker.post("stuck read") { stuck.await(5, TimeUnit.SECONDS) }
        val startedAt = System.nanoTime()
        realQueue.postPause(true) { }
        val tookMs = (System.nanoTime() - startedAt) / 1_000_000
        assertTrue("took $tookMs ms", tookMs < 100)
        stuck.countDown()
        assertTrue(worker.awaitIdle(5_000))
    }

    @Test
    fun `only the newest pause request reaches mpv`() {
        val sent = mutableListOf<Boolean>()
        queue.postPause(true) { sent += it }
        queue.postPause(false) { sent += it }
        queue.postPause(true) { sent += it }
        held.runAll()
        assertEquals(listOf(true), sent)
    }

    @Test
    fun `only the newest subtitle style reaches mpv, after a track pick queued first`() {
        val order = mutableListOf<String>()
        queue.postForMedia("subtitle track") { order += "sid" }
        queue.postSubtitleStyle { order += "style 1" }
        queue.postSubtitleStyle { order += "style 2" }
        assertTrue(order.isEmpty())
        held.runAll()
        assertEquals(listOf("sid", "style 2"), order)
    }

    @Test
    fun `a subtitle style for a released core is dropped`() {
        var ran = false
        queue.postSubtitleStyle { ran = true }
        core += 1
        held.runAll()
        assertFalse(ran)
    }

    @Test
    fun `commands keep their order in the one queue`() {
        val order = mutableListOf<String>()
        queue.post("speed") { order += "speed" }
        queue.postForMedia("seek") { order += "seek" }
        queue.postPause(false) { order += "pause" }
        queue.post("audio delay") { order += "delay" }
        held.runAll()
        assertEquals(listOf("speed", "seek", "pause", "delay"), order)
    }

    @Test
    fun `commands for a released core are dropped`() {
        var ran = false
        queue.post("speed") { ran = true }
        core += 1
        held.runAll()
        assertFalse(ran)
    }

    @Test
    fun `a seek or track pick for the previous file is dropped`() {
        val order = mutableListOf<String>()
        queue.postForMedia("seek") { order += "seek" }
        queue.post("subtitle delay") { order += "delay" }
        media += 1
        held.runAll()
        assertEquals(listOf("delay"), order)
    }

    @Test
    fun `only the newest of several queued seeks reaches mpv`() {
        val sent = mutableListOf<String>()
        queue.postSeek("seek") { sent += "10s" }
        queue.postSeek("exact seek") { sent += "20s" }
        queue.post("speed") { sent += "speed" }
        queue.postSeek("seek") { sent += "30s" }
        held.runAll()
        assertEquals(listOf("speed", "30s"), sent)
    }

    @Test
    fun `a seek still waiting for the previous file is dropped`() {
        var ran = false
        queue.postSeek("seek") { ran = true }
        media += 1
        held.runAll()
        assertFalse(ran)
    }

    @Test
    fun `a failed command does not stop later ones`() {
        var ran = false
        queue.post("broken") { error("mpv refused") }
        queue.post("next") { ran = true }
        held.runAll()
        assertTrue(ran)
    }

    @Test
    fun `waiting before a load gives up on a stuck core`() {
        val worker = MpvWorker(realExecutor)
        val realQueue = MpvCommandQueue(worker, { 1 }, { 1 })
        val stuck = CountDownLatch(1)
        worker.post("stuck") { stuck.await(5, TimeUnit.SECONDS) }
        assertFalse(realQueue.drainBeforeLoad(timeoutMs = 50L))
        stuck.countDown()
        assertTrue(realQueue.drainBeforeLoad(timeoutMs = 5_000L))
    }

    @Test
    fun `waiting before a load lets queued settings through first`() {
        val worker = MpvWorker(realExecutor)
        val realQueue = MpvCommandQueue(worker, { 1 }, { 1 })
        val order = Collections.synchronizedList(mutableListOf<String>())
        realQueue.post("audio-spdif") {
            Thread.sleep(20)
            order += "spdif"
        }
        assertTrue(realQueue.drainBeforeLoad(timeoutMs = 5_000L))
        order += "loadfile"
        assertEquals(listOf("spdif", "loadfile"), order)
    }

    @Test
    fun `a bounded call returns the value read on the worker`() {
        val worker = MpvWorker(realExecutor)
        val caller = Thread.currentThread()
        val readOn = worker.callOrNull(1_000L) { Thread.currentThread() }
        assertNotEquals(caller, readOn)
    }

    @Test
    fun `a bounded call gives up on a stuck core and still runs later`() {
        val worker = MpvWorker(realExecutor)
        val stuck = CountDownLatch(1)
        val ranLater = CountDownLatch(1)
        worker.post("stuck") { stuck.await(5, TimeUnit.SECONDS) }
        val startedAt = System.nanoTime()
        val value = worker.callOrNull(100L) {
            ranLater.countDown()
            "width"
        }
        val tookMs = (System.nanoTime() - startedAt) / 1_000_000
        assertNull(value)
        assertTrue("took $tookMs ms", tookMs < 2_000)
        stuck.countDown()
        assertTrue(ranLater.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun `a bounded call that fails reads as unknown`() {
        val worker = MpvWorker(realExecutor)
        assertNull(worker.callOrNull<String>(1_000L) { error("core gone") })
    }
}
