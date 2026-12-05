package com.nuvio.tv.core.debrid

import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamClientResolve
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectDebridResolverFlightTest {
    private val gate = CompletableDeferred<Unit>()
    private val calls = AtomicInteger()
    private val cancelled = CompletableDeferred<Unit>()

    @Test
    fun `a caller joining after the first one left shares the same lookup`() = runBlocking {
        val resolver = resolver()
        val first = async(Dispatchers.Default) { resolver.resolve(stream(), null, null) }
        val second = async(Dispatchers.Default) { resolver.resolve(stream(), null, null) }
        awaitCalls(1)
        delay(50)
        first.cancel()
        delay(50)
        val third = async(Dispatchers.Default) { resolver.resolve(stream(), null, null) }
        delay(50)

        gate.complete(Unit)

        assertTrue(second.await() is DirectDebridResolveResult.Success)
        assertTrue(third.await() is DirectDebridResolveResult.Success)
        assertEquals(1, calls.get())
        assertTrue(!cancelled.isCompleted)
    }

    @Test
    fun `the lookup stops when the last caller leaves`() = runBlocking {
        val resolver = resolver()
        val first = async(Dispatchers.Default) { resolver.resolve(stream(), null, null) }
        val second = async(Dispatchers.Default) { resolver.resolve(stream(), null, null) }
        awaitCalls(1)
        delay(50)

        first.cancel()
        delay(50)
        assertTrue(!cancelled.isCompleted)
        second.cancel()

        withTimeout(2_000) { cancelled.await() }
        val again = async(Dispatchers.Default) { resolver.resolve(stream(), null, null) }
        awaitCalls(2)
        again.cancel()
    }

    private suspend fun awaitCalls(n: Int) = withTimeout(2_000) {
        while (calls.get() < n) delay(10)
    }

    private fun resolver(): DirectDebridResolver {
        val dataStore = mockk<DebridSettingsDataStore>()
        every { dataStore.settings } returns flowOf(DebridSettings(enabled = true, torboxApiKey = "tb_token"))
        val torbox = mockk<TorboxDirectDebridResolver>()
        coEvery { torbox.resolve(any(), any(), any()) } coAnswers {
            calls.incrementAndGet()
            try {
                gate.await()
                DirectDebridResolveResult.Success("https://cdn.example/a.mkv", "a.mkv", 1L)
            } catch (e: CancellationException) {
                cancelled.complete(Unit)
                throw e
            }
        }
        val linkStore = mockk<ResolvedLinkStore>(relaxed = true)
        coEvery { linkStore.get(any()) } returns null
        return DirectDebridResolver(
            dataStore,
            torbox,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            linkStore,
            mockk(relaxed = true),
            mockk(relaxed = true)
        )
    }

    private fun stream(): Stream = Stream(
        name = "Direct Debrid",
        title = "Title",
        description = "Description",
        url = null,
        ytId = null,
        infoHash = null,
        fileIdx = null,
        externalUrl = null,
        behaviorHints = null,
        addonName = DebridProviders.instantName(DebridProviders.TORBOX_ID),
        addonLogo = null,
        clientResolve = StreamClientResolve(
            type = "debrid",
            infoHash = "abcdef",
            fileIdx = 1,
            magnetUri = "magnet:?xt=urn:btih:abcdef",
            sources = null,
            torrentName = "Torrent",
            filename = "a.mkv",
            mediaType = "movie",
            mediaId = "tt1",
            mediaOnlyId = "tt1",
            title = "Title",
            season = null,
            episode = null,
            service = "torbox",
            serviceIndex = 0,
            serviceExtension = null,
            isCached = true
        )
    )
}
