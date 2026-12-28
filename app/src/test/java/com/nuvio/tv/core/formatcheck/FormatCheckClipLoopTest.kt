package com.nuvio.tv.core.formatcheck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

class FormatCheckClipLoopTest {

    @Test
    fun `a clip that ends during a check goes back to its start`() {
        assertTrue(FormatCheckClipLoop.restartsAtEnd(checkRunning = true, ended = true, pictureShown = true))
    }

    @Test
    fun `a film that ends outside a check is left to the normal ending`() {
        assertFalse(FormatCheckClipLoop.restartsAtEnd(checkRunning = false, ended = true, pictureShown = true))
        assertFalse(FormatCheckClipLoop.restartsPastEnd(checkRunning = false, overrunMs = 5_000, graceMs = 1_000, pictureShown = true))
    }

    @Test
    fun `a clip that never showed a picture is not looped`() {
        assertFalse(FormatCheckClipLoop.restartsAtEnd(checkRunning = true, ended = true, pictureShown = false))
        assertFalse(FormatCheckClipLoop.restartsPastEnd(checkRunning = true, overrunMs = 5_000, graceMs = 1_000, pictureShown = false))
    }

    @Test
    fun `a clip still playing is left alone`() {
        assertFalse(FormatCheckClipLoop.restartsAtEnd(checkRunning = true, ended = false, pictureShown = true))
        assertFalse(FormatCheckClipLoop.restartsPastEnd(checkRunning = true, overrunMs = 0, graceMs = 1_000, pictureShown = true))
        assertFalse(FormatCheckClipLoop.restartsPastEnd(checkRunning = true, overrunMs = 999, graceMs = 1_000, pictureShown = true))
    }

    @Test
    fun `a clock that ran past the end of a clip goes back to its start`() {
        assertTrue(FormatCheckClipLoop.restartsPastEnd(checkRunning = true, overrunMs = 1_000, graceMs = 1_000, pictureShown = true))
    }

    @Test
    fun `a clip that stands at its end without reporting it goes back to its start`() {
        val hold = FormatCheckClipLoop.EndHold()
        assertFalse(hold.restarts(true, true, remainingMs = 0, pictureShown = true, nowMs = 1_000))
        assertFalse(hold.restarts(true, true, remainingMs = 0, pictureShown = true, nowMs = 1_500))
        assertTrue(hold.restarts(true, true, remainingMs = 0, pictureShown = true, nowMs = 1_700))
        assertFalse(hold.restarts(true, true, remainingMs = 0, pictureShown = true, nowMs = 1_800))
    }

    @Test
    fun `a film, a paused clip and a clip in the middle are never sent back`() {
        val hold = FormatCheckClipLoop.EndHold()
        for (now in 0L..5_000L step 500L) {
            assertFalse(hold.restarts(false, true, remainingMs = 0, pictureShown = true, nowMs = now))
            assertFalse(hold.restarts(true, false, remainingMs = 0, pictureShown = true, nowMs = now))
            assertFalse(hold.restarts(true, true, remainingMs = 20_000, pictureShown = true, nowMs = now))
        }
        assertFalse(hold.restarts(true, true, remainingMs = 100, pictureShown = true, nowMs = 6_000))
        assertFalse(hold.restarts(true, true, remainingMs = 60_000, pictureShown = true, nowMs = 6_900))
        assertFalse(hold.restarts(true, true, remainingMs = 100, pictureShown = true, nowMs = 7_000))
    }

    @Test
    fun `a server whose own thread cannot start says so`() {
        val folder = java.nio.file.Files.createTempDirectory("clips").toFile()
        val server = LocalClipServer(folder) { _, _ -> throw OutOfMemoryError("pthread_create failed") }
        assertFalse(server.start())
        assertTrue(server.outOfThreads)
        server.stop()
        folder.deleteRecursively()
    }

    @Test
    fun `a connection with no thread to serve it is closed and the server keeps running`() {
        val folder = java.nio.file.Files.createTempDirectory("clips").toFile()
        val server = LocalClipServer(folder) { name, block ->
            if (name == "format-check-clip") throw OutOfMemoryError("pthread_create failed")
            thread(name = name, isDaemon = true, block = block)
        }
        assertTrue(server.start())
        val port = java.net.URI(server.url("x.mkv")).port
        val refused = java.net.Socket("127.0.0.1", port)
        refused.soTimeout = 2_000
        assertEquals(-1, refused.getInputStream().read())
        refused.close()
        assertTrue(server.outOfThreads)
        assertEquals(0, server.openConnections())
        val second = java.net.Socket("127.0.0.1", port)
        second.soTimeout = 2_000
        assertEquals(-1, second.getInputStream().read())
        second.close()
        server.stop()
        folder.deleteRecursively()
    }

    @Test
    fun `a healthy server reports no thread trouble`() {
        val folder = java.nio.file.Files.createTempDirectory("clips").toFile()
        val server = LocalClipServer(folder)
        assertTrue(server.start())
        assertFalse(server.outOfThreads)
        server.stop()
        folder.deleteRecursively()
    }
}
