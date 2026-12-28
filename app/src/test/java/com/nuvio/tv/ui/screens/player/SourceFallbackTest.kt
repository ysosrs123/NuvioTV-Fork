package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceFallbackTest {
    private val settings = PlayerSettings(
        streamAutoPlayFallbackOnFailure = true,
        streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM
    )
    private val candidates = (1..5).map { index -> stream(name = "Source $index", url = "https://example.com/source-$index.mkv") }

    private fun stream(
        name: String = "4K",
        url: String? = null,
        infoHash: String? = null,
        debridResolved: Boolean = false
    ) = Stream(
        name = name,
        title = null,
        description = null,
        url = url,
        ytId = null,
        infoHash = infoHash,
        fileIdx = null,
        externalUrl = null,
        behaviorHints = null,
        addonName = "Test",
        addonLogo = null,
        debridResolved = debridResolved
    )

    @Test
    fun resolvedDebridCopyHasTheSameKeyAsTheTorrent() {
        val torrent = stream(infoHash = "ABC")
        val resolved = stream(url = "https://cdn.example.com/dld/file?token=1", infoHash = "abc", debridResolved = true)

        assertEquals(torrent.sourceFallbackKey(), resolved.sourceFallbackKey())
    }

    @Test
    fun differentLinksHaveDifferentKeys() {
        assertNotEquals(
            stream(url = "https://example.com/a.mkv").sourceFallbackKey(),
            stream(url = "https://example.com/b.mkv").sourceFallbackKey()
        )
    }

    @Test
    fun fallbackAppliesOnlyWithAutoSelectionAndTheInternalPlayer() {
        val enabled = PlayerSettings(streamAutoPlayFallbackOnFailure = true, streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM)

        assertTrue(enabled.streamAutoPlayFallbackActive)
        assertFalse(enabled.copy(streamAutoPlayMode = StreamAutoPlayMode.MANUAL).streamAutoPlayFallbackActive)
        assertFalse(enabled.copy(playerPreference = PlayerPreference.EXTERNAL).streamAutoPlayFallbackActive)
        assertFalse(enabled.copy(streamAutoPlayFallbackOnFailure = false).streamAutoPlayFallbackActive)
    }

    @Test
    fun nextCandidateIsTheFirstMatchNotTriedYet() {
        val next = next(candidates, triedKeys = setOf(candidates[0].sourceFallbackKey()))

        assertEquals(candidates[1], next)
    }

    @Test
    fun otherCopiesOfTheFailedTorrentAreSkipped() {
        val sameTorrent = stream(name = "Same", url = "https://example.com/same.mkv", infoHash = HASH)

        assertEquals(candidates[0], next(listOf(sameTorrent, candidates[0]), failedInfoHash = HASH))
    }

    @Test
    fun noCandidateWhenEverySourceWasTried() {
        assertNull(next(candidates, triedKeys = candidates.map { it.sourceFallbackKey() }.toSet()))
    }

    @Test
    fun regexModeOnlyFallsBackToMatchingSources() {
        val regexSettings = settings.copy(streamAutoPlayMode = StreamAutoPlayMode.REGEX_MATCH, streamAutoPlayRegex = "Source 3")

        assertEquals(candidates[2], next(candidates, settings = regexSettings))
    }

    @Test
    fun firstStreamFallbackFollowsTheListSort() {
        val low = stream(name = "Movie 720p", url = "https://example.com/low.mkv")
        val high = stream(name = "Movie 2160p", url = "https://example.com/high.mkv")
        val streams = listOf(low, high)
        val ranked = settings.copy(streamListSort = StreamListSort.BEST_QUALITY_FIRST)

        assertEquals(low, next(streams))
        assertEquals(high, next(streams, settings = ranked))
        assertEquals(high, next(streams, settings = settings.copy(streamListSort = StreamListSort.RESOLUTION_THEN_SIZE)))
        assertEquals(low, next(streams, settings = ranked, triedKeys = setOf(high.sourceFallbackKey())))
    }

    @Test
    fun aFileOfAnotherTitleIsNotTheNextSource() {
        fun named(file: String) = stream(name = "1080p", url = "https://example.com/$file").copy(description = file)
        val right = named("Super.Why.S01E01.1080p.WEB-DL.x264-GRP.mkv")
        val wrong = named("Key.and.Peele.S01E01.1080p.BluRay.x264-GRP.mkv")
        val other = named("Super.Why.S01E01.720p.WEB-DL.x264-GRP.mkv")
        val titles = com.nuvio.tv.core.streamrules.TitleNames(setOf("Super Why!"), originalKnown = true, othersKnown = false)
        val rules = com.nuvio.tv.core.streamrules.StreamRules(titles = titles)
        val tried = setOf(right.sourceFallbackKey())

        assertEquals(other, next(listOf(right, wrong, other), triedKeys = tried, rules = rules))
        assertNull(next(listOf(right, wrong), triedKeys = tried, rules = rules))
        assertEquals(wrong, next(listOf(right, wrong), triedKeys = tried))
    }

    private fun next(
        streams: List<Stream>,
        settings: PlayerSettings = this.settings,
        triedKeys: Set<String> = emptySet(),
        failedInfoHash: String? = null,
        rules: com.nuvio.tv.core.streamrules.StreamRules? = null
    ) = nextSourceFallbackCandidate(
        streams = streams,
        settings = settings,
        installedAddonNames = setOf("Test"),
        triedKeys = triedKeys,
        failedAddonName = "Test",
        failedInfoHash = failedInfoHash,
        runtimeMs = null,
        rules = rules
    )

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef01234567"
    }
}
