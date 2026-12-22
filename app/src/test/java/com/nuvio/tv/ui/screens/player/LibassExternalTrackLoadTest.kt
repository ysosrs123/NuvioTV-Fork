package com.nuvio.tv.ui.screens.player

import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.libass.AssTrack
import com.nuvio.tv.libass.media.AssHandler
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncLibassSubtitles
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LibassExternalTrackLoadTest {
    private val plain = "[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Hi"
    private val retimed = "[Events]\nDialogue: 0,0:00:02.50,0:00:03.50,Default,,0,0,0,,Hi"
    private val subtitle = Subtitle(
        id = "sub-1",
        url = "https://subs.example/one.ass",
        lang = "en",
        addonName = "Addon",
        addonLogo = null,
    )

    private class FakeAss {
        var external: ByteArray? = null
        val writes = mutableListOf<ByteArray>()
        val handler = mockk<AssHandler>(relaxed = true).also { handler ->
            every { handler.hasExternalTrack() } answers { external != null }
            every { handler.setExternalTrack(any()) } answers {
                val bytes = firstArg<ByteArray>()
                external = bytes
                writes += bytes
                mockk<AssTrack>(relaxed = true)
            }
            every { handler.clearExternalTrack() } answers { external = null }
        }
    }

    private class Fixture(val ass: FakeAss, selected: Subtitle?) {
        var job: Job? = null
        var key: String? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val player = mockk<ExoPlayer>(relaxed = true)
        val controller = mockk<PlayerRuntimeController>(relaxed = true).also { c ->
            every { c._exoPlayer } returns player
            every { c.scope } returns scope
            every { c._uiState } returns MutableStateFlow(PlayerUiState(selectedAddonSubtitle = selected))
            every { c.libassAddonSubtitleJob } answers { job }
            every { c.libassAddonSubtitleJob = any() } answers { job = firstArg() }
            every { c.activeLibassExternalSubtitleKey } answers { key }
            every { c.activeLibassExternalSubtitleKey = any() } answers { key = firstArg() }
            every { c.aiSubs } returns AiSubtitlePlayerState()
        }

        init {
            every { player.getAssHandlerCompat() } returns ass.handler
            every { controller.attachAddonSubtitleViaMediaReload(any()) } just Runs
        }
    }

    @Before
    fun setUp() {
        mockkStatic(
            "com.nuvio.tv.ui.screens.player.PlayerLibassCompatKt",
            "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerSubtitleTimingKt",
            "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerTrackSelectionKt",
        )
    }

    @After
    fun tearDown() {
        unmockkStatic(
            "com.nuvio.tv.ui.screens.player.PlayerLibassCompatKt",
            "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerSubtitleTimingKt",
            "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerTrackSelectionKt",
        )
    }

    private suspend fun autoSyncCommit(fixture: Fixture): Boolean = AutoSyncLibassSubtitles.apply(
        assHandler = fixture.ass.handler,
        trackId = "addon-track",
        retimedText = retimed,
        preferExternalTrack = true,
        shouldCommit = { fixture.controller.activeLibassExternalSubtitleKey != null },
        onCommitted = {
            fixture.controller.cancelLibassAddonSubtitleLoad()
            fixture.controller.activeLibassExternalSubtitleKey = subtitle.url
        },
    )

    @Test
    fun `a plain download that lands after AutoSync applied never replaces the synced copy`() = runBlocking {
        val fixture = Fixture(FakeAss(), selected = subtitle)
        val download = CompletableDeferred<String>()
        coEvery { any<PlayerRuntimeController>().downloadSubtitleBody(any(), any(), any()) } coAnswers { download.await() }

        fixture.controller.startLibassAddonSubtitle(subtitle)
        val loadJob = requireNotNull(fixture.job)
        assertEquals(subtitle.url, fixture.key)

        assertTrue(autoSyncCommit(fixture))
        download.complete(plain)
        loadJob.join()

        assertEquals(1, fixture.ass.writes.size)
        assertArrayEquals(retimed.toByteArray(), fixture.ass.external)
        assertNull(fixture.job)
        assertEquals(subtitle.url, fixture.key)
        verify(exactly = 0) { fixture.controller.attachAddonSubtitleViaMediaReload(any()) }
    }

    @Test
    fun `AutoSync before the plain download writes the external track, not a Media3 track`() = runBlocking {
        val ass = FakeAss()
        val fixture = Fixture(ass, selected = subtitle)
        coEvery { any<PlayerRuntimeController>().downloadSubtitleBody(any(), any(), any()) } coAnswers {
            CompletableDeferred<String>().await()
        }

        fixture.controller.startLibassAddonSubtitle(subtitle)
        assertTrue(autoSyncCommit(fixture))

        assertArrayEquals(retimed.toByteArray(), ass.external)
        verify(exactly = 0) { ass.handler.replaceTrack(any(), any()) }
    }

    @Test
    fun `AutoSync after the plain download replaces it`() = runBlocking {
        val fixture = Fixture(FakeAss(), selected = subtitle)
        coEvery { any<PlayerRuntimeController>().downloadSubtitleBody(any(), any(), any()) } returns plain

        fixture.controller.startLibassAddonSubtitle(subtitle)
        fixture.job?.join()
        assertArrayEquals(plain.toByteArray(), fixture.ass.external)

        assertTrue(autoSyncCommit(fixture))

        assertArrayEquals(retimed.toByteArray(), fixture.ass.external)
    }

    @Test
    fun `a rejected AutoSync commit keeps the plain download going`() = runBlocking {
        val fixture = Fixture(FakeAss(), selected = subtitle)
        val download = CompletableDeferred<String>()
        coEvery { any<PlayerRuntimeController>().downloadSubtitleBody(any(), any(), any()) } coAnswers { download.await() }

        fixture.controller.startLibassAddonSubtitle(subtitle)
        val loadJob = requireNotNull(fixture.job)
        val committed = AutoSyncLibassSubtitles.apply(
            assHandler = fixture.ass.handler,
            trackId = "addon-track",
            retimedText = retimed,
            preferExternalTrack = true,
            shouldCommit = { false },
            onCommitted = { fixture.controller.cancelLibassAddonSubtitleLoad() },
        )
        download.complete(plain)
        loadJob.join()

        assertFalse(committed)
        assertArrayEquals(plain.toByteArray(), fixture.ass.external)
    }

    @Test
    fun `the plain write skips a track AutoSync already wrote`() {
        val ass = FakeAss()
        ass.external = retimed.toByteArray()

        val written = writeRawLibassExternalTrack(ass.handler, plain.toByteArray()) { true }

        assertFalse(written)
        assertArrayEquals(retimed.toByteArray(), ass.external)
    }

    @Test
    fun `a failed download falls back to the media reload path`() = runBlocking {
        val fixture = Fixture(FakeAss(), selected = subtitle)
        coEvery { any<PlayerRuntimeController>().downloadSubtitleBody(any(), any(), any()) } throws
            java.io.IOException("HTTP 503")

        fixture.controller.startLibassAddonSubtitle(subtitle)
        fixture.job?.join()

        verify(exactly = 1) { fixture.controller.attachAddonSubtitleViaMediaReload(subtitle) }
        assertNull(fixture.ass.external)
    }

    @Test
    fun `a failed download after the viewer picked another subtitle does not reload`() = runBlocking {
        val other = subtitle.copy(id = "sub-2", url = "https://subs.example/two.srt")
        val fixture = Fixture(FakeAss(), selected = other)
        coEvery { any<PlayerRuntimeController>().downloadSubtitleBody(any(), any(), any()) } throws
            java.io.IOException("HTTP 503")

        fixture.controller.startLibassAddonSubtitle(subtitle)
        fixture.job?.join()

        verify(exactly = 0) { fixture.controller.attachAddonSubtitleViaMediaReload(any()) }
    }

    @Test
    fun `reload decision needs the load to be current and the subtitle still selected`() {
        val url = subtitle.url
        assertTrue(shouldReloadAfterLibassDownloadFailure(isCurrent = true, selectedSubtitleUrl = url, subtitleUrl = url))
        assertFalse(shouldReloadAfterLibassDownloadFailure(isCurrent = false, selectedSubtitleUrl = url, subtitleUrl = url))
        assertFalse(shouldReloadAfterLibassDownloadFailure(isCurrent = true, selectedSubtitleUrl = null, subtitleUrl = url))
        assertFalse(
            shouldReloadAfterLibassDownloadFailure(isCurrent = true, selectedSubtitleUrl = "other", subtitleUrl = url),
        )
    }
}
