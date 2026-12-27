package com.nuvio.tv.data.mediaserver

import com.nuvio.tv.data.mediaserver.emby.EmbyProvider
import com.nuvio.tv.data.mediaserver.jellyfin.JellyfinProvider
import com.nuvio.tv.data.mediaserver.plex.PlexProvider
import com.nuvio.tv.data.mediaserver.silo.SiloNativeProvider
import io.mockk.every
import io.mockk.mockkClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How often a media server is asked to open the next episode, from the end of the countdown to the switch. */
class OpenNextEpisodeAheadTest {
    private val provider = FakeServerProvider()
    private val server = fakeServerRepository(provider)
    private val playback = ServerPlayback(server.first, CoroutineScope(Dispatchers.Unconfined)) { 0L }

    private fun target(id: String) = ServerPlaybackTarget(ServerItemRef(server.second.id, id), "src-$id")

    private fun play(id: String): String = runBlocking {
        playback.prepare(target(id)).url.also {
            playback.onPlaybackSnapshot(it, 0L, isPlaying = true, isLoading = false, isEnded = false)
        }
    }

    /** Requests for the next episode: the one ahead where it is allowed, and the switch where that brought nothing. */
    private fun requestsForNext(): Int = runBlocking {
        val running = play("1")
        val before = provider.playbackRequests.size
        val ahead = if (playback.mayOpenAhead(target("2"))) runCatching { playback.prepare(target("2")) }.getOrNull() else null
        if (ahead == null) runCatching { playback.prepare(target("2"), replacing = running) }
        provider.playbackRequests.size - before
    }

    @Test
    fun jellyfinAndEmbyAreAskedOnceInAll_alsoWhenTheyRefuse() {
        provider.askOnlyAtTheSwitch = true
        assertEquals(1, requestsForNext())
        val refusing = OpenNextEpisodeAheadTest().apply { provider.askOnlyAtTheSwitch = true }
        val running = refusing.play("1")
        refusing.provider.playbackFailure = ServerFailure.UNREACHABLE
        val before = refusing.provider.playbackRequests.size
        assertFalse(refusing.playback.mayOpenAhead(refusing.target("2")))
        runCatching { runBlocking { refusing.playback.prepare(refusing.target("2"), replacing = running) } }
        assertEquals("a refusal isn't followed by another try", 1, refusing.provider.playbackRequests.size - before)
        assertTrue(refusing.playback.isServerSource(running))
    }

    @Test
    fun siloAndPlexOpenTheEpisodeAheadAndTheSwitchDoesNotAskAgain() {
        assertTrue(playback.mayOpenAhead(target("2")))
        assertEquals(1, requestsForNext())
    }

    @Test
    fun aServerThatWasRemovedIsNotAskedAhead() {
        assertFalse(playback.mayOpenAhead(ServerPlaybackTarget(ServerItemRef("gone", "2"), "src-2")))
    }

    @Test
    fun onlyTheKindOfServerAnAddOnCanStandBehindIsAskedAtTheSwitchOnly() {
        fun <T : ServerProvider> asksLate(kind: kotlin.reflect.KClass<T>): Boolean =
            mockkClass(kind).let { mock -> every { mock.askOnlyAtTheSwitch } answers { callOriginal() }; mock.askOnlyAtTheSwitch }
        assertTrue(asksLate(JellyfinProvider::class))
        assertTrue(asksLate(EmbyProvider::class))
        assertFalse(asksLate(PlexProvider::class))
        assertFalse(asksLate(SiloNativeProvider::class))
    }
}
