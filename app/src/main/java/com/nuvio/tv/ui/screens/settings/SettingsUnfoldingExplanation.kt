package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

private const val FOLDED_LINES = 3
private const val UNFOLDED_LINES = 8
private const val UNFOLD_REST_MS = 350L

/** The part of a text to scroll to, its row's lower margin included, or null while all of it is in view. */
internal fun hiddenPart(width: Int, height: Int, visibleHeight: Float, margin: Float): Rect? =
    if (visibleHeight >= height - 1f) null else Rect(0f, 0f, width.toFloat(), height + margin)

/**
 * A row's explanation. One that is cut unfolds once the highlight rests on the row, so holding Down moves over rows of
 * one height. It stays open while the row is selected, also when its switch changes the text.
 */
@Composable
internal fun UnfoldingExplanation(text: String, color: Color, selected: Boolean) {
    var cut by remember { mutableStateOf(false) }
    var unfolded by remember { mutableStateOf(false) }
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val view = remember { BringIntoViewRequester() }
    val margin = with(LocalDensity.current) { NuvioTheme.spacing.md.toPx() }
    if (cut) LaunchedEffect(selected) {
        if (selected) delay(UNFOLD_REST_MS)
        unfolded = selected
        if (!selected) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        val at = place[0]?.takeIf { it.isAttached } ?: return@LaunchedEffect
        hiddenPart(at.size.width, at.size.height, at.boundsInWindow().height, margin)?.let { view.bringIntoView(it) }
    }
    Text(
        text = text,
        modifier = Modifier.bringIntoViewRequester(view).onPlaced { place[0] = it },
        style = MaterialTheme.typography.bodySmall,
        color = color,
        maxLines = if (selected && unfolded) UNFOLDED_LINES else FOLDED_LINES,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!cut && it.hasVisualOverflow) cut = true }
    )
}
