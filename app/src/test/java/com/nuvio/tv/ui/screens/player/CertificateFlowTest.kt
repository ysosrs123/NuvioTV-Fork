package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.network.AllowedStreamCertificates
import com.nuvio.tv.core.network.CertificateProblem
import com.nuvio.tv.core.network.StreamCertificateException
import com.nuvio.tv.core.network.StreamCertificateFacts
import com.nuvio.tv.core.network.StreamTrust
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.domain.model.Stream
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CertificateFlowTest {
    private val url = "https://user.films.example/film.mkv"
    private val print = "ab".repeat(32)
    private val facts = StreamCertificateFacts("films.example", print, "CN=films.example", "CN=issuer", 1L, 2L)
    private val certificates = AllowedStreamCertificates({ null }, { true }, Dispatchers.Unconfined)
    private val state = MutableStateFlow(PlayerUiState())
    private val declined = mutableSetOf<Pair<String, String>>()
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)

    private fun controller(engine: InternalPlayerEngine, picture: Boolean = false) = mockk<PlayerRuntimeController>(relaxed = true) {
        every { scope } returns this@CertificateFlowTest.scope
        every { _uiState } returns state
        every { currentInternalPlayerEngine } returns engine
        every { currentStreamUrl } returns url
        every { hasRenderedFirstFrame } returns picture
        every { exitPlaybackSnapshot } returns null
        every { mpvLastRequestedStartUrl } returns url
        every { mpvLastRequestedStartPositionMs } returns 1_234_000L
        every { mpvView } returns mockk(relaxed = true) { every { currentPositionMs() } returns if (picture) 1_300_000L else 0L }
        every { declinedCertificates } returns declined
        every { allowedServerUrls } returns mutableSetOf()
        every { deadSourceStreamUrls } returns mutableSetOf()
        every { certificateAnswerJob } returns null
    }

    private fun ask(controller: PlayerRuntimeController): CertificateQuestion {
        state.value = PlayerUiState(error = "refused")
            .withCertificateQuestion(CertificateQuestion(CertificateProblem.UNTRUSTED, facts, "My add-on"))
        val question = state.value.certificateQuestion!!
        val source = CertificateRefusedSource(question, null, url, mockk<Stream>(relaxed = true))
        every { controller.certificateAsked } returns source
        return question
    }

    @Before
    fun attach() {
        StreamTrust.attach(certificates, null)
        mockkStatic(EVENTS)
        every { any<PlayerRuntimeController>().onEvent(any(), any()) } just Runs
    }

    @After
    fun detach() {
        unmockkStatic(EVENTS)
        StreamTrust.attach(null, null)
    }

    @Test
    fun aFilmLibmpvCouldNotStartGoesOnAtItsOwnPlaceAfterTheAnswer() {
        val controller = controller(InternalPlayerEngine.MVP_PLAYER)
        controller.answerCertificateQuestion(ask(controller), playAnyway = true)
        assertTrue(certificates.allows(print, "other.films.example"))
        assertFalse(certificates.allows(print, "films.test"))
        assertEquals(1_234_000L, state.value.pendingSeekPosition)
        verify(exactly = 1) { controller.onEvent(PlayerEvent.OnRetry, any()) }
    }

    @Test
    fun aServerOnlyTheAnswerLetsThroughStartsInTheMainPlayerAtOnce() {
        val urls = mutableSetOf<String>()
        val fallback = mutableSetOf<String>()
        val controller = controller(InternalPlayerEngine.EXOPLAYER)
        every { controller.allowedServerUrls } returns urls
        every { controller.mpvFormatFallbackStreamUrls } returns fallback
        val needsAnswer = { host: String -> host == "user.films.example" }

        assertFalse(controller.allowedServerNeedsMainPlayer(url) { false })
        assertFalse(controller.allowedServerNeedsMainPlayer("https://films.test/film.mkv", needsAnswer))
        assertFalse(controller.allowedServerNeedsMainPlayer("http://user.films.example/film.mkv", needsAnswer))
        assertTrue(urls.isEmpty())

        assertTrue(controller.allowedServerNeedsMainPlayer(url, needsAnswer))
        assertEquals("so a later failure in Libmpv shows the card, not another start", setOf(url), urls)

        fallback += url
        assertFalse("the main player couldn't play it", controller.allowedServerNeedsMainPlayer(url, needsAnswer))
    }

    @Test
    fun aFilmThatWasPlayingGoesOnWhereItStopped() {
        val controller = controller(InternalPlayerEngine.MVP_PLAYER, picture = true)
        controller.answerCertificateQuestion(ask(controller), playAnyway = true)
        assertEquals(1_300_000L, state.value.pendingSeekPosition)
    }

    @Test
    fun aJumpDuringTheStartCountsMoreThanTheOldPlace() {
        val controller = controller(InternalPlayerEngine.MVP_PLAYER)
        val question = ask(controller)
        state.value = state.value.copy(pendingSeekPosition = 50_000L)
        controller.answerCertificateQuestion(question, playAnyway = true)
        assertEquals(50_000L, state.value.pendingSeekPosition)
    }

    @Test
    fun aRefusalWhileTheViewerIsAwayKeepsThePlace() {
        val controller = controller(InternalPlayerEngine.MVP_PLAYER)
        every { controller.isInBackground } returns true
        val scope = CoroutineScope(Job().apply { cancel() })
        every { controller.scope } returns scope
        assertTrue(controller.handleCertificateError(StreamCertificateException(CertificateProblem.UNTRUSTED, facts, false)))
        verify { controller.backgroundCrashSavedPositionMs = 1_234_000L }
        verify { controller.pendingBackgroundCrashRecovery = true }
    }

    @Test
    fun noMeansNoForThisCertificateAtThisSite() {
        val controller = controller(InternalPlayerEngine.EXOPLAYER)
        controller.answerCertificateQuestion(ask(controller), playAnyway = false)
        assertEquals(setOf(print to "films.example"), declined)
        assertTrue(certificates.entries.value.isEmpty())
        assertNull(state.value.certificateQuestion)
        assertEquals("refused", state.value.error)
        verify(exactly = 0) { controller.onEvent(any(), any()) }
    }

    @Test
    fun anAnswerToAQuestionNoLongerOpenIsDropped() {
        val controller = controller(InternalPlayerEngine.EXOPLAYER)
        val question = ask(controller)
        state.value = state.value.copy(error = "something else")
        controller.answerCertificateQuestion(question, playAnyway = true)
        assertTrue(certificates.entries.value.isEmpty())
        verify(exactly = 0) { controller.onEvent(any(), any()) }
    }

    private companion object {
        const val EVENTS = "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerPlaybackEventsKt"
    }
}
