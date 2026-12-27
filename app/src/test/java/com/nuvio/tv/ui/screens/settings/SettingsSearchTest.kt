package com.nuvio.tv.ui.screens.settings

import android.view.KeyEvent
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.data.local.StreamChoiceSettings
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {

    private fun doc(
        key: Int,
        title: String,
        explanation: String = "",
        keywords: String = "",
        path: String = "",
        altTitle: String = "",
        altExplanation: String = ""
    ) = SettingsSearchDoc(
        key = key,
        title = normalizeSettingsSearchText(title),
        altTitle = normalizeSettingsSearchText(altTitle),
        explanation = normalizeSettingsSearchText(explanation),
        altExplanation = normalizeSettingsSearchText(altExplanation),
        keywords = normalizeSettingsSearchText(keywords),
        path = normalizeSettingsSearchText(path)
    )

    private fun keys(docs: List<SettingsSearchDoc>, query: String) = searchSettings(docs, query).map { it.key }

    @Test
    fun `names come before keywords, explanations and places`() {
        val docs = listOf(
            doc(1, "Calendar reminders", path = "Night owls"),
            doc(2, "Corner message", explanation = "Shows the night before"),
            doc(3, "Volume", keywords = "night"),
            doc(4, "Late night viewing"),
            doc(5, "Night mode")
        )
        assertEquals(listOf(5, 4, 3, 2, 1), keys(docs, "night"))
    }

    @Test
    fun `every word has to be found`() {
        val docs = listOf(doc(1, "Subtitle size"), doc(2, "Subtitle font"))
        assertEquals(listOf(1), keys(docs, "size subtitle"))
        assertEquals(emptyList<Int>(), keys(docs, "subtitle colour"))
    }

    @Test
    fun `movie and stream still find film and source`() {
        val docs = listOf(doc(1, "Film recommendation timing"), doc(2, "Source selection"), doc(3, "Subtitle size"), doc(4, "Stream proxy"))
        for (word in listOf("movie", "Movies", "movi")) assertEquals(word, listOf(1), keys(docs, word))
        for (word in listOf("stream", "strea")) assertEquals(word, setOf(2, 4), keys(docs, word).toSet())
        assertEquals(listOf(2), keys(docs, "streams"))
        assertEquals(emptyList<Int>(), keys(docs, "str").filter { it != 4 })
        assertEquals(listOf(1), keys(docs, "movie timing"))
    }

    @Test
    fun `a blank search finds nothing`() {
        assertEquals(emptyList<Int>(), keys(listOf(doc(1, "Night mode")), "   "))
    }

    @Test
    fun `accents and case do not matter`() {
        assertEquals(listOf(1), keys(listOf(doc(1, "Sous-titres préférés")), "PREFERES"))
        assertEquals(listOf(1), keys(listOf(doc(1, "Größe")), "grosse"))
        assertEquals(listOf(1), keys(listOf(doc(1, "Altyazı dili")), "altyazi"))
    }

    @Test
    fun `arabic letter forms are treated as one`() {
        assertEquals(listOf(1), keys(listOf(doc(1, "الإعدادات المتقدمة")), "الاعدادات"))
        assertEquals(listOf(1), keys(listOf(doc(1, "الترجمة")), "الترجمه"))
    }

    @Test
    fun `languages without spaces match inside the text`() {
        assertEquals(listOf(1), keys(listOf(doc(1, "字幕の設定")), "設定"))
    }

    @Test
    fun `japanese voiced marks stay different`() {
        assertEquals(emptyList<Int>(), keys(listOf(doc(1, "テスト")), "デスト"))
    }

    @Test
    fun `english still finds a translated setting`() {
        val docs = listOf(doc(1, "Nachtmodus", altTitle = "Night mode", altExplanation = "Lifts quiet moments"))
        assertEquals(listOf(1), keys(docs, "night"))
        assertEquals(listOf(1), keys(docs, "quiet"))
    }

    @Test
    fun `format placeholders are not searchable`() {
        assertEquals(emptyList<Int>(), keys(listOf(doc(1, "%1\$s selected")), "s selected x"))
        assertEquals("selected", normalizeSettingsSearchText("%1\$s selected"))
    }

    @Test
    fun `modes decide what can be reached`() {
        val entry = SettingsSearchEntry(0, 0, SettingsCategory.PLAYBACK, modes = SettingsSearchModes.ADVANCED)
        assertFalse(entry.availableIn(isEssentialMode = true))
        assertTrue(entry.availableIn(isEssentialMode = false))
        val essential = entry.copy(modes = SettingsSearchModes.ESSENTIAL)
        assertTrue(essential.availableIn(isEssentialMode = true))
        assertFalse(essential.availableIn(isEssentialMode = false))
    }

    @Test
    fun `each interface finds only its own rows`() {
        val both = SettingsSearchEntry(0, 0, SettingsCategory.APPEARANCE)
        val original = both.copy(look = SettingsSearchLook.ORIGINAL)
        val v2 = both.copy(look = SettingsSearchLook.V2)
        assertTrue(both.shownIn(isV2 = true) && both.shownIn(isV2 = false))
        assertTrue(original.shownIn(isV2 = false))
        assertFalse(original.shownIn(isV2 = true))
        assertTrue(v2.shownIn(isV2 = true))
        assertFalse(v2.shownIn(isV2 = false))
    }

    @Test
    fun `remote down leaves the search box for the results`() {
        assertTrue(leavesSearchFieldDown(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_DOWN, hasResults = true))
    }

    @Test
    fun `remote down stays in the search box without results`() {
        assertFalse(leavesSearchFieldDown(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_DOWN, hasResults = false))
    }

    @Test
    fun `only the press of down moves, not the release or other keys`() {
        assertFalse(leavesSearchFieldDown(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_UP, hasResults = true))
        assertFalse(leavesSearchFieldDown(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.ACTION_DOWN, hasResults = true))
        assertFalse(leavesSearchFieldDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN, hasResults = true))
        assertFalse(leavesSearchFieldDown(KeyEvent.KEYCODE_ENTER, KeyEvent.ACTION_DOWN, hasResults = true))
    }

    @Test
    fun `a page leaves focus alone while a search result is landing`() {
        val jump = SettingsJumpState()
        assertFalse(jump.busy)
        jump.start(SettingsSearchEntry(0, 0, SettingsCategory.APPEARANCE), "App language")
        assertTrue(jump.busy)
        jump.land()
        assertTrue(jump.busy)
        jump.clearLanded()
        assertFalse(jump.busy)
    }

    @Test
    fun `a jump that gives up lets the page take focus again`() {
        val jump = SettingsJumpState()
        jump.start(SettingsSearchEntry(0, 0, SettingsCategory.APPEARANCE), "App language")
        jump.giveUp()
        assertFalse(jump.busy)
    }

    @Test
    fun `a row that waits for another setting leads to that setting`() {
        val receiver = SETTINGS_SEARCH_ENTRIES.single { it.title == R.string.audio_surround_allow_dtshd }
        assertEquals(R.string.audio_surround_format_mode, receiver.shownBy()?.title)
        assertEquals(null, receiver.shownBy()?.shownBy())
        val sources = SETTINGS_SEARCH_ENTRIES.single { it.title == R.string.autoplay_allowed_sources }
        assertEquals(R.string.autoplay_stream_selection, sources.shownBy()?.shownBy()?.title)
    }

    @Test
    fun `every waiting row is searchable, its setting is on the same page and no two wait for each other`() {
        SETTINGS_ROW_SHOWN_BY.keys.forEach { row ->
            val entries = SETTINGS_SEARCH_ENTRIES.filter { it.title == row }
            assertTrue(entries.isNotEmpty())
            entries.forEach { entry ->
                val chain = generateSequence(entry) { it.shownBy() }.take(5).toList()
                assertTrue(entry.toString(), chain.size in 2..4)
                listOf(true, false).forEach { essential -> assertEquals(entry.toString(), 1, chain.map { it.page(essential) }.distinct().size) }
            }
        }
    }

    @Test
    fun `walking a page to its end is told for that jump only`() {
        val jump = SettingsJumpState()
        jump.start(SettingsSearchEntry(0, 0, SettingsCategory.PLAYBACK), "A")
        val first = jump.target!!.id
        jump.pageWalked(first)
        jump.start(SettingsSearchEntry(0, 0, SettingsCategory.PLAYBACK), "B")
        assertEquals(first, jump.walkedThrough)
        assertFalse(jump.walkedThrough == jump.target!!.id)
    }

    private val settingsFolder = File(
        listOf(File("src/main"), File("app/src/main")).first { it.isDirectory },
        "java/com/nuvio/tv/ui/screens/settings"
    )

    // Rows of the Classic and Grid Home; Arc only has the Modern Home, so the page never shows them
    private val classicHomeRows = setOf(
        "layout_classic_focus_gradient", "layout_show_hero", "layout_poster_labels", "layout_addon_name"
    )

    @Test
    fun `no search result borrows its page's subtitle`() {
        val pageSubtitles = setOf(R.string.backup_subtitle)
        assertEquals(emptyList<SettingsSearchEntry>(), SETTINGS_SEARCH_ENTRIES.filter { it.explanation in pageSubtitles })
    }

    @Test
    fun `Simkl's own rows are only offered while Simkl is connected`() {
        val simklOnly = SETTINGS_SEARCH_ENTRIES.filter { !it.connectedFor(simklConnected = false) }.map { it.title }.toSet()
        assertEquals(
            setOf(R.string.tracking_simkl_anime_id_title, R.string.settings_tracking_completion_title, R.string.settings_tracking_rewatch_title),
            simklOnly
        )
        assertTrue(SETTINGS_SEARCH_ENTRIES.all { it.connectedFor(simklConnected = true) })
        assertTrue(SETTINGS_SEARCH_ENTRIES.single { it.title == R.string.simkl_name }.connectedFor(simklConnected = false))
    }

    @Test
    fun `Sort sources is only offered while the viewing style is Custom, the speed switch only under a style`() {
        val styled = SETTINGS_SEARCH_ENTRIES.filter { it.fitsStyle(custom = false) }
        assertEquals(listOf(R.string.stream_sort_sources), (SETTINGS_SEARCH_ENTRIES - styled.toSet()).map { it.title })
        assertEquals(listOf(R.string.stream_choice_within_speed), SETTINGS_SEARCH_ENTRIES.filterNot { it.fitsStyle(custom = true) }.map { it.title })
        assertTrue(StreamChoiceSettings().isCustomStyle())
        assertTrue(StreamChoiceSettings(style = ViewingStyle.CUSTOM).isCustomStyle())
        assertFalse(StreamChoiceSettings(style = ViewingStyle.RECOMMENDED).isCustomStyle())
    }

    @Test
    fun `Background sound is found on a box with the memory for it and not offered on a small one`() {
        val entry = SETTINGS_SEARCH_ENTRIES.single { it.title == R.string.atmosphere_background_sound_title }
        assertTrue(entry.fitsBox(roomForBackgroundSound = true))
        assertFalse(entry.fitsBox(roomForBackgroundSound = false))
        val big = SETTINGS_SEARCH_ENTRIES.filter { it.fitsBox(roomForBackgroundSound = true) }
        val small = SETTINGS_SEARCH_ENTRIES.filter { it.fitsBox(roomForBackgroundSound = false) }
        assertEquals(SETTINGS_SEARCH_ENTRIES, big)
        assertEquals(listOf(entry), big - small.toSet())
        assertTrue(small.any { it.title == R.string.atmosphere_moment_sounds_title })
    }

    @Test
    fun `the TV home screen row is offered only where that screen takes rows from apps`() {
        val without = SETTINGS_SEARCH_ENTRIES.filterNot { it.onThisHomeScreen(tvHomeRows = false) }
        assertEquals(listOf(R.string.layout_cw_tv_home), without.map { it.title })
        assertTrue(SETTINGS_SEARCH_ENTRIES.all { it.onThisHomeScreen(tvHomeRows = true) })
    }

    @Test
    fun `rows of the Classic and Grid Home are not offered`() {
        val index = File(settingsFolder, "SettingsSearchIndex.kt").readText()
        assertEquals(emptyList<String>(), classicHomeRows.filter { "R.string.$it," in index })
    }

    @Test
    fun `button labels are offered in Nuvio V2 only`() {
        val entry = SETTINGS_SEARCH_ENTRIES.single { it.title == R.string.layout_detail_button_labels }
        assertTrue(entry.shownIn(isV2 = true))
        assertTrue(!entry.shownIn(isV2 = false))
    }

    @Test
    fun `sidebar rows of the Original interface are not offered in Nuvio V2`() {
        val originalOnly = setOf(
            R.string.layout_modern_sidebar, R.string.layout_modern_sidebar_blur, R.string.layout_collapse_sidebar
        )
        val entries = SETTINGS_SEARCH_ENTRIES.filter { it.title in originalOnly }
        assertEquals(originalOnly.size, entries.size)
        assertTrue(entries.none { it.shownIn(isV2 = true) })
        assertTrue(entries.all { it.shownIn(isV2 = false) })
    }

    @Test
    fun `Atmosphere sits below Colour theme and above Screensaver on Appearance`() {
        val page = File(settingsFolder, "ThemeSettingsScreen.kt").readText()
        val atmosphere = page.indexOf("AtmosphereAppearanceRow(")
        assertTrue(atmosphere > page.indexOf("V2PreferenceControls("))
        assertTrue(atmosphere > page.indexOf("R.string.v2_look_standard"))
        assertTrue(atmosphere > page.indexOf("title = stringResource(R.string.appearance_color_theme)"))
        assertTrue(atmosphere < page.indexOf("SettingsFold.WHEN_IDLE"))
        assertEquals(atmosphere, page.lastIndexOf("AtmosphereAppearanceRow("))
    }

    @Test
    fun `Atmosphere's rows are searched on its own page and its row on Appearance`() {
        val atmosphere = SETTINGS_SEARCH_ENTRIES.filter { it.category == SettingsCategory.APPEARANCE && it.look == SettingsSearchLook.V2 }
            .filter { entry -> atmosphereKeys.any { it == entry.title } }
        assertEquals(atmosphereKeys.size, atmosphere.size)
        assertFalse(atmosphere.single { it.title == R.string.atmosphere_title }.atmosphere)
        assertTrue(atmosphere.filter { it.title != R.string.atmosphere_title }.all { it.atmosphere })
        val pageSource = File(settingsFolder, "AtmosphereSettingsControls.kt").readText()
        val appearanceSource = File(settingsFolder, "ThemeSettingsScreen.kt").readText()
        listOf(
            "atmosphere_amount_title", "atmosphere_greeting_title", "atmosphere_decorations_title", "atmosphere_less_flashing_title",
            "atmosphere_opening_sound_title", "atmosphere_moment_sounds_title", "atmosphere_background_sound_title",
            "atmosphere_theme_label"
        ).forEach { key ->
            assertTrue(key, "R.string.$key" in pageSource.substringAfter("internal fun AtmospherePage("))
            assertFalse(key, "R.string.$key" in appearanceSource)
        }
        assertTrue("R.string.atmosphere_title" in pageSource.substringAfter("internal fun AtmosphereAppearanceRow(").substringBefore("internal fun AtmospherePage("))
        val themes = SETTINGS_SEARCH_ENTRIES.single { it.title == R.string.atmosphere_theme_label }
        assertTrue("christmas" in themes.keywords && "storm" in themes.keywords)
        assertTrue("noir" in themes.keywords && "bioluminescent" in themes.keywords)
        assertFalse("christmas" in SETTINGS_SEARCH_ENTRIES.single { it.title == R.string.atmosphere_title }.keywords)
    }

    private val atmosphereKeys = listOf(
        R.string.atmosphere_title, R.string.atmosphere_amount_title, R.string.atmosphere_greeting_title,
        R.string.atmosphere_decorations_title, R.string.atmosphere_less_flashing_title, R.string.atmosphere_opening_sound_title,
        R.string.atmosphere_moment_sounds_title, R.string.atmosphere_background_sound_title, R.string.atmosphere_theme_label
    )

    @Test
    fun `every entry still points at a row`() {
        val index = File(settingsFolder, "SettingsSearchIndex.kt").readText()
        val pages = settingsFolder.walkTopDown()
            .filter { it.extension == "kt" && !it.name.startsWith("SettingsSearch") }
            .joinToString("\n") { it.readText() }
        val gone = Regex("""SettingsSearchEntry\(R\.string\.(\w+),""").findAll(index)
            .map { it.groupValues[1] }
            .filter { "R.string.$it" !in pages }
            .toList()
        assertEquals(emptyList<String>(), gone)
    }

    @Test
    fun `the exact timings are opened on the Advanced rules page`() {
        assertTrue("ExactTimingsRows()" in File(settingsFolder, "DebridSettingsScreen.kt").readText().substringAfter("if (qualityRulesPage) {"))
        val timings = SETTINGS_SEARCH_ENTRIES.filter {
            it.title in setOf(R.string.autoplay_timeout_title, R.string.addon_stream_timeout_title, R.string.plugin_search_timeout_title)
        }
        assertEquals(3, timings.size)
        assertTrue(timings.all { it.qualityRules })
    }
}
