package com.nuvio.tv.data.mediaserver

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSessionRenewalTest {
    private var now = 0L
    private val provider = FakeServerProvider().apply { ownLinks = true }
    private val playback: ServerPlayback
    private val target: ServerPlaybackTarget

    init {
        val (repository, connection) = fakeServerRepository(provider)
        playback = ServerPlayback(repository, CoroutineScope(Dispatchers.Unconfined)) { now }
        target = ServerPlaybackTarget(ServerItemRef(connection.id, "42"), "src-42")
    }

    private fun play(positionMs: Long = 780_000L): String = runBlocking {
        val url = playback.prepare(target).url
        snapshot(url, 0L, isPlaying = true)
        snapshot(url, positionMs, isPlaying = true)
        url
    }

    private fun snapshot(url: String, positionMs: Long, isPlaying: Boolean) =
        playback.onPlaybackSnapshot(url, positionMs, isPlaying, isLoading = false, isEnded = false)

    private fun link(url: String) = playback.link(url.toHttpUrl())

    @Test
    fun aSessionClosedDuringThePauseIsReplacedOnlyOnceTheFilmPlaysOn() {
        val url = play()
        snapshot(url, 780_000L, isPlaying = false)
        provider.closed[url] = ServerSessionEnd.PAUSED_TOO_LONG
        now += 25 * 60_000L
        snapshot(url, 780_000L, isPlaying = false)

        assertEquals(1, provider.playbackRequests.size)
        assertFalse(link(url)!!.replaced)

        snapshot(url, 780_000L, isPlaying = true)

        val link = link(url)!!
        assertEquals(2, provider.playbackRequests.size)
        assertEquals("src-42", provider.playbackRequests.last().target.mediaSourceId)
        assertTrue(link.replaced)
        assertEquals(url, link.key)
        assertEquals("https://fake.example/42?s=2", link.url.toString())
        assertTrue(playback.isServerSource(url))
        assertEquals(ServerPlaybackEventType.PROGRESS, provider.reported.last())
        assertEquals(780_000L, provider.reportedPositions.last())
    }

    @Test
    fun aBackgroundReadOpensNoSessionWhileTheFilmIsPaused() = runBlocking {
        val url = play()
        snapshot(url, 780_000L, isPlaying = false)
        provider.closed[url] = ServerSessionEnd.PAUSED_TOO_LONG
        val refused = link(url)!!

        assertNull(playback.renewedLink(refused, background = true))
        assertEquals(1, provider.playbackRequests.size)

        assertNotNull(playback.renewedLink(refused))
        assertNotNull(playback.renewedLink(refused, background = true))
        assertEquals(2, provider.playbackRequests.size)
    }

    @Test
    fun theReportsAndTheStopGoToTheNewSession() = runBlocking {
        val url = play()
        provider.closed[url] = ServerSessionEnd.PAUSED_TOO_LONG
        assertNotNull(playback.renewedLink(link(url)!!))
        now += 11_000L
        snapshot(url, 791_000L, isPlaying = true)
        playback.stop(url)

        assertEquals(listOf(ServerPlaybackEventType.PROGRESS, ServerPlaybackEventType.STOP), provider.reported.takeLast(2))
        assertEquals(791_000L, provider.reportedPositions.last())
        assertFalse(playback.isServerSource(url))
    }

    @Test
    fun aRefusedLinkAsksTheServerWhyAndSeveralRequestsShareOneNewSession() = runBlocking {
        val url = play()
        provider.closed[url] = ServerSessionEnd.FORGOTTEN
        val refused = link(url)!!

        val links = List(4) { async { playback.renewedLink(refused) } }.awaitAll()

        assertEquals(2, provider.playbackRequests.size)
        assertEquals(setOf("https://fake.example/42?s=2"), links.map { it!!.url.toString() }.toSet())
    }

    @Test
    fun anOpenSessionIsKeptWhenTheLinkIsRefused() = runBlocking {
        val url = play()

        assertNull(playback.renewedLink(link(url)!!))
        assertEquals(1, provider.playbackRequests.size)
        assertNull(playback.sessionEnd(url))
    }

    @Test
    fun anAdministratorsEndStartsNothing() = runBlocking {
        listOf(ServerSessionEnd.BY_ADMIN, ServerSessionEnd.OTHER).forEach { end ->
            val url = play()
            val asked = provider.playbackRequests.size
            provider.closed[url] = end

            assertNull(playback.renewedLink(link(url)!!))
            assertNull(playback.reopen(url))
            now += 11_000L
            snapshot(url, 791_000L, isPlaying = true)

            assertEquals(asked, provider.playbackRequests.size)
            assertEquals(end, playback.sessionEnd(url))
            playback.stop(url)
        }
    }

    @Test
    fun aServerWithoutRoomIsNotAskedAgainAtOnce() = runBlocking {
        val url = play()
        provider.closed[url] = ServerSessionEnd.PAUSED_TOO_LONG
        provider.playbackFailure = ServerFailure.STREAM_LIMIT

        assertNull(playback.renewedLink(link(url)!!))
        assertNull(playback.renewedLink(link(url)!!))
        assertEquals(2, provider.playbackRequests.size)

        now += 6_000L
        provider.playbackFailure = null
        assertNotNull(playback.renewedLink(link(url)!!))
    }

    @Test
    fun aServerThatClosesTheNewSessionAtOnceIsNotAskedInALoop() = runBlocking {
        val url = play()
        provider.closed[url] = ServerSessionEnd.FORGOTTEN
        provider.closed["https://fake.example/42?s=2"] = ServerSessionEnd.FORGOTTEN
        playback.renewedLink(link(url)!!)
        now += 11_000L
        snapshot(url, 791_000L, isPlaying = true)
        assertEquals(2, provider.playbackRequests.size)

        now += 25 * 60_000L
        assertEquals("https://fake.example/42?s=3", playback.renewedLink(link(url)!!)!!.url.toString())
    }

    @Test
    fun anotherFileIsHandedToThePlayerAsAFreshStart() = runBlocking {
        val url = play()
        provider.closed[url] = ServerSessionEnd.PAUSED_TOO_LONG
        provider.nextFile = "src-other"

        assertNull(playback.renewedLink(link(url)!!))
        assertNull(link(url))
        val session = playback.reopen(url)!!

        assertEquals("src-other", session.mediaSourceId)
        assertEquals(2, provider.playbackRequests.size)
        assertFalse(playback.isServerSource(url))
        assertTrue(playback.isServerSource(session.url))
        assertFalse(link(session.url)!!.replaced)
    }

    @Test
    fun anotherLengthEndsTheSwapAndTheSameSessionIsUsedForTheRestart() = runBlocking {
        val url = play()
        assertTrue(playback.onLength(link(url)!!, 11_000L))
        provider.closed[url] = ServerSessionEnd.PAUSED_TOO_LONG
        val next = playback.renewedLink(link(url)!!)!!

        assertFalse(playback.onLength(next, 12_000L))
        assertNull(link(url))
        assertEquals("https://fake.example/42?s=2", playback.reopen(url)!!.url)
        assertEquals(2, provider.playbackRequests.size)
    }

    @Test
    fun aConvertedStreamIsRestartedWithTheSameSoundAndSubtitle() = runBlocking {
        val converting = FakeServerProvider(transcodes = true).apply { ownLinks = true }
        val (repository, connection) = fakeServerRepository(converting)
        val playback = ServerPlayback(repository, CoroutineScope(Dispatchers.Unconfined)) { now }
        val first = playback.prepare(ServerPlaybackTarget(ServerItemRef(connection.id, "42"), "src-42")).url
        val url = playback.switchSubtitle(playback.switchAudio(first, 2)!!.url, 3)!!.url
        playback.onPlaybackSnapshot(url, 780_000L, isPlaying = true, isLoading = false, isEnded = false)
        converting.closed[url] = ServerSessionEnd.PAUSED_TOO_LONG

        assertNull(playback.link(url.toHttpUrl()))
        val session = playback.reopen(url)!!

        assertEquals(2, converting.playbackRequests.last().audioStreamIndex)
        assertEquals(3, converting.playbackRequests.last().subtitleStreamIndex)
        assertFalse(converting.playbackRequests.last().capabilities.allowDirectPlay)
        assertNull(playback.link(session.url.toHttpUrl()))
        assertTrue(playback.isServerSource(session.url))
    }

    @Test
    fun aSubtitleOfAnEarlierSessionIsFoundInTheCurrentOne() = runBlocking {
        val url = play()
        val old = "https://fake.example/sub?s=1".toHttpUrl()
        assertNull(playback.subtitleLink(old))
        repeat(2) {
            provider.closed[link(url)!!.url.toString()] = ServerSessionEnd.PAUSED_TOO_LONG
            playback.renewedLink(link(url)!!)
            now += 60_000L
        }

        assertEquals("https://fake.example/sub?s=3", playback.subtitleLink(old)!!.url.toString())
    }

    @Test
    fun aFilmThatNeverStartedIsNotReported() = runBlocking {
        val url = playback.prepare(target).url
        provider.closed[url] = ServerSessionEnd.FORGOTTEN

        assertNull(playback.renewedLink(link(url)!!))
        assertFalse(playback.mayStartOver(url))
        assertEquals(1, provider.playbackRequests.size)
    }
}
