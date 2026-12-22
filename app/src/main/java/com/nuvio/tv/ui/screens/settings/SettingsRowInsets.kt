package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.offset
import kotlin.math.sqrt

/**
 * The side padding that keeps a row's text clear of its rounded ends: the first of [steps] (the row's usual padding)
 * unless the corners reach further in, as they do on a tall pill, then the next step that clears them. The text starts
 * [textInset] in from the top and bottom edges and the focus ring is [ring] wide. All values in one unit.
 */
internal fun settingsRowSidePadding(height: Float, corner: Float, textInset: Float, ring: Float, steps: List<Float>): Float {
    val radius = minOf(corner, height / 2f)
    val rise = radius - textInset
    val reach = if (rise <= 0f) 0f else radius - sqrt(radius * radius - rise * rise)
    val needed = reach + ring
    return steps.firstOrNull { it >= needed } ?: steps.last()
}

/** Pads a row by [vertical] and by the first of [sideSteps] that keeps its text clear of [shape]'s ends and the ring. */
internal fun Modifier.settingsRowPadding(shape: RoundedCornerShape, vertical: Dp, sideSteps: List<Dp>, ring: Dp): Modifier =
    layout { measurable, constraints -> measureSettingsRow(measurable, constraints, shape, vertical, sideSteps, ring) }

/** Asks for the row's height before measuring it, so the padding is right the first time the row is drawn. */
internal fun MeasureScope.measureSettingsRow(
    measurable: Measurable,
    constraints: Constraints,
    shape: RoundedCornerShape,
    vertical: Dp,
    sideSteps: List<Dp>,
    ring: Dp
): MeasureResult {
    val top = vertical.roundToPx()
    val steps = sideSteps.map { it.roundToPx().toFloat() }
    val side = steps.firstOrNull { step ->
        val inner = constraints.offset(horizontal = -2 * step.toInt())
        val height = constraints.constrainHeight(measurable.minIntrinsicHeight(inner.maxWidth) + 2 * top).toFloat()
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else height
        val corner = shape.topStart.toPx(Size(width, height), this)
        settingsRowSidePadding(height, corner, vertical.toPx(), ring.toPx(), steps) <= step
    } ?: steps.last()
    val start = side.toInt()
    val placeable = measurable.measure(constraints.offset(-2 * start, -2 * top))
    return layout(
        constraints.constrainWidth(placeable.width + 2 * start),
        constraints.constrainHeight(placeable.height + 2 * top)
    ) { placeable.placeRelative(start, top) }
}
