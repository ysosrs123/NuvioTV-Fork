package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerCarrySlotTest {
    private val a = "https://trailer.example/a.mp4"
    private val b = "https://trailer.example/b.mp4"

    private class FakeClock {
        var now = 0L
        val tasks = mutableListOf<Pair<Long, () -> Unit>>()
        fun schedule(delayMs: Long, task: () -> Unit): () -> Unit {
            val entry = (now + delayMs) to task
            tasks += entry
            return { tasks.remove(entry) }
        }
        fun advance(ms: Long) {
            now += ms
            tasks.filter { it.first <= now }.forEach { tasks.remove(it); it.second() }
        }
    }

    private val clock = FakeClock()
    private val expired = mutableListOf<String>()
    private val slot = TrailerCarrySlot(5_000, clock::schedule) { expired += it }

    private fun carry(url: String = a) = TrailerCarry("item1", url, null, playInBackground = false)

    @Test
    fun `the details page claims the carried trailer while the player still holds it`() {
        slot.onLoaded(a)
        slot.offer(carry())
        assertTrue(slot.keepsPlaying())
        assertEquals(carry(), slot.claim(a))
        assertNull(slot.carry)
        clock.advance(10_000)
        assertTrue(expired.isEmpty())
    }

    @Test
    fun `an unclaimed carry runs out after the window`() {
        slot.onLoaded(a)
        slot.offer(carry())
        clock.advance(4_999)
        assertTrue(expired.isEmpty())
        clock.advance(1)
        assertEquals(listOf("item1"), expired)
        assertFalse(slot.keepsPlaying())
    }

    @Test
    fun `the details page taking the player gets the full window again`() {
        slot.onLoaded(a)
        slot.offer(carry())
        clock.advance(4_000)
        slot.onAcquired()
        clock.advance(4_000)
        assertTrue(expired.isEmpty())
        clock.advance(1_000)
        assertEquals(listOf("item1"), expired)
    }

    @Test
    fun `another link loading ends the carry and only the carried link keeps playing`() {
        slot.onLoaded(a)
        slot.offer(carry())
        slot.onLoaded(b)
        assertNull(slot.carry)
        assertFalse(slot.keepsPlaying())
        assertNull(slot.claim(a))
        assertEquals(listOf("item1"), expired)
        clock.advance(10_000)
        assertEquals(listOf("item1"), expired)
    }

    @Test
    fun `a failed trailer is not kept playing`() {
        slot.onLoaded(a)
        slot.offer(carry())
        slot.onLoaded(null)
        assertFalse(slot.keepsPlaying())
        assertEquals(listOf("item1"), expired)
    }

    @Test
    fun `dropping the carry stops its timer and claims nothing`() {
        slot.onLoaded(a)
        slot.offer(carry())
        assertFalse(slot.drop("other"))
        assertTrue(slot.drop("item1"))
        assertNull(slot.claim(a))
        clock.advance(10_000)
        assertTrue(expired.isEmpty())
    }

    @Test
    fun `a claim for a different link is refused`() {
        slot.onLoaded(a)
        slot.offer(carry())
        assertNull(slot.claim(b))
        assertTrue(slot.keepsPlaying())
    }

    @Test
    fun `a muted Home trailer stays muted when it is claimed`() {
        slot.onLoaded(a)
        slot.offer(TrailerCarry("item1", a, null, playInBackground = true, volume = 0f))
        assertEquals(0f, slot.pendingFor(a)?.volume)
        assertEquals(0f, slot.claim(a)?.volume)
    }

    @Test
    fun `reset forgets the link and the carry`() {
        slot.onLoaded(a)
        slot.offer(carry())
        slot.reset()
        assertNull(slot.loadedUrl)
        assertNull(slot.carry)
        clock.advance(10_000)
        assertTrue(expired.isEmpty())
    }
}
