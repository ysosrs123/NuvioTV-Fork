package com.nuvio.tv.core.aitranslate

import com.nuvio.tv.core.scout.ask.AskProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TranslationMemoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the same words find the same key whatever the tags and spacing`() {
        assertEquals("Where are you?<br>Over here.", TranslationMemory.keyOf("<i>Where  are you?</i>\r\n Over here. "))
        assertEquals(TranslationMemory.keyOf("- Hi.\n- Hello."), TranslationMemory.keyOf("- Hi.\n\n- Hello.  "))
    }

    @Test
    fun `a two line subtitle keeps its break through the model`() {
        assertEquals("Waar ben je?\nHier.", TranslationMemory.displayText("Waar ben je? <br> Hier."))
        assertEquals("Waar ben je?\nHier.", TranslationMemory.displayText("Waar ben je?<BR/>Hier."))
    }

    @Test
    fun `the store keeps a title's translations for the next time`() {
        val store = TranslationMemoryStore(folder.root)
        store.save("tt1|tt1||", "nl", TranslationMemory(mapOf("Hello." to "Hallo.")))
        assertEquals("Hallo.", store.load("tt1|tt1||", "nl").get("Hello."))
        assertNull(store.load("tt1|tt1||", "de").get("Hello."))
    }

    @Test
    fun `the store drops the oldest titles past its size`() {
        val store = TranslationMemoryStore(folder.root, maxBytes = 300)
        val big = TranslationMemory((0 until 10).associate { "line $it" to "regel $it" })
        store.save("old", "nl", big)
        store.fileFor("old", "nl").setLastModified(1_000L)
        store.save("new", "nl", big)
        store.trim()
        assertTrue(store.fileFor("new", "nl").exists())
        assertTrue(!store.fileFor("old", "nl").exists())
    }
}

class TranslationPlannerTest {
    private fun lines(count: Int) = (0 until count).map { SourceLine(it * 1_000L, "l$it") }

    @Test
    fun `lines just before and after the play position go first`() {
        val batch = TranslationPlanner.next(lines(100), 30_000L, { false }, 10)!!
        assertEquals((28 until 38).map { "l$it" }, batch.keys)
        assertEquals((23 until 28).map { "l$it" }, batch.context)
    }

    @Test
    fun `when everything ahead is done the part already passed follows`() {
        val batch = TranslationPlanner.next(lines(100), 50_000L, { it.removePrefix("l").toInt() >= 48 }, 10)!!
        assertEquals((38 until 48).map { "l$it" }, batch.keys)
    }

    @Test
    fun `repeated lines are sent once and nothing is left at the end`() {
        val repeated = lines(5) + SourceLine(9_000L, "l1")
        assertEquals(listOf("l0", "l1", "l2", "l3", "l4"), TranslationPlanner.next(repeated, 0L, { false })!!.keys)
        assertNull(TranslationPlanner.next(repeated, 0L, { true }))
    }
}

class TranslateLanguagesTest {
    @Test
    fun `subtitle language preferences map to the right written form`() {
        assertEquals("pt-BR", TranslateLanguages.forPreference("pob")?.code)
        assertEquals("pt-BR", TranslateLanguages.forPreference("pt-br")?.code)
        assertEquals("pt", TranslateLanguages.forPreference("por")?.code)
        assertEquals("zh-Hant", TranslateLanguages.forPreference("zh-TW")?.code)
        assertEquals("nl", TranslateLanguages.forPreference("dut")?.code)
        assertEquals("he", TranslateLanguages.forPreference("iw")?.code)
        assertEquals("ta", TranslateLanguages.forPreference("tam")?.code)
        assertNull(TranslateLanguages.forPreference("uzb"))
        assertTrue(TranslateLanguages.isEnglish("eng"))
        assertTrue(TranslateLanguages.isEnglish("en-US"))
    }

    @Test
    fun `with two keys each language gets the service the test rated best`() {
        val both = setOf(AskProvider.GEMINI, AskProvider.CHATGPT)
        assertEquals(AskProvider.CHATGPT, TranslateLanguages.serviceFor(TranslateLanguages.forPreference("ja")!!, both))
        assertEquals(AskProvider.GEMINI, TranslateLanguages.serviceFor(TranslateLanguages.forPreference("ko")!!, both))
        assertEquals(AskProvider.CHATGPT, TranslateLanguages.serviceFor(TranslateLanguages.forPreference("nl")!!, both))
    }

    @Test
    fun `a service weak in a language gives way to any other key`() {
        val arabic = TranslateLanguages.forPreference("ar")!!
        assertEquals(AskProvider.CLAUDE, TranslateLanguages.serviceFor(arabic, setOf(AskProvider.GEMINI, AskProvider.CLAUDE)))
        assertEquals(AskProvider.GEMINI, TranslateLanguages.serviceFor(arabic, setOf(AskProvider.GEMINI)))
        assertEquals(AskProvider.GEMINI, TranslateLanguages.serviceFor(arabic, setOf(AskProvider.GEMINI, AskProvider.GROQ)))
        assertEquals(AskProvider.GROQ, TranslateLanguages.serviceFor(arabic, setOf(AskProvider.GROQ)))
        assertNull(TranslateLanguages.serviceFor(arabic, emptySet()))
    }

    @Test
    fun `cast lists become a glossary of character names`() {
        val names = glossaryNames(listOf("Walter White / Heisenberg", "Self", "Jesse Pinkman (voice)", null), listOf("Bryan Cranston"))
        assertEquals(listOf("Walter White", "Heisenberg", "Jesse Pinkman", "Bryan Cranston"), names)
    }
}
