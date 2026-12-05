package com.nuvio.tv.core.player.dvmkv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.function.BooleanSupplier

class MatroskaCuesOutOfReachTest {
    @Test
    fun `the index jump is dropped only when the source cannot reach it`() {
        assertTrue(MatroskaExtractor.cuesSeekStillWanted(true, null))
        assertTrue(MatroskaExtractor.cuesSeekStillWanted(true, BooleanSupplier { false }))
        assertFalse(MatroskaExtractor.cuesSeekStillWanted(true, BooleanSupplier { true }))
    }

    @Test
    fun `a reader already told not to jump never asks`() {
        var asked = false
        assertFalse(MatroskaExtractor.cuesSeekStillWanted(false, BooleanSupplier { asked = true; false }))
        assertFalse(asked)
    }
}
