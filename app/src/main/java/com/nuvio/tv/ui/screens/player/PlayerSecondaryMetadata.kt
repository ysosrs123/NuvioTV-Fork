package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.MarqueeIterations
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.localizeEpisodeTitle

internal fun playerMovieYear(value: String?): String? = value?.trim()
    ?.takeIf { it.matches(Regex("[12][0-9]{3}(-[0-9]{2}-[0-9]{2})?")) }
    ?.take(4)

internal fun playerSecondaryMetadata(state: PlayerUiState, designation: String, episodeTitle: String?): String? =
    when (state.contentType?.lowercase()) {
        "movie" -> playerMovieYear(state.releaseYear)
        "cloud" -> null // Cloud file names are not episode metadata.
        else -> if (state.currentSeason != null && state.currentEpisode != null) {
            listOfNotNull(designation, episodeTitle?.trim()?.takeIf(String::isNotEmpty)).joinToString(" • ")
        } else null
    }

/** Uses the timer's theme typography, including the user's UI/font scale. */
@Composable
internal fun PlayerSecondaryMetadata(
    state: PlayerUiState,
    modifier: Modifier = Modifier,
    chapter: PlayerChapter? = null,
    onTextEdgesInWindow: ((Float, Float) -> Unit)? = null
) {
    val designation = if (state.currentSeason != null && state.currentEpisode != null)
        stringResource(R.string.season_episode_format, state.currentSeason, state.currentEpisode) else ""
    val title = state.currentEpisodeTitle?.localizeEpisodeTitle(LocalContext.current)
    val metadata = playerSecondaryMetadata(state, designation, title)
    val chapterText = chapter?.let { chapterLabel(it) }
    if (metadata == null && chapterText == null) return
    val accent = NuvioTheme.colors.Secondary
    val text = buildAnnotatedString {
        if (metadata != null) append(metadata)
        if (chapterText != null) {
            if (metadata != null) append(" • ")
            withStyle(SpanStyle(color = accent)) { append(chapterText) }
        }
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val tracker = remember { TextEdgeTracker() }
    tracker.rtl = rtl
    tracker.onEdges = onTextEdgesInWindow
    Text(text, color = Color.White.copy(alpha = if (com.nuvio.tv.ui.v2.components.readablePlayerControls()) 1f else .9f), style = MaterialTheme.typography.bodyMedium.copy(shadow = com.nuvio.tv.ui.v2.components.playerTitleShadow()),
        maxLines = 1,
        onTextLayout = { tracker.layout = it; tracker.report() },
        modifier = modifier.fillMaxWidth()
            .then(if (onTextEdgesInWindow != null) {
                Modifier.onGloballyPositioned { tracker.coordinates = it; tracker.report() }
            } else Modifier)
            .basicMarquee(iterations = MarqueeIterations, initialDelayMillis = 1200, velocity = 45.dp))
}

private class TextEdgeTracker {
    var rtl = false
    var onEdges: ((Float, Float) -> Unit)? = null
    var layout: TextLayoutResult? = null
    var coordinates: LayoutCoordinates? = null

    fun report() {
        val callback = onEdges ?: return
        val coords = coordinates?.takeIf { it.isAttached } ?: return
        val lineWidth = layout?.let { it.getLineRight(0) - it.getLineLeft(0) } ?: return
        val (left, right) = textEdgesInBox(coords.boundsInWindow().let { it.left to it.right }, lineWidth, rtl)
        callback(left, right)
    }
}

/** The drawn text's horizontal span inside a full-width box: start-aligned, never wider than the box. */
internal fun textEdgesInBox(box: Pair<Float, Float>, lineWidthPx: Float, rtl: Boolean): Pair<Float, Float> {
    val width = lineWidthPx.coerceIn(0f, box.second - box.first)
    return if (rtl) (box.second - width) to box.second else box.first to (box.first + width)
}
