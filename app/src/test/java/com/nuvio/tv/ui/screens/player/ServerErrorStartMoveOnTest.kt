package com.nuvio.tv.ui.screens.player

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerErrorStartMoveOnTest {

    private val badStatus = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS

    private fun movesOn(
        httpStatus: Int? = 500,
        errorCode: Int = badStatus,
        retryAfter: String? = null,
        chosenByArc: Boolean = true,
        firstFrameRendered: Boolean = false,
        nextSourceStarts: Boolean = true,
        asked: (() -> Unit)? = null
    ): Boolean = ServerErrorStartMoveOn.movesOn(errorCode, httpStatus, retryAfter, chosenByArc, firstFrameRendered) {
        asked?.invoke()
        nextSourceStarts
    }

    @Test
    fun `a 500 on the source Arc chose moves to the next source before the first picture`() {
        assertTrue(movesOn(httpStatus = 500))
    }

    @Test
    fun `502 503 and 504 move on too`() {
        assertTrue(movesOn(httpStatus = 502))
        assertTrue(movesOn(httpStatus = 503))
        assertTrue(movesOn(httpStatus = 504))
    }

    @Test
    fun `a source the viewer picked keeps the card and no other source is asked for`() {
        var asked = 0
        assertFalse(movesOn(chosenByArc = false) { asked++ })
        assertEquals(0, asked)
    }

    @Test
    fun `after the first picture nothing changes`() {
        var asked = 0
        assertFalse(movesOn(firstFrameRendered = true) { asked++ })
        assertEquals(0, asked)
    }

    @Test
    fun `a 503 that names a wait stays with the rate limit handling`() {
        assertFalse(movesOn(httpStatus = 503, retryAfter = "30"))
        assertFalse(movesOn(httpStatus = 503, retryAfter = "Wed, 21 Oct 2026 07:28:00 GMT"))
        assertTrue(movesOn(httpStatus = 503, retryAfter = " "))
        assertTrue(movesOn(httpStatus = 500, retryAfter = "30"))
    }

    @Test
    fun `client errors and rate limits are left alone`() {
        for (status in listOf(400, 401, 403, 404, 410, 416, 429)) {
            assertFalse("status $status", movesOn(httpStatus = status))
        }
    }

    @Test
    fun `other server statuses and errors without a status are left alone`() {
        assertFalse(movesOn(httpStatus = 501))
        assertFalse(movesOn(httpStatus = 507))
        assertFalse(movesOn(httpStatus = null))
        assertFalse(movesOn(errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
    }

    @Test
    fun `with no source left the caller goes on to the card`() {
        var asked = 0
        assertFalse(movesOn(nextSourceStarts = false) { asked++ })
        assertEquals(1, asked)
    }
}
