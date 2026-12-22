package com.nuvio.tv.ui.v2.atmosphere

import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class NoirDollyTest {
    @Test
    fun `without a focused card on screen the title opens as usual`() {
        val dolly = NoirDolly(TestScope())
        var opened = false
        assertFalse(dolly.open { opened = true })
        assertFalse(opened)
        assertNull(dolly.pending)
        assertNull(dolly.shot)
    }

    @Test
    fun `the dolly lasts just over a second`() {
        assert(DOLLY_SECONDS in 0.9f..1.4f)
    }
}
