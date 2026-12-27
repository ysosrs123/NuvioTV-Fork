package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.R
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** People search for what they want, not for the name Arc gave it. */
class SettingsSearchWordsTest {
    private val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
    private val english: Map<String, String> by lazy {
        val dir = listOf(File("src/main/res/values"), File("app/src/main/res/values")).first { it.isDirectory }
        dir.listFiles().orEmpty().filter { it.extension == "xml" }
            .flatMap { Regex("<string name=\"(\\w+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(it.readText()).map { m -> m.groupValues[1] to m.groupValues[2] } }
            .toMap()
    }
    private val entries = SETTINGS_SEARCH_ENTRIES.filter { it.availableIn(isEssentialMode = false) }
    private val docs by lazy {
        entries.mapIndexed { i, entry ->
            fun text(id: Int) = normalizeSettingsSearchText(english[names[id]].orEmpty())
            SettingsSearchDoc(
                key = i, title = entry.literalTitle ?: text(entry.title), altTitle = "", explanation = text(entry.explanation), altExplanation = "",
                keywords = normalizeSettingsSearchText((entry.keywords + listOfNotNull(SETTINGS_EVERYDAY_WORDS[entry.title])).joinToString(" ")), path = ""
            )
        }
    }

    @Test
    fun `every word list belongs to a row search can find`() {
        val titles = SETTINGS_SEARCH_ENTRIES.map { it.title }.toSet()
        assertEquals(emptyList<String?>(), SETTINGS_EVERYDAY_WORDS.keys.filter { it !in titles }.map { names[it] })
    }

    @Test
    fun `everyday words find the right row among the first five`() {
        val wanted = mapOf(
            "larger text" to R.string.ui_scale_title,
            "plex" to R.string.settings_media_servers,
            "torrent" to R.string.p2p_consent_enable,
            "no sound" to R.string.stream_choice_sound,
            "lip sync" to R.string.audio_remember_delay_per_device,
            "rows" to R.string.addon_reorder_title,
            "password" to R.string.profile_manage_button,
            "too many sources" to R.string.debrid_stream_max_results_title,
            "file size" to R.string.debrid_stream_size_range_title,
            "judder" to R.string.playback_afr_mode,
            "deaf" to R.string.settings_sound_words,
            "fast forward" to R.string.playback_seeking,
            "fell asleep" to R.string.still_watching_setting_title,
            "burn-in" to R.string.appearance_screensaver_enabled,
            "youtube" to R.string.layout_imdb_trailers,
            "purple" to R.string.dv7_handling_title,
            "remote control" to R.string.remote_buttons_setup_title,
            "spoilers" to R.string.layout_blur_unwatched,
            "new version" to R.string.about_check_updates,
            "simple" to R.string.experience_mode_switch_to_essential
        )
        val missed = wanted.filterNot { (query, title) -> searchSettings(docs, query).take(5).any { entries[it.key].title == title } }
        assertTrue(missed.entries.joinToString("\n") { (query, title) -> "$query: ${names[title]} not in " + searchSettings(docs, query).take(6).map { it.title } }, missed.isEmpty())
    }
}
