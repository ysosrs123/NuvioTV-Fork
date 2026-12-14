package com.nuvio.tv.data.trakt

import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import com.nuvio.tv.core.tracking.resumeRefreshIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktExternalReturnRefreshTest {
    private val now = 1_000_000_000L
    private val checkedAMinuteAgo = now - 60_000L

    @Test
    fun `a plain resume soon after a check waits for the interval`() {
        val intent = resumeRefreshIntent(returnedFromExternalPlayer = false)
        assertEquals(TrackingRefreshIntent.AUTOMATIC, intent)
        assertFalse(shouldRunTraktRefresh(intent, checkedAMinuteAgo, now, failedAtEpochMs = null))
    }

    @Test
    fun `back from an external player refreshes straight away`() {
        val intent = resumeRefreshIntent(returnedFromExternalPlayer = true)
        assertEquals(TrackingRefreshIntent.INVALIDATED, intent)
        assertTrue(shouldRunTraktRefresh(intent, checkedAMinuteAgo, now, failedAtEpochMs = null))
    }
}
