package com.nuvio.tv.core.scout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class ScoutKeywordNamesTest {
    private val names = ScoutKeywordNames.parse(
        """{"time travel":{"en":"time travel","de":"Zeitreisen","es":"viajes en el tiempo","es-419":"viajes en el tiempo","pt-BR":"viagem no tempo","pt":"viagens no tempo","zh-TW":"時空旅行","zh-CN":"时空旅行","in":"perjalanan waktu","ru":"путешествия во времени"}}"""
    )

    @Test
    fun `a keyword is named in the app's language, the closest variant first`() {
        assertEquals("Zeitreisen", names.name("time travel", Locale.GERMANY))
        assertEquals("viagem no tempo", names.name("time travel", Locale("pt", "BR")))
        assertEquals("viagens no tempo", names.name("time travel", Locale("pt", "PT")))
        assertEquals("時空旅行", names.name("time travel", Locale.forLanguageTag("zh-Hant")))
        assertEquals("时空旅行", names.name("time travel", Locale("zh")))
        assertEquals("perjalanan waktu", names.name("time travel", Locale("id")))
        assertEquals("time travel", names.name("Time Travel", Locale("en", "AU")))
    }

    @Test
    fun `a keyword not on the list, or a language without it, is never named`() {
        assertNull(names.name("amused", Locale.ENGLISH))
        assertNull(names.name("time travel", Locale("fi")))
    }

    @Test
    fun `row names use the keyword only where its form does not change`() {
        assertEquals("time travel", names.standalone("time travel", Locale.ENGLISH))
        assertEquals("viajes en el tiempo", names.standalone("time travel", Locale("es", "MX")))
        assertNull(names.standalone("time travel", Locale("ru")))
        assertNull(names.standalone("time travel", Locale.GERMANY))
    }

    @Test
    fun `the person sentence leaves the keyword out where it needs another form`() {
        assertEquals("Zeitreisen", names.withPerson("time travel", Locale.GERMANY))
        assertNull(names.withPerson("time travel", Locale("ru")))
        assertEquals("путешествия во времени", names.name("time travel", Locale("ru")))
    }

    @Test
    fun `language lookups follow android's own folder names`() {
        assertEquals(listOf("es-419", "es"), scoutKeywordLanguages(Locale("es", "MX")))
        assertEquals(listOf("es"), scoutKeywordLanguages(Locale("es", "ES")))
        assertEquals(listOf("sr-Latn", "sr"), scoutKeywordLanguages(Locale.forLanguageTag("sr-Latn")))
        assertEquals(listOf("iw"), scoutKeywordLanguages(Locale.forLanguageTag("he")))
        assertEquals(listOf("no"), scoutKeywordLanguages(Locale("nb")))
    }
}
