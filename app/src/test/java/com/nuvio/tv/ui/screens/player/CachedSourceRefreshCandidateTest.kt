package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CachedSourceRefreshCandidateTest {
    private val failedUrl = "https://cdn.example.com/dld/old?token=expired"
    private val expected = CachedSourceIdentity(
        addonName = "Torrents",
        streamName = "4K",
        infoHash = "abc",
        filename = null,
        bingeGroup = null
    )

    private fun stream(
        name: String = "4K",
        url: String? = null,
        infoHash: String? = null,
        addonName: String = "Torrents",
        filename: String? = null,
        debridResolved: Boolean = false,
        size: Long? = null,
        fileIdx: Int? = null,
        description: String? = null
    ) = Stream(
        name = name,
        title = null,
        description = description,
        url = url,
        ytId = null,
        infoHash = infoHash,
        fileIdx = fileIdx,
        externalUrl = null,
        behaviorHints = filename?.let {
            StreamBehaviorHints(notWebReady = null, bingeGroup = null, countryWhitelist = null, proxyHeaders = null, filename = it, videoSize = size)
        },
        addonName = addonName,
        addonLogo = null,
        debridResolved = debridResolved
    )

    @Test
    fun torrentThatNeedsDebridResolveIsACandidate() {
        val torrent = stream(infoHash = "abc")

        assertEquals(torrent, findCachedSourceRefreshCandidate(listOf(torrent), failedUrl, expected))
    }

    @Test
    fun preparedDebridStreamWithTheFailedUrlIsStillACandidate() {
        val prepared = stream(url = failedUrl, infoHash = "abc", debridResolved = true)

        assertEquals(prepared, findCachedSourceRefreshCandidate(listOf(prepared), failedUrl, expected))
    }

    @Test
    fun addonStreamWithTheFailedUrlIsSkipped() {
        val same = stream(url = failedUrl)

        assertNull(findCachedSourceRefreshCandidate(listOf(same), failedUrl, expected))
    }

    @Test
    fun sameTorrentWinsOverAnotherStreamWithTheSameName() {
        val other = stream(infoHash = "other")
        val same = stream(name = "4K HDR", infoHash = "abc", filename = "Movie.mkv")

        val candidate = findCachedSourceRefreshCandidate(
            listOf(other, same),
            failedUrl,
            expected.copy(infoHash = "ABC", filename = "Movie.mkv")
        )

        assertEquals(same, candidate)
    }

    private val proxied = expected.copy(infoHash = null, filename = "Film.DV.mkv", videoSize = 48_200L, description = "48.2 GB")

    @Test
    fun anotherFileOfTheSameAddonIsRefused() {
        val others = listOf(
            stream(url = "https://addon.example/hdr", filename = "Film.HDR10.mkv", size = 55_800L),
            stream(url = "https://addon.example/unnamed"),
            stream(infoHash = "other", filename = null)
        )

        assertNull(findCachedSourceRefreshCandidate(others, failedUrl, proxied))
        assertNull(findCachedSourceRefreshCandidate(others, failedUrl, expected))
    }

    @Test
    fun aNewAddressForTheSameNameAndSizeIsTaken() {
        val fresh = stream(url = "https://addon.example/new", filename = "film.dv.mkv", size = 48_200L)

        assertEquals(fresh, findCachedSourceRefreshCandidate(listOf(fresh), failedUrl, proxied))
    }

    @Test
    fun theSameNameWithAnotherSizeIsAnotherFile() {
        val other = stream(url = "https://addon.example/new", filename = "Film.DV.mkv", size = 30_000L)

        assertNull(findCachedSourceRefreshCandidate(listOf(other), failedUrl, proxied))
    }

    @Test
    fun aNameFromTheAddressAloneIsNoProof() {
        val playing = expected.copy(infoHash = null, filename = "video.mp4")
        val other = stream(url = "https://addon.example/2/video.mp4")

        assertNull(findCachedSourceRefreshCandidate(listOf(other), failedUrl, playing))
    }

    @Test
    fun aDirectDebridEntryWithANewAddressIsTaken() {
        val fresh = stream(url = "https://cdn.example.com/dld/new?token=fresh", infoHash = "ABC", debridResolved = true)

        assertEquals(fresh, findCachedSourceRefreshCandidate(listOf(stream(infoHash = "other"), fresh), failedUrl, expected))
    }

    @Test
    fun anotherFileOfTheSameTorrentIsRefused() {
        val playing = expected.copy(fileIdx = 3, filename = "Show.S01E03.mkv", videoSize = 5L)

        assertNull(findCachedSourceRefreshCandidate(listOf(stream(infoHash = "abc", fileIdx = 4)), failedUrl, playing))
        assertNull(
            findCachedSourceRefreshCandidate(
                listOf(stream(infoHash = "abc", filename = "Show.S01E04.mkv", size = 6L)), failedUrl, playing.copy(fileIdx = null)
            )
        )
        val same = stream(infoHash = "abc", fileIdx = 3)
        assertEquals(same, findCachedSourceRefreshCandidate(listOf(same), failedUrl, playing))
    }

    @Test
    fun anEntryWithoutTorrentOrFileNameIsMatchedByItsWholeText() {
        val playing = expected.copy(infoHash = null, description = "Film 2160p 48.2 GB")
        val same = stream(url = "https://addon.example/new", description = "Film 2160p 48.2 GB")
        val other = stream(url = "https://addon.example/other", description = "Film 1080p 12 GB")

        assertEquals(same, findCachedSourceRefreshCandidate(listOf(other, same), failedUrl, playing))
        assertNull(findCachedSourceRefreshCandidate(listOf(other), failedUrl, playing))
        assertNull(findCachedSourceRefreshCandidate(listOf(stream(url = "https://addon.example/x")), failedUrl, playing.copy(description = null)))
    }

    @Test
    fun otherAddonIsNeverACandidate() {
        val other = stream(url = "https://other.example/new.mkv", infoHash = "abc", addonName = "Other")

        assertNull(findCachedSourceRefreshCandidate(listOf(other), failedUrl, expected))
    }
}
