package com.nuvio.tv.core.debrid

import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotReadyRetryTest {
    @Test
    fun `the budget allows two waits and then stops`() = runTest {
        val retry = NotReadyRetry()

        assertTrue(retry.again())
        assertTrue(retry.again())
        assertFalse(retry.again())
        assertEquals(2 * NotReadyRetry.DELAY_MS, currentTime)
    }
}
