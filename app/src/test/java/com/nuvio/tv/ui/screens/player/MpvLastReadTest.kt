package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MpvLastReadTest {

    private val executor = Executors.newSingleThreadExecutor()
    private val worker = MpvWorker(executor)
    private val read = MpvLastRead<MpvSubtitleMetricInputs>(worker)
    private val plain = MpvSubtitleMetricInputs(assSelected = false, fontSize = 55.0, marginX = 25)
    private val styled = MpvSubtitleMetricInputs(assSelected = true, fontSize = 55.0, marginX = 25)

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    @Test
    fun `a refresh reads on the worker and keeps the value`() = runBlocking {
        var readOnWorker = false
        val result = read.refresh(1_000L) {
            readOnWorker = worker.isWorkerThread
            styled
        }
        assertEquals(styled, result)
        assertEquals(styled, read.last)
        assertTrue(readOnWorker)
        assertFalse(worker.stillHung)
    }

    @Test
    fun `a stuck core gives the last value in time and marks the worker hung`() = runBlocking {
        read.update(plain)
        val stuck = CountDownLatch(1)
        worker.post("stuck read") { stuck.await(10, TimeUnit.SECONDS) }
        val started = System.nanoTime()
        val result = read.refresh(200L) { styled }
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(plain, result)
        assertTrue("took $tookMs ms", tookMs < 2_000)
        assertTrue(worker.stillHung)
        stuck.countDown()
        assertTrue(worker.awaitIdleSuspending(timeoutMs = 5_000L))
        assertFalse(worker.stillHung)
        assertEquals(styled, read.last)
    }

    @Test
    fun `a read with nothing to give keeps the last value and is not a hang`() = runBlocking {
        read.update(plain)
        assertEquals(plain, read.refresh(1_000L) { null })
        assertEquals(plain, read.refresh(1_000L) { error("core gone") })
        assertFalse(worker.stillHung)
    }

    @Test
    fun `cleared values are not handed out`() = runBlocking {
        read.update(plain)
        read.clear()
        assertNull(read.last)
        assertNull(read.refresh(1_000L) { null })
    }

    @Test
    fun `video aspect prefers the shown aspect, then the size`() {
        val doubles = mutableMapOf<String, Double>()
        val longs = mutableMapOf<String, Long>()
        val aspect = { mpvVideoAspect(doubles::get, longs::get) }
        assertNull(aspect())
        longs[MpvCachedProperty.VIDEO_W] = 1920
        longs[MpvCachedProperty.VIDEO_H] = 800
        assertEquals(2.4f, aspect()!!, 0.001f)
        longs[MpvCachedProperty.VIDEO_OUT_DW] = 1920
        longs[MpvCachedProperty.VIDEO_OUT_DH] = 1080
        assertEquals(16f / 9f, aspect()!!, 0.001f)
        doubles[MpvCachedProperty.VIDEO_ASPECT] = 1.85
        assertEquals(1.85f, aspect()!!, 0.001f)
        doubles[MpvCachedProperty.VIDEO_OUT_ASPECT] = 2.0
        assertEquals(2.0f, aspect()!!, 0.001f)
        doubles[MpvCachedProperty.VIDEO_OUT_ASPECT] = 0.0
        assertEquals(16f / 9f, aspect()!!, 0.001f)
    }

    @Test
    fun `video aspect is unknown for an empty size`() {
        val longs = mapOf(MpvCachedProperty.VIDEO_W to 0L, MpvCachedProperty.VIDEO_H to 1080L)
        assertNull(mpvVideoAspect({ null }, longs::get))
    }

    @Test
    fun `video aspect properties are observed`() {
        MpvCachedProperty.videoAspect.forEach { assertTrue(it, MpvCachedProperty.all.containsKey(it)) }
    }
}
