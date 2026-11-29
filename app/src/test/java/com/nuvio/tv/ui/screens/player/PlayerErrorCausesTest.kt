package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerErrorCausesTest {
    @Test
    fun httpAnswersMapToTheirCause() {
        assertEquals(PlayerErrorCause.Limit, PlayerErrorCauses.forHttpStatus(429))
        assertEquals(PlayerErrorCause.ServerRefused, PlayerErrorCauses.forHttpStatus(403))
        assertEquals(PlayerErrorCause.ServerRefused, PlayerErrorCauses.forHttpStatus(404))
        assertEquals(PlayerErrorCause.ServerRefused, PlayerErrorCauses.forHttpStatus(503))
        assertEquals(PlayerErrorCause.ServerRefused, PlayerErrorCauses.forHttpStatus(451))
        assertNull(PlayerErrorCauses.forHttpStatus(400))
        assertNull(PlayerErrorCauses.forHttpStatus(416))
        assertNull(PlayerErrorCauses.forHttpStatus(405))
        assertNull(PlayerErrorCauses.forHttpStatus(426))
        assertNull(PlayerErrorCauses.forHttpStatus(200))
        assertNull(PlayerErrorCauses.forHttpStatus(302))
    }

    @Test
    fun a416IsTheServersOnlyWhenArcAskedForNoRange() {
        val noRange = RefusalEvidence(rangeless416 = true)
        assertEquals(PlayerErrorCause.ServerRefused, PlayerErrorCauses.forHttpStatus(416, noRange))
        assertEquals(HttpCardText.Fault, httpCardText(416, noRange))
        assertTrue(OutsideFailureStreak.blocksSend(PlayerErrorCause.ServerRefused, 416))
        assertNull(PlayerErrorCauses.forHttpStatus(416, RefusalEvidence.NONE))
        assertNull(PlayerErrorCauses.forHttpStatus(416, RefusalEvidence(quietLongPause = true)))
        assertNull(PlayerErrorCauses.forHttpStatus(400, noRange))
    }

    @Test
    fun aRefusalAfterALongPauseIsAnExpiredLink() {
        val paused = RefusalEvidence(quietLongPause = true)
        assertEquals(PlayerErrorCause.ServerRefused, PlayerErrorCauses.forHttpStatus(400, paused))
        listOf(400, 401, 403, 410).forEach { assertEquals("HTTP $it", HttpCardText.Expired, httpCardText(it, paused)) }
        assertFalse(OutsideFailureStreak.blocksSend(PlayerErrorCause.ServerRefused, 400))
        listOf(401, 403, 410).forEach {
            assertTrue("HTTP $it", OutsideFailureStreak.blocksSend(PlayerErrorCause.ServerRefused, it))
        }

        assertNull(PlayerErrorCauses.forHttpStatus(400, RefusalEvidence.NONE))
        assertEquals(HttpCardText.Blocked, httpCardText(403))
        assertEquals(HttpCardText.Gone, httpCardText(410))
        assertEquals(HttpCardText.Expired, httpCardText(401))
        assertEquals(HttpCardText.Gone, httpCardText(404, paused))
        assertEquals(HttpCardText.Fault, httpCardText(500, paused))
        assertEquals(HttpCardText.Limit, httpCardText(429, paused))
    }

    @Test
    fun a428IsRefusedButKeepsSendAnd426StaysOpen() {
        assertEquals(PlayerErrorCause.ServerRefused, PlayerErrorCauses.forHttpStatus(428))
        assertEquals(HttpCardText.Blocked, httpCardText(428))
        assertFalse(OutsideFailureStreak.blocksSend(PlayerErrorCause.ServerRefused, 428))

        val everything = RefusalEvidence(rangeless416 = true, quietLongPause = true)
        assertNull(PlayerErrorCauses.forHttpStatus(426, everything))
        assertNull(PlayerErrorCauses.forHttpStatus(405, everything))
    }

    @Test
    fun aNameTheBoxCannotFindIsTheSourcesOnlyAtTheStartOnlineWithoutArcsDns() {
        fun sources(dns: Boolean = false, up: Boolean = true, picture: Boolean = false, own: Boolean = false) =
            PlayerErrorCauses.nameLookupIsTheSources(dns, up, picture, own)
        assertTrue(sources())
        assertFalse(sources(dns = true))
        assertFalse(sources(up = false))
        assertFalse(sources(picture = true))
        assertFalse(sources(own = true))

        val lookup = listOf("java.io.IOException", "java.net.UnknownHostException")
        assertTrue(PlayerErrorCauses.isNameNotFound(lookup, lookupIsTheSources = true))
        assertFalse(PlayerErrorCauses.isNameNotFound(lookup, lookupIsTheSources = false))
        assertFalse(PlayerErrorCauses.isNameNotFound(listOf("java.net.ConnectException"), lookupIsTheSources = true))
        assertFalse(PlayerErrorCauses.isNameNotFound(listOf("java.net.SocketTimeoutException"), lookupIsTheSources = true))
        assertFalse(PlayerErrorCauses.isNameNotFound(emptyList(), lookupIsTheSources = true))
        assertNull(PlayerErrorCauses.forLoadFailure(lookup, 25_000L))
    }

    @Test
    fun theNewRulesLeaveOutArcsOwnAddressAndThePauseRuleLeavesOutServersAndLive() {
        val seen = RefusalEvidence(rangeless416 = true, quietLongPause = true)
        assertEquals(seen, seen.forStream(ownAddress = false, serverOrLive = false))

        val serverOrLive = seen.forStream(ownAddress = false, serverOrLive = true)
        assertNull(PlayerErrorCauses.forHttpStatus(400, serverOrLive))
        assertEquals(HttpCardText.Blocked, httpCardText(403, serverOrLive))
        assertEquals(PlayerErrorCause.ServerRefused, PlayerErrorCauses.forHttpStatus(416, serverOrLive))

        val own = seen.forStream(ownAddress = true, serverOrLive = false)
        listOf(400, 416, 428).forEach { assertNull("HTTP $it", PlayerErrorCauses.forHttpStatus(it, own)) }
        assertEquals(HttpCardText.Blocked, httpCardText(403, own))
        assertEquals(PlayerErrorCause.ServerRefused, PlayerErrorCauses.forHttpStatus(404, own))
    }

    @Test
    fun loadFailuresNameTheServerOnlyWhenNothingArrived() {
        assertEquals(
            PlayerErrorCause.ServerUnreachable,
            PlayerErrorCauses.forLoadFailure(listOf("java.io.IOException", "java.net.UnknownHostException"), 0L)
        )
        assertEquals(PlayerErrorCause.ServerUnreachable, PlayerErrorCauses.forLoadFailure(listOf("java.net.ConnectException"), 0L))
        assertEquals(PlayerErrorCause.ServerSilent, PlayerErrorCauses.forLoadFailure(listOf("java.net.SocketTimeoutException"), 0L))
        assertEquals(PlayerErrorCause.ServerSilent, PlayerErrorCauses.forLoadFailure(listOf("java.net.SocketTimeoutException"), 25_000L))
        assertNull(PlayerErrorCauses.forLoadFailure(listOf("java.net.SocketTimeoutException"), 300_000L))
        assertNull(PlayerErrorCauses.forLoadFailure(listOf("java.net.ConnectException"), 25_000L))
        assertNull(PlayerErrorCauses.forLoadFailure(listOf("java.io.EOFException"), 0L))
        assertNull(PlayerErrorCauses.forLoadFailure(emptyList(), 0L))
    }

    @Test
    fun aSourceIsSlowOnlyWhenItDeliversLessThanTheFilmNeeds() {
        val film = PlayerErrorCauses.filmBitsPerSecond(12_000_000_000L, 120)!!
        assertEquals(13_333_333L, film)
        assertTrue(PlayerErrorCauses.isSlowSource(8_000_000L, 11_600L, film))
        assertFalse(PlayerErrorCauses.isSlowSource(40_000_000L, 11_600L, film))
        assertFalse(PlayerErrorCauses.isSlowSource(200_000L, 11_600L, film))
        assertFalse(PlayerErrorCauses.isSlowSource(8_000_000L, 3_000L, film))
        assertFalse(PlayerErrorCauses.isSlowSource(8_000_000L, 11_600L, null))
        assertNull(PlayerErrorCauses.filmBitsPerSecond(12_000_000_000L, 5))
        assertNull(PlayerErrorCauses.filmBitsPerSecond(null, 120))
    }

    @Test
    fun sizesAndRatesAreNumbersOnly() {
        assertEquals("25 KB", PlayerErrorCauses.sizeText(25_000L))
        assertEquals("8 MB", PlayerErrorCauses.sizeText(8_000_000L))
        assertEquals("1.2 GB", PlayerErrorCauses.sizeText(1_200_000_000L))
        assertEquals("5.5 Mbit/s", PlayerErrorCauses.rateText(PlayerErrorCauses.bitsPerSecond(8_000_000L, 11_600L)))
        assertEquals("13 Mbit/s", PlayerErrorCauses.rateText(13_333_333L))
    }

    @Test
    fun mpvConnectionFailuresNameTheServer() {
        assertEquals(PlayerErrorCause.ServerUnreachable, PlayerErrorCauses.forMpvLoadFailure("[ffmpeg] tcp: Connection refused"))
        assertEquals(PlayerErrorCause.ServerUnreachable, PlayerErrorCauses.forMpvLoadFailure("[ffmpeg] tls: Error in the pull function."))
        assertEquals(PlayerErrorCause.ServerUnreachable, PlayerErrorCauses.forMpvLoadFailure("[ffmpeg] Connection reset by peer"))
        assertNull(PlayerErrorCauses.forMpvLoadFailure("[ffmpeg] Invalid data found when processing input"))
        assertNull(PlayerErrorCauses.forMpvLoadFailure(null))
    }

    @Test
    fun formatSummaryUsesOnlyNumbersAndCodecNames() {
        assertEquals("7680 × 4320 · HEVC · 60 fps", PlayerErrorCauses.formatSummary(7680, 4320, "video/hevc", 60f))
        assertEquals("3840 × 2160 · AV1 · 23.98 fps", PlayerErrorCauses.formatSummary(3840, 2160, "video/av01", 23.976f))
        assertEquals("1920 × 1080", PlayerErrorCauses.formatSummary(1920, 1080, "video/unknown", -1f))
        assertEquals("Dolby Vision", PlayerErrorCauses.formatSummary(-1, -1, "video/dolby-vision", 0f))
        assertNull(PlayerErrorCauses.formatSummary(-1, -1, null, -1f))
    }

    @Test
    fun factsLineSkipsEmptyParts() {
        assertEquals("SELection · HTTP 500", PlayerErrorCauses.factsLine("SELection", null, " ", "HTTP 500"))
        assertNull(PlayerErrorCauses.factsLine(null, ""))
    }

    @Test
    fun aCardCountsOnlyWhileItsMessageIsOnScreen() {
        val card = PlayerErrorCard(PlayerErrorCause.NotVideo, "t", "m", null)
        assertEquals(card, card.matching("m"))
        assertNull(card.matching("other"))
        assertNull(card.matching(null))
        assertNull((null as PlayerErrorCard?).matching("m"))
    }

    @Test
    fun aNameLookupFailureWrappedByTheDataSourceStillNamesTheServer() {
        val wrapped = java.io.IOException(
            java.io.IOException(java.util.concurrent.ExecutionException(java.net.UnknownHostException("no address")))
        )
        val classes = PlayerErrorCauses.causeClasses(wrapped)
        assertEquals("java.net.UnknownHostException", classes.last())
        assertEquals(PlayerErrorCause.ServerUnreachable, PlayerErrorCauses.forLoadFailure(classes, 0L))
        assertNull(PlayerErrorCauses.forLoadFailure(PlayerErrorCauses.causeClasses(java.io.IOException("reset")), 0L))
    }
}
