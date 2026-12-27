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
    fun `a two hour film is read at the start, after a minute and every ten minutes`() {
        val film = 120 * 60_000L
        val reads = generateSequence(1 to 0L) { (taken, at) -> taken + 1 to at + PlayerMemoryReporter.sampleDelayMs(taken) }
            .map { it.second }.takeWhile { it < film }.toList()
        assertEquals(listOf(0L, 60_000L, 660_000L), reads.take(3))
        assertEquals(13, reads.size)
    }

    @Test
    fun `the same thread serves every read`() {
        val first = runBlocking { withContext(PlayerMemoryReporter.dispatcher) { Thread.currentThread().id } }
        val second = runBlocking { withContext(PlayerMemoryReporter.dispatcher) { Thread.currentThread().id } }
        assertEquals(first, second)
    }
}
