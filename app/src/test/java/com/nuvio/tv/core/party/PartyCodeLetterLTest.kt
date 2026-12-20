package com.nuvio.tv.core.party

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyCodeLetterLTest {

    @Test
    fun `a code from the Nuvio apps with an L can be typed and read`() {
        assertTrue(PartyCode.isAllowedChar('L'))
        assertTrue(PartyCode.isAllowedChar('l'))
        assertEquals("HLKQ29", PartyCode.normalize("hlk q29"))
    }

    @Test
    fun `the look-alike characters stay out`() {
        listOf('I', 'O', '0', '1').forEach { assertFalse(PartyCode.isAllowedChar(it)) }
    }

    @Test
    fun `codes Arc makes still never use an L`() {
        repeat(500) { assertFalse('L' in PartyCode.generate()) }
    }
}
