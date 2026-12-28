package com.nuvio.tv.ui.light

import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlStateTest {
    @Test fun `a highlight that comes before anybody listens is seen, and goes when it leaves`() = runBlocking {
        val source = MutableInteractionSource()
        val state = ControlState(startsFocused = false)
        val focus = FocusInteraction.Focus()
        source.emit(focus)
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { state.follow(source) {} }
        yield()
        assertFalse("the interaction alone is lost", state.focused)
        var changes = 0
        state.arrived { changes++ }
        assertTrue(state.focused)
        state.arrived { changes++ }
        assertEquals("told once", 1, changes)
        source.emit(FocusInteraction.Unfocus(focus))
        yield()
        assertFalse(state.focused)
        listening.cancel()
    }

    @Test fun `the usual order still counts once`() = runBlocking {
        val source = MutableInteractionSource()
        val state = ControlState(startsFocused = false)
        var changes = 0
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { state.follow(source) { changes++ } }
        source.emit(FocusInteraction.Focus())
        yield()
        state.arrived { changes++ }
        assertTrue(state.focused)
        assertEquals(1, changes)
        listening.cancel()
    }
}
