package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.components.arcControlFocusFill
import com.nuvio.tv.ui.v2.components.arcControlSurface
import com.nuvio.tv.ui.v2.components.softListEnds
import kotlin.math.abs
import kotlin.math.min

private val ROW_HEIGHT = 48.dp
private val ROW_HEIGHT_WITH_TEXT = 64.dp
private val THUMB_WIDTH = 4.dp
private val THUMB_GAP = 8.dp
private val THUMB_LEAST = 24.dp

/** Keeps the highlighted row in the middle; at both ends of the list the highlight moves instead. */
@OptIn(ExperimentalFoundationApi::class)
internal object MiddleRow : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val distance = offset - (containerSize - size) / 2
        // The list opens about there; a few pixels more or less aren't worth a movement.
        return if (abs(distance) < size / 2) 0f else distance
    }
}

/**
 * The list of a pop-up in which something is chosen. It is as high as its rows, up to what the pop-up has room for, and
 * opens with [start] in the middle. A longer one fades out at the end that goes on, and a thin line shows the place in it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SettingsChoiceList(
    start: Int,
    /** Whether the row at [start] has a second line; only for where the list opens. */
    startHasText: Boolean,
    modifier: Modifier = Modifier,
    listModifier: Modifier = Modifier,
    rows: LazyListScope.() -> Unit
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val state = remember {
            LazyListState().apply {
                val row = if (startHasText) ROW_HEIGHT_WITH_TEXT else ROW_HEIGHT
                val room = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
                val above = ((room - with(density) { row.roundToPx() }) / 2).coerceAtLeast(0)
                // Measured with the first frame, so nothing is seen to move.
                requestScrollToItem(start, -above)
            }
        }
        val thumb = NuvioTheme.colors.TextPrimary.copy(alpha = .4f)
        CompositionLocalProvider(LocalBringIntoViewSpec provides MiddleRow) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().placeInList(state, thumb).softListEnds(state).then(listModifier),
                state = state,
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
                // Room for the ring of the highlighted row.
                contentPadding = PaddingValues(NuvioTheme.spacing.xs),
                content = rows
            )
        }
    }
}

/** One choice: nothing of its own at rest, so the list is one quiet surface, and the look's highlight when focused. */
@Composable
internal fun SettingsChoiceRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.(rowFocused: Boolean) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.settingsChoiceFocus(focused),
        colors = settingsChoiceColors(),
        border = settingsPickerRowBorder(),
        shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
        scale = CardDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT).padding(horizontal = NuvioTheme.spacing.lg, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) { content(focused) }
    }
}

@Composable
private fun Modifier.settingsChoiceFocus(focused: Boolean): Modifier =
    if (!focused || settingsPickerRowsPlain() || com.nuvio.tv.ui.v2.appearance.usesPureBlackLook()) this
    else arcControlSurface(focused = true, shape = RoundedCornerShape(10.dp), fallback = arcControlFocusFill(NuvioTheme.colors.FocusBackground))

@Composable
private fun settingsChoiceColors() = CardDefaults.colors(
    containerColor = Color.Transparent,
    focusedContainerColor = when {
        com.nuvio.tv.ui.v2.appearance.usesPureBlackLook() -> com.nuvio.tv.ui.v2.appearance.pureBlackPill()
        settingsPickerRowsPlain() -> NuvioTheme.colors.FocusBackground
        else -> Color.Transparent
    }
)

/** The thin line beside a list that is longer than its window. */
private fun Modifier.placeInList(state: LazyListState, color: Color): Modifier = drawWithContent {
    drawContent()
    if (!state.canScrollBackward && !state.canScrollForward) return@drawWithContent
    val layout = state.layoutInfo
    val seen = layout.visibleItemsInfo
    if (seen.isEmpty()) return@drawWithContent
    val row = seen.sumOf { it.size }.toFloat() / seen.size + layout.mainAxisItemSpacing
    val (top, height) = placeInList(
        window = size.height,
        rows = layout.totalItemsCount,
        rowHeight = row,
        scrolled = seen.first().index * row + (layout.viewportStartOffset + layout.beforeContentPadding - seen.first().offset),
        least = THUMB_LEAST.toPx()
    )
    val width = THUMB_WIDTH.toPx()
    val gap = THUMB_GAP.toPx()
    val x = if (layoutDirection == LayoutDirection.Ltr) size.width + gap else -gap - width
    drawRoundRect(color, Offset(x, top), Size(width, height), CornerRadius(width / 2))
}

/** Where the line beside a list starts and how long it is, in a [window] of the same height. */
internal fun placeInList(window: Float, rows: Int, rowHeight: Float, scrolled: Float, least: Float): Pair<Float, Float> {
    val all = (rows * rowHeight).coerceAtLeast(window)
    val height = (window * window / all).coerceIn(min(least, window), window)
    val most = all - window
    val top = if (most <= 0f) 0f else (window - height) * (scrolled / most).coerceIn(0f, 1f)
    return top to height
}
