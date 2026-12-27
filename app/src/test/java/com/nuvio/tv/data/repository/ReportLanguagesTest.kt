package com.nuvio.tv.data.repository

import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.SubtitleStyleSettings
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ReportLanguagesTest {
    @Test
    fun `every choice is named in the order Arc tries it`() {
        val settings = PlayerSettings(
            preferredAudioLanguage = "original",
            secondaryPreferredAudioLanguage = "it",
            subtitleStyle = SubtitleStyleSettings(
                preferredLanguage = "it",
                isPreferredLanguageSystemDefault = false,
                secondaryPreferredLanguage = "en",
                tertiaryPreferredLanguage = "fr",
                useForcedSubtitles = true,
                showOnlyPreferredLanguages = true
            )
        )
        assertEquals(
            "audio original > it; subtitles it > en > fr; forced yes; only these yes; device it > en",
            reportLanguagesText(settings, listOf("it", "en"))
        )
    }

    @Test
    fun `choices never made are left out`() {
        val settings = PlayerSettings(subtitleStyle = SubtitleStyleSettings(preferredLanguage = "none", isPreferredLanguageSystemDefault = false))
        assertEquals("audio device; subtitles none; forced no; only these no; device unknown", reportLanguagesText(settings, emptyList()))
    }

    @Test
    fun `subtitle languages do not give the country away either`() {
        val untouched = PlayerSettings(subtitleStyle = SubtitleStyleSettings(preferredLanguage = "en-AU"))
        assertEquals("audio device; subtitles device; forced no; only these no; device en", reportLanguagesText(untouched, listOf("en")))
        val chosen = PlayerSettings(
            subtitleStyle = SubtitleStyleSettings(
                preferredLanguage = "en-GB",
                isPreferredLanguageSystemDefault = false,
                secondaryPreferredLanguage = "pt-br"
            )
        )
        assertEquals("audio device; subtitles en > pt-br; forced no; only these no; device en", reportLanguagesText(chosen, listOf("en")))
    }

    @Test
    fun `a report from the player names no country in its subtitle languages`() {
        assertEquals("device", reportFirstSubtitleLanguage(SubtitleStyleSettings(preferredLanguage = "en-AU")))
        assertEquals("en", reportFirstSubtitleLanguage(SubtitleStyleSettings("en-CA", isPreferredLanguageSystemDefault = false)))
        assertEquals("none", reportFirstSubtitleLanguage(SubtitleStyleSettings("none", isPreferredLanguageSystemDefault = false)))
        assertEquals(listOf("en", "es-419", null), listOf("en-GB", "es-419", null).map(::reportSubtitleLanguage))
    }

    @Test
    fun `the box's languages never say which country it is in`() {
        val codes = listOf("en-AU", "de-AT", "es-MX", "zh-Hant-TW", "sr-Latn-RS", "de-CH-u-co-phonebk", "en-AU-u-rg-gbzzzz", "pt-AO", "he-IL")
            .map { reportLanguageCode(Locale.forLanguageTag(it)) }
        assertEquals(listOf("en", "de", "es", "zh-Hant", "sr-Latn", "de", "en", "pt", "he"), codes)
    }

    @Test
    fun `a region stays where Arc has its own texts for it, without extensions`() {
        val codes = listOf("pt-BR", "pt-PT", "es-419", "pt-BR-u-nu-latn").map { reportLanguageCode(Locale.forLanguageTag(it)) }
        assertEquals(listOf("pt-BR", "pt-PT", "es-419", "pt-BR"), codes)
    }

    @Test
    fun `the line joins the other facts and a failed read leaves them alone`() {
        val facts = mapOf("Lists" to "library 3")
        assertEquals(mapOf("Lists" to "library 3", "Languages" to "audio en"), withLanguages(facts, "audio en"))
        assertEquals(mapOf("Languages" to "audio en"), withLanguages(null, "audio en"))
        assertSame(facts, withLanguages(facts, null))
        assertNull(withLanguages(null, null))
    }
}
