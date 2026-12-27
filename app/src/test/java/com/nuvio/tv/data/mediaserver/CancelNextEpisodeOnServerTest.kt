package com.nuvio.tv.data.mediaserver

import com.nuvio.tv.ui.screens.player.NextEpisodeCountdown
import com.nuvio.tv.ui.screens.player.NextEpisodeInfo
import com.nuvio.tv.ui.screens.player.PostPlayMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The card's clock has run out and the media server is opening the next episode while the running one plays on. */
class CancelNextEpisodeOnServerTest {
    private val episode = NextEpisodeInfo("e2", 2, 2, "Lady Bits", null, null, null, true, unairedMessage = null)
    private var card: PostPlayMode? = PostPlayMode.AutoPlay(nextEpisode = episode, sourceName = "Silo", countdownSec = 1)
    private var switched = false

    private val provider = FakeServerProvider().apply { closesUnplayed = true }
    private val server = fakeServerRepository(provider)
    private val playback = ServerPlayback(server.first, CoroutineScope(Dispatchers.Unconfined)) { 0L }

    private fun target(id: String) = ServerPlaybackTarget(ServerItemRef(server.second.id, id), "src-$id")

    private suspend fun playFirst(): String {
        val url = playback.prepare(target("1")).url
        playback.onPlaybackSnapshot(url, 0L, isPlaying = true, isLoading = false, isEnded = false)
        playback.onPlaybackSnapshot(url, 2_500_000L, isPlaying = true, isLoading = false, isEnded = false)
        return url
    }

    /** What the player does once the clock has run out: asked without giving up the running episode. */
    private fun CoroutineScope.openNext(): Job = launch {
        card = NextEpisodeCountdown.openingOnServer(card)
        runCatching { playback.prepare(target("2")) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
        switched = true
    }

    @Test
    fun cancelledWhileTheServerAnswers_oneSessionIsClosed_andTheRunningEpisodeKeepsIts() = runBlocking {
        val running = playFirst()
        val asked = CompletableDeferred<Unit>()
        // The answer is on its way back when the viewer cancels.
        lateinit var job: Job
        provider.beforeAnswer = { asked.complete(Unit); job.cancel() }
        job = openNext()
        withTimeout(5_000L) { asked.await(); job.join() }

        assertEquals("the new session is closed, once", listOf("https://fake.example/2"), provider.discarded)
        assertFalse(playback.isServerSource("https://fake.example/2"))
        assertTrue("the running episode keeps its session", playback.isServerSource(running))
        assertFalse("and the server hears of no stop", ServerPlaybackEventType.STOP in provider.reported)
        assertFalse(switched)

        playback.stop(running)
        assertEquals("its own stop still comes, at its own place", 2_500_000L, provider.reportedPositions.last())
        assertEquals(1, provider.reported.count { it == ServerPlaybackEventType.STOP })
        assertEquals(1, provider.discarded.size)
    }

    @Test
    fun cancelledBeforeTheServerHasOpenedAnything_nothingIsClosed() = runBlocking {
        val running = playFirst()
        val asked = CompletableDeferred<Unit>()
        provider.beforeAnswer = { asked.complete(Unit); awaitCancellation() }
        val job = openNext()
        withTimeout(5_000L) { asked.await(); job.cancel(); job.join() }

        assertTrue(provider.discarded.isEmpty())
        assertTrue(playback.isServerSource(running))
        assertFalse(ServerPlaybackEventType.STOP in provider.reported)
        assertFalse(switched)
    }

    @Test
    fun aServerWithRoomForOneStreamRefuses_andTheRunningEpisodeIsStillThereForCancel() = runBlocking {
        provider.streamLimit = 1
        val running = playFirst()
        openNext().join()

        assertTrue(playback.isServerSource(running))
        assertFalse(ServerPlaybackEventType.STOP in provider.reported)
        assertTrue(provider.discarded.isEmpty())
        assertEquals("asked once, not a second time with a stop in between", 2, provider.playbackRequests.size)
    }

    @Test
    fun theCardStaysWhileTheServerAnswers() {
        assertEquals(
            PostPlayMode.AutoPlayStatusLine.GettingReady,
            (NextEpisodeCountdown.openingOnServer(card) as PostPlayMode.AutoPlay).statusLine
        )
    }

    @Test
    fun thePlayerAsksWithoutGivingUpTheRunningEpisode() {
        val source = File("src/main/java/com/nuvio/tv/ui/screens/player/PlayerRuntimeControllerStreams.kt").readText()
        val opening = source.substringAfter("NextEpisodeCountdown.openingOnServer(").substringBefore("catch (e: CancellationException)")
        assertTrue("prepareServerStream(streamToPlay, quiet = true)" in opening)
        assertFalse("replacing" in opening)
    }
}
