package com.nuvio.tv.ui.v2.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ExperimentalTvMaterial3Api

/** The resting edge of a tile with no picture, so it does not vanish into the page where the look parts them by a line. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun arcTileBorder(shape: Shape): Border {
    val line = arcSurface(SurfaceKind.PLAIN).line ?: return Border.None
    return Border(border = BorderStroke(1.dp, line), shape = shape)
}

/** [arcTileBorder] for a card that takes no border of its own. */
@Composable
fun Modifier.arcTileEdge(shape: Shape, on: Boolean): Modifier {
    val line = arcSurface(SurfaceKind.PLAIN).line
    return if (on && line != null) border(1.dp, line, shape) else this
}
