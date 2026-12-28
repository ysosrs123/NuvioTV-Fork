package com.nuvio.tv.ui.v2.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.min

private val FADE = 40.dp

/** Fades the list out where it goes on. Reads the list while drawing, so a scroll builds nothing again. */
internal fun Modifier.softListEnds(state: LazyListState): Modifier = graphicsLayer {
    compositingStrategy = if (state.canScrollBackward || state.canScrollForward) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.drawWithCache {
    val fade = min(FADE.toPx(), size.height / 3).coerceAtLeast(1f)
    val top = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), 0f, fade)
    val bottom = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), size.height - fade, size.height)
    val band = Size(size.width, fade)
    onDrawWithContent {
        drawContent()
        val (above, below) = state.hidden(fade)
        if (above > 0f) drawRect(top, size = band, alpha = above, blendMode = BlendMode.DstOut)
        if (below > 0f) drawRect(bottom, Offset(0f, size.height - fade), band, below, blendMode = BlendMode.DstOut)
    }
}

/** How much of the list lies above and below what is seen, from 0 to 1 at [fade] pixels and more. */
private fun LazyListState.hidden(fade: Float): Pair<Float, Float> {
    val layout = layoutInfo
    val seen = layout.visibleItemsInfo
    val first = seen.firstOrNull() ?: return 0f to 0f
    val last = seen.last()
    val above = if (first.index > 0) fade else (layout.viewportStartOffset + layout.beforeContentPadding - first.offset).toFloat()
    val below = if (last.index < layout.totalItemsCount - 1) fade
        else (last.offset + last.size - (layout.viewportEndOffset - layout.afterContentPadding)).toFloat()
    return (above / fade).coerceIn(0f, 1f) to (below / fade).coerceIn(0f, 1f)
}
