package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamChoiceLanguageTest {
    private val french = stream("The.Octonauts.S01E01.FRENCH.1080p.WEB.x264-FRATERNiTY.mkv", addon = "StremThru Torz", sizeBytes = 576_200_329L)
    private val english = stream(
        "Octonauts (2010) - S01E01 [NF WEBDL-1080p 8bit h264 EAC3 2.0][EN+AR]-POWER.mkv", addon = "AIOS", sizeBytes = 400_000_000L
    )
    private val elevenMinutes = 11 * 60_000L

    private fun listens(preferred: String, second: String? = null, device: String = "en") =
        ListensTo.from(PlayerSettings(preferredAudioLanguage = preferred, secondaryPreferredAudioLanguage = second), device)

    private fun rules(
        listensTo: ListensTo?,
        choices: Map<Trait, Choice> = emptyMap(),
        priority: List<String>? = null,
        topGroups: Boolean = false,
        mode: StreamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
        style: ViewingStyle = ViewingStyle.RECOMMENDED
    ) = StreamRules(
        style = style,
        choices = StylePresets.defaultChoices(style) + choices,
        sourcePriority = priority?.let { names -> SourcePriority(names.map { SourceKey(SourceKind.ADDON, it) }) },
        autoPlay = AutoPlayRules(mode = mode),
        trusted = TrustedSettings(topGroupsFirst = topGroups),
        listensTo = listensTo
    )

    private fun pick(
        streams: List<Stream>,
        rules: StreamRules,
        original: String? = "en",
        purpose: Purpose = Purpose.AUTO_PLAY,
        context: PickContext = PickContext(),
        anime: Boolean = false
    ): Stream? = StreamChoice.choose(streams, rules, purpose, context, elevenMinutes, original, anime)

    @Test
    fun `the French bonus alone put the French file first`() {
        val without = StreamChoice.rank(listOf(french, english), rules(null), runtimeMs = elevenMinutes, originalLanguage = "en")
        assertTrue(without.shown.first { it.stream === french }.reasons.any { it.kind == ReasonKind.TRUSTED_GROUP })
        assertEquals(french, without.shown.first().stream)
    }

    @Test
    fun `an English viewer gets the English file, whatever decides`() {
        val english = listens("en")
        for (rules in listOf(
            rules(english), rules(english, priority = listOf("StremThru Torz", "AIOS")), rules(english, topGroups = true),
            rules(english, style = ViewingStyle.HOME_CINEMA)
        )) for (purpose in listOf(Purpose.AUTO_PLAY, Purpose.PLAY_BEST, Purpose.NEXT_EPISODE, Purpose.FALLBACK, Purpose.PREFETCH)) {
            for (original in listOf("en", null)) assertEquals(this.english, pick(listOf(french, this.english), rules, original, purpose))
        }
    }

    @Test
    fun `a French viewer gets the French file`() {
        for (rules in listOf(rules(listens("fr")), rules(listens("device", device = "fr")), rules(listens("fr"), topGroups = true))) {
            assertEquals(french, pick(listOf(english, french), rules))
        }
        assertEquals(french, pick(listOf(english, french), rules(listens("de", second = "fr"))))
    }

    @Test
    fun `every language behaves alike`() {
        val names = mapOf(
            "it" to "iTALiAN", "es" to "CASTELLANO", "es-419" to "LATiNO", "pt-br" to "DUBLADO", "nl" to "DUTCH", "pl" to "LEKTOR.PL",
            "ru" to "RUSSiAN", "hi" to "Hindi", "sv" to "SWEDiSH", "tr" to "TURKISH", "ko" to "KOREAN", "ja" to "JAPANESE", "fr" to "TRUEFRENCH"
        )
        val plain = stream("Film.2020.720p.WEB-DL.AAC2.0.H.264-GRP", sizeBytes = GB)
        for ((code, tag) in names) {
            val dubbed = stream("Film.2020.$tag.1080p.WEB-DL.DDP5.1.H.264-GRP", sizeBytes = 2 * GB)
            assertEquals("$tag for an English viewer", plain, pick(listOf(dubbed, plain), rules(listens("en"))))
            assertEquals("$tag for its own viewer", dubbed, pick(listOf(plain, dubbed), rules(listens(code))))
        }
    }

    @Test
    fun `it stays in the list and plays when nothing else is there`() {
        val list = StreamChoice.rank(listOf(french, english), rules(listens("en")), runtimeMs = elevenMinutes, originalLanguage = "en")
        assertEquals(listOf(english, french), list.shown.map { it.stream })
        assertEquals(listOf(false, true), list.shown.map { it.foreign })
        assertEquals(Tier.OTHER, list.shown.last().tier)
        assertEquals(french, pick(listOf(french), rules(listens("en"))))
        assertEquals(french, pick(listOf(english, french), rules(listens("en")), purpose = Purpose.FALLBACK, context = PickContext(tried = setOf(english))))
    }

    @Test
    fun `a foreign file that is ready goes before one that has to download first`() {
        val rules = rules(listens("en"))
        fun unlabelled(cache: StreamDebridCacheState) = stream("Octonauts.S01E01.1080p.WEB-DL.x264-GRP", sizeBytes = 400_000_000L, cache = cache)
        val download = unlabelled(StreamDebridCacheState.NOT_CACHED)
        val ready = unlabelled(StreamDebridCacheState.CACHED)
        for (purpose in listOf(Purpose.AUTO_PLAY, Purpose.PLAY_BEST, Purpose.FALLBACK)) {
            assertEquals(french, pick(listOf(download, french), rules, purpose = purpose))
            assertEquals(ready, pick(listOf(french, ready), rules, purpose = purpose))
            assertEquals(ready, pick(listOf(download, french, ready), rules, purpose = purpose))
        }
        val list = StreamChoice.rank(listOf(download, french), rules, runtimeMs = elevenMinutes, originalLanguage = "en")
        assertEquals(french, list.shown.first().stream)
        assertEquals(Tier.BEST, list.shown.first().tier)
        assertEquals(french, pick(listOf(download, french, ready), rules, purpose = Purpose.FALLBACK, context = PickContext(tried = setOf(ready))))
    }

    @Test
    fun `a foreign file that meets a Must does not hide the understood ones that miss it`() {
        val small = stream("Octonauts.S01E01.720p.WEB-DL.x264-GRP.mkv", addon = "AIOS", sizeBytes = 300_000_000L)
        val must = rules(listens("en"), choices = mapOf(Trait.Resolution(1080) to Choice.MUST))
        val list = StreamChoice.rank(listOf(french, small), must, runtimeMs = elevenMinutes, originalLanguage = "en")
        assertTrue(list.nothingMatched)
        assertEquals(listOf(small, french), list.shown.map { it.stream })
        assertEquals(small, pick(listOf(french, small), must))
        val never = rules(listens("en"), choices = mapOf(Trait.Resolution(720) to Choice.NEVER))
        assertEquals("what the viewer ruled out stays out", french, pick(listOf(french, small), never))
        assertEquals(listOf(small), StreamChoice.rank(listOf(french, small), never, originalLanguage = "en").hidden.map { it.stream })
    }

    @Test
    fun `the title's own language is never foreign`() {
        val film = stream("Film.2020.FRENCH.1080p.WEB-DL.H.264-GRP", sizeBytes = 3 * GB)
        val plain = stream("Film.2020.720p.WEB-DL.H.264-GRP", sizeBytes = GB)
        assertEquals(film, pick(listOf(plain, film), rules(listens("en")), original = "fr"))
        val japanese = stream("Anime.S01E01.JAPANESE.1080p.WEB-DL.H.264-GRP", sizeBytes = GB)
        assertFalse(StreamChoice.rank(listOf(japanese), rules(listens("en")), anime = true).shown.single().foreign)
    }

    @Test
    fun `a viewer's own language choice wins`() {
        val own = rules(listens("en"), choices = mapOf(Trait.Language("fr") to Choice.PREFER))
        assertEquals(french, pick(listOf(english, french), own))
    }

    @Test
    fun `an early start waits while only foreign sources have come`() {
        val rules = rules(listens("en"), priority = listOf("StremThru Torz", "AIOS"))
        val answered = setOf(SourceKey(SourceKind.ADDON, "StremThru Torz"))
        assertFalse(StreamChoice.canStartNow(StreamChoice.rank(listOf(french), rules, originalLanguage = "en"), rules, answered))
        val both = answered + SourceKey(SourceKind.ADDON, "AIOS")
        assertTrue(StreamChoice.canStartNow(StreamChoice.rank(listOf(french, english), rules, originalLanguage = "en"), rules, both))
    }

    @Test
    fun `the next episode leaves the foreign release, unless the viewer picks by hand`() {
        val next = stream("Show.S01E02.FRENCH.1080p.WEB.x264-FRATERNiTY.mkv", bingeGroup = "torz|french")
        val other = stream("Show.S01E02.1080p.WEB-DL.x264-GRP")
        val group = PickContext(bingeGroup = "torz|french")
        val only = group.copy(bingeGroupOnly = true)
        val automatic = rules(listens("en"))
        assertEquals(other, pick(listOf(next, other), automatic, purpose = Purpose.NEXT_EPISODE, context = group))
        assertNull(pick(listOf(next, other), automatic, purpose = Purpose.NEXT_EPISODE, context = only))
        val byHand = rules(listens("en"), mode = StreamAutoPlayMode.MANUAL)
        assertEquals(next, pick(listOf(next, other), byHand, purpose = Purpose.NEXT_EPISODE, context = only))
    }

    @Test
    fun `a host that turns requests away doesn't lead to the foreign file`() {
        assertEquals(english, pick(listOf(english, french), rules(listens("en")), context = PickContext(busy = setOf(english))))
    }

    @Test
    fun `a dubbed file in a third language gets no Asian or anime bonus`() {
        fun trusted(name: String, original: String, anime: Boolean) =
            StreamChoice.rank(listOf(stream(name, sizeBytes = 2 * GB)), rules(listens("en")), originalLanguage = original, anime = anime)
                .shown.single().reasons.any { it.kind == ReasonKind.TRUSTED_GROUP }
        assertTrue(trusted("Drama.S01E01.1080p.WEB-DL.H.264-MARK", "ko", false))
        assertFalse(trusted("Drama.S01E01.TURKISH.1080p.WEB-DL.H.264-MARK", "ko", false))
        assertTrue(trusted("Anime.S01E01.1080p.WEB-DL.H.264-SoM", "ja", true))
        assertFalse(trusted("Anime.S01E01.iTALiAN.1080p.WEB-DL.H.264-SoM", "ja", true))
    }

    @Test
    fun `regional lists follow what the viewer listens to`() {
        fun lists(listens: ListensTo, original: String?) =
            TrustedGroups.listsInUse(ViewingStyle.RECOMMENDED, TrustedSettings(), original, false, listens.forTitle(original))
        assertFalse(TrustedList.FRENCH_WEB in lists(listens("en"), "fr"))
        assertTrue(TrustedList.FRENCH_WEB in lists(listens("original", "en"), "fr"))
        assertFalse(TrustedList.FRENCH_WEB in lists(listens("original", "en"), "en"))
        assertTrue(TrustedList.GERMAN_WEB in lists(listens("de"), "en"))
        assertTrue(TrustedList.GERMAN_WEB in lists(listens("default", device = "de"), "en"))
    }

    @Test
    fun `good looking foreign files don't hide the last ones in the viewer's language`() {
        val foreign = (1..12).map { stream("Film.2020.GERMAN.1080p.WEB-DL.DDP5.1.H.264-GRP$it", sizeBytes = (3 + it) * GB) }
        val small = stream("Film.2020.1080p.BluRay.x264-SmallGrp", sizeBytes = GB, cache = StreamDebridCacheState.CACHED)
        val list = StreamChoice.rank(foreign + small, rules(listens("en")), runtimeMs = 2 * 3_600_000L, originalLanguage = "en")
        assertEquals(small, list.shown.first().stream)
    }
}
