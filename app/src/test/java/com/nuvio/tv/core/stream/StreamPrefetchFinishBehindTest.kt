package com.nuvio.tv.core.stream

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.StreamRepository
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

class StreamPrefetchFinishBehindTest {
    private val profile = AtomicInteger(nextProfile.incrementAndGet())

    private class Repository : StreamRepository {
        val searches = ConcurrentHashMap<String, AtomicInteger>()
        private val startedById = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
        val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
        private val cancelledById = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
        val explicit = AtomicInteger()

        fun rows(id: String) = listOf(AddonStreams(id, null, emptyList()))
        fun gate(id: String) = gates.getOrPut(id) { CompletableDeferred() }
        fun started(id: String) = startedById.getOrPut(id) { CompletableDeferred() }
        fun cancelled(id: String) = cancelledById.getOrPut(id) { CompletableDeferred() }
        fun searches(id: String) = searches[id]?.get() ?: 0

        override fun setLocalPluginSearchPaused(paused: Boolean) {}
        override fun getStreamsForPrefetch(type: String, videoId: String, season: Int?, episode: Int?) = flow {
            searches.getOrPut(videoId) { AtomicInteger() }.incrementAndGet()
            var finished = false
            try {
                started(videoId).complete(Unit)
                gate(videoId).await()
                finished = true
                emit(NetworkResult.Success(rows(videoId)))
            } finally {
                if (!finished) cancelled(videoId).complete(Unit)
            }
        }
        override fun getStreamsFromAllAddons(
            type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean,
            priorityBingeGroup: String?, preferredPluginOnly: Boolean, continuePluginOnly: Boolean,
            contentId: String?
        ) = flow {
            explicit.incrementAndGet()
            emit(NetworkResult.Success(rows(videoId)))
        }
        override suspend fun getCachedStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?): List<AddonStreams>? = null
        override suspend fun getStreamsFromAddon(addon: Addon, type: String, videoId: String): NetworkResult<List<Stream>> = error("unexpected addon request")
    }

    private val repo = Repository()

    private fun focus(id: String, source: String = "cw_focus") =
        StreamPrefetchCache.prefetch(repo, "movie", id, null, null, source, background = true)

    private suspend fun startedSearch(id: String) = withTimeout(3000) { repo.started(id).await() }

    private suspend fun cached(id: String) = withTimeout(3000) {
        while (true) {
            if (StreamPrefetchCache.completedForPlayer("movie", id, null, null) != null) break
            delay(10)
        }
    }

    @Before fun start() {
        StreamPrefetchCache.playOnlySources = null
        StreamPrefetchCache.finishBehindMs = 15_000L
        StreamPrefetchCache.bindProfile { profile.get() }
        StreamPrefetchCache.updatePolicy(profile.get(), true)
    }

    @After fun stop() {
        StreamPrefetchCache.updatePolicy(profile.get(), false)
        StreamPrefetchCache.cancelPending()
        StreamPrefetchCache.finishBehindMs = 15_000L
    }

    @Test fun `a replaced card search finishes and coming back does not search again`() = runBlocking {
        focus("a")
        startedSearch("a")
        focus("b")
        startedSearch("b")
        repo.gate("a").complete(Unit)
        cached("a")
        focus("a")
        assertEquals(1, repo.searches("a"))
        assertFalse(repo.cancelled("a").isCompleted)
    }

    @Test fun `coming back while the replaced search still runs joins it`() = runBlocking {
        focus("a")
        startedSearch("a")
        focus("b")
        startedSearch("b")
        focus("a")
        assertEquals(1, repo.searches("a"))
        val played = async { StreamPrefetchCache.streamsFor(repo, "movie", "a", null, null).toList() }
        repo.gate("a").complete(Unit)
        val result = withTimeout(3000) { played.await() }
        assertEquals(repo.rows("a"), (result.last() as NetworkResult.Success).data)
        assertEquals(0, repo.explicit.get())
    }

    @Test fun `a third card keeps the most recent replaced search and cancels the oldest`() = runBlocking {
        focus("a")
        startedSearch("a")
        focus("b")
        startedSearch("b")
        focus("c")
        startedSearch("c")
        withTimeout(3000) { repo.cancelled("a").await() }
        assertFalse(repo.cancelled("b").isCompleted)
        assertFalse(repo.cancelled("c").isCompleted)
    }

    @Test fun `coming back before the time limit lets the search finish into the cache`() = runBlocking {
        StreamPrefetchCache.finishBehindMs = 200L
        focus("a")
        startedSearch("a")
        focus("b")
        startedSearch("b")
        focus("a")
        delay(500)
        assertFalse(repo.cancelled("a").isCompleted)
        assertEquals(1, repo.searches("a"))
        withTimeout(3000) { repo.cancelled("b").await() }
        repo.gate("a").complete(Unit)
        cached("a")
        focus("a")
        assertEquals(1, repo.searches("a"))
    }

    @Test fun `other sources still cancel every speculative search`() = runBlocking {
        focus("a")
        startedSearch("a")
        focus("b")
        startedSearch("b")
        focus("next", source = "binge_lookahead")
        withTimeout(3000) { repo.cancelled("a").await() }
        withTimeout(3000) { repo.cancelled("b").await() }
    }

    @Test fun `a replaced search is cut after its time limit`() = runBlocking {
        StreamPrefetchCache.finishBehindMs = 50L
        focus("a")
        startedSearch("a")
        focus("b")
        startedSearch("b")
        withTimeout(3000) { repo.cancelled("a").await() }
        assertFalse(repo.cancelled("b").isCompleted)
    }

    private companion object { val nextProfile = AtomicInteger(500) }
}
