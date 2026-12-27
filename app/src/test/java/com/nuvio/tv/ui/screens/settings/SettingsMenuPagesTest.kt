package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages moved, so what search names has to lead to the page that shows it, and every page back to its menu entry. */
class SettingsMenuPagesTest {
    private val menu = visibleSettingsCategories(true, isEssentialMode = false, isDebugBuild = false, reportsAvailable = true)
    private val pages = reachableSettingsPages(menu, isEssentialMode = false, reportsAvailable = true)

    @Test
    fun `every page belongs to an entry of the menu`() {
        for (page in SettingsCategory.entries - SettingsCategory.EXPERIENCE - SettingsCategory.DEBUG - SettingsCategory.SCOUT) {
            for (section in IntegrationSettingsSection.entries) assertTrue(page.name, page.menuEntry(section, isEssentialMode = false) in menu)
            assertTrue(page.name, page in pages)
        }
        assertEquals(menu, menu.map { it.menuEntry(null, isEssentialMode = false) })
    }

    @Test
    fun `a result opens the page its row is on`() {
        for (entry in SETTINGS_SEARCH_ENTRIES.filter { it.category != SettingsCategory.SCOUT }) {
            val page = entry.page(isEssentialMode = false)
            assertTrue("${entry.title}", page in pages)
            entry.playback?.let { section ->
                val shown = when (page) {
                    SettingsCategory.PLAYBACK -> PLAYBACK_PAGE
                    SettingsCategory.SOUND -> SOUND_PAGE
                    SettingsCategory.SUBTITLES -> SUBTITLES_PAGE
                    SettingsCategory.PICTURE -> PICTURE_PAGE
                    SettingsCategory.TORRENTS -> TORRENTS_PAGE
                    SettingsCategory.SOURCE_CHOICE -> SOURCE_CHOICE_PAGE
                    else -> emptyList()
                }
                assertTrue(section.name, section in shown)
            }
            entry.layout?.let { section -> assertTrue(section.name, section in if (page == SettingsCategory.SOURCE_CARDS) SOURCE_CARDS_PAGE else HOME_PAGE) }
        }
    }

    @Test
    fun `no section is lost or shown twice`() {
        val playback = PLAYBACK_PAGE + SOUND_PAGE + SUBTITLES_PAGE + PICTURE_PAGE + TORRENTS_PAGE + SOURCE_CHOICE_PAGE
        assertEquals(PlaybackSection.entries.sorted(), playback.sorted())
        assertEquals(LayoutSection.entries.sorted(), (HOME_PAGE + SOURCE_CARDS_PAGE).sorted())
    }

    @Test
    fun `rows that moved to another page are found there`() {
        fun pageOf(title: Int) = SETTINGS_SEARCH_ENTRIES.first { it.title == title }.page(isEssentialMode = false)
        assertEquals(SettingsCategory.LAYOUT, pageOf(R.string.addon_reorder_title))
        assertEquals(SettingsCategory.PLAYBACK, pageOf(R.string.party_title))
        assertEquals(SettingsCategory.CONTENT_DISCOVERY, pageOf(R.string.debrid_title))
        val ratings = SETTINGS_SEARCH_ENTRIES.first { it.title == R.string.mdblist_title }
        assertEquals(SettingsCategory.INTEGRATION to IntegrationSettingsSection.MdbList, ratings.page(false) to ratings.pageSection(false))
        assertEquals(null, ratings.pageSection(isEssentialMode = true))
        assertEquals(R.string.mdblist_enable_title, ratings.rowTitle(isEssentialMode = false))
        assertTrue(SETTINGS_SEARCH_ENTRIES.filter { it != ratings }.all { it.rowTitle(isEssentialMode = false) == it.title })
        assertEquals(SettingsCategory.TRACKING, ratings.page(false).menuEntry(ratings.pageSection(false), isEssentialMode = false))
    }

    @Test
    fun `Essential keeps the menu and the pages it had`() {
        val essential = visibleSettingsCategories(true, isEssentialMode = true, isDebugBuild = false, reportsAvailable = true)
        assertTrue(SettingsCategory.PROFILES in essential && SettingsCategory.ABOUT in essential && SettingsCategory.INTEGRATION in essential)
        assertFalse(SettingsCategory.SOUND in essential || SettingsCategory.HELP in essential)
        assertEquals(essential, reachableSettingsPages(essential, isEssentialMode = true, reportsAvailable = true))
        assertTrue(SETTINGS_SEARCH_ENTRIES.all { it.page(isEssentialMode = true) == it.category })
    }

    @Test
    fun `a profile without account rights has no account page`() {
        val second = visibleSettingsCategories(false, isEssentialMode = false, isDebugBuild = false)
        val open = reachableSettingsPages(second, isEssentialMode = false, reportsAvailable = false)
        for (page in listOf(SettingsCategory.ACCOUNT, SettingsCategory.MY_ACCOUNT, SettingsCategory.PROFILES, SettingsCategory.BACKUP, SettingsCategory.REPORT)) assertFalse(page.name, page in open)
    }

    @Test
    fun `no two results on one page share a row's name`() {
        val own = SETTINGS_SEARCH_ENTRIES.filter { it.title == R.string.mdblist_name || it.title == R.string.mdblist_title }
        assertEquals(own.size, own.map { it.page(isEssentialMode = false) }.distinct().size)
    }

    @Test
    fun `a page that opens from a row slides in, and out again`() {
        fun entry(page: SettingsCategory) = page.menuEntry(null, isEssentialMode = false)
        assertTrue(slidesForward(SettingsCategory.HELP, SettingsCategory.ABOUT, menu, ::entry))
        assertFalse(slidesForward(SettingsCategory.ABOUT, SettingsCategory.HELP, menu, ::entry))
        assertTrue(slidesForward(SettingsCategory.SOUND, SettingsCategory.PICTURE, menu, ::entry))
        assertFalse(slidesForward(SettingsCategory.ABOUT, SettingsCategory.SOUND, menu, ::entry))
    }
}
