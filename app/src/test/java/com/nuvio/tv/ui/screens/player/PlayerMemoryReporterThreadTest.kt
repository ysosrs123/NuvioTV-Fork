package com.nuvio.tv.ui.screens.player

import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@UnstableApi
class PlayerMemoryReporterThreadTest {

    @Test
    fun `memory reads run on their own daemon thread`() {
        val thread = runBlocking { withContext(PlayerMemoryReporter.dispatcher) { Thread.currentThread() } }
        assertEquals(PlayerMemoryReporter.THREAD_NAME, thread.name)
        assertTrue(thread.isDaemon)
    }

    @Test
    fun `the same thread serves every read`() {
        val first = runBlocking { withContext(PlayerMemoryReporter.dispatcher) { Thread.currentThread().id } }
        val second = runBlocking { withContext(PlayerMemoryReporter.dispatcher) { Thread.currentThread().id } }
        assertEquals(first, second)
    }
}
