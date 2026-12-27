package com.nuvio.tv.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Measured
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt

private data class BodyPart(
    val weight: Float = 0f,
    val fill: Boolean = true,
    val align: Alignment.Horizontal? = null,
    val buttons: Boolean = false,
    val longText: Boolean = false
)

private class PartModifier(private val change: BodyPart.() -> BodyPart) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = ((parentData as? BodyPart) ?: BodyPart()).change()
}

/** The row of buttons at the end of a pop-up: it gets its room first, so it stays in view however tall the rest is. */
internal fun Modifier.dialogButtons(): Modifier = then(PartModifier { copy(buttons = true) })

/** The pop-up's own explanation: when the pop-up is full it is the part that shrinks, and it can be scrolled. */
internal fun Modifier.dialogLongText(): Modifier = then(PartModifier { copy(longText = true) })

private object BodyScope : ColumnScope {
    override fun Modifier.weight(weight: Float, fill: Boolean): Modifier = then(PartModifier { copy(weight = weight, fill = fill) })
    override fun Modifier.align(alignment: Alignment.Horizontal): Modifier = then(PartModifier { copy(align = alignment) })
    override fun Modifier.alignBy(alignmentLine: VerticalAlignmentLine): Modifier = this
    override fun Modifier.alignBy(alignmentLineBlock: (Measured) -> Int): Modifier = this
}

private val Measurable.part: BodyPart get() = parentData as? BodyPart ?: BodyPart()

/** The height a full pop-up keeps for its explanation, and for a list that fills what is left. */
private val LongTextLeast = 96.dp
private val ListLeast = 160.dp

/**
 * A column that looks like any other while everything fits. When it doesn't, the buttons are measured first, then what
 * stands between, and a long explanation takes what is left.
 */
@Composable
internal fun DialogBody(spacing: Dp, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Layout(content = { BodyScope.content() }, modifier = modifier) { parts, constraints ->
        val gap = spacing.roundToPx()
        val gaps = gap * max(0, parts.size - 1)
        val loose = Constraints(maxWidth = constraints.maxWidth)
        val placed = arrayOfNulls<Placeable>(parts.size)
        var left = if (constraints.hasBoundedHeight) max(0, constraints.maxHeight - gaps) else Constraints.Infinity
        fun measure(i: Int, keep: Int = 0) {
            val room = if (left == Constraints.Infinity) left else max(0, left - keep)
            val part = parts[i].measure(loose.copy(maxHeight = room))
            placed[i] = part
            if (left != Constraints.Infinity) left = max(0, left - part.height)
        }
        val text = parts.indexOfFirst { it.part.longText }
        val weighted = parts.indices.filter { parts[it].part.weight > 0f && left != Constraints.Infinity }
        parts.indices.filter { parts[it].part.buttons }.forEach { measure(it) }
        val between = parts.indices.filter { placed[it] == null && it != text && it !in weighted }
        // A short explanation has its place in the order; only a long one waits and takes what is left.
        val least = LongTextLeast.roundToPx()
        val long = text >= 0 && parts[text].maxIntrinsicHeight(constraints.maxWidth) > least
        parts.indices.filter { it in between || (it == text && !long) }.forEach { measure(it, keep = if (long && it > text) least else 0) }
        if (long) measure(text, keep = if (weighted.isEmpty()) 0 else ListLeast.roundToPx())
        val total = weighted.sumOf { parts[it].part.weight.toDouble() }
        val shared = left
        weighted.forEach { i ->
            val part = parts[i].part
            val share = (shared * part.weight / total).roundToInt()
            placed[i] = parts[i].measure(loose.copy(minHeight = if (part.fill) share else 0, maxHeight = share))
        }
        val width = max(constraints.minWidth, placed.maxOfOrNull { it?.width ?: 0 } ?: 0)
        val height = constraints.constrainHeight(placed.sumOf { it?.height ?: 0 } + gaps)
        layout(width, height) {
            var y = 0
            placed.forEachIndexed { i, part ->
                part ?: return@forEachIndexed
                part.place((parts[i].part.align ?: Alignment.Start).align(part.width, width, layoutDirection), y)
                y += part.height + gap
            }
        }
    }
}

private fun Constraints.constrainHeight(height: Int): Int = height.coerceIn(minHeight, if (hasBoundedHeight) maxHeight else Int.MAX_VALUE)

/** Up and Down scroll a pop-up's long text when there is no button left to move to. */
internal fun scrollDialogText(event: KeyEvent, text: ScrollState, step: Float, focus: FocusManager): Boolean {
    val down = event.key == Key.DirectionDown
    if (text.maxValue == 0 || text.maxValue == Int.MAX_VALUE || event.type != KeyEventType.KeyDown || !(down || event.key == Key.DirectionUp)) return false
    if (!focus.moveFocus(if (down) FocusDirection.Down else FocusDirection.Up)) text.dispatchRawDelta(if (down) step else -step)
    return true
}
