package com.nuvio.tv.ui.screens.player

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpErrorCardTest {
    private val context = mockk<Context> {
        every { getString(any()) } returns "text"
        every { getString(any(), *anyVararg()) } returns "text with code"
    }

    @Test
    fun theCardCarriesItsStatusSoAServerFaultKeepsSend() {
        val streak = OutsideFailureStreak()
        listOf(500, 502, 503, 504).forEach { code ->
            val card = httpErrorCard(context, code, "Source")!!
            assertEquals(code, card.httpStatus)
            assertEquals(PlayerErrorCause.ServerRefused, card.cause)
            assertTrue("HTTP $code", card.applySendRule("addon:a", streak).sendAllowed)
        }
    }

    @Test
    fun aRefusalAndALimitStillLoseSend() {
        listOf(401, 403, 404, 410, 451, 429).forEach { code ->
            val card = httpErrorCard(context, code, "Source", fromWatchdog = true)!!
            assertEquals(code, card.httpStatus)
            assertFalse("HTTP $code", card.applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
        }
    }

    @Test
    fun aLinkThatRanOutInAPauseKeepsSendOnlyFor400() {
        val paused = RefusalEvidence(quietLongPause = true)
        val card = httpErrorCard(context, 400, "Source", evidence = paused)!!
        assertEquals(400, card.httpStatus)
        assertTrue(card.applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
        listOf(401, 403, 410).forEach { code ->
            val refused = httpErrorCard(context, code, "Source", evidence = paused)!!
            assertFalse("HTTP $code", refused.applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
        }
    }

    @Test
    fun a416WithoutARangeLosesSendAndA428KeepsIt() {
        val noRange = httpErrorCard(context, 416, "Source", evidence = RefusalEvidence(rangeless416 = true))!!
        assertFalse(noRange.applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
        assertTrue(httpErrorCard(context, 428, "Source")!!.applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
        assertNull(httpErrorCard(context, 428, "Source", evidence = RefusalEvidence(ownAddress = true)))
    }

    @Test
    fun answersThatCanBeArcsOwnGetNoCard() {
        listOf(400, 416, 426).forEach { assertNull("HTTP $it", httpErrorCard(context, it, "Source")) }
    }
}
