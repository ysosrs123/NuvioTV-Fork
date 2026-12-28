package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.player.AutoPlaySelection
import com.nuvio.tv.core.player.PrefetchedSelection
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileTitlesTest {
    private val superWhy = TitleNames(setOf("Super Why!"), originalKnown = true, othersKnown = false)
    private val wrong = file("Key and Peele S01E01 Bitch BluRay 1080p AVC TrueHD 5 1 REMUX-FraMeSToR.mkv", "AIOS", 4_771_369_406L)
    private val right = file("Super WHY! (2007) - S01E01 - The Three Little Pigs [ WEBDL-1080p x264 EAC3 2.0 ]-CRiMSON.mkv", "Eagle", 500_000_000L)
    private val minutes = 25 * 60_000L

    private fun file(name: String, addon: String = "AIOS", size: Long = GB, cache: StreamDebridCacheState? = StreamDebridCacheState.CACHED) =
        stream("[TB] $addon 1080p", addon = addon, filename = name, sizeBytes = size, cache = cache)

    private fun rules(
        titles: TitleNames? = superWhy,
        style: ViewingStyle = ViewingStyle.HOME_CINEMA,
        topGroups: Boolean = false,
        priority: List<String>? = null
    ) = StreamRules(
        style = style,
        choices = StylePresets.defaultChoices(style),
        sourcePriority = priority?.let { names -> SourcePriority(names.map { SourceKey(SourceKind.ADDON, it) }) },
        autoPlay = AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM),
        trusted = TrustedSettings(topGroupsFirst = topGroups),
        titles = titles
    )

    private fun pick(streams: List<Stream>, rules: StreamRules, purpose: Purpose = Purpose.AUTO_PLAY, context: PickContext = PickContext()) =
        StreamChoice.choose(streams, rules, purpose, context, minutes, "en")

    private fun same(name: String, vararg titles: String): Boolean? =
        FileTitles.read(name)?.let { file -> titles.any { FileTitles.sameTitle(file, FileTitles.titleOf(it)) } }

    @Test
    fun `the comedy no longer plays in place of the children's show`() {
        assertEquals("without the names it did", wrong, pick(listOf(wrong, right), rules(titles = null)))
        for (rules in listOf(
            rules(), rules(topGroups = true), rules(priority = listOf("AIOS", "Eagle")), rules(style = ViewingStyle.RECOMMENDED),
            StreamRules.custom(AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM), null).copy(titles = superWhy)
        )) for (purpose in listOf(Purpose.AUTO_PLAY, Purpose.NEXT_EPISODE, Purpose.FALLBACK, Purpose.PREFETCH)) {
            assertEquals(right, pick(listOf(wrong, right), rules, purpose))
        }
        assertEquals(right, pick(listOf(wrong, right), rules(), Purpose.PLAY_BEST))
    }

    @Test
    fun `it stands last and says why`() {
        val other = file("Super.Why.S01E01.720p.WEB-DL.x264-GRP.mkv", "StremThru")
        for (sort in ListSort.entries) {
            val list = StreamChoice.rank(listOf(wrong, right, other), rules(), sortOverride = sort, runtimeMs = minutes, originalLanguage = "en")
            assertEquals(sort.name, wrong, list.shown.last().stream)
            assertTrue(list.shown.last().anotherTitle)
            assertEquals(Reason(ReasonKind.ANOTHER_TITLE, "Key and Peele"), list.shown.last().reasons.first())
            assertEquals(Tier.OTHER, list.shown.last().tier)
        }
    }

    @Test
    fun `beside a right file that still has to download it doesn't play either`() {
        val name = "Super.Why.S01E01.720p.WEB-DL.x264-GRP.mkv"
        val notCached = file(name, "StremThru", cache = StreamDebridCacheState.NOT_CACHED)
        val torrent = stream("Torrent", "Torrentio", name, GB, cache = null, url = null, infoHash = "abcdef0123456789abcdef0123456789abcdef01")
        for (purpose in listOf(Purpose.AUTO_PLAY, Purpose.PLAY_BEST, Purpose.FALLBACK)) {
            assertNull("Arc never starts a file marked as not cached", pick(listOf(wrong, notCached), rules(), purpose))
            assertEquals(torrent, pick(listOf(wrong, torrent), rules(), purpose))
        }
    }

    @Test
    fun `it is no match when the viewer's rules hide every right file`() {
        val better = file("Super.Why.S01E01.1080p.WEB-DL.x264-GRP.mkv", "StremThru")
        for (choice in listOf(Trait.Source(SourceType.REMUX) to Choice.MUST, Trait.Source(SourceType.WEB_DL) to Choice.NEVER)) {
            val rules = rules().let { it.copy(choices = it.choices + choice) }
            val list = StreamChoice.rank(listOf(wrong, right, better), rules, runtimeMs = minutes, originalLanguage = "en")
            assertTrue(list.nothingMatched)
            assertEquals(setOf(right, better), list.shown.dropLast(1).map { it.stream }.toSet())
            assertEquals(wrong, list.shown.last().stream)
            assertTrue(list.hidden.isEmpty())
            for (purpose in listOf(Purpose.AUTO_PLAY, Purpose.PLAY_BEST, Purpose.FALLBACK)) {
                assertTrue(pick(listOf(wrong, right, better), rules, purpose) in listOf(right, better))
            }
        }
    }

    @Test
    fun `nothing starts early on it, and an early binge match leaves it alone`() {
        val rules = rules(priority = listOf("AIOS", "Eagle"))
        val answered = setOf(SourceKey(SourceKind.ADDON, "AIOS"))
        assertFalse(StreamChoice.canStartNow(StreamChoice.rank(listOf(wrong, right), rules), rules, answered))
        val grouped = stream("[TB] AIOS", addon = "AIOS", filename = "Key.and.Peele.S01E02.1080p.WEB-DL-GRP.mkv", bingeGroup = "aios|1080p")
        assertNull(pick(listOf(grouped, right), rules(), Purpose.NEXT_EPISODE, PickContext(bingeGroup = "aios|1080p", bingeGroupOnly = true)))
    }

    @Test
    fun `without another source of the right title nothing is said`() {
        assertTrue(FileTitles.another(listOf(wrong, file("Key.and.Peele.S01E01.720p.mkv")), superWhy).isEmpty())
        assertEquals(wrong, pick(listOf(wrong), rules()))
    }

    @Test
    fun `what Arc can't be sure of is left alone`() {
        for (name in listOf(
            "S01E01.mkv", "01.mkv", "a8f3c2d1e0.mkv", "Complete.Collection.S01E01.1080p.mkv", "Kids.Shows.1999-2008.1080p.mkv", "千と千尋の神隠し.2001.1080p.mkv", "1917.2019.1080p.mkv"
        )) assertTrue(name, FileTitles.another(listOf(file(name), right), superWhy).isEmpty())
        val noName = stream("[TB] AIOS 1080p", addon = "AIOS").copy(description = "💾 4.77 GB 👤 2020 · 1080p\n📺 1080p BluRay REMUX")
        assertTrue(FileTitles.another(listOf(noName, right), superWhy).isEmpty())
        assertTrue(FileTitles.another(listOf(wrong, right), superWhy.copy(originalKnown = false)).isEmpty())
        assertTrue(FileTitles.another(listOf(wrong, right), superWhy.copy(anime = true)).isEmpty())
        assertTrue(FileTitles.another(listOf(wrong, right), null).isEmpty())
    }

    @Test
    fun `a name two add-ons use is another name of the title, until all its names are known`() {
        val spanish = listOf(file("La.Casa.de.Papel.S01E01.1080p.mkv", "AIOS"), file("La.Casa.de.Papel.S01E01.720p.mkv", "Torz", 700_000_000L))
        val english = file("Money.Heist.S01E01.1080p.mkv", "Eagle")
        val heist = TitleNames(setOf("Money Heist"), originalKnown = true, othersKnown = false)
        assertTrue(FileTitles.another(spanish + english, heist).isEmpty())
        assertEquals(2, FileTitles.another(spanish + english, heist.copy(othersKnown = true)).size)
        assertTrue(FileTitles.another(spanish + english, TitleNames(setOf("Money Heist", "La casa de papel"), true, true)).isEmpty())
    }

    @Test
    fun `with only a file of another title left nothing plays by itself`() {
        val custom = StreamRules.custom(AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM), null).copy(titles = superWhy)
        for (rules in listOf(rules(), rules(topGroups = true), rules(priority = listOf("AIOS", "Eagle")), custom)) {
            for (purpose in listOf(Purpose.AUTO_PLAY, Purpose.NEXT_EPISODE, Purpose.FALLBACK)) {
                assertNull(pick(listOf(wrong, right), rules, purpose, PickContext(tried = setOf(right))))
            }
        }
        val list = StreamChoice.rank(listOf(wrong, right), custom)
        assertEquals(setOf(right, wrong), list.shown.map { it.stream }.toSet())
        assertEquals(ReasonKind.ANOTHER_TITLE, list.shown.first { it.stream === wrong }.reasons.first().kind)
    }

    @Test
    fun `a limited profile gets the list when every file names something else`() {
        val limited = superWhy.copy(limited = true, originalNamed = true)
        val another = file("Chappelles.Show.S01E01.1080p.WEB-DL.mkv", "Torz", 2 * GB)
        for (streams in listOf(listOf(wrong), listOf(wrong, another))) {
            assertNull(pick(streams, rules(limited)))
            assertNull(pick(streams, StreamRules.custom(AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM), null).copy(titles = limited)))
            assertEquals("without a limit as before", wrong, pick(streams, rules()))
            assertEquals(Tier.OTHER, StreamChoice.rank(streams, rules(limited)).shown.first().tier)
        }
        assertEquals("the original title is only guessed", wrong, pick(listOf(wrong), rules(limited.copy(originalNamed = false))))
        val unreadable = file("a8f3c2d1e0.mkv")
        assertEquals("a file without a title plays as before", unreadable, pick(listOf(wrong, unreadable), rules(limited)))
        assertEquals(right, pick(listOf(wrong, right), rules(limited)))
    }

    @Test
    fun `narrowing the list down comes after the check`() {
        assertEquals(listOf(right), FileTitles.right(listOf(wrong, right), superWhy))
        assertEquals("the viewer's own pick stays in its list", listOf(wrong, right), FileTitles.belowPick(wrong, listOf(wrong, right), superWhy))
        assertEquals(listOf(right), FileTitles.belowPick(right, listOf(right, wrong), superWhy))
    }

    @Test
    fun `one wrong file seen through two add-ons does not excuse itself`() {
        val name = "Key and Peele S01E01 Bitch BluRay 1080p AVC TrueHD 5 1 REMUX-FraMeSToR.mkv"
        val sameName = file("Key.and.Peele.S01E01.Bitch.BluRay.1080p.AVC.TrueHD.5.1.REMUX-FraMeSToR.mkv", "StremThru", 0L)
        val sameSize = file("Key and Peele S01E01.mkv", "StremThru", 4_770_000_000L)
        val sameHash = file("Key and Peele 1x01.mkv", "StremThru", GB).copy(infoHash = "ABCDEF0123456789ABCDEF0123456789ABCDEF01")
        for ((first, second) in listOf(
            wrong to sameName, wrong to sameSize, file(name).copy(infoHash = "abcdef0123456789abcdef0123456789abcdef01", behaviorHints = null, title = name) to sameHash
        )) {
            assertEquals(2, FileTitles.another(listOf(first, second, right), superWhy).size)
            assertEquals(right, pick(listOf(first, second, right), rules()))
        }
    }

    @Test
    fun `a translated name on a single file steps back until it is known, and stays in the list`() {
        val french = file("New.York.Police.Judiciaire.1990.S01E01.MULTI.VFF.1080p.BluRay.EAC3.2.0.x265.PROPER-KAEPO.mkv", "Torz", 3 * GB)
        val english = file("Law.and.Order.S01E01.1080p.WEB-DL.x264-GRP.mkv", "Eagle")
        val shown = TitleNames(setOf("Law & Order"), originalKnown = true, othersKnown = false)
        assertEquals(setOf(french), FileTitles.another(listOf(french, english), shown).keys)
        assertEquals(french, StreamChoice.rank(listOf(french, english), rules(shown)).shown.last().stream)
        val known = TitleNames(setOf("Law & Order", "New York : Police judiciaire"), originalKnown = true, othersKnown = true)
        assertTrue(FileTitles.another(listOf(french, english), known).isEmpty())
        assertEquals("the only file still plays", french, pick(listOf(french), rules(shown)))
    }

    /** The German file of the AM9 round: its German name is on neither of TMDB's lists. */
    private val octonauts = TitleNames(setOf("The Octonauts", "Octonauts"), originalKnown = true, othersKnown = true, originalNamed = true)
    private val german = file("Die.Oktonauten.S01E01.GERMAN.1080p.WEB-DL.x264-AMBASSADOR.mkv", "AIOS", 2 * GB)
    private val english = file("The.Octonauts.S01E01.1080p.WEB-DL.x264-GRP.mkv", "Eagle")

    private fun listening(vararg languages: String, original: Boolean = false) = ListensTo(languages.toSet(), original, device = "en")

    @Test
    fun `a dub the viewer listens to may carry a name Arc doesn't know`() {
        val viewer = octonauts.heardBy(listening("de"), "en")
        assertEquals(setOf("de"), viewer.dubs)
        assertTrue(FileTitles.another(listOf(german, english), viewer).isEmpty())
        assertTrue(FileTitles.another(listOf(file("Die.Oktonauten.S01E01.German.WS.DVDRiP.XViD-AMBASSADOR"), english), viewer).isEmpty())
        val multi = file("Les.Octonautes.S01E01.MULTi.1080p.WEB-DL.x264-GRP.mkv", "Torz", 2 * GB)
        assertTrue(FileTitles.another(listOf(multi, english), octonauts.heardBy(listening("fr"), "en")).isEmpty())
        assertEquals("without a tag nothing speaks for it", setOf(wrong), FileTitles.another(listOf(wrong, english), viewer).keys)
        for (listens in listOf(listening("en"), listening(original = true), null)) {
            val other = octonauts.heardBy(listens, "en")
            assertTrue(other.dubs.isEmpty())
            assertEquals("as before for everybody else", setOf(german), FileTitles.another(listOf(german, english), other).keys)
        }
    }

    @Test
    fun `the comedy stays out for a viewer of dubs, and a dubbed one only with a rating limit`() {
        val viewer = superWhy.heardBy(listening("de", "en"), "en")
        assertEquals(right, pick(listOf(wrong, right), rules(viewer)))
        // Its name could be the German one: such a file is judged as it was before the names were read.
        val dubbed = file("Key.and.Peele.S01E01.GERMAN.1080p.BluRay.x264-GRP.mkv", "AIOS", 2 * GB)
        assertTrue(FileTitles.another(listOf(dubbed, right), viewer).isEmpty())
        assertEquals(setOf(dubbed), FileTitles.another(listOf(dubbed, right), superWhy.heardBy(listening("en"), "en")).keys)
        assertEquals(setOf(dubbed), FileTitles.another(listOf(dubbed, right), viewer.copy(limited = true)).keys)
    }

    @Test
    fun `the original language is no dub, and English stands in while it is unknown`() {
        assertEquals(setOf("de"), octonauts.heardBy(listening("de", "ja"), "ja").dubs)
        assertEquals(setOf("en"), octonauts.heardBy(listening("en", original = true), "ko-KR").dubs)
        assertEquals(setOf("de"), octonauts.heardBy(listening("de", "en"), null).dubs)
    }

    @Test
    fun `with the original title known more wrong files prove nothing`() {
        val comedy = listOf(
            wrong, file("Key.and.Peele.S01E01.720p.WEB-DL.x264-GRP.mkv", size = 900_000_000L), file("Key.and.Peele.S01E01.1080p.WEB-DL.x264-GRP.mkv", size = 2 * GB)
        )
        // TMDB answered, and lists no other titles.
        val answered = superWhy.copy(originalNamed = true)
        assertEquals(comedy.toSet(), FileTitles.another(comedy + right, answered).keys)
        for (rules in listOf(rules(answered), rules(answered, topGroups = true), rules(answered, style = ViewingStyle.RECOMMENDED))) {
            assertEquals(right, pick(comedy + right, rules))
        }
    }

    @Test
    fun `hundreds of files are compared a few times, not each with each`() {
        val files = (1..600).toList()
        var compared = 0
        assertTrue(FileTitles.moreDifferentThan(1, files) { a, b -> compared++; a == b })
        assertTrue("$compared", compared <= 2)
        compared = 0
        assertFalse("one file, listed 600 times", FileTitles.moreDifferentThan(3, files) { _, _ -> compared++; true })
        assertTrue("$compared", compared < 600)
        compared = 0
        assertFalse("one add-on", FileTitles.anyDifferentAcross(files, { "AIOS" }) { a, b -> compared++; a == b })
        assertEquals(0, compared)
        assertTrue("two add-ons", FileTitles.anyDifferentAcross(files, { if (it % 2 == 0) "AIOS" else "Torz" }) { a, b -> compared++; a == b })
        assertEquals(1, compared)
    }

    @Test
    fun `a long list under a translated title stays whole`() {
        val english = (1..600).map { file("Edge.of.Tomorrow.2014.1080p.BluRay.x264-GRP$it.mkv", size = it * GB / 10) }
        val polish = file("Na.skraju.jutra.2014.PL.1080p.BluRay.x264.mkv", size = 90 * GB)
        assertTrue(FileTitles.another(english + polish, TitleNames(setOf("Na skraju jutra"), originalKnown = true, othersKnown = false)).isEmpty())
    }

    @Test
    fun `a translated title on the screen does not turn the English files out`() {
        val shown = TitleNames(setOf("Na skraju jutra"), originalKnown = true, othersKnown = false)
        val english = listOf(
            file("Edge.of.Tomorrow.2014.2160p.BluRay.Remux.HEVC.mkv", size = 60 * GB), file("Edge.of.Tomorrow.2014.1080p.BluRay.x264-GRP.mkv", size = 12 * GB)
        )
        val polish = file("Na.skraju.jutra.2014.PL.1080p.BluRay.x264.mkv", size = 9 * GB)
        assertTrue(FileTitles.another(english + polish, shown).isEmpty())
    }

    @Test
    fun `spellings of one title are one title`() {
        val pairs = listOf(
            "La.Casa.de.Papel.S01E01.1080p.NF.WEB-DL.mkv" to "La casa de papel", "GOT.S01E01.1080p.mkv" to "Game of Thrones",
            "SWAT.2017.S01E01.1080p.mkv" to "S.W.A.T.", "M.A.S.H.S01E01.mkv" to "MASH", "Marvels.2023.1080p.mkv" to "The Marvels",
            "Marvels.Daredevil.S01E01.mkv" to "Daredevil", "Law.and.Order.S01E01.mkv" to "Law & Order", "Pokemon.S01E01.mkv" to "Pokémon",
            "It.2017.1080p.mkv" to "It", "Up.2009.1080p.mkv" to "Up", "Spiderman.No.Way.Home.2021.mkv" to "Spider-Man: No Way Home",
            "The.Office.US.S01E01.mkv" to "The Office", "[SubsPlease] Shingeki no Kyojin S04E01 1080p.mkv" to "Shingeki no Kyojin",
            "www.1TamilMV.farm - Lokah Chapter 1 Chandra (2025) TRUE WEB-DL.mkv" to "Lokah Chapter 1",
            "Blade.Runner.2049.2017.mkv" to "Blade Runner 2049", "Super WHY! (2007) - S01E01.mkv" to "Super Why!"
        )
        for ((name, title) in pairs) assertEquals(name, true, same(name, title))
        for ((name, title) in listOf(
            "Key and Peele S01E01 REMUX-FraMeSToR.mkv" to "Super Why!", "Cars.2006.1080p.mkv" to "Up", "The.Boys.S01E01.1080p.mkv" to "Bluey"
        )) assertEquals(name, false, same(name, title))
    }

    @Test
    fun `a pick made ahead is checked against the names, which don't change the version`() {
        val ahead = PrefetchedSelection(mockk(), wrong, listOf(wrong, right))
        assertTrue(AutoPlaySelection.isOfAnotherTitle(ahead, rules()))
        assertFalse(AutoPlaySelection.isOfAnotherTitle(ahead.copy(winner = right), rules()))
        assertFalse(AutoPlaySelection.isOfAnotherTitle(ahead, rules(titles = null)))
        assertEquals(rules(titles = null).version, rules().version)
    }
}
