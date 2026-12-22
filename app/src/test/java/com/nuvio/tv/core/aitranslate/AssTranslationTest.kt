package com.nuvio.tv.core.aitranslate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssTranslationTest {
    private val script = listOf(
        "[Script Info]",
        "Title: Sample",
        "",
        "[V4+ Styles]",
        "Format: Name, Fontname, Fontsize",
        "Style: Default,Arial,48",
        "",
        "[Events]",
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
        "Dialogue: 0,0:00:05.50,0:00:07.00,Default,,0,0,0,,{\\i1}Where are you going,\\Nlittle one?",
        "Dialogue: 0,0:00:02.00,0:00:04.00,Default,,0,0,0,,Hello{\\b1} there{\\b0}.",
        "Dialogue: 0,0:00:03.00,0:00:04.00,Signs,,0,0,0,,{\\an8}TOKYO STATION",
        "Dialogue: 0,0:00:08.00,0:00:09.00,Default,,0,0,0,,{\\pos(320,50)}Closed",
        "Dialogue: 0,0:00:10.00,0:00:12.00,OP,,0,0,0,,{\\k20}La {\\k30}la",
        "Dialogue: 0,0:00:13.00,0:00:14.00,Default,,0,0,0,,{\\p1}m 0 0 l 100 0 100 100{\\p0}",
    ).joinToString("\n")

    @Test
    fun `only spoken lines are read, in time order, keyed like plain subtitles`() {
        val lines = AssTranslation.dialogue(script)
        assertEquals(listOf(2_000L, 5_500L), lines.map { it.startMs })
        assertEquals("Hello there.", lines[0].key)
        assertEquals(TranslationMemory.keyOf("Where are you going,\nlittle one?"), lines[1].key)
    }

    @Test
    fun `a translation keeps the opening style tags and turns line breaks back into ASS breaks`() {
        val memory = mapOf(
            TranslationMemory.keyOf("Where are you going,\nlittle one?") to "Waar ga je heen,${TranslationMemory.BREAK}kleintje?",
            "Hello there." to "Hallo daar.",
            "TOKYO STATION" to "STATION TOKIO",
        )
        val out = AssTranslation.translate(script, memory::get).lines()
        assertEquals("Dialogue: 0,0:00:05.50,0:00:07.00,Default,,0,0,0,,{\\i1}Waar ga je heen,\\Nkleintje?", out[9])
        assertEquals("Dialogue: 0,0:00:02.00,0:00:04.00,Default,,0,0,0,,Hallo daar.", out[10])
        assertEquals("Dialogue: 0,0:00:03.00,0:00:04.00,Signs,,0,0,0,,{\\an8}TOKYO STATION", out[11])
        assertEquals(script.lines().subList(0, 9), out.subList(0, 9))
    }

    @Test
    fun `nothing known leaves the file as it is, braces in a translation cannot open a tag`() {
        assertTrue(AssTranslation.translate(script) { null } === script)
        val out = AssTranslation.translate(script) { if (it == "Hello there.") "Hallo {daar}" else null }
        assertTrue(out.contains(",,Hallo (daar)"))
    }

    @Test
    fun `signs, songs, karaoke, drawings and placed lines are left alone`() {
        assertFalse(AssTranslation.spoken("Signs", "Text"))
        assertFalse(AssTranslation.spoken("Default", "{\\k20}La"))
        assertFalse(AssTranslation.spoken("Default", "{\\pos(1,2)}Closed"))
        assertFalse(AssTranslation.spoken("Default", "{\\p1}m 0 0"))
        assertTrue(AssTranslation.spoken("Default", "{\\i1}Hi{\\i0}"))
        assertTrue(AssTranslation.spoken("Main", "{\\fad(200,200)}Hi"))
    }
}
