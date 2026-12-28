package com.nuvio.tv.core.share

import java.util.Locale

/** The subtitles and the sound language of the TV, for a player on the other device to start with. */
data class ShareTracks(val subtitle: ShareSubtitle = ShareSubtitle.Unknown, val audioLanguage: String? = null) {
    /** Another copy of the film can have its tracks in another order, so only their languages count there. */
    fun forOtherCopy(): ShareTracks = copy(subtitle = (subtitle as? ShareSubtitle.Track)?.let { ShareSubtitle.of(it.language) } ?: subtitle)

    /**
     * What VLC takes from a playlist. A wrong subtitle number shows none; a wrong number for the sound would leave the
     * film silent, so that goes by language, which falls back to the film's first track.
     */
    fun vlcOptions(): List<String> = listOfNotNull(
        when (subtitle) {
            is ShareSubtitle.Track -> "sub-track=${subtitle.number}"
            is ShareSubtitle.Language -> "sub-language=${subtitle.code}"
            ShareSubtitle.Off -> "sub-language=none"
            is ShareSubtitle.Text, ShareSubtitle.Unknown -> null
        },
        language(audioLanguage)?.let { "audio-language=$it" }
    )

    companion object {
        private val CODE = Regex("[a-z]{2,3}")

        /** The language alone, in the only letters that may go into a playlist. */
        fun language(tag: String?): String? =
            tag?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_')?.takeIf { CODE.matches(it) && it != "und" }
    }
}

sealed interface ShareSubtitle {
    data object Unknown : ShareSubtitle
    data object Off : ShareSubtitle
    /** One inside the film, counted from 0 among its subtitles. */
    data class Track(val number: Int, val language: String?) : ShareSubtitle
    data class Language(val code: String) : ShareSubtitle

    /** From an add-on, with the times the TV shows it at. */
    class Text(val text: String, val extension: String) : ShareSubtitle {
        override fun toString() = "Text(withheld)"
    }

    companion object {
        fun of(language: String?): ShareSubtitle = ShareTracks.language(language)?.let(::Language) ?: Unknown
    }
}
