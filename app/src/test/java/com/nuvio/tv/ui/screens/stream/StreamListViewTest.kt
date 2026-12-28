package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.core.player.AutoPlaySelection
import com.nuvio.tv.core.player.StreamListOrder
import com.nuvio.tv.core.streamrules.AggregatorMode
import com.nuvio.tv.core.streamrules.AudioFormat
import com.nuvio.tv.core.streamrules.AutoPlayRules
import com.nuvio.tv.core.streamrules.CodecVerdict
import com.nuvio.tv.core.streamrules.DeviceFacts
import com.nuvio.tv.core.streamrules.HdrFormat
import com.nuvio.tv.core.streamrules.ListSort
import com.nuvio.tv.core.streamrules.StreamChoice
import com.nuvio.tv.core.streamrules.Reason
import com.nuvio.tv.core.streamrules.ReasonKind
import com.nuvio.tv.core.streamrules.StreamReader
import com.nuvio.tv.core.streamrules.StreamRules
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.filmList
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.core.streamrules.SourcePriority
import com.nuvio.tv.core.streamrules.SourceType
import com.nuvio.tv.core.streamrules.StylePresets
import com.nuvio.tv.core.streamrules.TitleNames
import com.nuvio.tv.core.streamrules.Tier
import com.nuvio.tv.core.streamrules.TitleKind
import com.nuvio.tv.core.streamrules.VideoCodec
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.DebridStreamQuality
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamListViewTest {
    private val key: (Stream) -> String = { it.url ?: it.name.orEmpty() }
    private val twoHours = 2L * 60 * 60 * 1000

    private fun custom(sort: StreamListSort, prefs: DebridStreamPreferences? = null) =
        StreamRules.custom(AutoPlayRules(listSort = sort), prefs)

    private fun cut(ranking: StreamRanking, chosen: List<Stream>, filters: Map<FilterKey, FilterState> = emptyMap()) =
        ranking.cut(chosen, filters, StreamRanking.effectiveSort(ranking.rules, ranking.sortOverride), ::groupStreamsByProvider)

    private fun rank(all: List<Stream>, rules: StreamRules, override: ListSort? = null) =
        StreamRanking.rank(all, rules, override, twoHours, ::groupStreamsByProvider, keyOf = key)

    private val tv = DeviceFacts(
        hdr = setOf(HdrFormat.DV_ONLY, HdrFormat.DV_HDR10, HdrFormat.HDR10, HdrFormat.HDR10_PLUS),
        passthrough = setOf(AudioFormat.TRUEHD, AudioFormat.ATMOS, AudioFormat.DTS_HD_MA, AudioFormat.DDP, AudioFormat.DTS),
        outputChannels = 8, speedMbps = 100.0, checkedAtMs = 1L
    )

    private val mixed: List<Stream> = filmList("Torrentio") + filmList("AIOStreams") + filmList("Comet").take(3)

    @Test
    fun `today's rules give today's order in every view and sort`() {
        val prefs = listOf(
            null,
            DebridStreamPreferences(excludedResolutions = listOf(DebridStreamResolution.P2160)),
            DebridStreamPreferences(excludedQualities = listOf(DebridStreamQuality.CAM))
        )
        for (p in prefs) for (sort in StreamListSort.entries) {
            val rules = custom(sort, p)
            val ranking = rank(mixed, rules)
            for (addon in listOf(null, "Torrentio", "AIOStreams", "Comet")) {
                val chosen = if (addon == null) mixed else mixed.filter { it.addonGroupName == addon }
                val expected = if (sort == StreamListSort.SOURCE_ORDER) groupStreamsByProvider(chosen)
                    else StreamListOrder.of(mixed, p, sort, key).apply(chosen)
                assertEquals("sort=$sort prefs=$p addon=$addon", expected, cut(ranking, chosen).streams)
            }
        }
    }

    @Test
    fun `a view made only of hidden streams shows them all, as before`() {
        val prefs = DebridStreamPreferences(excludedResolutions = listOf(DebridStreamResolution.P2160))
        val all = filmList("A") + filmList("B").take(2)
        val rules = custom(StreamListSort.BEST_QUALITY_FIRST, prefs)
        val chosen = all.filter { it.addonName == "B" }
        assertEquals(StreamListOrder.of(all, prefs, StreamListSort.BEST_QUALITY_FIRST, key).apply(chosen), cut(rank(all, rules), chosen).streams)
    }

    @Test
    fun `links that arrive after the ranking go last until it catches up`() {
        val rules = custom(StreamListSort.BEST_QUALITY_FIRST)
        val ranking = rank(filmList(), rules)
        val late = stream("Film.2016.2160p.BluRay.REMUX.HEVC-NEW", sizeBytes = 60 * GB)
        val result = cut(ranking, filmList().let { ranking.ranked.streams } + late)
        assertEquals(late, result.streams.last())
        assertFalse(ranking.covers(ranking.ranked.streams + late))
    }

    @Test
    fun `rows carry tiers, Play best picks the top playable and counts follow the filter`() {
        val rules = StreamRules(style = ViewingStyle.HOME_CINEMA, choices = StylePresets.defaultChoices(ViewingStyle.HOME_CINEMA),
            autoPlay = AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM), device = tv)
        val films = filmList()
        val ranking = rank(films, rules)
        val result = cut(ranking, films)
        assertEquals(Tier.BEST, result.view.rows.first().tier)
        assertNotNull(result.view.playBest)
        assertEquals(result.streams.first(), result.view.playBest!!.stream)
        val filtered = cut(ranking, films, mapOf(FilterKey.REMUX to FilterState.ONLY))
        assertTrue(filtered.streams.isNotEmpty())
        assertTrue(filtered.streams.size < result.streams.size)
        assertEquals(result.view.total, filtered.view.total)
        assertTrue(filtered.streams.all { StreamReader.read(it).source == com.nuvio.tv.core.streamrules.SourceType.REMUX })
        assertEquals(filtered.streams.first(), filtered.view.playBest!!.stream)
    }

    @Test
    fun `Play best goes round a busy host with a copy from the add-on in view only`() {
        val rules = StreamRules(style = ViewingStyle.STREAMING_4K, choices = StylePresets.defaultChoices(ViewingStyle.STREAMING_4K), device = tv)
        val name = "Film.2160p.WEB-DL.DV.HDR10.DDP5.1.H.265-FLUX"
        val row = stream(name, addon = "Comet", sizeBytes = 21 * GB, url = "https://busy.example/a.mkv")
        val copy = stream(name, addon = "AIOStreams", sizeBytes = 21 * GB, url = "https://free.example/a.mkv")
        val all = listOf(row, copy)
        val ranking = rank(all, rules)
        assertEquals(row, cut(ranking, all).view.playBest!!.stream)
        val hosts = com.nuvio.tv.core.player.BusyHosts.app
        try {
            hosts.onAnswer("busy.example", 429, null)
            hosts.onSourceLeft()
            assertEquals(copy, cut(ranking, all).view.playBest!!.stream)
            assertEquals(row, cut(ranking, listOf(row)).view.playBest!!.stream)
        } finally {
            hosts.onAnswer("busy.example", 200, null)
        }
    }

    @Test
    fun `hidden for this TV is folded apart and its filter row says so`() {
        val noDv = tv.copy(hdr = setOf(HdrFormat.HDR10), codecs = mapOf(VideoCodec.AV1 to CodecVerdict.FAILS))
        val rules = StreamRules(style = ViewingStyle.RECOMMENDED, choices = StylePresets.defaultChoices(ViewingStyle.RECOMMENDED), device = noDv)
        val films = filmList()
        val view = cut(rank(films, rules), films).view
        assertTrue(view.hiddenForTv.isNotEmpty())
        val av1 = view.filterRows.first { it.key == FilterKey.AV1 }
        assertTrue(av1.hiddenForTv)
        assertTrue(view.filterRows.none { it.count == 0 })
        assertTrue(view.filterRows.none { it.key == FilterKey.VP9 })
    }

    @Test
    fun `a stream stays while any of its audio tracks is allowed`() {
        val remux = stream("Film.2160p.BluRay.REMUX.HEVC.DTS-HD.MA.7.1.DD.5.1-GRP")
        val traits = StreamReader.read(remux)
        assertTrue(AudioFormat.DTS_HD_MA in traits.audio)
        assertTrue(StreamFilters.keeps(traits, mapOf(FilterKey.DTS_HD_MA to FilterState.HIDE)))
        assertFalse(StreamFilters.keeps(traits, mapOf(FilterKey.DTS_HD_MA to FilterState.HIDE, FilterKey.DOLBY_DIGITAL to FilterState.HIDE)))
        val atmos = StreamReader.read(stream("Film.2160p.WEB-DL.DDP5.1.Atmos.H.265-FLUX"))
        assertFalse(StreamFilters.keeps(atmos, mapOf(FilterKey.ATMOS to FilterState.HIDE)))
        assertTrue(StreamFilters.keeps(atmos, mapOf(FilterKey.ATMOS to FilterState.ONLY)))
        assertFalse(StreamFilters.keeps(traits, mapOf(FilterKey.ATMOS to FilterState.ONLY)))
    }

    @Test
    fun `only and hide combine inside and across groups`() {
        val dv = StreamReader.read(stream("Film.2160p.WEB-DL.DV.HDR10.DDP5.1.H.265-FLUX"))
        val sdr = StreamReader.read(stream("Film.1080p.WEB-DL.AAC2.0.x264-GRP"))
        val picture = mapOf(FilterKey.DV_HDR10 to FilterState.ONLY, FilterKey.SDR to FilterState.ONLY)
        assertTrue(StreamFilters.keeps(dv, picture))
        assertTrue(StreamFilters.keeps(sdr, picture))
        val noH264 = picture + (FilterKey.H264 to FilterState.HIDE)
        assertTrue(StreamFilters.keeps(dv, noH264))
        assertFalse(StreamFilters.keeps(sdr, noH264))
        assertEquals(FilterState.ONLY, FilterState.SHOW.next())
        assertEquals(FilterState.SHOW, FilterState.HIDE.next())
    }

    @Test
    fun `a sort for this visit changes the order, not the saved one`() {
        val rules = custom(StreamListSort.BEST_QUALITY_FIRST)
        val bySource = cut(rank(mixed, rules, ListSort.SOURCE_ORDER), mixed)
        assertEquals(groupStreamsByProvider(mixed), bySource.streams)
        assertTrue(bySource.view.addonOrder)
        assertTrue(bySource.view.sortChanged)
        assertEquals(ListSort.QUICKEST, StreamRanking.effectiveSort(rules, ListSort.QUICKEST))
        val quickest = cut(rank(mixed, rules, ListSort.QUICKEST), mixed).streams
        val keyOfQuick = { s: Stream -> StreamReader.read(s).let { (if (it.readiness == com.nuvio.tv.core.streamrules.Readiness.READY) 0L else 1L) to (it.sizeBytes ?: Long.MAX_VALUE) } }
        assertTrue(quickest.zipWithNext().all { (a, b) -> compareValuesBy(keyOfQuick(a), keyOfQuick(b), { it.first }, { it.second }) <= 0 })
    }

    @Test
    fun `ranking and cutting 500 streams stays quick`() {
        val big = (0 until 63).flatMap { i -> filmList("Addon ${i % 7}").map { it.copy(url = "https://example.com/big/$i/${it.url}") } }.take(500)
        assertEquals(500, big.size)
        val styled = StreamRules(style = ViewingStyle.RECOMMENDED, choices = StylePresets.defaultChoices(ViewingStyle.RECOMMENDED),
            device = DeviceFacts(hdr = setOf(HdrFormat.DV_HDR10, HdrFormat.HDR10), speedMbps = 100.0, checkedAtMs = 1L))
        val cases = listOf("custom" to custom(StreamListSort.BEST_QUALITY_FIRST), "styled" to styled)
        for ((name, rules) in cases) {
            repeat(3) { cut(rank(big, rules), big) }
            StreamReader.clearCache()
            val coldStart = System.nanoTime()
            val coldRanking = rank(big, rules)
            val coldMs = (System.nanoTime() - coldStart) / 1_000_000
            val warmStart = System.nanoTime()
            val ranking = rank(big, rules)
            val rankMs = (System.nanoTime() - warmStart) / 1_000_000
            val cutStart = System.nanoTime()
            repeat(10) { cut(ranking, big, mapOf(FilterKey.HDR10 to FilterState.ONLY)) }
            val cutMs = (System.nanoTime() - cutStart) / 10_000_000
            println("STREAM_LIST_TIMING $name 500 streams: first rank ${coldMs} ms, rank ${rankMs} ms, cut ${cutMs} ms")
            assertTrue(coldRanking.ranked.shown.isNotEmpty())
            assertTrue("$name rank took $rankMs ms", rankMs < 400)
            assertTrue("$name cut took $cutMs ms", cutMs < 60)
        }
    }

    @Test
    fun `headings go above the first row and where the group changes, and only hidden groups in add-on order`() {
        fun row(t: Tier) = StreamRowInfo(t, emptyList())
        val styled = StreamListView(rows = listOf(row(Tier.BEST), row(Tier.GOOD), row(Tier.GOOD), row(Tier.OTHER), row(Tier.HIDDEN_FOR_TV)))
        assertEquals(listOf(Tier.BEST, Tier.GOOD, null, Tier.OTHER, Tier.HIDDEN_FOR_TV), styled.rows.indices.map { headingAt(styled, it) })
        val addonOrder = styled.copy(addonOrder = true)
        assertEquals(listOf(Tier.BEST, null, null, null, Tier.HIDDEN_FOR_TV), addonOrder.rows.indices.map { headingAt(addonOrder, it) })
        assertEquals(null, headingAt(styled.copy(ranked = false), 0))
    }

    @Test
    fun `the plain list keeps every link in the same order and drops Play best, headings and reasons`() {
        val rules = StreamRules(style = ViewingStyle.HOME_CINEMA, choices = StylePresets.defaultChoices(ViewingStyle.HOME_CINEMA), device = tv)
        val sort = ListSort.BEST_MATCH
        fun shown(rules: StreamRules, expanded: Set<Tier>) =
            rank(mixed, rules).cut(mixed, emptyMap(), sort, ::groupStreamsByProvider, expanded, capPairs = true, grouped = true)
        val full = shown(rules, Tier.entries.toSet())
        val plain = shown(rules.copy(plainList = true), emptySet())
        assertTrue(full.view.rows.any { it.tier == Tier.BEST && it.reasons.isNotEmpty() })
        assertEquals(full.streams, plain.streams)
        assertTrue(plain.view.plain)
        assertTrue(plain.view.more.isEmpty())
        assertEquals(null, plain.view.playBest)
        assertTrue(plain.view.rows.none { it.tier == Tier.BEST && it.reasons.isNotEmpty() })
        assertEquals(full.view.rows.map { it.alsoOn }, plain.view.rows.map { it.alsoOn })
        assertEquals(full.view.hiddenForTv, plain.view.hiddenForTv)
        assertEquals(full.view.hiddenByStyle, plain.view.hiddenByStyle)
        assertTrue(plain.view.rows.indices.all { headingAt(plain.view, it) == null })
    }

    @Test
    fun `with the speed switch off the top row keeps its warning, also in the plain list`() {
        val rules = StreamRules(style = ViewingStyle.HOME_CINEMA, choices = StylePresets.defaultChoices(ViewingStyle.HOME_CINEMA),
            device = tv.copy(speedMbps = 5.0), stayWithinSpeed = false)
        for (plain in listOf(false, true)) {
            val view = cut(rank(mixed, rules.copy(plainList = plain)), mixed).view
            val top = view.rows.first()
            assertEquals(Tier.BEST, top.tier)
            assertTrue(top.warnsOfSpeed)
            if (plain) assertEquals(listOf(ReasonKind.MAY_BUFFER), top.reasons.map { it.kind })
            else assertEquals(ReasonKind.MAY_BUFFER, view.playBest!!.reasons.first().kind)
        }
        assertTrue(cut(rank(mixed, rules.copy(stayWithinSpeed = true)), mixed).view.playBest!!.reasons.none { it.kind == ReasonKind.MAY_BUFFER })
    }

    @Test
    fun `Play best says nothing about speed for an add-on's own pick`() {
        val (films, base) = withAddon(AggregatorMode.ADDON_DECIDES)
        val rules = base.copy(device = tv.copy(speedMbps = 5.0), stayWithinSpeed = false)
        val own = films.filter { it.addonName == "AIOStreams" }
        val best = cut(rank(films, rules), own).view.playBest!!
        assertEquals("AIOStreams", best.addonFirstPick)
        assertTrue(best.reasons.none { it.kind == ReasonKind.MAY_BUFFER })
    }

    @Test
    fun `the plain list still puts a heading above hidden streams`() {
        val rows = listOf(Tier.BEST, Tier.GOOD, Tier.HIDDEN_BY_STYLE, Tier.HIDDEN_FOR_TV, Tier.HIDDEN_FOR_TV).map { StreamRowInfo(it, emptyList()) }
        val view = StreamListView(rows = rows, plain = true)
        assertEquals(listOf(null, null, Tier.HIDDEN_BY_STYLE, Tier.HIDDEN_FOR_TV, null), rows.indices.map { headingAt(view, it) })
    }

    @Test
    fun `the viewer's own rules get no Play best, and the switch reaches them`() {
        val rules = custom(StreamListSort.BEST_QUALITY_FIRST)
        assertEquals(null, cut(rank(mixed, rules), mixed).view.playBest)
        val compiled = AutoPlaySelection.rulesFor(AutoPlayRules(), null, rules.copy(plainList = true))
        assertTrue(compiled.isCustom && compiled.plainList)
        assertFalse(AutoPlaySelection.rulesFor(AutoPlayRules(), null, rules).plainList)
        assertFalse(AutoPlaySelection.rulesFor(AutoPlayRules(), null, null).plainList)
    }

    @Test
    fun `a file of another title carries its reason to its row, under the viewer's own rules too`() {
        val names = TitleNames(setOf("Super Why!"), originalKnown = true, othersKnown = false)
        val wrong = stream("[TB] AIOS 1080p", addon = "AIOS", filename = "Key and Peele S01E01 Bitch BluRay 1080p AVC TrueHD 5 1 REMUX-FraMeSToR.mkv", sizeBytes = 5 * GB)
        val right = stream("[TB] Eagle 1080p", addon = "Eagle", filename = "Super WHY! (2007) - S01E01 - The Three Little Pigs.mkv", sizeBytes = GB)
        val style = ViewingStyle.HOME_CINEMA
        for (rules in listOf(custom(StreamListSort.SOURCE_ORDER), StreamRules(style = style, choices = StylePresets.defaultChoices(style)))) {
            val shown = cut(rank(listOf(wrong, right), rules.copy(titles = names)), listOf(wrong, right))
            val rows = shown.streams.zip(shown.view.rows).toMap()
            assertEquals(rules.style.name, listOf(Reason(ReasonKind.ANOTHER_TITLE, "Key and Peele")), rows.getValue(wrong).ownReasons)
            assertEquals(rules.style.name, emptyList<Reason>(), rows.getValue(right).ownReasons)
        }
    }

    @Test
    fun `a source counts as answered once it is no longer searching`() {
        val addon = com.nuvio.tv.core.streamrules.SourceKey(com.nuvio.tv.core.streamrules.SourceKind.ADDON, "Torrentio")
        val plugin = com.nuvio.tv.core.streamrules.SourceKey(com.nuvio.tv.core.streamrules.SourceKind.PLUGIN, "Some plugin")
        val server = com.nuvio.tv.core.streamrules.SourceKey(com.nuvio.tv.core.streamrules.SourceKind.MEDIA_SERVER, "conn1")
        assertFalse(answeredBy(addon, false, null))
        assertFalse(answeredBy(addon, false, setOf("Torrentio")))
        assertTrue(answeredBy(addon, false, setOf("Comet")))
        assertTrue(answeredBy(addon, false, emptySet()))
        assertTrue(answeredBy(addon, true, setOf("Torrentio")))
        assertFalse(answeredBy(plugin, true, emptySet()))
        assertFalse(answeredBy(server, false, emptySet()))
        assertTrue(answeredBy(server, true, null))
        val usenet = com.nuvio.tv.core.streamrules.SourceKey(com.nuvio.tv.core.streamrules.SourceKind.USENET, "Usenet")
        assertFalse(answeredBy(usenet, true, emptySet(), usenetOwed = true))
        assertTrue(answeredBy(usenet, true, emptySet(), usenetOwed = false))
        assertTrue(answeredBy(addon, true, emptySet(), usenetOwed = true))
    }

    @Test
    fun `genres from the stream screen's string feed the anime check`() {
        assertEquals(listOf("Action", "Anime", "Fantasy"), genresOf("Action, Anime ,Fantasy"))
        assertTrue(TitleKind.isAnime("series", genresOf("Action, Anime"), "tt1"))
        assertFalse(TitleKind.isAnime("series", genresOf("Animation, Comedy"), "tt1"))
        assertTrue(genresOf(null).isEmpty())
    }

    private fun withAddon(mode: AggregatorMode): Pair<List<Stream>, StreamRules> {
        val films = filmList("Torrentio") + filmList("AIOStreams").reversed()
        return films to StreamRules(style = ViewingStyle.HOME_CINEMA, choices = StylePresets.defaultChoices(ViewingStyle.HOME_CINEMA),
            aggregators = mapOf("AIOStreams" to mode), device = tv.copy(speedMbps = 60.0))
    }

    private fun onScreen(ranking: StreamRanking, chosen: List<Stream>) =
        ranking.cut(chosen, emptyMap(), ListSort.BEST_MATCH, ::groupStreamsByProvider, capPairs = true, grouped = true)

    private fun titles(view: StreamListView) = view.rows.indices.mapNotNull { i -> headingAt(view, i)?.let { view.rows[i].section ?: it } }

    @Test
    fun `an add-on that decides gets its own heading in its own order, the others keep their groups below`() {
        val (films, rules) = withAddon(AggregatorMode.ADDON_DECIDES)
        val ranking = rank(films, rules)
        val plain = cut(ranking, films).streams
        val all = onScreen(ranking, films)
        val mine = all.streams.take(all.view.rows.count { it.section != null })
        assertTrue(mine.isNotEmpty())
        assertEquals(plain.filter { it.addonName == "AIOStreams" }, mine)
        assertTrue(all.streams.drop(mine.size).none { it.addonName == "AIOStreams" })
        val headings = titles(all.view)
        assertEquals("AIOStreams", headings.first())
        assertTrue(headings.size > 1)
        assertEquals(headings.distinct(), headings)
        assertEquals(listOf("AIOStreams", null), all.view.parts.map { it.section })
        assertEquals(all.view.total, all.view.parts.sumOf { it.total })
        assertEquals(cut(ranking, films).view.playBest, all.view.playBest)
    }

    @Test
    fun `an add-on that decides, shown alone, runs under one heading`() {
        val (films, rules) = withAddon(AggregatorMode.ADDON_DECIDES)
        val ranking = rank(films, rules)
        val own = films.filter { it.addonName == "AIOStreams" }
        val alone = onScreen(ranking, own)
        assertTrue(alone.view.ownOrder)
        assertEquals(cut(ranking, own).streams, alone.streams)
        assertEquals(1, titles(alone.view).size)
        assertTrue(alone.view.parts.isEmpty() && alone.view.more.isEmpty())
        assertFalse(onScreen(ranking, films - own.toSet()).view.ownOrder)
    }

    @Test
    fun `two add-ons that decide follow Source priority, else add-on order`() {
        val films = listOf("A", "B", "C").flatMap { addon ->
            (1..3).map { stream("Film.2016.$addon$it.1080p.WEB-DL.DDP5.1.H.264-$addon$it", addon, sizeBytes = (it + addon[0].code) * GB / 10) }
        }
        val rules = StreamRules(style = ViewingStyle.RECOMMENDED, choices = StylePresets.defaultChoices(ViewingStyle.RECOMMENDED),
            aggregators = mapOf("A" to AggregatorMode.ADDON_DECIDES, "B" to AggregatorMode.ADDON_DECIDES), device = tv)
        assertEquals(listOf("A", "B"), titles(onScreen(rank(films, rules), films).view).take(2))
        val originOfB = StreamReader.read(films.first { it.addonName == "B" }).origin
        val bFirst = rules.copy(sourcePriority = SourcePriority(listOf(originOfB)))
        val view = onScreen(rank(films, bFirst), films).view
        assertEquals(listOf("B", "A"), titles(view).take(2))
        assertEquals(titles(view).distinct(), titles(view))
    }

    @Test
    fun `the cut only holds back links in the groups, never under an add-on's own heading`() {
        val films = listOf("Own", "Other").flatMap { addon ->
            (1..6).map { stream("Film.2016.1080p.WEB-DL.DDP5.1.H.264-$addon$it", addon, sizeBytes = (it + addon.length) * GB / 2) }
        }
        val rules = StreamRules(style = ViewingStyle.RECOMMENDED, choices = StylePresets.defaultChoices(ViewingStyle.RECOMMENDED),
            aggregators = mapOf("Own" to AggregatorMode.ADDON_DECIDES), device = tv)
        val shown = onScreen(rank(films, rules), films)
        assertEquals(6, shown.view.rows.count { it.section == "Own" })
        val held = shown.view.more.values.sumOf { it.count }
        assertEquals(6, shown.view.rows.count { it.section == null } + held)
    }

    @Test
    fun `chips count past the buttons between Refresh and All`() {
        assertEquals(listOf(0, 3, 4), listOf(0, 1, 2).map { com.nuvio.tv.ui.screens.player.chipRowItem(it, 2) })
        assertEquals(listOf(0, 1, 2), listOf(0, 1, 2).map { com.nuvio.tv.ui.screens.player.chipRowItem(it, 0) })
    }

    @Test
    fun `a blended add-on sits inside the groups and each heading shows once`() {
        val (films, rules) = withAddon(AggregatorMode.BLEND)
        val view = onScreen(rank(films, rules), films).view
        val headings = view.rows.indices.mapNotNull { headingAt(view, it) }
        assertTrue(headings.size > 1)
        assertEquals(headings.distinct(), headings)
    }

    @Test
    fun `any order but Best match runs under one heading and holds nothing back`() {
        val rules = StreamRules(style = ViewingStyle.HOME_CINEMA, choices = StylePresets.defaultChoices(ViewingStyle.HOME_CINEMA), device = tv)
        for (sort in listOf(ListSort.RESOLUTION_THEN_SIZE, ListSort.QUICKEST)) {
            val plain = rank(mixed, rules, sort).cut(mixed, emptyMap(), sort, ::groupStreamsByProvider)
            val shown = rank(mixed, rules, sort).cut(mixed, emptyMap(), sort, ::groupStreamsByProvider, capPairs = true, grouped = true)
            assertEquals(plain.streams, shown.streams)
            assertTrue(shown.view.more.isEmpty())
            assertEquals(1, shown.view.rows.indices.count { headingAt(shown.view, it) != null })
        }
    }

    @Test
    fun `three links of each resolution and release kind per heading, the rest behind Show more`() {
        val remux4k = (1..5).map { stream("Film.2160p.BluRay.REMUX.HEVC-G$it") }
        val web1080 = (1..4).map { stream("Film.1080p.WEB-DL.H.264-W$it") }
        val other = stream("Film.1080p.WEB-DL.H.264-OTHER")
        val items = (remux4k + web1080).map { it to StreamRowInfo(Tier.BEST, emptyList(), traits = StreamReader.read(it)) } +
            (other to StreamRowInfo(Tier.OTHER, emptyList(), traits = StreamReader.read(other)))
        val (kept, more) = StreamCap.apply(items, emptySet()) { it }
        assertEquals(remux4k.take(3) + web1080.take(3) + other, kept.map { it.first })
        val best = more.getValue(Tier.BEST)
        assertEquals(3, best.count)
        assertEquals(remux4k[3], best.first)
        assertEquals(listOf(StreamPair(2160, SourceType.REMUX), StreamPair(1080, SourceType.WEB_DL)), best.pairs)
        assertFalse(Tier.OTHER in more)

        val (all, none) = StreamCap.apply(items, setOf(Tier.BEST)) { it }
        assertEquals(items.map { it.first }, all.map { it.first })
        assertTrue(none.isEmpty())

        // The focus goes to the first link that was held back, above where the row was.
        assertEquals(-1, openedLinkIndex(kept.map { it.first }, best.first))
        assertEquals(3, openedLinkIndex(all.map { it.first }, best.first))
        val badged = all.map { it.first.copy(badges = listOf(StreamBadge("4K"))) }
        assertEquals(3, openedLinkIndex(badged, best.first))
    }

    @Test
    fun `links SeaDex lists as best are never held back and leave the three places to others`() {
        val plain = (1..5).map { stream("Show.S01E01.1080p.BluRay.x265-P$it") }
        val listed = listOf(stream("Show.S01E01.1080p.BluRay.x265-First"), stream("Show.S01E01.1080p.BluRay.x265-Last"))
        fun row(link: Stream, reasons: List<Reason>) = link to StreamRowInfo(Tier.OTHER, reasons, traits = StreamReader.read(link))
        val seaDex = listOf(Reason(ReasonKind.SEADEX_BEST, "GROUP"))
        val items = listOf(row(listed[0], seaDex)) + plain.map { row(it, emptyList()) } + row(listed[1], seaDex)
        val (kept, more) = StreamCap.apply(items, emptySet()) { it }
        assertEquals(listOf(listed[0]) + plain.take(3) + listed[1], kept.map { it.first })
        assertEquals(2, more.getValue(Tier.OTHER).count)
        assertEquals(plain[3], more.getValue(Tier.OTHER).first)
    }

    @Test
    fun `links not ranked yet are never held back`() {
        val late = (1..6).map { stream("Film.2160p.BluRay.REMUX.HEVC-L$it") }
        val (kept, more) = StreamCap.apply(late.map { it to StreamRowInfo(Tier.OTHER, emptyList()) }, emptySet()) { it }
        assertEquals(late, kept.map { it.first })
        assertTrue(more.isEmpty())
    }

    @Test
    fun `a pack of a season still airing is left out of the list as it is for the early pick`() {
        fun ep(season: Int, episode: Int, released: String) = com.nuvio.tv.domain.model.Video(
            id = "tt1:$season:$episode", title = "E$episode", released = released, thumbnail = null,
            season = season, episode = episode, overview = null
        )
        val episodes = listOf(ep(1, 1, "2025-01-01T00:00:00.000Z"), ep(2, 1, "2026-12-10T00:00:00.000Z"), ep(2, 2, "2026-12-27T00:00:00.000Z"))
        val now = java.time.Instant.parse("2026-12-20T00:00:00Z")
        val airing = TitleKind.airingSeason(2, episodes, now)
        assertEquals(2, airing)
        val pack = stream("Show.S02.2160p.WEB-DL.DV.HDR10.DDP5.1.H.265-NTb", sizeBytes = 20 * GB)
        val episode = stream("Show.S02E01.1080p.WEB-DL.DDP5.1.H.264-FLUX", sizeBytes = 3 * GB)
        val streams = listOf(pack, episode)
        val inputs = AutoPlaySelection.Inputs(
            mode = StreamAutoPlayMode.FIRST_STREAM, regexPattern = "", source = StreamAutoPlaySource.ALL_SOURCES,
            installedAddonNames = setOf("AIOStreams"), selectedAddons = emptySet(), selectedPlugins = emptySet(),
            preferredBingeGroup = null, listSort = StreamListSort.SOURCE_ORDER
        )
        val style = StreamRules(style = ViewingStyle.RECOMMENDED, choices = StylePresets.defaultChoices(ViewingStyle.RECOMMENDED), device = tv)
        val rules = AutoPlaySelection.rulesFor(inputs, null, style)
        fun list(season: Int?) = cut(StreamRanking.rank(streams, rules, null, null, ::groupStreamsByProvider, airingSeason = season, keyOf = key), streams)
        fun earlyPick(season: Int?) = AutoPlaySelection.select(streams, inputs, null, runtimeMs = null, rules = style, airingSeason = season)

        val whileAiring = list(airing)
        assertEquals(listOf(episode), whileAiring.streams)
        assertEquals(listOf(pack), whileAiring.view.hiddenByStyle)
        assertEquals(earlyPick(airing), whileAiring.view.playBest?.stream)
        val finished = list(null)
        assertTrue(pack in finished.streams)
        assertEquals(earlyPick(null), finished.view.playBest?.stream)
    }
}
