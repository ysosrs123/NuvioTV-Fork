package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEmbeddedTextTest {
    private fun sub(lang: String) = Subtitle(id = lang, url = "https://subs.example/$lang.srt", lang = lang, addonName = "OpenSubtitles", addonLogo = null)

    private fun track(
        index: Int,
        language: String?,
        codec: String? = "SRT",
        forced: Boolean = false,
        sdh: Boolean = false,
        selected: Boolean = false
    ) = TrackInfo(index, "Track $index", language, trackId = "${index + 2}", codec = codec, isForced = forced, isSdh = sdh, isSelected = selected)

    @After
    fun clear() = EmbeddedTextLines.reset()

    @Test
    fun `only English text tracks inside the file are sources`() {
        assertNull(embeddedEnglishSource(listOf(track(0, "eng", codec = "PGS"), track(1, "eng", codec = "SSA"), track(2, "fre")), -1))
        assertEquals(3, embeddedEnglishSource(listOf(track(0, "eng", codec = "PGS"), track(3, "en", codec = "VTT")), -1)?.index)
    }

    @Test
    fun `a full track comes before forced and SDH ones, the selected one before all`() {
        val tracks = listOf(track(0, "eng", forced = true), track(1, "eng", sdh = true), track(2, "eng"))
        assertEquals(2, embeddedEnglishSource(tracks, -1)?.index)
        assertEquals(1, embeddedEnglishSource(tracks, 1)?.index)
    }

    @Test
    fun `a film with only an English track inside is offered for translation`() {
        val offer = aiTranslateOffer("de", emptyList(), listOf(track(0, "eng")), null)
        assertEquals(0, offer?.track?.index)
        assertNull(offer?.source)
    }

    @Test
    fun `the full English track inside the file comes before add-on files`() {
        val offer = aiTranslateOffer("de", listOf(sub("eng")), listOf(track(0, "eng")), null)
        assertEquals(0, offer?.track?.index)
        assertNull(offer?.source)
        val autoSelected = aiTranslateOffer("de", listOf(sub("eng")), listOf(track(0, "eng")), sub("eng"))
        assertEquals(0, autoSelected?.track?.index)
    }

    @Test
    fun `lines come back in time order, once each, per track`() {
        EmbeddedTextLines.record("3", "eng", 5_000, "Second line")
        EmbeddedTextLines.record("3", "eng", 1_000, "<i>First</i>\nline")
        EmbeddedTextLines.record("3", "eng", 5_000, "Second line")
        val (version, lines) = EmbeddedTextLines.linesOf("3", "eng")!!
        assertEquals(listOf(1_000L, 5_000L), lines.map { it.startMs })
        assertEquals(2, lines.size)
        EmbeddedTextLines.record("3", "eng", 9_000, "Third")
        assertEquals(version + 1, EmbeddedTextLines.linesOf("3", "eng")!!.first)
    }

    @Test
    fun `an unknown track id falls back to the only English track`() {
        EmbeddedTextLines.record("7", "eng", 1_000, "Hello there")
        assertEquals(1, EmbeddedTextLines.linesOf("0:7", "eng")?.second?.size)
        EmbeddedTextLines.reset()
        assertNull(EmbeddedTextLines.linesOf("7", "eng"))
    }

    @Test
    fun `closed captions without a language are a source, other languages are not`() {
        assertEquals(0, embeddedEnglishSource(listOf(track(0, null, codec = "CEA-608")), -1)?.index)
        assertEquals(0, embeddedEnglishSource(listOf(track(0, "und", codec = "CEA-708")), -1)?.index)
        assertNull(embeddedEnglishSource(listOf(track(0, "spa", codec = "CEA-608")), -1))
        assertNull(embeddedEnglishSource(listOf(track(0, null, codec = "SRT")), -1))
    }

    @Test
    fun `roll-up rows are kept once complete, with the time they started`() {
        val kept = mutableListOf<Pair<Long, String>>()
        val rows = CaptionRows()
        val keep: (Long, String) -> Unit = { t, row -> kept += t to row }
        rows.next(1, listOf("HELLO"), keep)
        rows.next(2, listOf("HELLO THERE"), keep)
        rows.next(3, listOf("HELLO THERE", "HOW"), keep)
        rows.next(4, listOf("HELLO THERE", "HOW ARE YOU?"), keep)
        assertEquals(emptyList<Pair<Long, String>>(), kept)
        rows.next(5, listOf("HOW ARE YOU?", "FINE"), keep)
        assertEquals(listOf(1L to "HELLO THERE"), kept)
        rows.next(6, emptyList(), keep)
        assertEquals(listOf(1L to "HELLO THERE", 3L to "HOW ARE YOU?", 5L to "FINE"), kept)
    }

    @Test
    fun `pop-on captions keep every row when the caption goes`() {
        val kept = mutableListOf<String>()
        val rows = CaptionRows()
        rows.next(1, listOf("WHERE ARE YOU", "GOING?"), { _, row -> kept += row })
        rows.next(2, listOf("HOME."), { _, row -> kept += row })
        assertEquals(listOf("WHERE ARE YOU", "GOING?"), kept)
    }

    private fun cue(text: String) = androidx.media3.common.text.Cue.Builder().setText(text).build()

    @Test
    fun `a line goes to the screen again only when its text changed`() {
        assertTrue(sameCueTexts(listOf(cue("Hello.")), listOf(cue("Hello."))))
        assertTrue(sameCueTexts(emptyList(), emptyList()))
        assertFalse(sameCueTexts(listOf(cue("Hello.")), listOf(cue("Hallo."))))
        assertFalse(sameCueTexts(listOf(cue("Hello.")), emptyList()))
        assertFalse(sameCueTexts(listOf(cue("Hello.")), listOf(cue("Hello."), cue("Bye."))))
    }
}
