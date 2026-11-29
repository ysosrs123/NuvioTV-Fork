package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class UsenetSectionToggleTest {
    @Test
    fun `OK on a closed section opens it and OK again closes it`() {
        val opened = toggledUsenetSections(emptyList(), UsenetSettingsSection.SEARCH)
        assertEquals(listOf(UsenetSettingsSection.SEARCH.name), opened)
        assertEquals(emptyList<String>(), toggledUsenetSections(opened, UsenetSettingsSection.SEARCH))
    }

    @Test
    fun `other open sections stay open`() {
        val open = listOf(UsenetSettingsSection.PROVIDERS.name)
        assertEquals(
            listOf(UsenetSettingsSection.PROVIDERS.name, UsenetSettingsSection.PLAYBACK.name),
            toggledUsenetSections(open, UsenetSettingsSection.PLAYBACK)
        )
    }
}
