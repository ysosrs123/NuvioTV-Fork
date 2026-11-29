package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class MpvMediaTokenTest {

    private val held = ArrayDeque<Runnable>()
    private var core = 1
    private var media = 1
    private val queue = MpvCommandQueue(MpvWorker(Executor { held.addLast(it) }), { core }, { media })

    @Test
    fun `a token stays current while the same file plays`() {
        val token = queue.mediaToken()
        assertEquals(MpvMediaToken(core = 1, media = 1), token)
        assertTrue(queue.isCurrent(token))
    }

    @Test
    fun `a subtitle download that ends after the next episode loaded is not current`() {
        val takenAtPick = queue.mediaToken()
        media += 1
        assertFalse(queue.isCurrent(takenAtPick))
        assertTrue(queue.isCurrent(queue.mediaToken()))
    }

    @Test
    fun `a token from a released core is not current`() {
        val token = queue.mediaToken()
        core += 1
        assertFalse(queue.isCurrent(token))
    }

    @Test
    fun `a track read started for the previous file cannot store its result`() {
        val stored = mutableListOf<String>()
        val token = queue.mediaToken()
        held.addLast(Runnable { if (queue.isCurrent(token)) stored += "file A tracks" })
        media += 1
        while (held.isNotEmpty()) held.removeFirst().run()
        assertTrue(stored.isEmpty())
    }

    @Test
    fun `a new load on the same core counts as a different file`() {
        val first = queue.mediaToken()
        media += 1
        val second = queue.mediaToken()
        assertFalse(first == second)
        assertEquals(first.core, second.core)
    }
}
