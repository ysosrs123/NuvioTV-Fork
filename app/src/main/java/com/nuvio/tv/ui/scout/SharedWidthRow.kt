package com.nuvio.tv.ui.scout

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

/**
 * Widths for buttons side by side: the same for all while each has room for its text, else each what it needs and an
 * equal part of what is left. When even that doesn't fit, only the widest give way.
 */
internal fun sharedWidths(needs: List<Int>, room: Int): List<Int> {
    if (needs.isEmpty() || room <= 0) return needs.map { 0 }
    val each = room / needs.size
    if (needs.all { it <= each }) return needs.map { each }
    val spare = room - needs.sum()
    if (spare >= 0) return needs.map { it + spare / needs.size }
    var left = room
    val widths = IntArray(needs.size)
    needs.withIndex().sortedBy { it.value }.forEachIndexed { done, (index, need) ->
        widths[index] = need.coerceAtMost(left / (needs.size - done))
        left -= widths[index]
    }
    return widths.toList()
}

/** A full-width row of buttons that shares its width by [sharedWidths]. */
@Composable
internal fun SharedWidthRow(spacing: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val room = constraints.maxWidth - gap * (measurables.size - 1).coerceAtLeast(0)
        val widths = sharedWidths(measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }, room)
        val placeables = measurables.mapIndexed { i, child -> child.measure(Constraints(minWidth = widths[i], maxWidth = widths[i], maxHeight = constraints.maxHeight)) }
        val height = placeables.maxOfOrNull { it.height } ?: 0
        layout(constraints.maxWidth, height) {
            var x = 0
            placeables.forEach {
                it.placeRelative(x, (height - it.height) / 2)
                x += it.width + gap
            }
        }
    }
}
