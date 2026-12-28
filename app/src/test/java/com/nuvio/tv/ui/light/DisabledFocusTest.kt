package com.nuvio.tv.ui.light

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import com.nuvio.tv.domain.model.FocusStyle
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.arcControlSurface
import com.nuvio.tv.ui.v2.components.nuvioV2Focus
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** A control that has the focus but can't be pressed shows one edge, in its own shape, and no second body. */
class DisabledFocusTest {
    private class NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    private fun <T : Any> composed(value: @Composable () -> T): T {
        lateinit var result: T
        val recomposer = Recomposer(Dispatchers.Unconfined)
        val composition = Composition(NoNodes(), recomposer)
        composition.setContent { result = value() }
        composition.dispose()
        recomposer.cancel()
        return result
    }

    private val ring = Border(BorderStroke(2.dp, Color.Cyan))
    private val callers = Border(BorderStroke(2.dp, Color.Magenta), shape = RoundedCornerShape(4.dp))
    private val line = Border(BorderStroke(1.dp, Color.Gray), shape = RoundedCornerShape(4.dp))

    private fun defaults(): List<PerState<Border>> = listOf(
        composed { ButtonDefaults.border() }.states,
        composed { IconButtonDefaults.border() }.states,
        composed { ClickableSurfaceDefaults.border() }.states
    )

    @Test fun `where the look draws the focus there is no second edge`() {
        defaults().forEach { assertEquals(Border.None, disabledFocusBorder(it, ownFocus = true, ring)) }
        val withRing = composed { ButtonDefaults.border(focusedBorder = callers) }.states
        assertEquals(Border.None, disabledFocusBorder(withRing, ownFocus = true, ring))
    }

    @Test fun `a control without an edge of its own is still seen to have the focus`() {
        defaults().forEach { assertSame(ring, disabledFocusBorder(it, ownFocus = false, ring)) }
    }

    @Test fun `the caller's focus edge stays when disabled`() {
        val border = composed { ButtonDefaults.border(focusedBorder = callers) }.states
        assertEquals(callers, disabledFocusBorder(border, ownFocus = false, ring))
    }

    @Test fun `a line that is there at rest too does not count as the focus`() {
        val border = composed { ButtonDefaults.border(border = line) }.states
        assertSame(ring, disabledFocusBorder(border, ownFocus = false, ring))
    }

    @Test fun `an edge given for this state is kept`() {
        val given = composed { ButtonDefaults.border(focusedBorder = ring, focusedDisabledBorder = callers) }.states
        assertEquals(callers, disabledFocusBorder(given, ownFocus = true, ring))
        val none = composed { ButtonDefaults.border(focusedDisabledBorder = Border.None) }.states
        assertEquals(Border.None, disabledFocusBorder(none, ownFocus = false, ring))
    }

    @Test fun `the mark is found anywhere in the chain`() {
        assertFalse(Modifier.padding(1.dp).hasOwnFocus())
        assertTrue(Modifier.drawsOwnFocus().hasOwnFocus())
        assertTrue(Modifier.padding(1.dp).drawsOwnFocus().padding(2.dp).hasOwnFocus())
        assertFalse(Modifier.padding(1.dp).drawsOwnFocus(false).hasOwnFocus())
        assertTrue(Modifier.drawsOwnFocus(false).drawsOwnFocus(true).hasOwnFocus())
    }

    private fun Modifier.length() = foldIn(0) { n, _ -> n + 1 }

    /** A chain that gets longer with the focus has its nodes made anew at every key press. */
    @Test fun `the look's focus ring keeps the chain as long as it was`() {
        val context = mockk<Context>(relaxed = true)
        every { context.getSystemService(ActivityManager::class.java) } returns mockk<ActivityManager>(relaxed = true)
        fun ring(focused: Boolean) = composed {
            var made: Modifier = Modifier
            CompositionLocalProvider(
                LocalV2Appearance provides V2AppearancePreferences(focusStyle = FocusStyle.GLOW),
                LocalDensity provides Density(2f),
                LocalContext provides context
            ) { made = Modifier.nuvioV2Focus(focused, RoundedCornerShape(4.dp), swellOnPress = false) }
            made
        }
        assertEquals(ring(false).length(), ring(true).length())
        assertTrue(ring(true).hasOwnFocus())
        assertFalse(ring(false).hasOwnFocus())
    }

    @Test fun `a control in the Standard Look keeps its chain as long as it was`() {
        fun control(focused: Boolean) = composed {
            Modifier.arcControlSurface(focused, RoundedCornerShape(4.dp), Color.Gray, BorderStroke(1.dp, Color.White))
        }
        assertEquals(control(false).length(), control(true).length())
        assertTrue(control(true).hasOwnFocus())
        assertFalse(control(false).hasOwnFocus())
    }

    @Test fun `a control without a body shows none when disabled`() {
        val clear = Color.Transparent
        listOf(
            composed { ButtonDefaults.colors(containerColor = clear) }.container,
            composed { IconButtonDefaults.colors(containerColor = clear) }.container,
            composed { ClickableSurfaceDefaults.colors(containerColor = clear) }.container
        ).forEach {
            assertEquals(clear, it.disabled)
            assertEquals(clear, it.focusedDisabled)
        }
        assertNotEquals(clear, composed { ButtonDefaults.colors(containerColor = Color.Red) }.container.disabled)
    }

    @Test fun `a disabled button's text can be read`() {
        // The control dims its content to .64 with the focus and .48 without.
        assertEquals(.8f, composed { ButtonDefaults.colors() }.content.disabled.alpha, .01f)
    }
}
