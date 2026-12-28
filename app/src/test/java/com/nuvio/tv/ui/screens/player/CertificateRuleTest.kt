package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.network.CertificateProblem
import com.nuvio.tv.core.network.StreamCertificateFacts
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CertificateRuleTest {
    private fun step(
        canAsk: Boolean = true,
        clockWrong: Boolean = false,
        allowedMeanwhile: Boolean = false,
        inBackground: Boolean = false,
        chosenByArc: Boolean = false,
        pictureShown: Boolean = false,
        declined: Boolean = false
    ) = CertificateRule.step(canAsk, clockWrong, allowedMeanwhile, inBackground, chosenByArc, pictureShown, declined)

    @Test
    fun aSourceTheViewerStartedIsAskedAboutOnce() {
        assertEquals(CertificateStep.ASK, step())
        assertEquals(CertificateStep.CARD, step(declined = true))
        assertEquals("without facts there is nothing to ask about", CertificateStep.CARD, step(canAsk = false))
    }

    @Test
    fun aSourceArcPickedGivesWayToTheNextOneUntilItHasShownAPicture() {
        assertEquals(CertificateStep.NEXT_SOURCE, step(chosenByArc = true))
        assertEquals(CertificateStep.NEXT_SOURCE, step(chosenByArc = true, declined = true))
        assertEquals(CertificateStep.ASK, step(chosenByArc = true, pictureShown = true))
    }

    @Test
    fun aWrongClockNeverBecomesTheQuestionButASourceArcPickedStillGivesWay() {
        listOf(false, true).forEach { declined ->
            assertEquals(CertificateStep.WRONG_CLOCK, step(clockWrong = true, declined = declined))
            assertEquals(CertificateStep.WRONG_CLOCK, step(clockWrong = true, chosenByArc = true, pictureShown = true, declined = declined))
            assertEquals(CertificateStep.NEXT_SOURCE, step(clockWrong = true, chosenByArc = true, declined = declined))
        }
    }

    @Test
    fun nothingIsAskedWhileTheViewerIsAway() {
        assertEquals(CertificateStep.WAIT, step(inBackground = true))
        assertEquals(CertificateStep.WAIT, step(inBackground = true, clockWrong = true))
        assertEquals(CertificateStep.WAIT, step(inBackground = true, chosenByArc = true))
    }

    @Test
    fun anAnswerReadAfterTheRefusalCounts() {
        assertEquals(CertificateStep.TRY_AGAIN, step(allowedMeanwhile = true))
    }

    @Test
    fun aSearchWithoutASourceAsksOnlyTheViewerWhoStartedThisTitle() {
        assertTrue(CertificateRule.asksAtEnd(startedByViewer = true, sameTitle = true, declined = false))
        assertFalse(CertificateRule.asksAtEnd(startedByViewer = false, sameTitle = true, declined = false))
        assertFalse(CertificateRule.asksAtEnd(startedByViewer = true, sameTitle = false, declined = false))
        assertFalse(CertificateRule.asksAtEnd(startedByViewer = true, sameTitle = true, declined = true))
    }

    private val question = CertificateQuestion(
        CertificateProblem.EXPIRED,
        StreamCertificateFacts("films.example", "ab".repeat(32), "CN=films.example", "CN=issuer", 1L, 2L),
        "My add-on"
    )

    @Test
    fun aQuestionBelongsToTheErrorItWasShownWith() {
        val asked = PlayerUiState(error = "refused").withCertificateQuestion(question)
        assertNotNull(asked.certificateQuestion.matching(asked.error))
        assertNull(asked.copy(error = null).run { certificateQuestion.matching(error) })
        assertNull(asked.copy(error = "something else").run { certificateQuestion.matching(error) })
        assertNull(asked.withCertificateQuestion(null).certificateQuestion)
    }

    @Test
    fun thePlayersStateNamesNobody() {
        val text = PlayerUiState(error = "refused").withCertificateQuestion(question).toString()
        listOf("films.example", "CN=", "abab", "My add-on").forEach { assertFalse(it, it in text) }
    }

    @Test
    fun aCertificateCardIsNoReasonForAReport() {
        assertTrue(OutsideFailureStreak.blocksSend(PlayerErrorCause.Certificate))
        assertTrue(OutsideFailureStreak.viewerSide(PlayerErrorCause.BoxClock))
        assertTrue(OutsideFailureStreak.blocksSend(PlayerErrorCause.BoxClock))
    }

    private fun source(name: String): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve("com/nuvio/tv/ui/screens/player/$name").readText()

    @Test
    fun theCertificateIsLookedAtBeforeRetriesAndOtherPlayers() {
        val handler = source("PlayerRuntimeControllerInitialization.kt").substringAfter("override fun onPlayerError(")
        val certificate = handler.indexOf("if (handleCertificateError(error)) return")
        assertTrue(certificate > 0)
        listOf(
            "holdFailoverCard(error, detailedError)", "handleNetworkDropError(", "attemptAutoRetry(",
            "maybeAutoSwitchInternalPlayerOnStartupError(", "switchToMpvForUnsupportedFormat("
        ).forEach { assertTrue(it, certificate < handler.indexOf(it)) }
        val mpv = source("PlayerRuntimeControllerMpvEvents.kt").substringAfter("fun PlayerRuntimeController.handleMpvPlaybackError(")
        val looked = mpv.indexOf("checksCertificateAfterMpvFailure")
        assertTrue(looked in 1 until mpv.indexOf("attemptMpvAutoRetry("))
        assertTrue(looked < mpv.indexOf("maybeAutoSwitchInternalPlayerOnStartupError("))
    }

    @Test
    fun aSourceThatPlayedEndsTheMatterOfOneRefusedBeforeIt() {
        val setter = source("PlayerRuntimeController.kt").substringAfter("internal var hasRenderedFirstFrame = false").take(300)
        assertTrue("if (value) certificateRefusedFirst = null" in setter)
    }

    @Test
    fun anEpisodeThatStartedByItselfStaysOneThroughTheSearch() {
        val fallback = source("PlayerRuntimeControllerSourceFallback.kt").substringAfter("switchToSourceStream(playable)").take(200)
        assertTrue("currentEpisodeAutoPlayed = startedByItself" in fallback)
        assertTrue("certificateRefusedFirst = refusedFirst" in fallback)
    }

    @Test
    fun aRefusedConnectionIsLoggedWithoutItsServer() {
        val events = source("PlaybackConnectionEvents.kt")
        assertTrue("if (isCertificateFault(ioe)) certificateRefused = true" in events.substringAfter("override fun connectFailed("))
        val logged = Regex("host=\\$(\\{[^}]*\\}|\\w+)").findAll(events).map { it.groupValues[1] }.toList()
        assertEquals(listOf("{hostForLog()}", "{hostForLog()}"), logged)
    }

    @Test
    fun aRefusedCertificateIsNotLoadedAgain() {
        val policy = source("PlayerMediaSourceFactory.kt").substringAfter("override fun getRetryDelayMsFor(")
        assertTrue(policy.indexOf("isCertificateFault(loadErrorInfo.exception)) return androidx.media3.common.C.TIME_UNSET") in
            1 until policy.indexOf("ProxyCardRule.stopsRetrying("))
    }

    @Test
    fun whatIsLoggedAboutACertificateNamesNobody() {
        val flow = source("PlayerRuntimeControllerCertificate.kt")
        val logged = Regex("logCertificate\\((\".*\")\\)").findAll(flow).map { it.groupValues[1] }.toList()
        assertEquals(4, logged.size)
        logged.forEach { line ->
            listOf("Url", "facts", "site", "sourceName", "fingerprint", "message").forEach { assertFalse(line, it in line) }
        }
    }
}
