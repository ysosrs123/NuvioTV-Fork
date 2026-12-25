package com.nuvio.tv.data.trailer

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TrailerTriesTest {
    @Before @After fun clear() = TrailerTries.clear()

    @Test fun `the same answer again is counted, not repeated`() {
        assertNull(TrailerTries.line())
        TrailerTries.note("YouTube ios answered BOT_CHECK LOGIN_REQUIRED", 1_000L)
        repeat(3) { TrailerTries.note("IMDb stood in for YouTube", 2_000L + it) }
        val line = TrailerTries.line().orEmpty()
        assertEquals(2, line.split("; ").size)
        assertTrue(line, line.endsWith("IMDb stood in for YouTube x3"))
    }

    @Test fun `only the last eight are kept`() {
        repeat(12) { TrailerTries.note("try $it", 1_000L) }
        val parts = TrailerTries.line().orEmpty().split("; ")
        assertEquals(8, parts.size)
        assertTrue(parts.first().endsWith("try 4"))
    }

    @Test fun `why a look-up came back empty`() {
        assertEquals("no trailer, YouTube asks for a sign-in", TrailerTries.missed(TrailerLookupResult(null, youTubeBlocked = true, signInDemanded = true)))
        assertEquals("no trailer, YouTube is not asked for now", TrailerTries.missed(TrailerLookupResult(null, youTubeBlocked = true)))
        assertEquals("no trailer, none listed", TrailerTries.missed(TrailerLookupResult(null, definiteMiss = true)))
        assertEquals("no trailer, look-up failed", TrailerTries.missed(TrailerLookupResult(null)))
    }
}
