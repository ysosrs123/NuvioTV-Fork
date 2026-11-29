package com.nuvio.tv.ui.screens.player

import android.graphics.Color
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView

/** The ASS size setting (50-200 %) as a factor; these tracks keep their own font and colours. */
internal fun assScale(sizePercent: Int): Float = sizePercent.coerceIn(50, 200) / 100f

// Media3 supports only a subset of ASS; attached fonts and full typesetting need libass.
@OptIn(UnstableApi::class)
internal fun SubtitleView.applyEmbeddedAssStyle(dimHdr: Boolean = false, sizePercent: Int = 100) {
    setApplyEmbeddedStyles(true)
    setApplyEmbeddedFontSizes(true)
    setStyle(
        CaptionStyleCompat(
            if (dimHdr) capSubtitleHighlight(Color.WHITE) else Color.WHITE,
            Color.TRANSPARENT,
            Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_NONE,
            Color.BLACK,
            null
        )
    )
    setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * assScale(sizePercent))
    setBottomPaddingFraction(SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION)
    setPadding(paddingLeft, paddingTop, paddingRight, 0)
}
