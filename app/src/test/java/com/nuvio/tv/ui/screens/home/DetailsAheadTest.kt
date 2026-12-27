package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.screens.home.DetailsAhead.Title
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DetailsAheadTest {
    private val silo = Title("series", "tt14688458")
    private val ballard = Title("series", "tt26676904")
    private val asked = mutableListOf<String>()

    private fun TestScope.ahead(
        addon: suspend (Title) -> Unit = { asked += "addon ${it.id}" },
        tmdb: suspend (Title) -> Unit = { asked += "tmdb ${it.id}" }
    ) = DetailsAhead(backgroundScope, listOf(addon, tmdb))

    @Test fun `a card at rest is asked for once, at the add-on and at TMDB`() = runTest {
        val ahead = ahead()
        ahead.onCardSettled(silo, 750)
        advanceTimeBy(749)
        assertTrue(asked.isEmpty())
        advanceTimeBy(2)
        ahead.onCardSettled(silo, 750)
        runCurrent()
        assertEquals(listOf("addon ${silo.id}", "tmdb ${silo.id}"), asked)
    }

    @Test fun `TMDB does not wait for a slow add-on`() = runTest {
        val ahead = ahead(addon = { awaitCancellation() })
        ahead.onCardSettled(silo, 750)
        advanceTimeBy(800)
        assertEquals(listOf("tmdb ${silo.id}"), asked)
    }

    @Test fun `a card passed over is never asked for`() = runTest {
        val ahead = ahead()
        ahead.onCardSettled(silo, 750)
        advanceTimeBy(700)
        ahead.onFocusMoved()
        advanceUntilIdle()
        advanceTimeBy(5_000)
        assertTrue(asked.isEmpty())
    }

    @Test fun `one title at a time, the next stops the one before`() = runTest {
        var stopped = false
        val ahead = ahead(addon = {
            asked += "addon ${it.id}"
            if (it == silo) try { awaitCancellation() } finally { stopped = true }
        })
        ahead.onCardSettled(silo, 750)
        advanceTimeBy(1_000)
        ahead.onCardSettled(ballard, 750)
        advanceTimeBy(1_000)
        assertTrue(stopped)
        assertEquals(listOf("addon ${silo.id}", "tmdb ${silo.id}", "addon ${ballard.id}", "tmdb ${ballard.id}"), asked)
    }

    @Test fun `a poster stops the card before it and is known as resting until focus moves`() = runTest {
        val ahead = ahead()
        ahead.onCardSettled(silo, 750)
        advanceTimeBy(500)
        ahead.onPosterSettled(ballard)
        advanceTimeBy(5_000)
        assertTrue(asked.isEmpty())
        assertTrue(ahead.restsOn(ballard))
        assertFalse(ahead.restsOn(silo))
        ahead.onFocusMoved()
        assertFalse(ahead.restsOn(ballard))
    }

    @Test fun `leaving Home before the rest is over asks for nothing`() = runTest {
        val ahead = ahead()
        ahead.onCardSettled(silo, 750)
        ahead.setHomeInFront(false)
        advanceTimeBy(5_000)
        ahead.onCardSettled(ballard, 750)
        ahead.onPosterSettled(ballard)
        advanceTimeBy(5_000)
        assertTrue(asked.isEmpty())
        assertFalse(ahead.restsOn(ballard))
    }

    @Test fun `leaving Home lets requests under way end`() = runTest {
        val answer = CompletableDeferred<Unit>()
        var ended = false
        val ahead = ahead(addon = { answer.await(); ended = true })
        ahead.onCardSettled(silo, 750)
        advanceTimeBy(1_000)
        ahead.setHomeInFront(false)
        answer.complete(Unit)
        advanceTimeBy(1_000)
        assertTrue(ended)
        assertEquals(listOf("tmdb ${silo.id}"), asked)
    }

    @Test fun `a card visited again after a round through its page is asked for again`() = runTest {
        val ahead = ahead()
        repeat(2) {
            ahead.setHomeInFront(true)
            ahead.onCardSettled(silo, 750)
            advanceTimeBy(1_000)
            ahead.setHomeInFront(false)
        }
        assertEquals(4, asked.size)
    }

    @Test fun `an add-on that fails does not keep TMDB away`() = runTest {
        val ahead = ahead(addon = { error("offline") })
        ahead.onCardSettled(silo, 750)
        advanceTimeBy(1_000)
        assertEquals(listOf("tmdb ${silo.id}"), asked)
    }
}
