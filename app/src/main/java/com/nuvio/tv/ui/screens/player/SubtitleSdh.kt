package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import com.nuvio.tv.domain.model.Subtitle

/**
 * The one SDH check (subtitles for the deaf and hard of hearing: dialogue plus sound cues and
 * speaker names), shared by auto select, autosync's reference track and the next-episode add-on match.
 */
internal object SubtitleSdh {
    // Whole words only; a digit, space, dot, dash or underscore ends a word, so "hearing_impaired" and "eng.sdh.srt" match.
    private val LABEL = Regex(
        "(?i)(?<!\\p{L})(sdh|shd|hoh|cc|hearing|hearing[ _-]?impaired|closed[ _-]?captions?|" +
            "hörgeschädigte|hoergeschaedigte|sourds|malentendants|sordos|surdos|non[ _-]?udenti)(?!\\p{L})"
    )

    fun isSdhLabel(label: String?): Boolean = !label.isNullOrEmpty() && LABEL.containsMatchIn(label)

    /** A track in the file: the hearing-impaired role flag, or its label. */
    fun isBuiltIn(roleFlags: Int, label: String?): Boolean =
        (roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0 || isSdhLabel(label)

    /** An add-on subtitle: its label only. */
    fun isAddon(subtitle: Subtitle): Boolean = isSdhLabel(subtitle.label)

    private val REGIONAL_TARGETS = setOf("pt", "pt-br", "es", "es-419")

    /**
     * The SDH, non-forced tracks among one language's [candidates]. For pt / es targets a track must
     * also be the wanted regional variant (the same test the single-candidate check uses), so SDH
     * never wins over the language. Empty when there is none.
     */
    fun <T> sdhCandidates(candidates: List<T>, normalizedTarget: String, trackOf: (T) -> TrackInfo): List<T> =
        candidates.filter { candidate ->
            val track = trackOf(candidate)
            track.isSdh && !track.isForced && (normalizedTarget !in REGIONAL_TARGETS ||
                PlayerSubtitleUtils.detectTrackLanguageVariant(track.language, track.name, track.trackId).let { variant ->
                    variant == normalizedTarget || variant == track.language?.lowercase()
                })
        }

    /**
     * Non-forced SDH add-ons first, otherwise in their original order; unchanged when [preferSdh] is off.
     * A forced add-on is never moved up, so Prefer SDH cannot make a forced track the first pick.
     */
    fun orderSdhFirst(addons: List<Subtitle>, preferSdh: Boolean, isForced: (Subtitle) -> Boolean): List<Subtitle> =
        if (preferSdh) addons.sortedByDescending { isAddon(it) && !isForced(it) } else addons
}
