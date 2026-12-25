package com.nuvio.tv.core.stream

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.StreamRepository
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StreamPrefetchSlowPluginTest {
    private val profile = nextProfile.incrementAndGet()
    private val addon = AddonStreams("Addon", null, listOf(stream("Addon")))
    private val plugin = AddonStreams("Plugin", null, listOf(stream("Plugin")))
    private val stuck = CountDownLatch(1)
    private val pluginAnswers = CompletableDeferred<Unit>()

    private fun stream(name: String) =
        Stream(name, name, null, "https://example.com/$name.mkv", null, null, null, null, null, name, null)

    private open inner class Repository(private val blocks: Boolean = false) : StreamRepository {
        @Volatile var onlyPluginsLeft = false
        override fun setLocalPluginSearchPaused(paused: Boolean) {}
        override fun sourcesAnsweredExceptPlugins(type: String, videoId: String, season: Int?, episode: Int?) = onlyPluginsLeft
        override fun getStreamsForPrefetch(type: String, videoId: String, season: Int?, episode: Int?) = flow {
            onlyPluginsLeft = true
            emit(NetworkResult.Success(listOf(addon)))
            if (blocks) stuck.await(8, TimeUnit.SECONDS) else pluginAnswers.await()
            emit(NetworkResult.Success(listOf(addon, plugin)))
        }.flowOn(Dispatchers.IO)
        override fun getStreamsFromAllAddons(
            type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean,
            priorityBingeGroup: String?, preferredPluginOnly: Boolean, continuePluginOnly: Boolean,
            contentId: String?
        ) = flow<NetworkResult<List<AddonStreams>>> { error("unexpected live search") }
        override suspend fun getCachedStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?): List<AddonStreams>? = null
        override suspend fun getStreamsFromAddon(addon: Addon, type: String, videoId: String): NetworkResult<List<Stream>> = error("unexpected addon request")
    }

    @Before fun start() {
        StreamPrefetchCache.playOnlySources = null
        StreamPrefetchCache.bindProfile { profile }
        StreamPrefetchCache.updatePolicy(profile, true)
    }

    @After fun stop() {
        stuck.countDown()
        StreamPrefetchCache.updatePolicy(profile, false)
        StreamPrefetchCache.cancelPending()
        StreamPrefetchCache.playOnlySources = null
    }

    @Test fun `at the time limit the pick does not wait for a plugin stuck in a request`() = runBlocking {
        val ranked = CompletableDeferred<List<AddonStreams>>()
        StreamPrefetchCache.prefetch(Repository(blocks = true), "movie", "stuck", null, null, "details_hero",
            capMs = 200, rank = { ranked.complete(it); null })
        assertEquals(listOf(addon), withTimeout(3_000) { ranked.await() })
        assertEquals(1L, stuck.count)
    }

    @Test fun `once only plugins are left the add-ons are ranked and the full list still follows`() = runBlocking {
        val early = CompletableDeferred<List<AddonStreams>>()
        val final = CompletableDeferred<List<AddonStreams>>()
        StreamPrefetchCache.prefetch(Repository(), "movie", "early", null, null, "details_hero",
            rank = { final.complete(it); null }, onAddonsAnswered = { early.complete(it) })
        assertEquals(listOf(addon), withTimeout(3_000) { early.await() })
        assertFalse(final.isCompleted)
        pluginAnswers.complete(Unit)
        assertEquals(listOf(addon, plugin), withTimeout(3_000) { final.await() })
    }

    @Test fun `a details page joining a running search hears when only plugins are left`() = runBlocking {
        val repo = Repository()
        StreamPrefetchCache.prefetch(repo, "movie", "joined", null, null, "cw", background = true)
        val heard = CopyOnWriteArrayList<List<AddonStreams>>()
        val early = CompletableDeferred<Unit>()
        val final = CompletableDeferred<Unit>()
        StreamPrefetchCache.prefetch(repo, "movie", "joined", null, null, "details_hero", republishOnDedup = true,
            rank = { heard += it; final.complete(Unit); null }, onAddonsAnswered = { heard += it; early.complete(Unit); Unit })
        withTimeout(3_000) { early.await() }
        assertEquals(listOf(listOf(addon)), heard.toList())
        pluginAnswers.complete(Unit)
        withTimeout(3_000) { final.await() }
        assertEquals(listOf(listOf(addon), listOf(addon, plugin)), heard.toList())
    }

    @Test fun `Play during the search gets the add-ons first and the plugins when they answer`() = runBlocking {
        val repo = Repository()
        StreamPrefetchCache.prefetch(repo, "movie", "play", null, null, "details_hero")
        val shown = StreamPrefetchCache.streamsFor(repo, "movie", "play", null, null)
        val first = withTimeout(3_000) { shown.first { it is NetworkResult.Success } }
        assertEquals(listOf(addon), (first as NetworkResult.Success).data)
        val all = async { shown.toList() }
        pluginAnswers.complete(Unit)
        val last = withTimeout(3_000) { all.await() }.last()
        assertEquals(listOf(addon, plugin), (last as NetworkResult.Success).data)
    }

    @Test fun `Play asks Usenet once the add-ons are out, not after the slow plugin`() = runBlocking {
        val usenet = AddonStreams("Usenet", null, listOf(stream("Usenet")))
        val searches = AtomicInteger()
        StreamPrefetchCache.playOnlySources = { _, _, _, _, _ -> flow { searches.incrementAndGet(); emit(usenet) } }
        val repo = Repository()
        StreamPrefetchCache.prefetch(repo, "movie", "usenet", null, null, "details_hero")
        val seen = CopyOnWriteArrayList<List<AddonStreams>>()
        val withUsenet = CompletableDeferred<Unit>()
        val play = async(Dispatchers.IO) {
            StreamPrefetchCache.streamsFor(repo, "movie", "usenet", null, null).collect {
                if (it is NetworkResult.Success) { seen += it.data; if (usenet in it.data) withUsenet.complete(Unit) }
            }
        }
        withTimeout(3_000) { withUsenet.await() }
        assertFalse(pluginAnswers.isCompleted)
        assertEquals(listOf(listOf(addon), listOf(addon, usenet)), seen.toList())
        pluginAnswers.complete(Unit)
        withTimeout(3_000) { play.await() }
        assertEquals(listOf(addon, plugin, usenet), seen.last())
        assertEquals(1, searches.get())
    }

    @Test fun `without play-only sources a joined list is passed on as it is`() = runBlocking {
        val repo = Repository()
        StreamPrefetchCache.prefetch(repo, "movie", "as_is", null, null, "details_hero")
        val seen = CopyOnWriteArrayList<List<AddonStreams>>()
        val first = CompletableDeferred<Unit>()
        val play = async(Dispatchers.IO) {
            StreamPrefetchCache.streamsFor(repo, "movie", "as_is", null, null).collect {
                if (it is NetworkResult.Success) { seen += it.data; first.complete(Unit) }
            }
        }
        withTimeout(3_000) { first.await() }
        pluginAnswers.complete(Unit)
        withTimeout(3_000) { play.await() }
        assertEquals(listOf(listOf(addon), listOf(addon, plugin)), seen.toList())
    }

    @Test fun `Usenet with nothing to show is heard as an answer`() = runBlocking {
        StreamPrefetchCache.playOnlySources = { _, _, _, _, _ -> flow { } }
        val repo = Repository()
        StreamPrefetchCache.prefetch(repo, "movie", "nothing", null, null, "details_hero")
        val again = CompletableDeferred<Unit>()
        val heard = AtomicInteger()
        val play = async(Dispatchers.IO) {
            StreamPrefetchCache.streamsFor(repo, "movie", "nothing", null, null).collect {
                if (it is NetworkResult.Success && heard.incrementAndGet() == 2) again.complete(Unit)
            }
        }
        withTimeout(3_000) { again.await() }
        assertFalse(pluginAnswers.isCompleted)
        pluginAnswers.complete(Unit)
        withTimeout(3_000) { play.await() }
    }

    @Test fun `the line keeps its pick while the same title is ranked again`() {
        val store = SourcePrefetchSignalStore()
        val ticket = store.begin("a")
        store.publish(ticket, SourcePrefetchSignal("a", SourcePrefetchPhase.RANKED, null))
        store.begin("a", keepLine = true)
        assertEquals(SourcePrefetchPhase.RANKED, store.signals.value?.phase)
        store.begin("b", keepLine = true)
        assertEquals(SourcePrefetchPhase.SEARCHING, store.signals.value?.phase)
        assertTrue(store.signals.value?.uiKey == "b")
    }

    @Test fun `from the page's episode to another and back the line ends on the pick`() = runBlocking {
        val store = SourcePrefetchSignalStore()
        val one = StreamPrefetchCache.keyOf("series", "show", 1, 1)
        fun search(episode: Int, rank: (suspend (List<AddonStreams>) -> com.nuvio.tv.core.player.PrefetchedSelection?)?) =
            StreamPrefetchCache.prefetch(Repository(), "series", "show", 1, episode, "test", republishOnDedup = rank != null, rank = rank)
        val found = SourcePrefetchSignal(one, SourcePrefetchPhase.RANKED, null)
        val answered = CompletableDeferred<Unit>()
        val pick: suspend (List<AddonStreams>) -> com.nuvio.tv.core.player.PrefetchedSelection? = {
            store.publish(store.begin(one), found); answered.complete(Unit); null
        }
        search(1, pick)
        assertTrue(StreamPrefetchCache.isRunning(one))
        search(2, null)
        assertFalse(StreamPrefetchCache.isRunning(one))
        store.endUnanswered(one)
        assertEquals(SourcePrefetchPhase.EMPTY, store.signals.value?.phase)
        store.forgetEmpty(one)
        search(1, pick)
        assertTrue(StreamPrefetchCache.isRunning(one))
        pluginAnswers.complete(Unit)
        withTimeout(3_000) { answered.await() }
        assertEquals(found, store.signals.value)
    }

    private companion object {
        val nextProfile = AtomicInteger(71_000)
    }
}
