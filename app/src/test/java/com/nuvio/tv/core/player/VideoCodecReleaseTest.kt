package com.nuvio.tv.core.player

import android.view.Surface
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VideoCodecReleaseTest {

    private class StandIn : CodecStandIn {
        override val surface: Surface = mockk(relaxed = true)
        var released = 0
        override fun release() {
            released++
        }
    }

    private fun adapter(
        leaving: Boolean,
        queued: MutableList<Runnable>,
        surface: Surface? = mockk(relaxed = true),
        standIn: StandIn? = StandIn()
    ): Triple<LeavingScreenCodecAdapter, MediaCodecAdapter, StandIn?> {
        val inner = mockk<MediaCodecAdapter>(relaxed = true)
        val close = VideoCodecClose().apply { this.leaving = leaving }
        val gate = VideoCodecReleaseGate(background = { queued += it })
        return Triple(LeavingScreenCodecAdapter(inner, surface, close, gate) { standIn }, inner, standIn)
    }

    @Test
    fun aPlayerNotLeavingTheScreen_releasesTheCodecInPlace() {
        val queued = mutableListOf<Runnable>()
        val (adapter, inner, standIn) = adapter(leaving = false, queued = queued)
        adapter.release()
        verify(exactly = 1) { inner.release() }
        verify(exactly = 0) { inner.setOutputSurface(any()) }
        assertTrue(queued.isEmpty())
        assertEquals(0, standIn!!.released)
    }

    @Test
    fun leavingTheScreen_movesOffTheSurfaceFirst_thenReleasesOnTheBackgroundThread() {
        val queued = mutableListOf<Runnable>()
        val (adapter, inner, standIn) = adapter(leaving = true, queued = queued)
        adapter.release()
        verify(exactly = 1) { inner.setOutputSurface(standIn!!.surface) }
        verify(exactly = 0) { inner.release() }
        assertEquals(1, queued.size)

        queued.single().run()
        verifyOrder {
            inner.setOutputSurface(standIn!!.surface)
            inner.release()
        }
        assertEquals(1, standIn!!.released)
    }

    @Test
    fun aCodecWithoutASurface_isReleasedLaterWithoutAStandIn() {
        val queued = mutableListOf<Runnable>()
        val (adapter, inner, standIn) = adapter(leaving = true, queued = queued, surface = null)
        adapter.release()
        verify(exactly = 0) { inner.setOutputSurface(any()) }
        queued.single().run()
        verify(exactly = 1) { inner.release() }
        assertEquals(0, standIn!!.released)
    }

    @Test
    fun aDetachedSurface_needsNoStandIn() {
        val queued = mutableListOf<Runnable>()
        val (adapter, inner, standIn) = adapter(leaving = true, queued = queued)
        adapter.detachOutputSurface()
        adapter.release()
        verify(exactly = 0) { inner.setOutputSurface(any()) }
        queued.single().run()
        assertEquals(0, standIn!!.released)
    }

    @Test
    fun noStandIn_releasesInPlace() {
        val queued = mutableListOf<Runnable>()
        val (adapter, inner, _) = adapter(leaving = true, queued = queued, standIn = null)
        adapter.release()
        verify(exactly = 1) { inner.release() }
        assertTrue(queued.isEmpty())
    }

    @Test
    fun aRefusedSurfaceSwitch_releasesInPlace() {
        val queued = mutableListOf<Runnable>()
        val (adapter, inner, standIn) = adapter(leaving = true, queued = queued)
        every { inner.setOutputSurface(any()) } throws IllegalStateException("codec refused")
        adapter.release()
        verify(exactly = 1) { inner.release() }
        assertTrue(queued.isEmpty())
        assertEquals(1, standIn!!.released)
    }

    @Test
    fun noBackgroundThread_releasesInPlace() {
        val inner = mockk<MediaCodecAdapter>(relaxed = true)
        val standIn = StandIn()
        val adapter = LeavingScreenCodecAdapter(
            inner,
            mockk(relaxed = true),
            VideoCodecClose().apply { leaving = true },
            VideoCodecReleaseGate(background = null)
        ) { standIn }
        adapter.release()
        verify(exactly = 1) { inner.release() }
        assertEquals(1, standIn.released)
    }

    @Test
    fun aNewCodecWaitsUntilTheOldOneIsReleased() {
        val gate = VideoCodecReleaseGate(background = { work -> Thread(work).start() })
        val release = CountDownLatch(1)
        assertTrue(gate.releaseLater { release.await(5, TimeUnit.SECONDS) })
        assertEquals(1, gate.pendingCount())
        assertFalse(gate.awaitPending(timeoutMs = 50L))

        Thread {
            Thread.sleep(100L)
            release.countDown()
        }.start()
        assertTrue(gate.awaitPending(timeoutMs = 5_000L))
        assertEquals(0, gate.pendingCount())
    }

    @Test
    fun theWaitIsBounded_andALongOneIsReported() {
        val waits = mutableListOf<Triple<Long, Boolean, String>>()
        val gate = VideoCodecReleaseGate(
            onLongWait = { ms, released, who -> synchronized(waits) { waits += Triple(ms, released, who) } },
            background = { }
        )
        gate.releaseLater { }
        val startedAt = System.nanoTime()
        assertFalse(gate.awaitPending(timeoutMs = 120L, who = "trailer"))
        assertTrue((System.nanoTime() - startedAt) / 1_000_000L < 2_000L)
        assertEquals(1, waits.size)
        assertFalse(waits.single().second)
        assertEquals("trailer", waits.single().third)
    }

    @Test
    fun theScreenThreadNeverWaits() {
        val gate = VideoCodecReleaseGate(background = { }, onMainThread = { true })
        gate.releaseLater { }
        val startedAt = System.nanoTime()
        assertFalse(gate.awaitPending(timeoutMs = 2_000L))
        assertTrue((System.nanoTime() - startedAt) / 1_000_000L < 500L)
    }

    @Test
    fun aTrailerCodecWaitsForTheFilmsDecoder() {
        val gate = VideoCodecReleaseGate(background = { work -> Thread(work).start() })
        val release = CountDownLatch(1)
        gate.releaseLater { release.await(5, TimeUnit.SECONDS) }
        val created = CountDownLatch(1)
        val inner = MediaCodecAdapter.Factory { mockk(relaxed = true) }
        val factory = LeavingScreenCodecAdapterFactory(inner, VideoCodecClose(), gate, { null }, who = "trailer")
        val config = mockk<MediaCodecAdapter.Configuration>(relaxed = true)
        Thread {
            factory.createVideoAdapter(config, secure = false, tunnelled = false)
            created.countDown()
        }.start()
        assertFalse(created.await(150, TimeUnit.MILLISECONDS))
        release.countDown()
        assertTrue(created.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun aFailingRelease_stillOpensTheGate() {
        val queued = mutableListOf<Runnable>()
        val gate = VideoCodecReleaseGate(background = { queued += it })
        gate.releaseLater { throw IllegalStateException("dead codec") }
        queued.single().run()
        assertTrue(gate.awaitPending(timeoutMs = 0L))
    }

    @Test
    fun aDeviceOnMedia3sSurfaceList_releasesInPlace() {
        val queued = mutableListOf<Runnable>()
        val (adapter, inner, standIn) = adapter(leaving = true, queued = queued)
        adapter.releaseInPlace = true
        adapter.release()
        verify(exactly = 1) { inner.release() }
        verify(exactly = 0) { inner.setOutputSurface(any()) }
        assertTrue(queued.isEmpty())
        assertEquals(0, standIn!!.released)
    }

    @Test
    fun aDecoderRefusedWhileTheOldOneIsStillReleasing_isAskedForOnceMore() {
        val gate = VideoCodecReleaseGate(background = { work -> Thread(work).start() })
        val release = CountDownLatch(1)
        gate.releaseLater { release.await(5, TimeUnit.SECONDS) }
        var asked = 0
        val inner = MediaCodecAdapter.Factory {
            asked++
            if (asked == 1) {
                release.countDown()
                throw java.io.IOException("decoder busy")
            }
            mockk(relaxed = true)
        }
        val factory = LeavingScreenCodecAdapterFactory(inner, VideoCodecClose(), gate, { null })
        val config = mockk<MediaCodecAdapter.Configuration>(relaxed = true)
        var created: MediaCodecAdapter? = null
        val thread = Thread { created = factory.createVideoAdapter(config, secure = false, tunnelled = false) }
        thread.start()
        thread.join(10_000L)
        assertEquals(2, asked)
        assertTrue(created != null)
    }

    @Test
    fun aRefusalWithNothingReleasing_isNotRetried() {
        val gate = VideoCodecReleaseGate(background = { work -> Thread(work).start() })
        var asked = 0
        val inner = MediaCodecAdapter.Factory {
            asked++
            throw java.io.IOException("no decoder")
        }
        val factory = LeavingScreenCodecAdapterFactory(inner, VideoCodecClose(), gate, { null })
        val config = mockk<MediaCodecAdapter.Configuration>(relaxed = true)
        val failed = runCatching { factory.createVideoAdapter(config, secure = false, tunnelled = false) }
        assertTrue(failed.isFailure)
        assertEquals(1, asked)
    }

    @Test
    fun tunnelDetection_readsTheSessionIdAndTheFeature() {
        assertFalse(LeavingScreenCodecAdapterFactory.tunnelledFormat(hasAudioSession = false, tunnelFeature = null))
        assertTrue(LeavingScreenCodecAdapterFactory.tunnelledFormat(hasAudioSession = true, tunnelFeature = null))
        assertTrue(LeavingScreenCodecAdapterFactory.tunnelledFormat(hasAudioSession = false, tunnelFeature = 1))
        assertFalse(LeavingScreenCodecAdapterFactory.tunnelledFormat(hasAudioSession = false, tunnelFeature = 0))
    }

    @Test
    fun secureAndTunnelledCodecs_releaseInPlace() {
        assertTrue(LeavingScreenCodecAdapterFactory.releasableLater(secure = false, tunnelled = false))
        assertFalse(LeavingScreenCodecAdapterFactory.releasableLater(secure = true, tunnelled = false))
        assertFalse(LeavingScreenCodecAdapterFactory.releasableLater(secure = false, tunnelled = true))
    }
}
