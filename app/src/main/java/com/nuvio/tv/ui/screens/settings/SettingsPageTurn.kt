package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp

/**
 * Builds a page of the menu a few rows per frame, from the top down, while the page before it is still shown. A page that
 * is one long section has every row in one list item, so all of them, those below the screen too, came in a single frame.
 */
@Stable
internal class SettingsPageTurn {
    private var asked = 0
    private var frames = 0
    private var idle = 0
    private var open by mutableIntStateOf(0)

    /** The rows that fit on the screen are there, or the page has none and has had its time. */
    var showable by mutableStateOf(false)
        private set

    fun place(): Int = asked++

    fun reached(place: Int): Boolean = place < open

    /** Everything at once: somebody goes into the page. */
    fun finish() {
        open = Int.MAX_VALUE
        showable = true
    }

    /** One frame's rows. True when nothing is left to do. */
    fun step(): Boolean {
        if (open == Int.MAX_VALUE) return true
        frames++
        if (asked > open) {
            open = minOf(open + ROWS_A_FRAME, asked)
            idle = 0
        } else {
            idle++
        }
        if (if (asked > 0) open >= minOf(asked, ROWS_ON_SCREEN) else frames >= WITHOUT_ROWS) showable = true
        if (idle >= IDLE_FRAMES) finish()
        return open == Int.MAX_VALUE
    }

    suspend fun run() {
        while (!step()) withFrameNanos { }
    }

    companion object {
        const val ROWS_A_FRAME = 2
        const val ROWS_ON_SCREEN = 10
        const val WITHOUT_ROWS = 6
        const val IDLE_FRAMES = 12
    }
}

/** The turn of the page being built, or null where rows are simply there. */
internal val LocalSettingsPageTurn = compositionLocalOf<SettingsPageTurn?> { null }

/** Whether this row may be built yet. Until then it draws a [SettingsRowStandIn]. */
@Composable
internal fun rememberRowTurn(): Boolean {
    val turn = LocalSettingsPageTurn.current ?: return true
    val reached by remember(turn) {
        val place = turn.place()
        derivedStateOf { turn.reached(place) }
    }
    return reached
}

@Composable
internal fun SettingsRowStandIn() = Spacer(Modifier.fillMaxWidth().height(if (isV2Settings()) 50.dp else 62.dp))

/** Measured, so that it is ready, and neither drawn nor reachable. */
internal fun Modifier.outOfSight(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) { }
}
