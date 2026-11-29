package com.nuvio.tv.core.debrid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResolvedLinkStoreAgeTest {
    private val hour = 60L * 60L * 1000L

    @Test fun `with Reuse last link off no kept link is used`() {
        assertNull(ResolvedLinkStore.maxAgeMs(reuseEnabled = false, cacheHours = 24))
    }

    @Test fun `a kept link is never older than the cache duration`() {
        assertEquals(2 * hour, ResolvedLinkStore.maxAgeMs(reuseEnabled = true, cacheHours = 2))
        assertEquals(1 * hour, ResolvedLinkStore.maxAgeMs(reuseEnabled = true, cacheHours = 0))
    }

    @Test fun `a long cache duration still stops at six hours, Debrid links do not last longer`() {
        assertEquals(6 * hour, ResolvedLinkStore.maxAgeMs(reuseEnabled = true, cacheHours = 168))
    }
}
