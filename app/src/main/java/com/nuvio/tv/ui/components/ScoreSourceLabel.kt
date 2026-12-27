package com.nuvio.tv.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.ScoreSource

/** Trakt's round mark is drawn a little smaller than IMDb's wide one, as in the MDBList row. */
private const val ROUND_MARK = 0.75f

/** TMDB's mark holds three lines of letters and is lower than it is wide: it needs all its room to be read. */
private const val LETTERED_MARK = 1f

/** The mark in front of a score. Every source takes the room [logoModifier] gives, so no line changes its height. */
@Composable
fun ScoreSourceLabel(
    source: ScoreSource,
    logoModifier: Modifier,
    textStyle: TextStyle,
    textColor: Color
) {
    when (source) {
        ScoreSource.IMDB -> ImdbRatingSourceLabel(logoModifier = logoModifier, textStyle = textStyle, textColor = textColor)
        ScoreSource.TMDB -> Mark(R.raw.mdblist_tmdb, "TMDB", LETTERED_MARK, logoModifier)
        ScoreSource.TRAKT -> Mark(R.raw.mdblist_trakt, "Trakt", ROUND_MARK, logoModifier)
        ScoreSource.OTHER -> Text(
            text = "★",
            modifier = Modifier.clearAndSetSemantics {},
            style = textStyle,
            color = textColor,
            maxLines = 1
        )
    }
}

@Composable
private fun Mark(image: Int, name: String, share: Float, modifier: Modifier) {
    val context = LocalContext.current
    val model = remember(context, image) { ImageRequest.Builder(context).data(image).build() }
    Box(modifier, contentAlignment = Alignment.Center) {
        AsyncImage(
            model = model,
            contentDescription = name,
            modifier = Modifier.fillMaxSize(share),
            contentScale = ContentScale.Fit
        )
    }
}
