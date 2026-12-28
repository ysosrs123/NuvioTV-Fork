package com.nuvio.tv.ui.screens.player

import androidx.media3.common.text.Cue
import androidx.media3.extractor.text.CuesWithTiming
import com.nuvio.tv.core.aitranslate.AiSubtitleService
import com.nuvio.tv.core.aitranslate.SecondSubtitlePosition
import com.nuvio.tv.core.aitranslate.SecondSubtitleStyle
import com.nuvio.tv.core.aitranslate.SecondSubtitleStyleCodec
import com.nuvio.tv.core.aitranslate.TranslationMemory
import com.nuvio.tv.data.local.SubtitleOutlineSize
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.domain.model.Subtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `translation is offered when English exists and the viewer's language is missing`() {
        val offer = aiTranslateOffer("nl", listOf(sub("eng"), sub("spa")), emptyList(), null)
        assertNotNull(offer)
        assertEquals("nl", offer!!.language.code)
        assertEquals("eng", offer.source?.lang)
        assertFalse(offer.languageExists)
        assertNull(offer.existingLanguageKey)
        assertNull(aiTranslateOffer("en", listOf(sub("eng")), emptyList(), null))
        assertNull(aiTranslateOffer("nl", listOf(sub("spa")), emptyList(), null))
    }

    @Test
    fun `translation is also offered when subtitles in the viewer's language exist, placed under that language`() {
        val fromAddon = aiTranslateOffer("nl", listOf(sub("eng"), sub("dut")), emptyList(), null)
        assertNotNull(fromAddon)
        assertTrue(fromAddon!!.languageExists)
        assertEquals("eng", fromAddon.source?.lang)
        assertEquals(normalizeOverlayLanguageKey("dut"), fromAddon.existingLanguageKey)
        val fromTrack = aiTranslateOffer("nl", listOf(sub("eng")), listOf(TrackInfo(0, "Dutch", "nld")), null)
        assertEquals(normalizeOverlayLanguageKey("nld"), fromTrack?.existingLanguageKey)
        assertNull(aiTranslateOffer("en", listOf(sub("eng"), sub("dut")), emptyList(), null))
        assertNull(aiTranslateOffer("nl", listOf(sub("dut")), emptyList(), null))
        assertEquals("https://subs.example/a.ssa", aiTranslateOffer("nl", listOf(sub("eng", "https://subs.example/a.ssa"), sub("dut")), emptyList(), null)?.source?.url)
    }

    @Test
    fun `the translate row sits under the existing language, otherwise under None`() {
        val nl = normalizeOverlayLanguageKey("dut")
        val en = normalizeOverlayLanguageKey("eng")
        val existing = aiTranslateOffer("nl", listOf(sub("eng"), sub("dut")), emptyList(), null)
        val missing = aiTranslateOffer("nl", listOf(sub("eng")), emptyList(), null)
        assertEquals(nl, translateRowUnder(existing, listOf(nl, en)))
        assertNull(translateRowUnder(existing, listOf(en)))
        assertNull(translateRowUnder(missing, listOf(en)))
        assertNull(translateRowUnder(null, listOf(nl, en)))
    }

    @Test
    fun `the next video resumes over existing subtitles only when the viewer chose that`() {
        val missing = aiTranslateOffer("nl", listOf(sub("eng")), emptyList(), null)!!
        val existing = aiTranslateOffer("nl", listOf(sub("eng"), sub("dut")), emptyList(), null)!!
        assertTrue(resumesTranslation(missing, choseOverExisting = false))
        assertTrue(resumesTranslation(missing, choseOverExisting = true))
        assertFalse(resumesTranslation(existing, choseOverExisting = false))
        assertTrue(resumesTranslation(existing, choseOverExisting = true))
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
    fun `styled ASS files are a source after plain files, and a selected English one comes first`() {
        val ass = sub("eng", "https://subs.example/a.ass")
        assertEquals(ass, aiTranslateOffer("nl", listOf(ass), emptyList(), null)?.source)
        assertEquals("https://subs.example/eng.srt", englishSourcesInOrder(listOf(ass, sub("eng")), null, emptyList()).firstOrNull()?.url)
        assertEquals(ass, englishSourcesInOrder(listOf(sub("eng"), ass), ass, emptyList()).firstOrNull())
        val picked = sub("eng", "https://subs.example/second.srt", addon = "Other")
        assertEquals(picked, englishSourcesInOrder(listOf(sub("eng"), picked), picked, emptyList()).firstOrNull())
        assertEquals("https://subs.example/eng.srt", englishSourcesInOrder(listOf(picked, sub("eng")), null, listOf("OpenSubtitles", "Other")).firstOrNull()?.url)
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

    private fun allowed(
        sitting: Boolean = false,
        auto: Boolean = true,
        stopped: Boolean = false,
        off: Boolean = false,
        tracksRead: Boolean = true
    ) = aiAutoStartAllowed(sitting, auto, stopped, off, tracksRead)

    @Test
    fun `translate automatically is off unless the viewer turns it on`() {
        assertFalse(AiSubtitleService.AUTO_DEFAULT)
        assertFalse(allowed(auto = false))
        assertTrue(allowed(auto = true))
    }

    @Test
    fun `subtitles turned off are never switched back on by a translation`() {
        assertFalse(allowed(off = true))
        assertFalse(allowed(sitting = true, off = true))
        assertNull(aiTranslateOffer("none", listOf(sub("eng")), emptyList(), null))
    }

    @Test
    fun `the automatic start waits until the film's own tracks are known`() {
        assertFalse(allowed(tracksRead = false))
        assertFalse(allowed(sitting = true, tracksRead = false))
        // Once known, an embedded subtitle in the viewer's language means nothing to translate by itself.
        val embedded = aiTranslateOffer("de", listOf(sub("eng")), listOf(TrackInfo(0, "Deutsch", "de")), null)!!
        assertTrue(embedded.languageExists)
        assertFalse(resumesTranslation(embedded, choseOverExisting = false))
        val missing = aiTranslateOffer("de", listOf(sub("eng")), listOf(TrackInfo(0, "English", "eng")), null)!!
        assertTrue(resumesTranslation(missing, choseOverExisting = false))
    }

    @Test
    fun `a translation the viewer stopped is not started again by itself in the same sitting`() {
        assertFalse(allowed(stopped = true))
        assertTrue(allowed(sitting = true, auto = false))
        assertFalse(allowed(sitting = false, auto = false))
    }

    private fun candidates(
        loading: Boolean = false,
        shown: List<Subtitle> = emptyList(),
        stale: Boolean = false,
        english: List<Subtitle> = emptyList(),
        thisVideo: Boolean = true
    ) = aiAutoCandidates(loading, shown, stale, english, thisVideo)

    @Test
    fun `automatic start sees English kept aside when only preferred languages are shown`() {
        val english = listOf(sub("eng", "https://subs.example/a.srt"), sub("en", "https://subs.example/b.srt"))
        val found = candidates(shown = emptyList(), english = english)
        assertEquals(english, found)
        val offer = aiTranslateOffer("kn", found!!, emptyList(), null)
        assertNotNull(offer)
        assertFalse(offer!!.languageExists)
    }

    @Test
    fun `automatic start waits while nothing usable is known for this video`() {
        val english = listOf(sub("eng"))
        assertNull(candidates(loading = true, english = english))
        assertNull(candidates(shown = emptyList(), english = emptyList()))
        assertNull(candidates(shown = emptyList(), english = english, thisVideo = false))
        assertNull(candidates(shown = listOf(sub("eng")), stale = true, english = english))
    }

    @Test
    fun `an empty shown list is never treated as the previous video's list`() {
        val english = listOf(sub("eng"))
        assertEquals(english, candidates(shown = emptyList(), stale = true, english = english))
    }

    @Test
    fun `preferred language subtitles in the shown list still stop the automatic start`() {
        val kannada = sub("kn", "https://subs.example/kn.srt")
        val found = candidates(shown = listOf(kannada), english = listOf(sub("eng")))!!
        val offer = aiTranslateOffer("kn", found, emptyList(), null)!!
        assertTrue(offer.languageExists)
        assertFalse(resumesTranslation(offer, choseOverExisting = false))
    }

    @Test
    fun `English sources come selected first, then stream subtitles, then the add-on order`() {
        val other = sub("eng", "https://subs.example/other.srt", addon = "Other")
        val open = sub("eng", "https://subs.example/open.srt")
        val styled = sub("eng", "https://subs.example/styled.ass")
        val stream = sub("eng", "https://subs.example/stream.srt", addon = "Stream").copy(isStreamProvided = true)
        val ordered = englishSourcesInOrder(listOf(other, styled, open, stream, sub("ro")), null, listOf("OpenSubtitles", "Other"))
        assertEquals(listOf(stream, open, other, styled), ordered)
        assertEquals(listOf(other, stream, open), englishSourcesInOrder(listOf(other, open, stream), other, listOf("OpenSubtitles", "Other")))
        assertEquals(stream, englishSourcesInOrder(listOf(other, open, stream), sub("ro"), emptyList()).firstOrNull())
    }

    @Test
    fun `entries in the viewer's language are listed, but only an embedded track counts without loading`() {
        val pack = sub("ro", "https://subs.example/pack1.srt", addon = "SubPool")
        val pack2 = sub("ro", "https://subs.example/pack2.srt", addon = "SubPool")
        assertEquals(listOf(pack, pack2), preferredLanguageEntries("ro", listOf(sub("eng"), pack, pack2), null, emptyList()))
        assertEquals(listOf(pack2, pack), preferredLanguageEntries("ro", listOf(pack, pack2), pack2, emptyList()))
        assertTrue(preferredLanguageEntries("ro", listOf(sub("eng")), null, emptyList()).isEmpty())
        assertTrue(embeddedLanguagePresent("ro", listOf(TrackInfo(0, "Romanian", "ro"))))
        assertFalse(embeddedLanguagePresent("ro", listOf(TrackInfo(0, "English", "eng"))))
    }

    @Test
    fun `a notice from the add-on is not a subtitle`() {
        val notice = "Acest pachet de sezon nu contine un fisier pentru acest episod."
        assertFalse(isRealSubtitle(emptyList()))
        assertFalse(isRealSubtitle(listOf(timed(0, notice))))
        assertFalse(isRealSubtitle((0L until 20L).map { timed(it * 60_000L, notice) }))
        assertTrue(isRealSubtitle((0L until 5L).map { timed(it * 2_000L, "Line $it") }))
    }

    @Test
    fun `the first subtitle that loads wins, and only a few are tried`() = kotlinx.coroutines.runBlocking {
        val candidates = (1..5).map { sub("eng", "https://subs.example/$it.srt") }
        val tried = mutableListOf<String>()
        val second = firstUsableSubtitle(candidates) { tried += it.url; it.url.endsWith("2.srt") }
        assertEquals(candidates[1], second)
        assertEquals(2, tried.size)
        tried.clear()
        assertNull(firstUsableSubtitle(candidates) { tried += it.url; it.url.endsWith("5.srt") })
        assertEquals(3, tried.size)
        assertNull(firstUsableSubtitle(emptyList()) { true })
    }

    @Test
    fun `a season pack without this episode does not block the translation`() = kotlinx.coroutines.runBlocking {
        val packs = listOf(sub("ro", "https://subs.example/pack1.zip", addon = "SubPool"), sub("ro", "https://subs.example/pack2.zip", addon = "SubPool"))
        val english = sub("eng", "https://subs.example/e10.srt", addon = "SubPool")
        val list = packs + english
        val offer = aiTranslateOffer("ro", list, emptyList(), packs[0])!!
        assertTrue(offer.languageExists)
        assertEquals(english, offer.source)
        assertFalse(resumesTranslation(offer, choseOverExisting = false))
        assertFalse(embeddedLanguagePresent("ro", emptyList()))
        val loads: suspend (Subtitle) -> Boolean = { it.lang == "eng" }
        assertNull(firstUsableSubtitle(preferredLanguageEntries("ro", list, packs[0], emptyList()), loads))
        assertEquals(english, firstUsableSubtitle(englishSourcesInOrder(list, packs[0], emptyList()), loads))
    }

    @Test
    fun `the English a translation starts from is not taken for the viewer's own language`() {
        listOf("pt", "es-419", "nl").forEach { assertTrue(it, isTranslationSource("en", it, agreedToTranslation = true)) }
        assertTrue(isTranslationSource("en-GB", "pt", agreedToTranslation = true))
        // Without translation, and for every other language, a pick counts as before.
        assertFalse(isTranslationSource("en", "pt", agreedToTranslation = false))
        assertFalse(isTranslationSource("fr", "pt", agreedToTranslation = true))
        assertFalse(isTranslationSource("en", "en", agreedToTranslation = true))
        assertFalse(isTranslationSource("en", "none", agreedToTranslation = true))
        assertFalse(isTranslationSource("en", null, agreedToTranslation = true))
    }
}
