package com.nuvio.tv.ui.screens.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.nuvio.tv.core.player.dvmkv.IndexJumpWatch
import io.mockk.mockk
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class IndexJumpDeadlineDataSourceTest {

    private val file = ByteArray(40_000) { (it % 251).toByte() }
    private val made = mutableListOf<FakeSource>()
    private var openWaitMs = 0L
    private var firstReadWaitMs = 0L
    private var readIgnoresInterrupt = false
    private var openFails = false
    private var openIgnoresInterrupt = false
    private var openThrowsRuntime = false
    private var closeTakesMs = 0L

    private val factory = DataSource.Factory {
        FakeSource().also { made += it }
    }

    @Before
    fun clearMarks() {
        IndexJumpWatch.takeExpected(C.INDEX_UNSET.toLong())
        IndexJumpWatch.takeGaveUp(C.INDEX_UNSET.toLong())
    }

    @Test
    fun `a held index jump is given up after the short wait`() {
        openWaitMs = 10_000L
        val source = IndexJumpDeadlineDataSource(factory, DEADLINE_MS)
        IndexJumpWatch.expect(30_000L)
        val started = System.nanoTime()
        try {
            source.open(spec(30_000L))
            fail("open should time out")
        } catch (e: IndexJumpGivenUpException) {
            assertTrue(e.cause is SocketTimeoutException)
        }
        val tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        assertTrue("took $tookMs ms", tookMs in (DEADLINE_MS - 20) until 2_000L)
        assertTrue(IndexJumpWatch.takeGaveUp(30_000L))
        // The held request is cancelled and closed; the retry gets a fresh source.
        assertTrue(made[0].closed.await(2, TimeUnit.SECONDS))
        source.close()
        openWaitMs = 0L
        assertEquals(file.size - 700L, source.open(spec(700L)))
        assertEquals(2, made.size)
        assertEquals((700 % 251).toByte(), readOne(source))
    }

    @Test
    fun `a far end that answers headers but holds the data is given up too`() {
        firstReadWaitMs = 10_000L
        val source = IndexJumpDeadlineDataSource(factory, DEADLINE_MS)
        IndexJumpWatch.expect(30_000L)
        try {
            source.open(spec(30_000L))
            fail("open should time out")
        } catch (e: IndexJumpGivenUpException) {
            assertTrue(e.cause is SocketTimeoutException)
        }
        assertTrue(IndexJumpWatch.takeGaveUp(30_000L))
    }

    @Test
    fun `a read stuck on the socket is closed at once when the jump is given up`() {
        firstReadWaitMs = 10_000L
        readIgnoresInterrupt = true
        val source = IndexJumpDeadlineDataSource(factory, DEADLINE_MS)
        IndexJumpWatch.expect(30_000L)
        try {
            source.open(spec(30_000L))
            fail("open should time out")
        } catch (e: IndexJumpGivenUpException) {
            assertTrue(e.cause is SocketTimeoutException)
        }
        val gaveUpAt = System.nanoTime()
        // Closed by the give-up itself, long before the stuck read would end on its own.
        assertTrue(made[0].closed.await(500, TimeUnit.MILLISECONDS))
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - gaveUpAt) < 500L)
        assertTrue(made[0].readEnded.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun `a far end that refuses at once is given up too`() {
        openFails = true
        val source = IndexJumpDeadlineDataSource(factory, DEADLINE_MS)
        IndexJumpWatch.expect(30_000L)
        try {
            source.open(spec(30_000L))
            fail("open should fail")
        } catch (e: IndexJumpGivenUpException) {
            assertEquals("refused", e.cause?.message)
        }
        assertTrue(IndexJumpWatch.takeGaveUp(30_000L))
    }

    @Test
    fun `a refusal that is not the index jump leaves no mark`() {
        openFails = true
        val source = IndexJumpDeadlineDataSource(factory, DEADLINE_MS)
        try {
            source.open(spec(0L))
            fail("open should fail")
        } catch (e: IOException) {
            assertFalse(e is IndexJumpGivenUpException)
            assertNull(IndexJumpDeadlineDataSource.retryDelayMsAfterGiveUp(e, 1))
        }
        assertFalse(IndexJumpWatch.takeGaveUp(0L))
    }

    @Test
    fun `a slow open that succeeds after the give-up is closed when it returns`() {
        openWaitMs = 600L
        openIgnoresInterrupt = true
        val source = IndexJumpDeadlineDataSource(factory, DEADLINE_MS)
        IndexJumpWatch.expect(30_000L)
        try {
            source.open(spec(30_000L))
            fail("open should time out")
        } catch (_: IndexJumpGivenUpException) {
        }
        // The caller's close came while the open was still running and closed nothing.
        assertEquals(0, made[0].openCloses.get())
        assertTrue(made[0].closedWhileOpen.await(2, TimeUnit.SECONDS))
        assertEquals(1, made[0].openCloses.get())
    }

    @Test
    fun `a given-up index jump is retried whatever the refusal was`() {
        val refusal = IOException("HTTP 403")
        val givenUp = IndexJumpGivenUpException("index jump failed", refusal)
        assertEquals(
            IndexJumpDeadlineDataSource.GIVEN_UP_RETRY_DELAY_MS,
            IndexJumpDeadlineDataSource.retryDelayMsAfterGiveUp(givenUp, 1)
        )
        assertEquals(
            IndexJumpDeadlineDataSource.GIVEN_UP_RETRY_DELAY_MS,
            IndexJumpDeadlineDataSource.retryDelayMsAfterGiveUp(IOException("load failed", givenUp), 1)
        )
        assertNull(IndexJumpDeadlineDataSource.retryDelayMsAfterGiveUp(refusal, 1))
        assertNull(IndexJumpDeadlineDataSource.retryDelayMsAfterGiveUp(SocketTimeoutException("timeout"), 1))
    }

    @Test
    fun `only the first failure of a given-up load gets the extra retry`() {
        val givenUp = IndexJumpGivenUpException("index jump failed", IOException("HTTP 403"))
        assertEquals(
            IndexJumpDeadlineDataSource.GIVEN_UP_RETRY_DELAY_MS,
            IndexJumpDeadlineDataSource.retryDelayMsAfterGiveUp(givenUp, 1)
        )
        for (count in 2..7) assertNull(IndexJumpDeadlineDataSource.retryDelayMsAfterGiveUp(givenUp, count))
    }

    @Test
    fun `a far end that fails with an unexpected error is marked given up and the error kept`() {
        openThrowsRuntime = true
        val source = IndexJumpDeadlineDataSource(factory, DEADLINE_MS)
        IndexJumpWatch.expect(30_000L)
        try {
            source.open(spec(30_000L))
            fail("open should fail")
        } catch (e: IllegalStateException) {
            assertEquals("broken", e.message)
        }
        assertTrue(IndexJumpWatch.takeGaveUp(30_000L))
    }

    @Test
    fun `the caller's and the worker's close never run at the same time`() {
        // The open ends 20 ms after the give-up, while the caller's slow close is still running.
        openWaitMs = DEADLINE_MS + 20L
        openIgnoresInterrupt = true
        closeTakesMs = 150L
        val source = IndexJumpDeadlineDataSource(factory, DEADLINE_MS)
        IndexJumpWatch.expect(30_000L)
        try {
            source.open(spec(30_000L))
            fail("open should time out")
        } catch (_: IndexJumpGivenUpException) {
        }
        assertTrue(made[0].closedWhileOpen.await(2, TimeUnit.SECONDS))
        // Either close may be the one that finds the source open; wait for both to finish.
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (made[0].closes.get() < 2 && System.nanoTime() < until) Thread.sleep(10)
        assertEquals(2, made[0].closes.get())
        assertFalse(made[0].closesOverlapped.get())
        assertEquals(1, made[0].openCloses.get())
    }

    @Test
    fun `a slow open that is not the index jump keeps the normal wait`() {
        openWaitMs = 600L
        val source = IndexJumpDeadlineDataSource(factory, DEADLINE_MS)
        assertEquals(file.size.toLong(), source.open(spec(0L)))
        assertFalse(IndexJumpWatch.takeGaveUp(0L))
    }

    @Test
    fun `a mark for another position does not shorten the wait`() {
        openWaitMs = 600L
        val source = IndexJumpDeadlineDataSource(factory, DEADLINE_MS)
        IndexJumpWatch.expect(30_000L)
        assertEquals(file.size - 1_000L, source.open(spec(1_000L)))
        // Taken by that open, so a later open at the jump target is not shortened either.
        assertFalse(IndexJumpWatch.takeExpected(30_000L))
    }

    @Test
    fun `a far end that answers in time reads every byte in order`() {
        firstReadWaitMs = 50L
        val source = IndexJumpDeadlineDataSource(factory, DEADLINE_MS)
        IndexJumpWatch.expect(1_000L)
        assertEquals(file.size - 1_000L, source.open(spec(1_000L)))
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(5_000)
        while (true) {
            val n = source.read(buffer, 0, buffer.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, n)
        }
        assertArrayEquals(file.copyOfRange(1_000, file.size), out.toByteArray())
        assertFalse(IndexJumpWatch.takeGaveUp(1_000L))
        assertEquals(1, made.size)
    }

    @Test
    fun `public servers keep their 15 s, the home network gets 5 s, Usenet 10 s and loopback its long wait`() {
        assertNull(IndexJumpDeadlineDataSource.deadlineMsFor("http://127.0.0.1:8090/stream/film.mkv"))
        assertNull(IndexJumpDeadlineDataSource.deadlineMsFor("http://localhost:8090/play/film.mkv"))
        assertEquals(
            IndexJumpDeadlineDataSource.HOME_DEADLINE_MS,
            IndexJumpDeadlineDataSource.deadlineMsFor("http://192.168.1.20:8765/dredd.mkv")
        )
        assertEquals(
            IndexJumpDeadlineDataSource.HOME_DEADLINE_MS,
            IndexJumpDeadlineDataSource.deadlineMsFor("http://nas.local:8080/film.mkv")
        )
        assertEquals(
            IndexJumpDeadlineDataSource.PUBLIC_DEADLINE_MS,
            IndexJumpDeadlineDataSource.deadlineMsFor("https://cdn.example.com/dl/abc/film.mkv")
        )
        assertEquals(
            IndexJumpDeadlineDataSource.USENET_DEADLINE_MS,
            IndexJumpDeadlineDataSource.deadlineMsFor("https://nas.example.com/usenet/abc/film.mkv")
        )
        assertTrue(IndexJumpDeadlineDataSource.USENET_DEADLINE_MS < IndexJumpDeadlineDataSource.PUBLIC_DEADLINE_MS)
        val easynews = "https://addon.example.com/play/abc/film.mkv"
        try {
            SlowStartServer.noteStream(easynews, "Easynews 4K", null, null)
            assertEquals(IndexJumpDeadlineDataSource.USENET_DEADLINE_MS, IndexJumpDeadlineDataSource.deadlineMsFor(easynews))
        } finally {
            SlowStartServer.clearNoted()
        }
    }

    private fun readOne(source: DataSource): Byte {
        val one = ByteArray(1)
        assertEquals(1, source.read(one, 0, 1))
        return one[0]
    }

    private val uri = mockk<Uri>(relaxed = true)

    private fun spec(position: Long) = DataSpec.Builder().setUri(uri).setPosition(position).build()

    /** Waits as the test's current settings say when it opens and on its first read. */
    private inner class FakeSource : DataSource {
        val closed = CountDownLatch(1)
        val readEnded = CountDownLatch(1)
        val closes = java.util.concurrent.atomic.AtomicInteger()
        val openCloses = java.util.concurrent.atomic.AtomicInteger()
        val closedWhileOpen = CountDownLatch(1)
        @Volatile private var isOpen = false
        val closesOverlapped = java.util.concurrent.atomic.AtomicBoolean(false)
        private val inClose = java.util.concurrent.atomic.AtomicInteger()
        private val data = file
        private var position = 0
        private var firstRead = true

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            if (openFails) throw IOException("refused")
            if (openThrowsRuntime) throw IllegalStateException("broken")
            if (openWaitMs > 0) {
                if (openIgnoresInterrupt) uninterruptibleWait(openWaitMs) else interruptibleWait(openWaitMs)
            }
            position = dataSpec.position.toInt()
            isOpen = true
            return (data.size - position).toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (firstRead) {
                firstRead = false
                if (readIgnoresInterrupt) {
                    stuckUntilClosed(firstReadWaitMs)
                    readEnded.countDown()
                    throw IOException("socket closed")
                }
                if (firstReadWaitMs > 0) interruptibleWait(firstReadWaitMs)
            }
            if (position >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length, data.size - position)
            System.arraycopy(data, position, buffer, offset, n)
            position += n
            return n
        }

        override fun getUri(): Uri? = null

        override fun close() {
            if (inClose.incrementAndGet() > 1) closesOverlapped.set(true)
            if (closeTakesMs > 0) uninterruptibleWait(closeTakesMs)
            inClose.decrementAndGet()
            closes.incrementAndGet()
            if (isOpen) {
                isOpen = false
                openCloses.incrementAndGet()
                closedWhileOpen.countDown()
            }
            closed.countDown()
        }

        private fun uninterruptibleWait(ms: Long) {
            val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)
            while (System.nanoTime() < until) {
                try {
                    Thread.sleep(10)
                } catch (_: InterruptedException) {
                }
            }
        }

        /** Like a socket read: an interrupt does not end it, closing the connection does. */
        private fun stuckUntilClosed(ms: Long) {
            val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)
            while (closed.count > 0 && System.nanoTime() < until) {
                try {
                    closed.await(20, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                }
            }
        }

        private fun interruptibleWait(ms: Long) {
            try {
                Thread.sleep(ms)
            } catch (e: InterruptedException) {
                throw java.io.InterruptedIOException()
            }
        }
    }

    private companion object {
        const val DEADLINE_MS = 200L
    }
}
