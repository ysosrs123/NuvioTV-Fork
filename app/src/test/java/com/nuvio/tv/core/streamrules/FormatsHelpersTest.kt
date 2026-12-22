package com.nuvio.tv.core.streamrules

import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatsHelpersTest {

    @After
    fun tearDown() = RecentStreamFacts.clear()

    @Test
    fun `the new traits are saved and read back by their stable keys`() {
        listOf(Trait.UnknownGroup, Trait.Pattern("\\bHC\\b"), Trait.OriginalLanguage, Trait.Group("FLUX"), Trait.Word("Open Matte"))
            .forEach { assertEquals(it, TraitKeys.trait(TraitKeys.key(it))) }
        val patterns = FormatsSettings().withExpertPatterns(mapOf("x" to Choice.PREFER, "y" to Choice.NEVER))
        assertEquals(mapOf("x" to Choice.PREFER, "y" to Choice.NEVER), patterns.expertPatterns)
        assertEquals(mapOf("y" to Choice.NEVER), patterns.withExpertPatterns(mapOf("y" to Choice.NEVER)).expertPatterns)
    }

    @Test
    fun `source priority lists only add-ons that can supply streams`() {
        fun addon(name: String, vararg resources: String) = Addon(
            id = name, name = name, version = "1", description = null, logo = null, baseUrl = "https://example.org/$name",
            catalogs = emptyList(), types = emptyList(), resources = resources.map { AddonResource(it, emptyList(), null) }
        )
        val all = listOf(addon("Cinemeta", "catalog", "meta"), addon("OpenSubtitles v3", "subtitles"), addon("Torrentio", "stream"), addon("AIOStreams", "stream", "meta"))
        assertEquals(listOf("Torrentio", "AIOStreams"), SourcePriorityOrder.streamAddons(all).map { it.name })
    }

    @Test
    fun `source priority keeps the saved order, drops gone sources and adds new ones at the end`() {
        val plex = SourceKey(SourceKind.MEDIA_SERVER, "plex")
        val aio = SourceKey(SourceKind.ADDON, "AIOStreams")
        val tio = SourceKey(SourceKind.ADDON, "Torrentio")
        val rd = SourceKey(SourceKind.DEBRID, "Real-Debrid Instant")
        val usenet = SourceKey(SourceKind.USENET, "Built-in Usenet")
        val available = listOf(aio, rd, plex, usenet, tio)
        assertEquals(listOf(plex, aio, tio, rd, usenet), SourcePriorityOrder.lines(null, available))
        val saved = SourcePriority(listOf(rd, SourceKey(SourceKind.ADDON, "Gone"), aio))
        assertEquals(listOf(rd, aio, plex, usenet, tio), SourcePriorityOrder.lines(saved, available))
        assertEquals(listOf(aio, plex, tio), SourcePriorityOrder.move(listOf(plex, aio, tio), aio, -1))
        assertEquals(listOf(plex, aio, tio), SourcePriorityOrder.move(listOf(plex, aio, tio), plex, -1))
    }

    @Test
    fun `today's order with no wait saves nothing, so picks stay exactly as before`() {
        val plex = SourceKey(SourceKind.MEDIA_SERVER, "plex")
        val aio = SourceKey(SourceKind.ADDON, "AIOStreams")
        val available = listOf(plex, aio)
        val kinds = SourcePriorityOrder.kindLines(null)
        assertNull(SourcePriorityOrder.toSave(listOf(plex, aio), available, byKind = false, kinds = kinds, waitMs = 0L))
        assertEquals(SourcePriority(listOf(plex, aio), waitMs = 5_000L), SourcePriorityOrder.toSave(listOf(plex, aio), available, false, kinds, 5_000L))
        assertEquals(SourcePriority(listOf(aio, plex)), SourcePriorityOrder.toSave(listOf(aio, plex), available, false, kinds, 0L))
        val byKind = SourcePriorityOrder.toSave(listOf(plex, aio), available, true, kinds, 0L)!!
        assertTrue(byKind.byKind)
        assertEquals(kinds, SourcePriorityOrder.kindLines(byKind))
        assertEquals(SourceWait.TWO_SECONDS, SourceWait.of(2_000L))
        assertEquals(SourceWait.NEVER, SourceWait.of(0L))
    }

    @Test
    fun `word counts use plain word matching against the last list`() {
        RecentStreamFacts.record(
            listOf("FLUX", "flux", null, "NTb"),
            listOf("Film.2016.REPACK.1080p-FLUX", "Film 2016 Criterion 1080p", "Film.2016.PROPER.720p", "Film.Repackaged.1080p")
        )
        val snapshot = RecentStreamFacts.snapshot.value
        assertEquals(listOf("FLUX" to 2, "NTb" to 1), snapshot.groups)
        assertEquals(2, GroupsAndWords.matchCount(listOf("REPACK", "PROPER"), snapshot.lastNames))
        assertEquals(1, GroupsAndWords.matchCount(listOf("criterion"), snapshot.lastNames))
        val set = FormatsSettings(choices = mapOf(Trait.Group("flux") to Choice.NEVER))
        assertEquals(listOf("NTb" to 1), GroupsAndWords.groupsToAdd(snapshot, set))
    }

    @Test
    fun `typed words stay plain, and expert patterns are checked before they are kept`() {
        assertEquals("Open Matte", GroupsAndWords.cleanWord("  Open   Matte "))
        assertNull(GroupsAndWords.cleanWord("one two three four"))
        assertNull(GroupsAndWords.cleanWord("  "))
        assertNull(GroupsAndWords.cleanWord("|*"))
        assertEquals(listOf("a", "b"), ExpertPatterns.lines("a\n\n b \na"))
        assertEquals("(unclosed", ExpertPatterns.firstInvalid(listOf("fine", "(unclosed")))
        assertNull(ExpertPatterns.firstInvalid(listOf("\\bHC\\b")))
        val combined = ExpertPatterns.combine(listOf("x"), listOf("y"))
        assertEquals(listOf("x"), ExpertPatterns.of(combined, Choice.PREFER))
        assertEquals(listOf("y"), ExpertPatterns.of(combined, Choice.NEVER))
    }

    @Test
    fun `more and less like this offer the stream's own traits`() {
        val list = StreamChoice.rank(StreamRulesFixtures.filmList(), StreamRules(style = ViewingStyle.RECOMMENDED))
        val remux = list.shown.first { it.traits.group == "FraMeSToR" && it.traits.resolution == 2160 }
        val traits = LikeThis.traitsOf(remux.traits)
        assertTrue(Trait.Group("FraMeSToR") in traits)
        assertTrue(Trait.Source(SourceType.REMUX) in traits)
        val less = LikeThis.apply(FormatsSettings(), listOf(Trait.Group("FraMeSToR")), more = false)
        assertEquals(Choice.NEVER, less.choices[Trait.Group("FraMeSToR")])
    }
}
