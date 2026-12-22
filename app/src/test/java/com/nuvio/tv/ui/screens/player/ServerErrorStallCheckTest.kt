package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerErrorStallCheckTest {

    @Test
    fun threeServerErrorsInARowWithNoDataNameTheLastStatus() {
        val watch = ConnectWatch()
        watch.onAnswer(500, 2_000L)
        watch.onAnswer(502, 3_000L)
        assertNull(watch.serverErrorSince(1_000L))
        watch.onAnswer(502, 4_000L)
        assertEquals(502, watch.serverErrorSince(1_000L))
    }

    @Test
    fun dataInBetweenStartsTheCountAgain() {
        val watch = ConnectWatch()
        watch.onAnswer(500, 2_000L)
        watch.onAnswer(500, 3_000L)
        watch.onAnswer(206, 3_500L)
        watch.onAnswer(500, 4_000L)
        watch.onAnswer(500, 5_000L)
        assertNull(watch.serverErrorSince(1_000L))
    }

    @Test
    fun errorsFromBeforeTheStallDoNotCount() {
        val watch = ConnectWatch()
        repeat(3) { watch.onAnswer(503, 2_000L + it) }
        assertNull(watch.serverErrorSince(10_000L))
        watch.reset()
        assertNull(watch.serverErrorSince(1_000L))
    }

    @Test
    fun refusalsAndRedirectsAreNotServerErrors() {
        val watch = ConnectWatch()
        listOf(404, 403, 302, 416).forEachIndexed { i, code -> watch.onAnswer(code, 2_000L + i) }
        assertNull(watch.serverErrorSince(1_000L))
    }

    @Test
    fun theCheckWaitsForTheStallTimeAndAServerError() {
        val since = 10_000L
        val late = since + PlayerErrorCauses.STALL_CHECK_MS
        assertTrue(PlayerErrorCauses.stallIsServerError(true, since, late, 502))
        assertFalse(PlayerErrorCauses.stallIsServerError(true, since, late - 1, 502))
        assertFalse(PlayerErrorCauses.stallIsServerError(false, since, late, 502))
        assertFalse(PlayerErrorCauses.stallIsServerError(true, since, late, null))
        assertFalse(PlayerErrorCauses.stallIsServerError(true, 0L, late, 502))
    }
}
