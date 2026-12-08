package com.nuvio.tv.ui.screens.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/**
 * Tells the player where the title block above the controls is. The last place is kept while the controls are away, so
 * the panel does not hop down for a frame when they come back. The title is start-aligned in every layout, but its
 * details line fills the width, so the side comes from the layout direction.
 */
@Composable
internal fun Modifier.reportControlsTitleBlock(onChanged: (ControlsTitleBlock?) -> Unit): Modifier {
    val onLeft = titleBlockOnLeft(rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl)
    return reportControlsBlock(onChanged) { _, _ -> onLeft }
}

/** The same for a narrow group such as a button row, whose side is wherever it actually sits. */
@Composable
internal fun Modifier.reportControlsSideBlock(onChanged: (ControlsTitleBlock?) -> Unit): Modifier =
    reportControlsBlock(onChanged) { coordinates, rootWidth ->
        val bounds = coordinates.boundsInRoot()
        controlsBlockOnLeft(bounds.left, bounds.right, rootWidth)
    }

@Composable
private fun Modifier.reportControlsBlock(
    onChanged: (ControlsTitleBlock?) -> Unit,
    onLeft: (LayoutCoordinates, Float) -> Boolean
): Modifier {
    val latest by rememberUpdatedState(onChanged)
    return onGloballyPositioned { coordinates ->
        val root = coordinates.findRootCoordinates().size
        if (root.height <= 0 || root.width <= 0 || coordinates.size.height <= 0) return@onGloballyPositioned
        // Unclipped, so a block partly scrolled out of a tall chrome does not read as reaching the top of the screen.
        val top = coordinates.positionInRoot().y
        latest(ControlsTitleBlock((root.height - top).coerceIn(0f, root.height.toFloat()), onLeft(coordinates, root.width.toFloat())))
    }
}
