package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.graphics.Paint
import android.text.TextPaint
import android.text.style.LineHeightSpan
import com.nuvio.tv.core.player.ImportedSubtitleFontStore
import com.nuvio.tv.core.player.ImportedSubtitleFonts
import com.nuvio.tv.data.local.SubtitleStyleSettings
import kotlin.math.roundToInt

/**
 * Android lays a line out from the font's ascent and descent and leaves out its line gap, so an imported font with a
 * gap drew its lines almost touching in ExoPlayer. libass keeps the gap; this gives ExoPlayer lines the same height.
 */
internal class SubtitleLineHeightSpan(val heightEm: Float) : LineHeightSpan.WithDensity {
    override fun chooseHeight(
        text: CharSequence?, start: Int, end: Int, spanstartv: Int, lineHeight: Int, fm: Paint.FontMetricsInt
    ) = Unit

    override fun chooseHeight(
        text: CharSequence?, start: Int, end: Int, spanstartv: Int, lineHeight: Int, fm: Paint.FontMetricsInt,
        paint: TextPaint
    ) {
        val (ascent, descent) = tallerSubtitleLine(fm.ascent, fm.descent, paint.textSize * heightEm) ?: return
        fm.top = minOf(fm.top, ascent)
        fm.bottom = maxOf(fm.bottom, descent)
        fm.ascent = ascent
        fm.descent = descent
    }

    override fun equals(other: Any?): Boolean = other is SubtitleLineHeightSpan && other.heightEm == heightEm

    override fun hashCode(): Int = heightEm.hashCode()
}

/** The line stretched to [targetPx], shared above and below the baseline as the font shares it; null if it is that tall. */
internal fun tallerSubtitleLine(ascent: Int, descent: Int, targetPx: Float): Pair<Int, Int>? {
    val natural = descent - ascent
    if (natural <= 0 || ascent > 0 || !targetPx.isFinite()) return null
    val extra = (targetPx - natural).roundToInt()
    if (extra <= 0) return null
    val above = (extra * -ascent.toFloat() / natural).roundToInt()
    return ascent - above to descent + extra - above
}

internal fun subtitleLineHeightEm(stored: Double?): Float? =
    stored?.toFloat()?.takeIf { it.isFinite() && it >= MIN_LINE_HEIGHT_EM && it <= MAX_LINE_HEIGHT_EM }

/** The imported font's own line height once its typeface is loaded; bundled fonts keep Android's spacing. */
internal fun subtitleLineHeightSpan(context: Context, style: SubtitleStyleSettings): SubtitleLineHeightSpan? {
    val id = style.importedFontId?.takeIf { ImportedSubtitleFonts.isImportedId(it) } ?: return null
    val store = ImportedSubtitleFontStore.get(context)
    if (store.cachedTypeface(id) == null) return null
    return subtitleLineHeightEm(store.font(id)?.lineHeightEm)?.let { SubtitleLineHeightSpan(it) }
}

private const val MIN_LINE_HEIGHT_EM = 0.5f
private const val MAX_LINE_HEIGHT_EM = 3f
