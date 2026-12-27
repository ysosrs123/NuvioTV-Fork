package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.core.streamrules.ListSort
import com.nuvio.tv.core.streamrules.StreamFlag
import com.nuvio.tv.core.streamrules.StreamReader
import com.nuvio.tv.core.streamrules.StreamRules
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.core.streamrules.StylePresets
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.data.local.StreamFilterWords
import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Filter on the streams page: dual audio, IMAX, release groups and Find a word. */
class StreamNameFilterTest {
    private val key: (Stream) -> String = { it.url.orEmpty() }
    private val rules = StreamRules(style = ViewingStyle.RECOMMENDED, choices = StylePresets.defaultChoices(ViewingStyle.RECOMMENDED))

    private val dual = stream("Show.S01E01.1080p.WEB-DL.Dual-Audio.AAC2.0.H.264-HANABI", filename = "Show.S01E01.1080p.WEB-DL.Dual-Audio.AAC2.0.H.264-HANABI.mkv", sizeBytes = 2 * GB)
    private val plain = stream("Show.S01E01.1080p.BluRay.FLAC2.0.x265-HANABI", sizeBytes = 3 * GB)
    private val dub = stream("Show.S01E01.720p.WEB-DL.English.Dub.AAC2.0.H.264-KITSUNE", sizeBytes = GB)
    private val imax = stream("Show.S01E01.IMAX.2160p.WEB-DL.DDP5.1.H.265-Tomo", sizeBytes = 9 * GB, cache = null)
    private val unnamed = stream("Show S01E01 1080p WEB-DL", sizeBytes = 2 * GB)
    private val all = listOf(dual, plain, dub, imax, unnamed)

    private fun cut(names: NameFilter = NameFilter(), filters: Map<FilterKey, FilterState> = emptyMap(), chosen: List<Stream> = all) =
        StreamRanking.rank(all, rules, null, null, { it }, keyOf = key).cut(chosen, filters, ListSort.BEST_MATCH, { it }, names = names)

    private fun word(text: String) = cut(NameFilter(word = text))

    @Test
    fun `a word is found anywhere, also half of it, whatever stands between`() {
        assertEquals(setOf(dual), word("dual audio").streams.toSet())
        assertEquals(setOf(dual, plain), word("hana").streams.toSet())
        assertEquals("upper case and spaces", setOf(imax), word("  Imax ").streams.toSet())
        val hits = word("hana").view.wordHits!!
        assertEquals(2, hits.count)
        assertTrue("named by its file", dual.behaviorHints!!.filename!! in hits.examples)
        assertEquals(1, word("hana").view.filterCount)
    }

    @Test
    fun `a word nobody has empties the list and says so, blanks do nothing`() {
        val none = word("wombat")
        assertTrue(none.streams.isEmpty())
        assertEquals(0, none.view.wordHits!!.count)
        assertEquals("the count stays that of the whole list", all.size, none.view.total)
        for (blank in listOf("", "  ", "--")) {
            assertEquals(all.size, word(blank).streams.size)
            assertNull(word(blank).view.wordHits)
            assertEquals(0, word(blank).view.filterCount)
        }
    }

    @Test
    fun `the hits count the whole list, not what other choices leave`() {
        val view = cut(NameFilter(word = "hana"), mapOf(FilterKey.MULTI_AUDIO to FilterState.ONLY)).view
        assertEquals(1, view.matched)
        assertEquals(2, view.wordHits!!.count)
        assertEquals(2, view.filterCount)
    }

    @Test
    fun `groups are listed by size, the ones without a name last`() {
        val rows = cut().view.groupRows
        assertEquals(listOf("HANABI", "KITSUNE", "Tomo", null), rows.map { it.name })
        assertEquals(listOf(2, 1, 1, 1), rows.map { it.count })
    }

    @Test
    fun `Only takes one or more groups, Hide leaves the others`() {
        val hanabi = NameFilter().cycle("hanabi")
        assertEquals(setOf(dual, plain), cut(hanabi).streams.toSet())
        assertEquals(setOf(dual, plain, imax), cut(hanabi.cycle("tomo")).streams.toSet())
        assertEquals("Hide", setOf(dub, imax, unnamed), cut(hanabi.cycle("hanabi")).streams.toSet())
        assertEquals("back to Show", NameFilter(), hanabi.cycle("hanabi").cycle("hanabi"))
        assertEquals("no group named", listOf(unnamed), cut(NameFilter().cycle("")).streams)
    }

    @Test
    fun `a chosen group stays in the pop-up where one source has none of it`() {
        val rows = cut(NameFilter().cycle("tomo"), chosen = listOf(dual, dub)).view.groupRows
        assertEquals(0, rows.single { it.key == "tomo" }.count)
        assertEquals(FilterState.ONLY, rows.single { it.key == "tomo" }.state)
    }

    @Test
    fun `everything on Only must fit, inside a heading either is enough`() {
        val both = mapOf(FilterKey.MULTI_AUDIO to FilterState.ONLY, FilterKey.DUBBED to FilterState.ONLY)
        assertEquals(setOf(dual, dub), cut(filters = both).streams.toSet())
        assertEquals(setOf(dual), cut(NameFilter().cycle("hanabi"), both).streams.toSet())
        val quick = mapOf(FilterKey.READY to FilterState.ONLY, FilterKey.IMAX to FilterState.ONLY)
        assertTrue("IMAX, but not ready", cut(filters = quick).streams.isEmpty())
        assertEquals(setOf(imax), cut(filters = mapOf(FilterKey.IMAX to FilterState.ONLY)).streams.toSet())
    }

    @Test
    fun `rows without a match are left out`() {
        val rows = cut(chosen = listOf(plain, unnamed)).view.filterRows.map { it.key }
        assertFalse(FilterKey.IMAX in rows || FilterKey.MULTI_AUDIO in rows || FilterKey.DUBBED in rows)
    }

    private fun multi(name: String) = StreamFlag.MULTI in StreamReader.read(stream(name)).flags

    @Test
    fun `dual audio is read from the usual spellings, subtitles and titles are not`() {
        for (name in listOf("Film.2024.1080p.WEB-DL.DUAL.5.1-GRP", "Filme.2022.DUAL.1080p.BluRay", "[GRP] Show - 01 [Dual Audio]", "Film.MULTi.1080p.BluRay", "Show 01 (BD 1080p HEVC Dual AAC)"))
            assertTrue(name, multi(name))
        for (name in listOf("Show - 01 [1080p][Multi Subs]", "Show.01.1080p.Multi-Sub.x264", "Show 01 MultiSub", "Dual.2022.1080p.WEB-DL.DDP5.1", "1080p Dual Survival S01E01 1080p WEB-DL", "WEB-DL Dual 2022 1080p"))
            assertFalse(name, multi(name))
        val flags = stream("Show 01 1080p").copy(description = "🔊 🇬🇧 · 🇯🇵 [💬 🇬🇧]")
        assertTrue("two audio flags", StreamFilters.matches(FilterKey.MULTI_AUDIO, StreamReader.read(flags)))
        fun listed(text: String) = StreamFilters.matches(FilterKey.MULTI_AUDIO, StreamReader.read(stream("Film 1080p").copy(description = text)))
        assertTrue("in words", listed("📦 14.6 GB\n🌎 Japanese | English | French📝 Chinese | Japanese\n📁 Film.mkv"))
        assertTrue("flags beside a language in the name", listed("Film.English.mkv\n🔊 🇬🇧 · 🇯🇵"))
        assertFalse("one, with subtitles in several", listed("🌎 English📝 Chinese | Japanese"))
        assertFalse("subtitles only", listed("Subtitles: English, French"))
        assertFalse("a title", listed("The English French Teacher"))
        assertFalse("the same twice", listed("English / English"))
    }

    @Test
    fun `an AIOStreams source is read by its audio line, not by its subtitles`() {
        fun aio(languages: String, file: String) = StreamFilters.matches(
            FilterKey.MULTI_AUDIO,
            StreamReader.read(stream("[TB⚡] StremThru Torz 2160p").copy(description = "🎥 BluRay 🎞️ HEVC\n📺 HDR 🎧 DD+ 🔊 2.0 | 5.1\n📦 14.6 GB (15.2 Mbps)\n$languages\n📁 $file"))
        )
        val file = "Spirited.Away.2001.2160p.UHD.BluRay.HDR.x265.10bit.DDP5.1.mkv"
        assertTrue(aio("🌎 Japanese | English | French | German | Finnish | Korean | Chinese📝 Chinese | Japanese | English | French | German | Korean", file))
        assertTrue(aio("🌎 Japanese | English", file))
        assertTrue(aio("🌎 Dual Audio", "Unesennye.prizrakami.2001.DUAL.BDRip.XviD.AC3.-HQCLUB.avi"))
        assertFalse("subtitles after one audio language", aio("🌎 Japanese📝 Chinese | Japanese | English", file))
        assertFalse("subtitles only", aio("📝 Chinese | Japanese | English", file))
        assertTrue("audio, then subtitles", aio("🌎 Japanese | English 📝 French", file))
        assertFalse("one audio language, then subtitles", aio("🌎 Japanese 📝 English | French", file))
        assertFalse("subtitles named by a word", aio("Subtitles: English | French", file))
        assertFalse(aio("🌎 Japanese", file))
        assertFalse(aio("🌎 Dubbed", "Oppenheimer.2023.DUB.BDRip.x264.seleZen.mkv"))
    }

    @Test
    fun `words used before are the newest four, each once`() {
        val words = listOf("a", "b", "c", "d").fold(emptyList<String>()) { list, word -> StreamFilterWords.withNewest(list, word) }
        assertEquals(listOf("d", "c", "b", "a"), words)
        assertEquals(listOf("B", "d", "c", "a"), StreamFilterWords.withNewest(words, " B "))
        assertEquals(listOf("e", "d", "c", "b"), StreamFilterWords.withNewest(words, "e"))
        assertEquals(words, StreamFilterWords.withNewest(words, "  "))
        assertEquals(emptyList<String>(), StreamFilterWords.decode("not a list"))
    }
}
