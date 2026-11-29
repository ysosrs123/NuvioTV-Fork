package com.nuvio.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressMapsTest {

    @Test
    fun `counts the maps and finds the largest gap between them`() {
        val lines = sequenceOf(
            "12c00000-12e00000 rw-p 00000000 00:00 0",
            "12e00000-13000000 rw-p 00000000 00:00 0",
            "13300000-13400000 r--p 00000000 00:00 0",
            "20000000-20100000 r-xp 00000000 00:00 0",
            "ffe00000-fff00000 rw-p 00000000 00:00 0 [stack]",
        )
        val facts = AddressMaps.facts(lines)!!
        assertEquals(5, facts.maps)
        assertEquals((0xffe00000L - 0x20100000L) / (1024L * 1024L), facts.largestGapMb)
    }

    @Test
    fun `a full space with only small holes shows a gap under the 1 MB a thread needs`() {
        val lines = (0 until 3_000).asSequence().map { i ->
            val start = 0x10000000L + i * 0x110000L
            "%x-%x rw-p 00000000 00:00 0".format(start, start + 0x100000L)
        }
        val facts = AddressMaps.facts(lines)!!
        assertEquals(3_000, facts.maps)
        assertEquals(0L, facts.largestGapMb)
    }

    @Test
    fun `nothing readable gives no line`() {
        assertNull(AddressMaps.facts(emptySequence()))
        assertNull(AddressMaps.facts(sequenceOf("not a map line")))
    }
}
