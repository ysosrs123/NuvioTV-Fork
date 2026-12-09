package com.nuvio.tv.core.player

import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamListOrderTest {
    private val server1080 = stream("Jellyfin", "Movie.2023.1080p.WEB-DL.DDP5.1-FLUX.mkv")
    private val tortoise720 = stream("Tortoise", "Movie.2023.720p.WEB-DL.DDP5.1-FLUX.mkv")
    private val tortoiseRemux = stream("Tortoise", "Movie.2023.2160p.UHD.BluRay.REMUX.TrueHD.7.1-FraMeSToR.mkv")
    private val tortoiseYify = stream("Tortoise", "Movie.2023.2160p.BluRay.x265-YIFY.mkv")
    private val aioWeb4k = stream("AIOStreams", "Movie.2023.2160p.WEB-DL.DDP5.1-FLUX.mkv")
    private val sourceOrder = listOf(server1080, tortoise720, tortoiseRemux, tortoiseYify, aioWeb4k)

    private fun order(streams: List<Stream> = sourceOrder) = StreamListOrder.of(streams, null) { it.key() }

    @Test fun allIsOneRankedListWithMediaServersRankedWithTheRest() {
        assertEquals(listOf(tortoiseRemux, aioWeb4k, server1080, tortoise720), order().apply(sourceOrder))
    }

    @Test fun linksTheQualityRulesExcludeAreHidden() {
        assertFalse(tortoiseYify in order().apply(sourceOrder))
    }

    @Test fun eachSourceIsRankedOnItsOwn() {
        val tortoise = sourceOrder.filter { it.addonName == "Tortoise" }
        assertEquals(listOf(tortoiseRemux, tortoise720), order().apply(tortoise))
        assertEquals(listOf(server1080), order().apply(sourceOrder.filter { it.addonName == "Jellyfin" }))
    }

    @Test fun theOrderIsTheOneBestQualityAutoPlayUses() {
        assertEquals(StreamQualityRank.rank(sourceOrder), order().apply(sourceOrder))
    }

    @Test fun aViewWithOnlyExcludedLinksStillShowsThem() {
        val yifyOnly = listOf(tortoiseYify)
        assertEquals(yifyOnly, order().apply(yifyOnly))
    }

    @Test fun linksThatArriveLaterGoLastUntilRankedAgain() {
        val ranked = order(sourceOrder.take(3))
        val withLate = sourceOrder
        assertFalse(ranked.covers(withLate))
        val shown = ranked.apply(withLate)
        assertEquals(listOf(tortoiseRemux, server1080, tortoise720), shown.take(3))
        assertEquals(setOf(tortoiseYify, aioWeb4k), shown.drop(3).toSet())
        assertTrue(order().covers(withLate))
    }

    private val remux4k = sized("Tortoise", "Movie.2023.2160p.UHD.BluRay.REMUX.TrueHD.7.1-FraMeSToR.mkv", GB * 20)
    private val web4kBig = sized("AIOStreams", "Movie.2023.2160p.WEB-DL.DDP5.1-FLUX.mkv", GB * 40)
    private val web4kSmall = sized("AIOStreams", "Movie.2023.2160p.WEB-DL.DDP5.1.HDR-FLUX.mkv", GB * 8)
    private val web4kNoSize = sized("AIOStreams", "Movie.2023.2160p.WEB-DL.Atmos-FLUX.mkv", null)
    private val web1080Huge = sized("Tortoise", "Movie.2023.1080p.WEB-DL.DDP5.1-FLUX.mkv", GB * 90)
    private val web1080NoSize = sized("Jellyfin", "Movie.2023.1080p.WEB-DL.DDP5.1-NTb.mkv", null)
    private val web720 = sized("Tortoise", "Movie.2023.720p.WEB-DL.DDP5.1-FLUX.mkv", GB * 99)

    private fun bySize(streams: List<Stream>) =
        StreamListOrder.of(streams, null, StreamListSort.RESOLUTION_THEN_SIZE) { it.key() }.apply(streams)

    @Test fun resolutionThenSizeRanksResolutionBeforeSize() {
        val list = listOf(web720, web1080Huge, web4kSmall)
        assertEquals(listOf(web4kSmall, web1080Huge, web720), bySize(list))
    }

    @Test fun resolutionThenSizeRanksLargerFirstWithinOneResolution() {
        val list = listOf(web4kSmall, remux4k, web4kBig)
        assertEquals(listOf(web4kBig, remux4k, web4kSmall), bySize(list))
    }

    @Test fun resolutionThenSizePutsUnknownSizeAfterSizedOnesOfTheSameResolutionOnly() {
        val list = listOf(web4kNoSize, web1080Huge, web4kSmall, web1080NoSize)
        assertEquals(listOf(web4kSmall, web4kNoSize, web1080Huge, web1080NoSize), bySize(list))
    }

    @Test fun resolutionThenSizeKeepsAddonOrderOnTies() {
        val a = sized("A", "Movie.2023.2160p.WEB-DL.DDP5.1-FLUX.mkv", GB * 10)
        val b = sized("B", "Movie.2023.2160p.WEB-DL.DDP5.1-FLUX.mkv", GB * 10)
        val c = sized("C", "Movie.2023.2160p.WEB-DL.Atmos-FLUX.mkv", null)
        val d = sized("D", "Movie.2023.2160p.WEB-DL.Atmos-FLUX.mkv", null)
        assertEquals(listOf(a, b, c, d), bySize(listOf(a, b, c, d)))
        assertEquals(listOf(b, a, d, c), bySize(listOf(b, a, d, c)))
    }

    @Test fun resolutionThenSizeStillHidesLinksTheQualityRulesExclude() {
        val yify = sized("Tortoise", "Movie.2023.2160p.BluRay.x265-YIFY.mkv", GB * 99)
        assertEquals(listOf(web4kBig), bySize(listOf(yify, web4kBig)))
        assertEquals(listOf(yify), bySize(listOf(yify)))
    }

    @Test fun resolutionThenSizeRanksEachSourceOnItsOwn() {
        val list = listOf(web4kSmall, web1080Huge, web4kBig, remux4k)
        val order = StreamListOrder.of(list, null, StreamListSort.RESOLUTION_THEN_SIZE) { it.key() }
        assertEquals(listOf(remux4k, web1080Huge), order.apply(list.filter { it.addonName == "Tortoise" }))
    }

    @Test fun bestQualityFirstStillRanksQualityBeforeSize() {
        val list = listOf(web4kBig, remux4k)
        val order = StreamListOrder.of(list, null, StreamListSort.BEST_QUALITY_FIRST) { it.key() }
        assertEquals(listOf(remux4k, web4kBig), order.apply(list))
        assertEquals(listOf(web4kBig, remux4k), bySize(list))
    }

    @Test fun omittingTheSortKeepsBestQualityFirst() {
        val list = listOf(web4kBig, remux4k)
        assertEquals(listOf(remux4k, web4kBig), order(list).apply(list))
    }

    @Test fun firstShownMatchesTheTopOfTheRankedListForBestQualityFirst() {
        val list = listOf(web4kSmall, web720, remux4k, web4kBig)
        assertEquals(
            order(list).apply(list).first(),
            StreamListOrder.firstShown(list, null, StreamListSort.BEST_QUALITY_FIRST)
        )
    }

    @Test fun firstShownMatchesTheTopOfTheRankedListForResolutionThenSize() {
        val list = listOf(web4kSmall, web720, remux4k, web4kBig)
        assertEquals(
            bySize(list).first(),
            StreamListOrder.firstShown(list, null, StreamListSort.RESOLUTION_THEN_SIZE)
        )
    }

    @Test fun firstShownKeepsTheInputHeadForSourceOrder() {
        val list = listOf(web720, remux4k, web4kBig)
        assertEquals(web720, StreamListOrder.firstShown(list, null, StreamListSort.SOURCE_ORDER))
        val excludedFirst = listOf(tortoiseYify, aioWeb4k)
        assertEquals(
            tortoiseYify,
            StreamListOrder.firstShown(excludedFirst, null, StreamListSort.SOURCE_ORDER)
        )
    }

    @Test fun firstShownFallsBackToTheBestRankedWhenEveryLinkIsExcluded() {
        val yifyWeb = stream("Tortoise", "Movie.2023.2160p.WEB-DL.DDP5.1-YIFY.mkv")
        val yifyRemux = stream("Tortoise", "Movie.2023.2160p.UHD.BluRay.REMUX.TrueHD.7.1-YIFY.mkv")
        val list = listOf(yifyWeb, yifyRemux)
        val expected = order(list).apply(list).first()
        assertEquals(expected, StreamListOrder.firstShown(list, null, StreamListSort.BEST_QUALITY_FIRST))
        assertEquals(yifyRemux, expected)
    }

    @Test fun firstShownIsNullForAnEmptyList() {
        assertNull(StreamListOrder.firstShown(emptyList(), null, StreamListSort.SOURCE_ORDER))
        assertNull(StreamListOrder.firstShown(emptyList(), null, StreamListSort.BEST_QUALITY_FIRST))
        assertNull(StreamListOrder.firstShown(emptyList(), null, StreamListSort.RESOLUTION_THEN_SIZE))
    }

    private fun sized(addon: String, filename: String, bytes: Long?): Stream =
        stream(addon, filename).let { it.copy(behaviorHints = it.behaviorHints?.copy(videoSize = bytes)) }

    private companion object {
        const val GB = 1_000_000_000L
    }

    private fun Stream.key() = "$addonName|${behaviorHints?.filename}"

    private fun stream(addon: String, filename: String): Stream = Stream(
        name = filename,
        title = null,
        description = null,
        url = "https://example.com/$addon/$filename",
        ytId = null,
        infoHash = null,
        fileIdx = null,
        externalUrl = null,
        behaviorHints = StreamBehaviorHints(
            notWebReady = null,
            bingeGroup = null,
            countryWhitelist = null,
            proxyHeaders = null,
            filename = filename
        ),
        addonName = addon,
        addonLogo = null
    )
}
