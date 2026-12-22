package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class RateLimitCeilingTest {
    @Test
    fun `a refusal before the first frame is given up on sooner than one in the middle of a film`() {
        assertEquals(15_000L, rateLimitStreakCeilingMs(beforeFirstFrame = true))
        assertEquals(120_000L, rateLimitStreakCeilingMs(beforeFirstFrame = false))
    }

    @Test
    fun `a server asking for five seconds is not asked again after one`() {
        assertEquals(5_000L, rateLimitRetryDelayMs(errorCount = 1, retryAfterMs = 5_000L))
        assertEquals(3_000L, rateLimitRetryDelayMs(errorCount = 3, retryAfterMs = null))
        assertEquals(4_000L, rateLimitRetryDelayMs(errorCount = 4, retryAfterMs = 1_000L))
    }

    @Test
    fun `a longer wait is capped below the streak reset so a refusing source still gives up`() {
        assertEquals(RATE_LIMIT_RETRY_AFTER_CAP_MS, rateLimitRetryDelayMs(errorCount = 1, retryAfterMs = 45_000L))
        assert(RATE_LIMIT_RETRY_AFTER_CAP_MS < 10_000L)
    }
}
