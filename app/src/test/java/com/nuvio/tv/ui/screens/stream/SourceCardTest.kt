package com.nuvio.tv.ui.screens.stream

import android.content.res.Resources
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.Reason
import com.nuvio.tv.core.streamrules.ReasonKind
import com.nuvio.tv.core.streamrules.StreamReader
import com.nuvio.tv.core.streamrules.StreamRules
import com.nuvio.tv.core.streamrules.StylePresets
import com.nuvio.tv.core.streamrules.Tier
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.StreamClientResolve
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.StreamDebridCacheStatus
import com.nuvio.tv.ui.components.SourceChipItem
import com.nuvio.tv.ui.components.SourceChipStatus
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class SourceCardTest {
    private val english: Map<Int, String> by lazy {
        listOf("strings_stream_choice.xml", "strings_stream_list.xml", "strings_source_cards.xml").fold(emptyMap()) { all, name ->
            val file = listOf("src/main/res/values/$name", "app/src/main/res/values/$name").map(::File).first { it.exists() }
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            all + (0 until nodes.length).associate { i ->
                R.string::class.java.getField(nodes.item(i).attributes.getNamedItem("name").nodeValue).getInt(null) to nodes.item(i).textContent
            }
        }
    }
    private val res: Resources = mockk { every { getString(any()) } answers { english.getValue(firstArg()) } }

    private fun link(name: String?, text: String?, file: String? = null, size: Long? = null) = Stream(
        name, null, text, "http://localhost/${name.hashCode()}${text.hashCode()}", null, null, null, null,
        StreamBehaviorHints(false, null, null, null, videoSize = size, filename = file), "Example", null
    )

    private fun card(stream: Stream) = SourceCard.of(stream, StreamReader.read(stream))
    private fun lines(stream: Stream, locale: Locale = Locale.ENGLISH) = SourceCardText.of(res, card(stream)!!, locale).let { it.facts.replace("\u2002 ", "|") to it.kind }

    @Test
    fun `the same facts stand in the same order`() {
        assertEquals(
            "4K|Dolby Vision|Atmos 7.1" to "Blu-ray remux · English, French +1",
            lines(link("4K", "English French Italian\nThe.Long.Harbour.2026.2160p.UHD.BluRay.REMUX.DV.HDR10.HEVC.TrueHD.Atmos.7.1-GRP.mkv"))
        )
        assertEquals("1080p|Dolby Digital 5.1" to "Web", lines(link("x", "The.Long.Harbour.2026.1080p.WEB.H264.DD.5.1-GRP.mkv")))
        assertEquals("1080p|Stereo" to "Web", lines(link("x", "The.Long.Harbour.2026.1080p.WEBRip.AAC2.0-GRP.mkv")))
    }

    @Test
    fun `languages an add-on shows as flags are named, unless words say them`() {
        val name = "The.Long.Harbour.2026.1080p.WEB.H264.DDP5.1-GRP.mkv"
        assertEquals("Web · English, French", lines(link("x", "$name\n\uD83C\uDDEC\uD83C\uDDE7 / \uD83C\uDDEB\uD83C\uDDF7")).second)
        assertEquals("Web · German", lines(link("x", "$name\nGerman \uD83C\uDDEC\uD83C\uDDE7")).second)
        assertEquals("Web", lines(link("x", name)).second)
    }

    @Test
    fun `missing facts leave no gap`() {
        assertEquals("1080p" to "", lines(link("x", "Harbour 1080p")))
        assertEquals("" to "Web", lines(link("x", "The Long Harbour WEB-DL")))
    }

    @Test
    fun `what puts people off a file is said`() {
        assertEquals("Web · Sample · Burnt-in subtitles", lines(link("x", "The.Long.Harbour.2026.1080p.WEB.HC.Sample.mkv")).second)
        val waiting = link("x", "The.Long.Harbour.2026.1080p.WEB.H264-GRP.mkv").copy(debridCacheStatus = StreamDebridCacheStatus("a", "A", StreamDebridCacheState.NOT_CACHED))
        assertEquals("Needs downloading first · Web", lines(waiting).second)
    }

    @Test
    fun `the tick is only for a known answer`() {
        val plain = link("x", "The.Long.Harbour.2026.1080p.WEB.H264-GRP.mkv")
        assertEquals(com.nuvio.tv.core.streamrules.Readiness.READY, StreamReader.read(plain).readiness)
        assertFalse(card(plain)!!.ready)
        assertTrue(card(plain.copy(debridCacheStatus = StreamDebridCacheStatus("a", "A", StreamDebridCacheState.CACHED)))!!.ready)
        assertFalse(card(plain.copy(debridCacheStatus = StreamDebridCacheStatus("a", "A", StreamDebridCacheState.CHECKING)))!!.ready)
    }

    @Test
    fun `Arc's own check beats the add-on's word`() {
        val said = StreamClientResolve("debrid", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, isCached = true)
        val link = link("x", "The.Long.Harbour.2026.1080p.WEB.H264-GRP.mkv").copy(clientResolve = said)
        assertTrue(SourceCard.knownReady(link))
        val checked = link.copy(debridCacheStatus = StreamDebridCacheStatus("a", "A", StreamDebridCacheState.NOT_CACHED))
        assertFalse(SourceCard.knownReady(checked))
        assertTrue(card(checked)!!.needsDownload)
    }

    @Test
    fun `lossless stereo keeps its name, and a longer cut is left to the file name`() {
        assertEquals("1080p|FLAC 2.0" to "Blu-ray", lines(link("x", "The.Long.Harbour.2026.Extended.1080p.BluRay.FLAC.2.0.x264-GRP.mkv")))
    }

    @Test
    fun `Play best brings the warnings of its row`() {
        val stream = link("x", "y")
        val row = HighlightedSource(stream, StreamRowInfo(Tier.MAY_BUFFER, emptyList(), alsoOn = 2), formatWarning = true, largeFile = LargeFileKind.Uhd)
        val shown = playBestSource(PlayBest(stream, listOf(Reason(ReasonKind.ATMOS)), null), row)
        assertTrue(shown.info!!.warnsOfSpeed && shown.formatWarning)
        assertEquals(LargeFileKind.Uhd to 2, shown.largeFile to shown.info!!.alsoOn)
        assertFalse(playBestSource(PlayBest(stream, emptyList(), null), null).info!!.warnsOfSpeed)
    }

    @Test
    fun `the block on the left says only what the button and the card leave out`() {
        val stream = link("x", "y")
        val reasons = listOf(
            Reason(ReasonKind.SOURCE_PRIORITY, "Silo"), Reason(ReasonKind.RESOLUTION, "2160"), Reason(ReasonKind.PLAYS_AS_HDR10), Reason(ReasonKind.CORE_TRACK),
            Reason(ReasonKind.READY_TO_PLAY), Reason(ReasonKind.FITS_SPEED, "203"), Reason(ReasonKind.TRUSTED_GROUP, "FraMeSToR|REMUX|1")
        )
        fun kinds(source: HighlightedSource) = source.reasons().map { it.kind }
        assertEquals(listOf(ReasonKind.FITS_SPEED, ReasonKind.TRUSTED_GROUP), kinds(playBestSource(PlayBest(stream, reasons, null), null)))
        assertEquals(
            listOf(ReasonKind.SOURCE_PRIORITY, ReasonKind.PLAYS_AS_HDR10, ReasonKind.CORE_TRACK, ReasonKind.FITS_SPEED, ReasonKind.TRUSTED_GROUP),
            kinds(HighlightedSource(stream, StreamRowInfo(Tier.BEST, reasons)))
        )
        assertTrue("only the first group says why", kinds(HighlightedSource(stream, StreamRowInfo(Tier.MAY_BUFFER, reasons))).isEmpty())
    }

    @Test
    fun `an add-on's text leaves room for the logo only beside its first lines`() {
        assertEquals("a\nb\nc" to "d\ne", textAround("a\nb\nc\nd\ne", 3))
        assertEquals("a\nb" to null, textAround("a\nb", 3))
        assertEquals("a" to null, textAround("a\n", 1))
        assertEquals("a\nb" to null, textAround("a\nb", Int.MAX_VALUE))
    }

    @Test
    fun `tidy cards are on until the viewer chooses`() {
        val untouched = com.nuvio.tv.core.streams.StreamBadgeSettings()
        assertNull(untouched.tidyCards)
        assertTrue(untouched.showsTidyCards)
        assertFalse(untouched.copy(tidyCards = false).showsTidyCards)
    }

    @Test
    fun `AIOStreams, add-ons that decide and a layout made in Arc keep their text`() {
        val none = OwnSourceText()
        val source = link("x", "y")
        assertFalse(none.keeps(source))
        assertTrue(none.keeps(source.copy(addonName = "AIOStreams | Sam")))
        assertTrue(none.keeps(source.copy(addonName = "AIO Streams")))
        assertTrue(OwnSourceText(addons = setOf("Example")).keeps(source))
        assertFalse(none.keeps(source.copy(addonName = "StremThru")))

        val settings = com.nuvio.tv.domain.model.DebridSettings()
        val layout = OwnSourceText(OwnSourceLayout.of(settings.copy(streamNameTemplate = "{stream.title}")))
        assertEquals(OwnSourceLayout(), OwnSourceLayout.of(settings))
        val debrid = source.copy(debridCacheStatus = StreamDebridCacheStatus("a", "A", StreamDebridCacheState.CACHED))
        assertTrue(layout.keeps(debrid))
        assertFalse(layout.keeps(source))
    }

    @Test
    fun `a page without a tidy card stays as it was`() {
        val own = OwnSourceText()
        val aio = link("x", "y").copy(addonName = "AIOStreams")
        fun chip(name: String, status: SourceChipStatus) = SourceChipItem(name, status)
        assertNull(pageHasTidyCards(own, emptyList(), emptyList()))
        assertEquals(false, pageHasTidyCards(own, emptyList(), listOf(chip("AIOStreams", SourceChipStatus.LOADING))))
        assertEquals(false, pageHasTidyCards(own, listOf(aio), emptyList()))
        // Another add-on counts from the start and still does when it finds nothing.
        for (status in SourceChipStatus.entries) assertEquals(true, pageHasTidyCards(own, listOf(aio), listOf(chip("Example", status))))
        assertEquals(true, pageHasTidyCards(own, listOf(aio, link("x", "y")), emptyList()))
    }

    @Test
    fun `with a layout made in Arc the sources decide, not their names`() {
        val own = OwnSourceText(OwnSourceLayout(set = true))
        val torBox = link("x", "y").copy(addonName = "TorBox", debridCacheStatus = StreamDebridCacheStatus("a", "A", StreamDebridCacheState.CACHED))
        val chips = listOf(SourceChipItem("TorBox", SourceChipStatus.LOADING))
        assertNull(pageHasTidyCards(own, emptyList(), chips))
        assertEquals(false, pageHasTidyCards(own, listOf(torBox), chips))
        assertEquals(true, pageHasTidyCards(own, listOf(torBox, link("x", "y")), chips))
    }

    @Test
    fun `a source without readable facts keeps the add-on's own text`() {
        assertNull(card(link("Server 2", "Fast, but may need two tries")))
        assertNull(card(link(null, null)))
    }

    @Test
    fun `the file name is the stated one, else the line that reads like one`() {
        val name = "The.Long.Harbour.2026.1080p.WEB.H264-GRP.mkv"
        assertEquals(name, SourceFileName.of(link("x", "other", file = "folder/$name")))
        assertEquals(name, SourceFileName.of(link("[TB+] x", "🎬 The Long Harbour (2026)\n📄 $name\n8.2 GB")))
        assertEquals("The.Long.Harbour.2026.1080p.WEB.H264-GRP", SourceFileName.of(link("The.Long.Harbour.2026.1080p.WEB.H264-GRP", null)))
        assertEquals("[GRP] Harbour - 01 (1080p).mkv", SourceFileName.of(link("x", "[GRP] Harbour - 01 (1080p).mkv\n1 GB")))
        assertNull(SourceFileName.of(link("Example 4K", "DV | HDR | Atmos 7.1\n82.5 GB, 9 people sharing")))
    }

    @Test
    fun `the viewer's own language comes first`() {
        assertEquals("Deutsch, Englisch +2", SourceCardText.languages(listOf("en", "fr", "de", "it"), Locale.GERMAN))
        assertEquals("English, French", SourceCardText.languages(listOf("fr", "en"), Locale.ENGLISH))
        assertNull(SourceCardText.languages(emptyList(), Locale.ENGLISH))
    }

    @Test
    fun `an add-on that repeats itself is quoted once`() {
        assertEquals("A\nB", addonText(link("A", "B")))
        assertEquals("A", addonText(link("A", " A ")))
        assertEquals("B  C", oneLine(" B \n\n C"))
    }

    @Test
    fun `every ranked row carries its card`() {
        val links = listOf(link("a", "The.Long.Harbour.2026.2160p.WEB-DL.DV.DDP5.1-GRP.mkv", size = 9_000_000_000L), link("b", "Server 2"))
        val key: (Stream) -> String = { it.url.orEmpty() }
        val ranking = StreamRanking.rank(links, StreamRules(), null, null, { it }, keyOf = key)
        val view = ranking.cut(links, emptyMap(), StreamRanking.effectiveSort(ranking.rules, null), { it })
        val cards = view.streams.zip(view.view.rows).toMap().mapValues { it.value.card }
        assertNotNull(cards.getValue(links[0]))
        assertTrue(cards.getValue(links[1]) == null)
    }

    @Test
    fun `a filtered list keeps every card, hidden sources too`() {
        val links = listOf(
            link("a", "The.Long.Harbour.2026.2160p.WEB-DL.DV.DDP5.1-GRP.mkv", size = 9_000_000_000L),
            link("b", "The.Long.Harbour.2026.2160p.WEB-DL.DV.DDP5.1-OTHER.mkv", size = 8_000_000_000L),
            link("c", "The.Long.Harbour.2026.1080p.WEB-DL.DDP5.1-GRP.mkv", size = 4_000_000_000L),
            link("d", "The.Long.Harbour.2026.1080p.HDCAM.x264-GRP.mkv", size = 2_000_000_000L)
        ).mapIndexed { index, stream -> stream.copy(url = "https://example.com/$index.mkv") }
        val rules = StreamRules(style = ViewingStyle.HOME_CINEMA, choices = StylePresets.defaultChoices(ViewingStyle.HOME_CINEMA))
        val ranking = StreamRanking.rank(links, rules, null, null, { it }, keyOf = { it.url.orEmpty() })
        fun cut(filters: Map<FilterKey, FilterState>, names: NameFilter) =
            ranking.cut(links, filters, StreamRanking.effectiveSort(rules, null), { it }, names = names)
        val word = cut(emptyMap(), NameFilter(word = "2160p"))
        assertEquals(setOf(links[0], links[1]), word.streams.toSet())
        val group = cut(emptyMap(), NameFilter(groups = mapOf(NameFilter.groupKey("GRP") to FilterState.ONLY)))
        assertEquals(setOf(links[0], links[2]), group.streams.toSet())
        for (view in listOf(word, group)) {
            view.streams.zip(view.view.rows).forEach { (stream, row) -> assertEquals(SourceCard.of(stream, StreamReader.read(stream)), row.card) }
        }
        assertEquals(listOf(links[3]), word.view.hiddenByStyle)
        assertNotNull(word.view.hiddenByStyleRows.single().card)
    }
}
