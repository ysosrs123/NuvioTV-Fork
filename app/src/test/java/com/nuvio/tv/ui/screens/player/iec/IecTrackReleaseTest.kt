package com.nuvio.tv.ui.screens.player.iec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class IecTrackReleaseTest {

    @Test
    fun withoutABackgroundThread_theTrackClosesAtOnce() {
        val track = CountingTrack()
        var closed = 0
        IecTrackRelease().release(track) { closed++ }
        assertEquals(1, track.released)
        assertEquals(1, closed)
    }

    @Test
    fun aNewTrackWaitsUntilTheOldOneHasClosed() {
        val gate = CountDownLatch(1)
        val track = object : CountingTrack() {
            override fun release() {
                gate.await(5, TimeUnit.SECONDS)
                super.release()
            }
        }
        val release = IecTrackRelease { work -> Thread(work).start() }
        var closed = 0
        release.release(track) { closed++ }
        assertEquals(1, release.pendingCount())
        assertFalse(release.awaitPending(timeoutMs = 50L))

        Thread {
            Thread.sleep(100L)
            gate.countDown()
        }.start()
        assertTrue(release.awaitPending(timeoutMs = 5_000L))
        assertEquals(1, track.released)
        assertEquals(1, closed)
        assertEquals(0, release.pendingCount())
    }

    @Test
    fun aTrackThatThrowsOnRelease_stillCountsAsClosed() {
        val track = object : CountingTrack() {
            override fun release() {
                throw IllegalStateException("dead output")
            }
        }
        val queued = ArrayList<Runnable>()
        val release = IecTrackRelease { queued.add(it) }
        var closed = 0
        release.release(track) { closed++ }
        queued.single().run()
        assertEquals(1, closed)
        assertTrue(release.awaitPending(timeoutMs = 0L))
    }

    @Test
    fun noThreadForTheRelease_closesOnTheCallersThread() {
        val track = CountingTrack()
        val release = IecTrackRelease { throw OutOfMemoryError("no thread") }
        var closed = 0
        release.release(track) { closed++ }
        assertEquals(1, track.released)
        assertEquals(1, closed)
        assertEquals(0, release.pendingCount())
    }

    @Test
    fun theSharedRelease_closesOnItsOwnThread() {
        var closedOn: Thread? = null
        val track = object : CountingTrack() {
            override fun release() {
                closedOn = Thread.currentThread()
                super.release()
            }
        }
        IecTrackRelease.shared.release(track) {}
        assertTrue(IecTrackRelease.shared.awaitPending(timeoutMs = 5_000L))
        assertEquals(1, track.released)
        assertEquals("IecTrackRelease", closedOn?.name)
    }

    @Test
    fun aLongWaitIsReported() {
        val gate = CountDownLatch(1)
        val track = object : CountingTrack() {
            override fun release() {
                gate.await(5, TimeUnit.SECONDS)
                super.release()
            }
        }
        val waits = ArrayList<Pair<Long, Boolean>>()
        val release = IecTrackRelease(
            background = { work -> Thread(work).start() },
            onLongWait = { ms, closed -> synchronized(waits) { waits.add(ms to closed) } }
        )
        release.release(track) {}
        Thread {
            Thread.sleep(IecTrackRelease.LONG_WAIT_MS * 3)
            gate.countDown()
        }.start()
        assertTrue(release.awaitPending(timeoutMs = 5_000L))
        assertEquals(1, waits.size)
        assertTrue(waits.single().first >= IecTrackRelease.LONG_WAIT_MS)
        assertTrue(waits.single().second)
        assertTrue(release.awaitPending(timeoutMs = 5_000L))
        assertEquals(1, waits.size)
    }

    @Test
    fun nothingPending_doesNotWait() {
        val startedAt = System.nanoTime()
        assertTrue(IecTrackRelease { it.run() }.awaitPending(timeoutMs = 2_000L))
        assertTrue(System.nanoTime() - startedAt < 500_000_000L)
    }

    private open class CountingTrack : IecAudioTrack {
        var released = 0
        override val sampleRate = 192_000
        override val frameSizeBytes = 16
        override val payload = HbrPayload.IEC_BURST
        override val bufferSizeBytes = 192_000 * 16
        override fun write(data: ByteArray, offset: Int, size: Int) = size
        override fun play() = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun release() {
            released++
        }
        override fun playbackHeadFrames() = 0L
        override fun setVolume(volume: Float) = Unit
        override fun underrunCount() = 0
    }
}
