package com.nuvio.tv.ui.screens.scout

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TasteRowSaverTest {
    private val dispatcher = StandardTestDispatcher()
    private val test = TestScope(dispatcher)
    private val saved = mutableListOf<TasteRowChoice>()

    private fun saver(screen: CoroutineScope, closing: CoroutineScope) =
        TasteRowSaver(screen, closing, 1_000L) { saved += it }

    @Test
    fun `a row rested on for a second is saved once`() {
        val screen = CoroutineScope(SupervisorJob() + dispatcher)
        val saver = saver(screen, CoroutineScope(SupervisorJob() + dispatcher))
        saver.choose(TasteRowChoice(1, "directors"))
        test.advanceTimeBy(1_001L)
        test.runCurrent()
        saver.close()
        test.runCurrent()
        assertEquals(listOf(TasteRowChoice(1, "directors")), saved)
    }

    @Test
    fun `moving on before the rest is over saves only the last row`() {
        val screen = CoroutineScope(SupervisorJob() + dispatcher)
        val saver = saver(screen, CoroutineScope(SupervisorJob() + dispatcher))
        saver.choose(TasteRowChoice(1, "directors"))
        test.advanceTimeBy(500L)
        saver.choose(TasteRowChoice(1, "actors"))
        test.advanceTimeBy(1_001L)
        test.runCurrent()
        assertEquals(listOf(TasteRowChoice(1, "actors")), saved)
    }

    @Test
    fun `Back within a second still saves the choice, for the profile that made it`() {
        val screen = CoroutineScope(SupervisorJob() + dispatcher)
        val saver = saver(screen, CoroutineScope(SupervisorJob() + dispatcher))
        saver.choose(TasteRowChoice(2, "actors"))
        test.advanceTimeBy(300L)
        // The screen's scope is cancelled before it is cleared, as viewModelScope is.
        screen.cancel()
        saver.close()
        test.runCurrent()
        assertEquals(listOf(TasteRowChoice(2, "actors")), saved)
        assertNull(saver.pending)
    }
}
