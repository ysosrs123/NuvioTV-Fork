package com.nuvio.tv.ui.screens.player

import androidx.media3.common.text.Cue
import androidx.media3.extractor.text.CuesWithTiming
import com.nuvio.tv.core.aitranslate.SecondSubtitlePosition
import com.nuvio.tv.core.aitranslate.SecondSubtitleStyle
import com.nuvio.tv.core.aitranslate.SecondSubtitleStyleCodec
import com.nuvio.tv.core.aitranslate.TranslationMemory
import com.nuvio.tv.data.local.SubtitleOutlineSize
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.domain.model.Subtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSubtitlePlayerTest {
    private fun sub(lang: String, url: String = "https://subs.example/$lang.srt", addon: String = "OpenSubtitles") =
        Subtitle(id = url, url = url, lang = lang, addonName = addon, addonLogo = null)

    private fun timed(startMs: Long, text: String) =
        CuesWithTiming(listOf(Cue.Builder().setText(text).build()), startMs * 1_000L, 2_000_000L)

    @Test
    fun `translation is offered only when the viewer's language is missing and English exists`() {
        val offer = aiTranslateOffer("nl", listOf(sub("eng"), sub("spa")), emptyList(), null)
        assertNotNull(offer)
        assertEquals("nl", offer!!.language.code)
        assertEquals("eng", offer.source.lang)
        assertNull(aiTranslateOffer("nl", listOf(sub("eng"), sub("dut")), emptyList(), null))
        assertNull(aiTranslateOffer("nl", listOf(sub("eng")), listOf(TrackInfo(0, "Dutch", "nld")), null))
        assertNull(aiTranslateOffer("en", listOf(sub("eng")), emptyList(), null))
        assertNull(aiTranslateOffer("nl", listOf(sub("spa")), emptyList(), null))
    }

    @Test
    fun `translation is still offered when the panel shows only preferred languages`() {
        // "Show only preferred languages" leaves the panel with no English; the English kept aside is used.
        val shown = emptyList<Subtitle>()
        val kept = listOf(sub("eng"))
        assertNull(aiTranslateOffer("is", shown, emptyList(), null))
        assertEquals("eng", aiTranslateOffer("is", offerCandidates(shown, kept), emptyList(), null)?.source?.lang)
        assertEquals(1, mergeEnglishSources(kept, listOf(sub("eng"))).size)
    }

    @Test
    fun `styled ASS files are not used as the source and a selected English one is`() {
        val ass = sub("eng", "https://subs.example/a.ass")
        assertNull(aiTranslateOffer("nl", listOf(ass), emptyList(), null))
        val picked = sub("eng", "https://subs.example/second.srt", addon = "Other")
        assertEquals(picked, englishSourceFor(listOf(sub("eng"), picked), picked, emptyList()))
        assertEquals("https://subs.example/eng.srt", englishSourceFor(listOf(picked, sub("eng")), null, listOf("OpenSubtitles", "Other"))?.url)
    }

    @Test
    fun `a re-timed source shows the same translations at its new times`() {
        val memory = TranslationMemory()
        val original = listOf(timed(1_000, "Where are you?"), timed(4_000, "<i>Over here.</i>"))
        memory.putAll(sourceLinesOf(original).associate { it.key to it.key.uppercase() })
        val retimed = listOf(timed(1_800, "Where are you?"), timed(4_800, "<i>Over here.</i>"))
        val shown = translateCues(collectActiveSidecarCues(retimed, 5_000_000L), memory)
        assertEquals(listOf("OVER HERE."), shown.map { it.text.toString() })
        assertEquals(listOf(1_800L, 4_800L), sourceLinesOf(retimed).map { it.startMs })
    }

    @Test
    fun `a switched English file keeps every line it shares and shows English for a new one`() {
        val memory = TranslationMemory(mapOf("Where are you?" to "Waar ben je?"))
        val switched = listOf(timed(1_000, "Where are you?"), timed(1_500, "Who's there?"))
        val shown = translateCues(collectActiveSidecarCues(switched, 1_600_000L), memory)
        assertEquals(listOf("Waar ben je?", "Who's there?"), shown.map { it.text.toString() })
    }

    @Test
    fun `the second line defaults to 85 percent soft yellow with the main outline`() {
        val main = SubtitleStyleSettings(size = 120, outlineSize = SubtitleOutlineSize.THICK)
        val second = SecondSubtitleStyle().resolve(main, isHdrVideo = false)
        assertEquals(102, second.size)
        assertEquals(SecondSubtitleStyle.SOFT_YELLOW, second.textColor)
        assertEquals(SubtitleOutlineSize.THICK, second.effectiveOutlineSize)
        val same = SecondSubtitleStyle(textColor = null, outline = false).resolve(main, false)
        assertEquals(main.textColor, same.textColor)
        assertEquals(SubtitleOutlineSize.OFF, same.effectiveOutlineSize)
    }

    @Test
    fun `the second line keeps its own colour on HDR video, dimmed like the main one`() {
        val main = SubtitleStyleSettings(hdrStyleEnabled = true, hdrBrightness = 50)
        val second = SecondSubtitleStyle().resolve(main, isHdrVideo = true)
        val dimmedYellow = main.copy(hdrTextColor = SecondSubtitleStyle.SOFT_YELLOW).forVideo(true).textColor
        assertEquals(dimmedYellow, second.textColor)
    }

    @Test
    fun `second line settings survive a save`() {
        val style = SecondSubtitleStyle(sizePercent = 70, textColor = null, position = SecondSubtitlePosition.TOP, outline = true, shadow = false)
        assertEquals(style, SecondSubtitleStyleCodec.decode(SecondSubtitleStyleCodec.encode(style)))
        assertEquals(SecondSubtitleStyle(), SecondSubtitleStyleCodec.decode("not json"))
    }

    @Test
    fun `the second line sits just above the main line`() {
        assertEquals(0.25f, secondLineBottomFraction(100f, 140f, 10f, 1_000f), 0.0001f)
        assertTrue(secondLineBottomFraction(900f, 400f, 10f, 1_000f) <= 0.9f)
    }

    @Test
    fun `a line italic from start to end stays italic, plain text stays plain`() {
        assertEquals("Hallo", keepWholeLineStyle("Hello", "Hallo"))
    }
}
