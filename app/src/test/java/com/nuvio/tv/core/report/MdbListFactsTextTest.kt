package com.nuvio.tv.core.report

import com.nuvio.tv.data.mdblist.MdbListAuthScope
import com.nuvio.tv.data.mdblist.MdbListAuthState
import com.nuvio.tv.data.mdblist.MdbListSignOut
import org.junit.Assert.assertEquals
import org.junit.Test

class MdbListFactsTextTest {
    private val refusedAt = 1_765_600_000_000L

    @Test
    fun `signed in with nothing saved`() {
        assertEquals(
            "p1 signed in yes; no refusal by MDBList saved",
            MdbListFactsText.text(MdbListAuthState(isAuthenticated = true))
        )
    }

    @Test
    fun `refusal shows time in UTC and what the server said`() {
        val state = MdbListAuthState(
            scope = MdbListAuthScope(2, 5),
            lastSignOut = MdbListSignOut(refusedAt, 400, "invalid_grant")
        )
        assertEquals(
            "p2 signed in no; last refused by MDBList 2025-12-13 04:26 UTC (HTTP 400 invalid_grant)",
            MdbListFactsText.text(state)
        )
    }

    @Test
    fun `user disconnect and missing code`() {
        val state = MdbListAuthState(
            lastSignOut = MdbListSignOut(refusedAt, 401),
            disconnectedAtEpochMs = refusedAt + 3_600_000L
        )
        assertEquals(
            "p1 signed in no; last refused by MDBList 2025-12-13 04:26 UTC (HTTP 401); " +
                "disconnected in Arc 2025-12-13 05:26 UTC",
            MdbListFactsText.text(state)
        )
    }
}
