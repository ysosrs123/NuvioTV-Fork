package com.nuvio.tv.ui.components

import com.nuvio.tv.domain.model.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceHelpTest {
    private fun profile(id: Int, shared: Boolean = false) =
        UserProfile(id = id, name = "P$id", avatarColorHex = "#000000", usesPrimaryAddons = shared)

    @Test
    fun `a profile with its own add-ons can add both`() {
        assertEquals(SourceHelp.ADD_HERE, SourceHelp.of(profile(1), false))
        assertEquals(SourceHelp.ADD_HERE, SourceHelp.of(profile(2), false))
        assertEquals(SourceHelp.ADD_HERE, SourceHelp.of(profile(1, shared = true), false))
    }

    @Test
    fun `a profile on the main profile add-ons is only sent to its servers`() {
        assertEquals(SourceHelp.SERVERS_ONLY, SourceHelp.of(profile(2, shared = true), false))
    }

    @Test
    fun `a profile with a rating limit is sent nowhere`() {
        assertEquals(SourceHelp.ASK_SOMEONE, SourceHelp.of(profile(2), true))
        assertEquals(SourceHelp.ASK_SOMEONE, SourceHelp.of(profile(2, shared = true), true))
        assertEquals(SourceHelp.ASK_SOMEONE, SourceHelp.of(null, true))
    }
}
