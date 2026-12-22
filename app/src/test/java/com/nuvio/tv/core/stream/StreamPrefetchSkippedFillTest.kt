package com.nuvio.tv.core.stream

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.SkippedAddon
import com.nuvio.tv.domain.repository.StreamRepository
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class StreamPrefetchSkippedFillTest {
    private val profile = AtomicInteger(nextProfile.incrementAndGet())

    private class Repository(val skips: Boolean, val fillHangs: Boolean = false, val fillFails: Boolean = false) : StreamRepository {
        val fills = AtomicInteger()
        val explicit = AtomicInteger()
        val gate = CompletableDeferred<Unit>().apply { complete(Unit) }
        var held: CompletableDeferred<Unit> = gate
        var askedUrls: List<String> = emptyList()

        override fun setLocalPluginSearchPaused(paused: Boolean) {}
        override fun getStreamsForPrefetch(
            type: String, videoId: String, season: Int?, episode: Int?,
            onSkipped: (List<SkippedAddon>) -> Unit
        ): Flow<NetworkResult<List<AddonStreams>>> = flow {
            if (skips) onSkipped(listOf(SkippedAddon(TAVERN, TAVERN_URL)))
            held.await()
            emit(NetworkResult.Success(listOf(FAST_GROUP)))
        }
        override fun getStreamsFromAddons(
            type: String, videoId: String, season: Int?, episode: Int?, baseUrls: List<String>
        ): Flow<NetworkResult<List<AddonStreams>>> = flow {
            fills.incrementAndGet()
            askedUrls = baseUrls
            emit(NetworkResult.Loading)
            if (fillHangs) awaitCancellation()
            if (fillFails) emit(NetworkResult.Error("504", 504)) else emit(NetworkResult.Success(listOf(TAVERN_GROUP)))
        }
        override fun getStreamsFromAllAddons(
            type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean,
            priorityBingeGroup: String?, preferredPluginOnly: Boolean, continuePluginOnly: Boolean,
            contentId: String?
        ) = flow {
            explicit.incrementAndGet()
            emit(NetworkResult.Success(listOf(FAST_GROUP, TAVERN_GROUP)))
        }
        override suspend fun getCachedStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?): List<AddonStreams>? = null
        override suspend fun getStreamsFromAddon(addon: Addon, type: String, videoId: String): NetworkResult<List<Stream>> = error("unexpected addon request")
    }

    @Before fun start() {
        StreamPrefetchCache.playOnlySources = null
        StreamPrefetchCache.bindProfile { profile.get() }
        StreamPrefetchCache.updatePolicy(profile.get(), true)
    }

    @After fun stop() {
        StreamPrefetchCache.updatePolicy(profile.get(), false)
        StreamPrefetchCache.cancelPending()
    }

    private suspend fun prefetched(repo: Repository, id: String) {
        StreamPrefetchCache.prefetch(repo, "movie", id, null, null, "details_hero")
        StreamPrefetchCache.awaitInFlight("movie", id, null, null, 3_000)
    }

    private fun successes(results: List<NetworkResult<List<AddonStreams>>>) =
        results.filterIsInstance<NetworkResult.Success<List<AddonStreams>>>().map { r -> r.data.map { it.addonName } }

    @Test fun `a hit with a hanging skipped add-on still loads within the selection timeout`() = runBlocking {
        val repo = Repository(skips = true, fillHangs = true)
        prefetched(repo, "hang")
        val results = withTimeout(SELECTION_TIMEOUT_MS) {
            StreamPrefetchCache.streamsFor(repo, "movie", "hang", null, null).toList()
        }
        assertEquals(listOf(listOf(FAST)), successes(results))
        assertEquals(0, repo.fills.get())
        assertEquals(0, repo.explicit.get())
        assertEquals(listOf(SkippedAddon(TAVERN, TAVERN_URL)), StreamPrefetchCache.skippedFor("movie", "hang", null, null))
    }

    @Test fun `the skipped add-on joins the reused list behind it`() = runBlocking {
        val repo = Repository(skips = true)
        prefetched(repo, "hit")
        val reused = (withTimeout(3_000) {
            StreamPrefetchCache.streamsFor(repo, "movie", "hit", null, null).toList()
        }.last() as NetworkResult.Success).data
        val skipped = StreamPrefetchCache.skippedFor("movie", "hit", null, null)
        val filled = withTimeout(3_000) {
            StreamPrefetchCache.fillSkipped(repo, reused, skipped, "movie", "hit", null, null).toList()
        }
        assertEquals(listOf(listOf(FAST, TAVERN)), filled.map { list -> list.map { it.addonName } })
        assertEquals(1, repo.fills.get())
        assertEquals(listOf(TAVERN_URL), repo.askedUrls)
        assertEquals(0, repo.explicit.get())
    }

    @Test fun `a skipped add-on that fails again leaves the list as it is`() = runBlocking {
        val repo = Repository(skips = true, fillFails = true)
        prefetched(repo, "fails")
        val skipped = StreamPrefetchCache.skippedFor("movie", "fails", null, null)
        val filled = withTimeout(3_000) {
            StreamPrefetchCache.fillSkipped(repo, listOf(FAST_GROUP), skipped, "movie", "fails", null, null).toList()
        }
        assertEquals(emptyList<List<AddonStreams>>(), filled)
        assertEquals(1, repo.fills.get())
    }

    @Test fun `joining a running search does not wait for the skipped add-on`() = runBlocking {
        val repo = Repository(skips = true, fillHangs = true)
        repo.held = CompletableDeferred()
        StreamPrefetchCache.prefetch(repo, "movie", "join", null, null, "details_hero")
        val played = async { StreamPrefetchCache.streamsFor(repo, "movie", "join", null, null).toList() }
        delay(50)
        repo.held.complete(Unit)
        val results = withTimeout(SELECTION_TIMEOUT_MS) { played.await() }
        assertEquals(listOf(listOf(FAST)), successes(results))
        assertEquals(0, repo.fills.get())
        assertEquals(0, repo.explicit.get())
        assertEquals(listOf(SkippedAddon(TAVERN, TAVERN_URL)), StreamPrefetchCache.skippedFor("movie", "join", null, null))
    }

    @Test fun `the player does not take over a list with a skipped add-on`() = runBlocking {
        val repo = Repository(skips = true)
        prefetched(repo, "partial")
        assertNull(StreamPrefetchCache.completedForPlayer("movie", "partial", null, null))
    }

    @Test fun `nothing skipped means no fill and the player may reuse the list`() = runBlocking {
        val repo = Repository(skips = false)
        prefetched(repo, "whole")
        assertNotNull(StreamPrefetchCache.completedForPlayer("movie", "whole", null, null))
        val results = withTimeout(3_000) { StreamPrefetchCache.streamsFor(repo, "movie", "whole", null, null).toList() }
        assertEquals(listOf(listOf(FAST)), successes(results))
        assertEquals(0, repo.fills.get())
        assertEquals(emptyList<SkippedAddon>(), StreamPrefetchCache.skippedFor("movie", "whole", null, null))
    }

    private companion object {
        const val SELECTION_TIMEOUT_MS = 3_000L
        val nextProfile = AtomicInteger(900)
        const val FAST = "Fast"
        const val TAVERN = "The Tavern"
        const val TAVERN_URL = "https://tavern.example"
        val FAST_GROUP = AddonStreams(FAST, null, emptyList())
        val TAVERN_GROUP = AddonStreams(TAVERN, null, emptyList())
    }
}
