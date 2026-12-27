package com.nuvio.tv.core.report

import com.nuvio.tv.core.report.StackReadGuard.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StackReadGuardTest {
    @Test
    fun `state and faults are read past a name with spaces and brackets`() {
        val line = "7524 (m.nuvio (tv) x) D 488 488 0 0 -1 4194624 6031885 0 95702 0 171765 79733 0 0 16 -4 95 0"
        assertEquals(Look('D', 95702), StackReadGuard.parse(line))
        assertNull(StackReadGuard.parse(""))
        assertNull(StackReadGuard.parse("7524 (nuvio) S 1"))
    }

    @Test
    fun `a stuck thread with quiet memory is read`() {
        assertTrue(StackReadGuard.mayRead(listOf(Look('S', 10), Look('R', 4)), listOf(Look('S', 10), Look('R', 4))))
    }

    @Test
    fun `nothing is read while a thread waits for storage`() {
        assertFalse(StackReadGuard.mayRead(listOf(Look('S', 10), Look('D', 4)), listOf(Look('S', 10), Look('S', 4))))
        assertFalse(StackReadGuard.mayRead(listOf(Look('S', 10), Look('S', 4)), listOf(Look('S', 10), Look('D', 4))))
    }

    @Test
    fun `nothing is read while pages come back from swap`() {
        assertFalse(StackReadGuard.mayRead(listOf(Look('S', 10), Look('S', 4)), listOf(Look('S', 11), Look('S', 4))))
    }

    @Test
    fun `a box that does not show its counters is read as before`() {
        assertTrue(StackReadGuard.mayRead(listOf(null, null), listOf(null, null)))
    }
}
