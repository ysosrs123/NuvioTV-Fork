package com.nuvio.tv.ui.v2.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import com.nuvio.tv.ui.light.FOCUS_AWAITED_FRAMES
import com.nuvio.tv.ui.light.LocalStartsFocused
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance

/**
 * Adds shared V2 decoration to an existing control without replacing its key/click handling. [stone] gives it Obsidian's
 * cut stone, as [NuvioActionPill] has, for a control that stands among those; the other looks are the same either way.
 * [overFilm] is for the player's own buttons.
 */
@Composable
fun Modifier.nuvioControlSurface(shape: Shape, hasLabel: Boolean = false, stone: Boolean = false, overFilm: Boolean = false): Modifier {
    if (LocalV2Appearance.current == null) return this
    val startsFocused = LocalStartsFocused.current
    var focused by remember { mutableStateOf(startsFocused) }
    // Focus reaches a control that starts focused a moment after its first frame; until then it isn't lost.
    val awaited = remember { booleanArrayOf(startsFocused) }
    val tracked = onFocusChanged {
        if (it.isFocused) awaited[0] = false
        if (!awaited[0]) focused = it.isFocused
    }
    if (startsFocused) LaunchedEffect(Unit) {
        repeat(FOCUS_AWAITED_FRAMES) { withFrameNanos { } }
        if (awaited[0]) {
            awaited[0] = false
            focused = false
        }
    }
    // Pure Black: a control with a text label is its own pale pill when focused, with no ring; icon-only controls keep the ring.
    if (hasLabel && arcShowsPill(focused)) return tracked
    val ringed = tracked.nuvioV2Focus(focused, shape, stationary = true)
    return if (stone && arcLook() == ArcLook.OBSIDIAN) ringed.arcControl(focused, shape, Color.Transparent)
        else ringed.nuvioGlass(GlassRole.CONTROL, focused, shape, overFilm = overFilm)
}
