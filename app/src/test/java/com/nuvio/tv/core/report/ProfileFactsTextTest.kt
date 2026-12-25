package com.nuvio.tv.core.report

import com.nuvio.tv.core.report.ProfileFactsText.accountKey
import com.nuvio.tv.core.report.ProfileFactsText.profilesText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ProfileFactsTextTest {
    @Test
    fun `two profiles on separate accounts`() {
        val text = profilesText(
            activeId = 2,
            activeUsesMainAddons = true,
            profiles = listOf(
                ProfileSignIns(1, simkl = true, simklAccount = accountKey("simkl", "111"), trakt = false, traktAccount = null),
                ProfileSignIns(2, simkl = true, simklAccount = accountKey("simkl", "222"), trakt = false, traktAccount = null)
            )
        )
        assertEquals("2, active 2 (not main), uses main add-ons yes; Simkl p1 yes p2 yes; Trakt none; shared account no", text)
    }

    @Test
    fun `two profiles on one account say shared and print no key`() {
        val key = accountKey("trakt", "viewer-one")
        val text = profilesText(
            activeId = 1,
            activeUsesMainAddons = false,
            profiles = listOf(
                ProfileSignIns(1, simkl = false, simklAccount = null, trakt = true, traktAccount = key),
                ProfileSignIns(2, simkl = false, simklAccount = null, trakt = true, traktAccount = key, limit = "g")
            )
        )
        assertEquals("2, active 1 (main); rating limit p2 g; Simkl none; Trakt p1 yes p2 yes; shared account yes (Trakt)", text)
        assertFalse(text, key in text || "viewer" in text)
    }

    @Test
    fun `a sign-in Trakt refuses is said so`() {
        val text = profilesText(
            activeId = 1,
            activeUsesMainAddons = false,
            profiles = listOf(ProfileSignIns(1, simkl = false, simklAccount = null, trakt = true, traktAccount = null, traktRefused = true))
        )
        assertEquals("1, active 1 (main); Simkl none; Trakt p1 refused; shared account no", text)
    }

    @Test
    fun `one profile signed in is not shared and an unknown account is said so`() {
        val one = listOf(
            ProfileSignIns(1, simkl = true, simklAccount = null, trakt = false, traktAccount = null),
            ProfileSignIns(2, simkl = false, simklAccount = null, trakt = false, traktAccount = null)
        )
        assertEquals("2, active 2 (not main), uses main add-ons no; Simkl p1 yes p2 no; Trakt none; shared account no", profilesText(2, false, one))
        val unknown = one.map { it.copy(simkl = true) }
        assertEquals("shared account unknown", profilesText(1, false, unknown).substringAfterLast("; "))
    }

    @Test
    fun `account keys are short and differ by service`() {
        assertEquals(16, accountKey("simkl", "1").length)
        assertNotEquals(accountKey("simkl", "1"), accountKey("trakt", "1"))
    }
}
