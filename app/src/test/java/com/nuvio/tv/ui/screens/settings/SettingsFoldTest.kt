package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.R
import com.nuvio.tv.data.local.NightModeLevel
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.data.local.SubtitleStyleSettings
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A row inside a folded one is only found by search when the fold lists it, so the lists have to match the pages. */
class SettingsFoldTest {
    private val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
    private val dir = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve("com/nuvio/tv/ui/screens/settings")
    private val sources = dir.listFiles().orEmpty().filter { it.extension == "kt" }.associate { it.name to it.readText().replace("\r\n", "\n") }

    private fun block(text: String, open: Int): String {
        var depth = 0
        for (i in open until text.length) when (text[i]) {
            '{' -> depth++
            '}' -> if (--depth == 0) return text.substring(open + 1, i)
        }
        error("no end")
    }

    /** The rows written in [text] and in the functions it calls. */
    private fun rows(text: String, seen: MutableSet<String> = mutableSetOf()): Set<String> {
        val here = SettingsSearchCoverageTest().rowTitles(text).toSet()
        val called = Regex("""\b(\w+)\(""").findAll(text).map { it.groupValues[1] }.toSet().filter { it !in BUILDERS && seen.add(it) }
        return here + called.flatMap { name ->
            val at = sources.values.firstNotNullOfOrNull { source ->
                Regex("""@Composable\n(?:private |internal )fun $name\(""").find(source)?.let { source to it.range.last }
            } ?: return@flatMap emptySet()
            val (source, open) = at
            var depth = 0
            val close = (open until source.length).first { i -> if (source[i] == '(') depth++; if (source[i] == ')') depth--; depth == 0 }
            val body = source.indexOf('{', close)
            if (body < 0 || "Dialog" in name) emptySet() else rows(block(source, body), seen)
        }
    }

    @Test
    fun `every folded row lists exactly the rows inside it`() {
        val written = sources.filterKeys { it != "SettingsFold.kt" }.values.flatMap { text ->
            Regex("""SettingsFoldRow\(\s*SettingsFold\.(\w+)""").findAll(text).map { it.groupValues[1] to rows(block(text, text.indexOf('{', text.indexOf(") {", it.range.last)))) }
        }.toMap()
        assertEquals(SettingsFold.entries.map { it.name }.toSet(), written.keys)
        for (fold in SettingsFold.entries) {
            val listed = fold.rows.map { names.getValue(it) }.toSet() - SettingsFold.entries.map { names.getValue(it.title) }.toSet()
            assertEquals(fold.name, listed.sorted(), (written.getValue(fold.name) - LEFT_OUT).sorted())
        }
    }

    @Test
    fun `search finds the rows inside and what is not called More options`() {
        for (fold in SettingsFold.entries) {
            for (row in fold.rows) assertTrue("${fold.name} ${names[row]}", SETTINGS_SEARCH_ENTRIES.any { it.title == row && fold.holds(it) })
            if (fold.title != R.string.settings_fold_more) assertTrue(fold.name, SETTINGS_SEARCH_ENTRIES.any { it.title == fold.title })
        }
    }

    @Test
    fun `a box as it comes shows nothing changed`() {
        val box = PlayerSettings()
        assertFalse(interfaceExtrasChanged(box) || nextExtrasChanged(box) || sourceExtrasChanged(box, listExtrasOff = false) || audioExtrasChanged(box) || videoExtrasChanged(box, false) || bufferingByHand(box))
        assertEquals(0, playbackFixesChanged(box, releaseDecoder = false, zeroDoviLevel5 = false))
        assertEquals(2, playbackFixesChanged(box.copy(afrSettleDelaySeconds = 3), releaseDecoder = true, zeroDoviLevel5 = false))
        assertTrue(bufferingByHand(box.copy(nuvioPerformanceModeEnabled = !box.nuvioPerformanceModeEnabled)))
        assertTrue(audioExtrasChanged(box.copy(forceOpticalPassthrough = true)))
        assertFalse(audioExtrasChanged(box.copy(nightMode = NightModeLevel.STRONG)))
    }

    @Test
    fun `only what the section shows counts as changed`() {
        val box = PlayerSettings()
        assertTrue(sourceExtrasChanged(box, listExtrasOff = true))
        val noBadges = box.copy(showSourceLineBadges = false)
        assertFalse(sourceExtrasChanged(noBadges.copy(speculativeStreamSearchEnabled = false), listExtrasOff = false))
        assertTrue(sourceExtrasChanged(noBadges.copy(speculativeStreamSearchEnabled = true), listExtrasOff = false))
        val noFallback = box.copy(streamAutoPlayNextEpisodeFallbackEnabled = false, streamAutoPlayMode = StreamAutoPlayMode.MANUAL)
        assertTrue(nextExtrasChanged(noFallback.copy(streamAutoPlayNextEpisodeEnabled = true)))
        assertFalse(nextExtrasChanged(noFallback.copy(streamAutoPlayNextEpisodeEnabled = false)))
        assertEquals(0, playbackFixesChanged(box.copy(streamAutoPlayNextEpisodeFallbackEnabled = false), releaseDecoder = false, zeroDoviLevel5 = false))
    }

    @Test
    fun `a list picked for another scope is not called custom`() {
        val box = PlayerSettings(streamAutoPlaySource = StreamAutoPlaySource.INSTALLED_ADDONS_ONLY, streamAutoPlaySelectedPlugins = setOf("Example"))
        assertEquals(R.string.autoplay_scope_addons, mayStartLabelRes(box, pluginsEnabled = true))
        val both = box.copy(streamAutoPlaySource = StreamAutoPlaySource.ALL_SOURCES)
        assertEquals(R.string.layout_custom, mayStartLabelRes(both, pluginsEnabled = true))
        assertEquals(R.string.autoplay_scope_all, mayStartLabelRes(both, pluginsEnabled = false))
        assertEquals(R.string.autoplay_scope_addons, mayStartLabelRes(box.copy(streamAutoPlaySource = StreamAutoPlaySource.ENABLED_PLUGINS_ONLY), pluginsEnabled = false))
    }

    @Test
    fun `two old switches read as one choice`() {
        val style = SubtitleStyleSettings()
        assertEquals(SoundWords.LEAVE, soundWords(style))
        assertEquals(SoundWords.REMOVE, soundWords(style.copy(stripSdh = true)))
        assertEquals(SoundWords.PREFER, soundWords(style.copy(stripSdh = true, preferSdhSubtitles = true)))
        val on = PlayerSettings(addonSubtitlesEnabled = true)
        assertEquals(AddonSubtitles.AFTER, addonSubtitles(on.copy(subtitleStyle = style.copy(preferAddonSubtitles = false))))
        assertEquals(AddonSubtitles.FIRST, addonSubtitles(on.copy(subtitleStyle = style.copy(preferAddonSubtitles = true))))
        assertEquals(AddonSubtitles.OFF, addonSubtitles(on.copy(addonSubtitlesEnabled = false, subtitleStyle = style.copy(preferAddonSubtitles = true))))
    }

    private companion object {
        val BUILDERS = setOf("SettingsToggleRow", "SettingsActionRow", "SliderSettingsItem", "ColorSettingsItem", "SettingsFoldRow", "stringResource", "SettingsNote", "SettingsSectionLabel")
        /** A download row whose name carries the model's size; search finds the switch above it. */
        val LEFT_OUT = setOf("audio_sync_model_title")
    }
}
