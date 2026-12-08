package com.nuvio.tv.core.aitranslate

import com.nuvio.tv.data.local.SubtitleOutlineSize
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.domain.model.SubtitleFont

enum class SecondSubtitlePosition { ABOVE_MAIN, TOP }

/**
 * The look of the second subtitle line. Every value left null follows the main subtitle, so a change
 * to the main style carries over unless the viewer set this line apart.
 */
data class SecondSubtitleStyle(
    val sizePercent: Int = DEFAULT_SIZE_PERCENT,
    val textColor: Int? = SOFT_YELLOW,
    val position: SecondSubtitlePosition = SecondSubtitlePosition.ABOVE_MAIN,
    val font: SubtitleFont? = null,
    val fontSameAsMain: Boolean = true,
    val backgroundColor: Int? = null,
    val outline: Boolean? = null,
    val shadow: Boolean? = null,
    val hdrTextColor: Int? = null
) {
    /** The full style the second line is drawn with, from the main subtitle's settings. */
    fun resolve(main: SubtitleStyleSettings, isHdrVideo: Boolean): SubtitleStyleSettings {
        var style = main.copy(size = (main.size * sizePercent / 100).coerceIn(MIN_SIZE, MAX_SIZE))
        textColor?.let { style = style.copy(textColor = it) }
        if (!fontSameAsMain) style = style.copy(font = font, importedFontId = null)
        backgroundColor?.let { style = style.copy(backgroundColor = it) }
        outline?.let { on ->
            style = style.copy(
                outlineEnabled = on,
                outlineSize = if (on) main.effectiveOutlineSize.takeIf { it != SubtitleOutlineSize.OFF } ?: SubtitleOutlineSize.NORMAL
                else SubtitleOutlineSize.OFF
            )
        }
        shadow?.let { style = style.copy(shadowEnabled = it) }
        // On HDR video the second line keeps its own colour, dimmed like the main one.
        style = style.copy(hdrTextColor = hdrTextColor ?: textColor ?: main.hdrTextColor)
        return style.forVideo(isHdrVideo)
    }

    companion object {
        const val DEFAULT_SIZE_PERCENT = 85
        const val MIN_SIZE_PERCENT = 50
        const val MAX_SIZE_PERCENT = 150
        private const val MIN_SIZE = 50
        private const val MAX_SIZE = 200
        /** A soft yellow that reads apart from white without shouting. */
        const val SOFT_YELLOW: Int = 0xFFF2D27A.toInt()
    }
}
