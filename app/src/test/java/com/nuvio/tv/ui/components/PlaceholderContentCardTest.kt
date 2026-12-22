package com.nuvio.tv.ui.components

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PLACEHOLDER_IMAGE_URL
import com.nuvio.tv.domain.model.PosterShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceholderContentCardTest {
    private fun item(id: String, poster: String? = PLACEHOLDER_IMAGE_URL) = MetaPreview(
        id = id,
        type = ContentType.MOVIE,
        name = " ",
        poster = poster,
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = null,
        releaseInfo = " ",
        imdbRating = null,
        genres = emptyList()
    )

    @Test
    fun onlyLoadingCardsThatCannotTakeFocusAreDrawnLight() {
        assertTrue(isUnfocusablePlaceholderCard(1, item("__placeholder_skeleton_0_1")))
        assertTrue(isUnfocusablePlaceholderCard(7, item("__placeholder_addon:movie:top_7")))
        // The first card can hold the focus ring while the row loads.
        assertFalse(isUnfocusablePlaceholderCard(0, item("__placeholder_skeleton_0_0")))
        assertFalse(isUnfocusablePlaceholderCard(3, item("tt0499549", poster = "https://example.com/p.jpg")))
        assertFalse(isUnfocusablePlaceholderCard(3, item("__placeholder_x_3", poster = "https://example.com/p.jpg")))
    }

    @Test
    fun cardSizesMatchEachPosterShape() {
        val style = PosterCardStyle(width = 126.dp, height = 189.dp)
        assertEquals(DpSize(126.dp, 189.dp), contentCardBaseSize(PosterShape.POSTER, style))
        assertEquals(
            DpSize(189.dp, 189.dp / PosterShape.LANDSCAPE.aspectRatio()),
            contentCardBaseSize(PosterShape.LANDSCAPE, style)
        )
        assertEquals(DpSize(170.dp, 170.dp), contentCardBaseSize(PosterShape.SQUARE, style))
    }
}
