package com.nuvio.tv.ui.light

import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import kotlin.math.ceil

/*
 * A changing value handed over as a function is read while drawing or measuring, so it repaints instead of rebuilding.
 */

fun Modifier.paintedFill(color: () -> Color): Modifier = paintedFill(RectangleShape, color)

fun Modifier.paintedFill(shape: Shape, color: () -> Color): Modifier = this then PaintedFillElement(shape, color)

/** `Modifier.border` for a line whose colour fades; [shape] is a rectangle or has four equal corners. */
fun Modifier.paintedLine(width: Dp, shape: Shape, color: () -> Color): Modifier = drawWithCache {
    val line = ceil(width.toPx())
    val corner = (shape.createOutline(size, layoutDirection, this) as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
    onDrawWithContent {
        drawContent()
        val ink = color()
        if (line > 0f && ink.alpha > 0f) drawRoundRect(
            color = ink,
            topLeft = Offset(line / 2, line / 2),
            size = Size(size.width - line, size.height - line),
            cornerRadius = CornerRadius((corner - line / 2).coerceAtLeast(0f)),
            style = Stroke(line)
        )
    }
}

/** `Modifier.border` for a line whose width moves; [shape] as in the other [paintedLine]. */
fun Modifier.paintedLine(shape: Shape, brush: () -> Brush, width: () -> Dp): Modifier = drawWithCache {
    val corner = (shape.createOutline(size, layoutDirection, this) as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
    onDrawWithContent {
        drawContent()
        val line = ceil(width().toPx()).coerceAtLeast(1f)
        drawRoundRect(
            brush = brush(),
            topLeft = Offset(line / 2, line / 2),
            size = Size(size.width - line, size.height - line),
            cornerRadius = CornerRadius((corner - line / 2).coerceAtLeast(0f)),
            style = Stroke(line)
        )
    }
}

/** `Modifier.width` for a width that moves. */
fun Modifier.movingWidth(width: () -> Dp): Modifier = this then MovingSizeElement(width, vertical = false)

/** `Modifier.height` for a height that moves. */
fun Modifier.movingHeight(height: () -> Dp): Modifier = this then MovingSizeElement(height, vertical = true)

// Elements that compare equal, so an unchanged row or button is still skipped.
private data class PaintedFillElement(val shape: Shape, val color: () -> Color) : ModifierNodeElement<PaintedFillNode>() {
    override fun create() = PaintedFillNode(shape, color)

    override fun update(node: PaintedFillNode) {
        node.shape = shape
        node.color = color
    }
}

private class PaintedFillNode(var shape: Shape, var color: () -> Color) : DrawModifierNode, Modifier.Node() {
    private val outline = OutlineCache()

    override fun ContentDrawScope.draw() {
        val fill = color()
        if (fill.alpha > 0f) drawOutline(outline.get(shape, size, layoutDirection, this), fill)
        drawContent()
    }
}

private data class MovingSizeElement(val size: () -> Dp, val vertical: Boolean) : ModifierNodeElement<MovingSizeNode>() {
    override fun create() = MovingSizeNode(size, vertical)

    override fun update(node: MovingSizeNode) {
        node.size = size
        node.vertical = vertical
    }
}

private class MovingSizeNode(var size: () -> Dp, var vertical: Boolean) : LayoutModifierNode, Modifier.Node() {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val wanted = size().roundToPx()
        val placeable = measurable.measure(
            if (vertical) wanted.coerceIn(constraints.minHeight, constraints.maxHeight).let { constraints.copy(minHeight = it, maxHeight = it) }
            else wanted.coerceIn(constraints.minWidth, constraints.maxWidth).let { constraints.copy(minWidth = it, maxWidth = it) }
        )
        return layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

@Composable
fun PaintedText(
    text: String,
    style: TextStyle,
    color: () -> Color,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip
) = BasicText(text, modifier, style, overflow = overflow, maxLines = maxLines, color = ColorProducer { color() })

@Composable
fun PaintedIcon(painter: Painter, tint: () -> Color, modifier: Modifier = Modifier) =
    Box(modifier.drawBehind { with(painter) { draw(size, colorFilter = ColorFilter.tint(tint())) } })
