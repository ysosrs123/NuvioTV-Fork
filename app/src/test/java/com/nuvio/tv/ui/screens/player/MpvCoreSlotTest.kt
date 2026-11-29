package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class MpvCoreSlotTest {

    private class FakeCore(val id: Int) {
        val observers = mutableListOf<String>()
    }

    private var made = 0
    private val slot = MpvCoreSlot(
        create = { FakeCore(++made) },
        onCreated = { it.observers += "propertyCache" },
    )

    @Test
    fun `a core made after a release gets the observer too`() {
        val first = slot.get()
        assertSame(first, slot.detach())

        val second = slot.get()

        assertNotSame(first, second)
        assertEquals(listOf("propertyCache"), first.observers)
        assertEquals(listOf("propertyCache"), second.observers)
    }

    @Test
    fun `using the same core again does not add the observer twice`() {
        val core = slot.get()
        slot.get()
        slot.get()

        assertEquals(1, made)
        assertEquals(listOf("propertyCache"), core.observers)
    }

    @Test
    fun `asking for the running core never starts one`() {
        assertNull(slot.ifStarted())
        assertEquals(0, made)

        val core = slot.get()
        assertSame(core, slot.ifStarted())

        slot.detach()
        assertNull(slot.ifStarted())
        assertNull(slot.detach())
        assertEquals(1, made)
    }
}
