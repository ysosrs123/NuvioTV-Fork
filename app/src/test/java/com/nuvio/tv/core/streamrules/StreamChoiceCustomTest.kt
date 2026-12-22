package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.filmList
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.DebridStreamQuality
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Every existing viewer lands on CUSTOM: the engine must pick exactly what today's selector picks. */
class StreamChoiceCustomTest {

    private val installed = setOf("AIOStreams", "Torrentio", "Comet")

    private val lists: List<List<Stream>> = listOf(
        filmList(),
        filmList("Torrentio") + filmList("Comet"),
        listOf(
            stream("Film 1080p", addon = "Plex", server = true, sizeBytes = 8 * GB),
            stream("Film 2160p", addon = "Jellyfin", server = true, sizeBytes = 40 * GB)
        ) + filmList(),
        filmList().map { it.copy(debridCacheStatus = it.debridCacheStatus?.copy(state = StreamDebridCacheState.NOT_CACHED)) } + filmList("Comet"),
        listOf(
            stream("Show.S01E02.1080p.WEB-DL-GRP", bingeGroup = "aio|1080p|GRP"),
            stream("Show.S01E02.2160p.WEB-DL-GRP", bingeGroup = "aio|2160p|GRP"),
            stream("Show.S01E02.720p.WEB-DL-OTHER", addon = "Torrentio", bingeGroup = "tio|720p")
        ),
        listOf(stream("Film.2016.1080p.WEB-DL", addon = "Some Plugin")) + filmList("Comet"),
        emptyList()
    )

    private val preferences: List<DebridStreamPreferences?> = listOf(
        null,
        DebridStreamPreferences(),
        DebridStreamPreferences(excludedResolutions = listOf(DebridStreamResolution.P2160)),
        DebridStreamPreferences(excludedQualities = listOf(DebridStreamQuality.CAM, DebridStreamQuality.BLURAY_REMUX))
    )

    private val autoPlays: List<AutoPlayRules> = buildList {
        for (mode in StreamAutoPlayMode.entries) for (sort in StreamListSort.entries) {
            add(AutoPlayRules(mode = mode, regex = "1080p(?!.*(CAM|HDCAM))", installedAddonNames = installed, listSort = sort))
        }
        add(AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM, scope = StreamAutoPlaySource.INSTALLED_ADDONS_ONLY, installedAddonNames = installed))
        add(AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM, scope = StreamAutoPlaySource.ENABLED_PLUGINS_ONLY, installedAddonNames = installed))
        // Media-server allowed list: a server not ticked must not auto play.
        add(AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM, installedAddonNames = installed, selectedAddons = setOf("Comet", "Jellyfin")))
        add(AutoPlayRules(mode = StreamAutoPlayMode.QUALITY_RANK, installedAddonNames = installed, selectedAddons = setOf("AIOStreams")))
        add(AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM, installedAddonNames = installed, selectedPlugins = setOf("Other Plugin")))
    }

    private val binges = listOf<Pair<String?, Boolean>>(null to false, "" to false, "" to true, "  " to false, "aio|2160p|GRP" to false, "aio|2160p|GRP" to true, "missing" to true)

    @Test
    fun `custom rules pick exactly what the old selector picks`() {
        var checked = 0
        for (streams in lists) for (prefs in preferences) for (auto in autoPlays) for ((binge, only) in binges) {
            val expected = StreamAutoPlaySelector.selectAutoPlayStream(
                streams = streams, mode = auto.mode, regexPattern = auto.regex, source = auto.scope,
                installedAddonNames = auto.installedAddonNames, selectedAddons = auto.selectedAddons,
                selectedPlugins = auto.selectedPlugins, preferredBingeGroup = binge,
                preferBingeGroupInSelection = binge != null, bingeGroupOnly = only,
                debridStreamPreferences = prefs, listSort = auto.listSort
            )
            val rules = StreamRules.custom(auto, prefs)
            for (purpose in listOf(Purpose.AUTO_PLAY, Purpose.PREFETCH, Purpose.NEXT_EPISODE, Purpose.FALLBACK)) {
                val actual = StreamChoice.choose(streams, rules, purpose, PickContext(bingeGroup = binge, bingeGroupOnly = only))
                assertSame("mode=${auto.mode} sort=${auto.listSort} scope=${auto.scope} binge=$binge/$only purpose=$purpose", expected, actual)
                checked++
            }
        }
        assertEquals(true, checked > 1000)
    }

    @Test
    fun `the media server allowed list keeps an unticked server out of auto play`() {
        val plex = stream("Film 2160p", addon = "Plex", server = true)
        val streams = listOf(plex) + filmList("Comet")
        val rules = StreamRules.custom(
            AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM, installedAddonNames = installed, selectedAddons = setOf("Comet")),
            null
        )
        assertEquals("Comet", StreamChoice.choose(streams, rules, Purpose.AUTO_PLAY)?.addonName)
    }

    @Test
    fun `fallback skips what was already tried`() {
        val streams = filmList()
        val rules = StreamRules.custom(AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM, installedAddonNames = installed), null)
        val first = StreamChoice.choose(streams, rules, Purpose.FALLBACK)
        val second = StreamChoice.choose(streams, rules, Purpose.FALLBACK, PickContext(tried = setOf(first!!)))
        assertSame(streams[1], second)
    }

    @Test
    fun `custom list keeps today's sort and hides what the Quality rules exclude`() {
        val streams = filmList()
        val prefs = DebridStreamPreferences(excludedResolutions = listOf(DebridStreamResolution.P2160))
        val list = StreamChoice.rank(streams, StreamRules.custom(AutoPlayRules(listSort = StreamListSort.BEST_QUALITY_FIRST), prefs))
        assertEquals(true, list.shown.none { it.traits.resolution == 2160 })
        assertEquals(true, streams.filter { StreamReader.read(it).resolution == 2160 }.all { s -> list.hidden.any { it.stream === s } })
        assertEquals(Tier.BEST, list.shown.first().tier)
        val sourceOrder = StreamChoice.rank(streams, StreamRules.custom(AutoPlayRules(listSort = StreamListSort.SOURCE_ORDER), prefs))
        assertEquals(streams, sourceOrder.streams)
    }

    @Test
    fun `quickest to start also works for custom rules, ready and smaller first`() {
        val streams = filmList() + stream("Film.2016.1080p.WEB-DL.H.264-SLOW", sizeBytes = 1 * GB, cache = StreamDebridCacheState.NOT_CACHED)
        val list = StreamChoice.rank(streams, StreamRules.custom(AutoPlayRules(listSort = StreamListSort.BEST_QUALITY_FIRST), DebridStreamPreferences()), ListSort.QUICKEST)
        val readiness = list.shown.map { it.traits.readiness }
        assertEquals(readiness.sortedBy { if (it == Readiness.READY) 0 else 1 }, readiness)
        val readySizes = list.shown.filter { it.traits.readiness == Readiness.READY }.map { it.traits.sizeBytes ?: Long.MAX_VALUE }
        assertEquals(readySizes.sorted(), readySizes)
    }
}
