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
