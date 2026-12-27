package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.stream.StreamPrefetchCache
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.mediaserver.ServerPlaybackTarget
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.repository.StreamRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NextEpisodeAtOnceTest {
    private fun stream(addon: String, name: String, size: Long, server: String? = null) = Stream(
        name = name, title = null, description = null, url = if (server == null) "https://cdn.example/$size" else null, ytId = null,
        infoHash = null, fileIdx = null, externalUrl = null,
        behaviorHints = StreamBehaviorHints(null, null, null, null, videoSize = size),
        addonName = addon, addonLogo = null,
        serverTarget = server?.let { ServerPlaybackTarget(ServerItemRef(it, "item"), "file") }
    )

    private val torBox = stream("AIOStreams", "[TB⚡] AIOStreams 1080p", 2L)
    private val otherAddon = stream("Tortoise", "[TB+] Tortoise 2160p", 5L)
    private val silo = stream("Silo", "Silo 2160p", 3L, server = "silo-1")
    private val lateUsenet = stream("Built-in Usenet", "Indexer 2160p", 9L)
    private val playedTorBox = NextEpisodeSource.of("AIOStreams", "[TB⚡] AIOStreams 1080p", null)
    private val follows = PlayerSettings(streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM, streamAutoPlayPreferBingeGroupForNextEpisode = true)
    private val best = follows.copy(streamAutoPlayPreferBingeGroupForNextEpisode = false)

    private fun reason(pick: Stream, settings: PlayerSettings = follows, server: String? = null, current: NextEpisodeSource = playedTorBox) =
        NextEpisodeSource.takenAtOnce(pick, current, server, settings)

    @Test
    fun `the playing source is taken at once where the settings follow it`() {
        assertEquals("same_source", reason(torBox))
        assertNull("another add-on", reason(otherAddon))
        assertNull("the best source is asked for", reason(torBox, best))
        assertNull("nothing known about the playing source", reason(torBox, current = NextEpisodeSource(null, null)))
        val sameOnly = best.copy(streamAutoPlayMode = StreamAutoPlayMode.MANUAL, streamAutoPlayNextEpisodeEnabled = true,
            streamAutoPlayNextEpisodeFallbackEnabled = false)
        assertEquals("manual mode without another source", "same_source", reason(torBox, sameOnly))
    }

    @Test
    fun `the playing media server is taken at once whatever the settings, another server is not`() {
        assertEquals("same_server", reason(silo, server = "silo-1"))
        assertEquals("same_server", reason(silo, best, server = "silo-1"))
        assertNull(reason(silo, server = "plex-1"))
        assertNull("the playing film isn't from a server", reason(silo))
        assertNull("a server plays, the best pick is an add-on's", reason(torBox, server = "silo-1"))
    }

    private class Repository(private val list: List<AddonStreams>) : StreamRepository {
        val ready = CompletableDeferred<Unit>()
        override fun setLocalPluginSearchPaused(paused: Boolean) = Unit
        override fun getStreamsForPrefetch(type: String, videoId: String, season: Int?, episode: Int?) = flow {
            ready.complete(Unit)
            emit(NetworkResult.Success(list))
        }
        override fun getStreamsFromAllAddons(
            type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean, priorityBingeGroup: String?,
            preferredPluginOnly: Boolean, continuePluginOnly: Boolean, contentId: String?
        ): Flow<NetworkResult<List<AddonStreams>>> = flow { emit(NetworkResult.Success(list)) }
        override suspend fun getCachedStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?): List<AddonStreams>? = null
        override suspend fun getStreamsFromAddon(addon: Addon, type: String, videoId: String): NetworkResult<List<Stream>> = error("not asked")
    }

    @Before fun start() {
        StreamPrefetchCache.bindProfile { PROFILE }
        StreamPrefetchCache.updatePolicy(PROFILE, true)
    }

    @After fun stop() {
        StreamPrefetchCache.updatePolicy(PROFILE, false)
        StreamPrefetchCache.cancelPending()
        StreamPrefetchCache.playOnlySources = null
    }

    private fun biggest(list: List<AddonStreams>) = list.flatMap { it.streams }.maxByOrNull { it.behaviorHints?.videoSize ?: 0L }

    /** The next episode's pick, as the player makes it, with a better Usenet release arriving after the kept list. */
    private fun pick(kept: List<Stream>, settings: PlayerSettings, server: String?, id: String): Pair<Stream?, Boolean> = runBlocking {
        val list = kept.map { AddonStreams(it.addonName, null, listOf(it)) }
        val repository = Repository(list)
        var usenetAsked = false
        StreamPrefetchCache.playOnlySources = { _, _, _, _, _ ->
            flow { usenetAsked = true; emit(AddonStreams("Built-in Usenet", null, listOf(lateUsenet))) }
        }
        StreamPrefetchCache.prefetch(repository, "series", id, 2, 2, "test")
        withTimeout(3_000) { repository.ready.await() }
        StreamPrefetchCache.streamsFor(repository, "series", id, 2, 2).toList()
        usenetAsked = false

        var isKept = false
        var chosen: Stream? = null
        var last: List<AddonStreams> = emptyList()
        StreamPrefetchCache.streamsFor(repository, "series", id, 2, 2, onKeptList = { isKept = true }).takeWhile { result ->
            if (result is NetworkResult.Success) {
                last = result.data
                if (isKept) {
                    isKept = false
                    chosen = biggest(result.data)?.takeIf { NextEpisodeSource.takenAtOnce(it, playedTorBox, server, settings) != null }
                }
            }
            chosen == null
        }.toList()
        (chosen ?: biggest(last)) to usenetAsked
    }

    @Test
    fun `a Usenet release that comes late doesn't replace the playing source`() {
        val (chosen, asked) = pick(listOf(torBox), follows, server = null, id = "tt1:2:2")
        assertEquals(torBox, chosen)
        assertFalse("its search isn't even started", asked)
        assertEquals(silo, pick(listOf(torBox, silo), best, server = "silo-1", id = "tt2:2:2").first)
    }

    @Test
    fun `it still wins where the best source is asked for or the pick is another one`() {
        val (chosen, asked) = pick(listOf(torBox), best, server = null, id = "tt3:2:2")
        assertEquals(lateUsenet, chosen)
        assertTrue(asked)
        assertEquals(lateUsenet, pick(listOf(torBox, otherAddon), follows, server = null, id = "tt4:2:2").first)
    }

    @Test
    fun `a live search is never cut short`() = runBlocking {
        var told = false
        val repository = Repository(listOf(AddonStreams("AIOStreams", null, listOf(torBox))))
        StreamPrefetchCache.streamsFor(repository, "series", "tt5:2:2", 2, 2, onKeptList = { told = true }).toList()
        assertFalse(told)
    }

    private companion object { const val PROFILE = 9_731 }
}
