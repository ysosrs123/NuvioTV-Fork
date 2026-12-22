package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.SUBTITLE_LANGUAGE_FORCED
import com.nuvio.tv.data.local.SubtitleLanguageOption
import com.nuvio.tv.domain.model.Subtitle

internal sealed interface SubtitlesToggle {
    /** [restore] is what the next toggle turns back on. */
    data class Off(val restore: Any) : SubtitlesToggle
    data class OnTrack(val track: TrackInfo) : SubtitlesToggle
    data class OnAddon(val subtitle: Subtitle) : SubtitlesToggle
    data object Unavailable : SubtitlesToggle
}

/** Subtitles on or off: the last choice comes back first, then the preferred languages, then any track. */
internal fun subtitlesToggle(state: PlayerUiState, restore: Any?): SubtitlesToggle {
    val server = state.serverSubtitleTracks.isNotEmpty()
    val tracks = if (server) state.serverSubtitleTracks else state.subtitleTracks
    val current = state.selectedAddonSubtitle ?: if (server) {
        tracks.firstOrNull { it.isSelected }
    } else {
        tracks.firstOrNull { it.index == state.selectedSubtitleTrackIndex }
    }
    if (current != null) return SubtitlesToggle.Off(current)
    val wanted = with(state.subtitleStyle) {
        listOfNotNull(preferredLanguageBeforeOff, preferredLanguage, secondaryPreferredLanguage, tertiaryPreferredLanguage)
            .filter { it != "none" && it != SUBTITLE_LANGUAGE_FORCED && it != SubtitleLanguageOption.DEVICE }
    }
    val pick: Any? = when {
        restore is TrackInfo && tracks.any { it.index == restore.index } -> restore
        restore is Subtitle && restore in state.addonSubtitles -> restore
        else -> wanted.firstNotNullOfOrNull { language ->
            tracks.firstOrNull { !it.isForced && remoteLanguageMatches(it.language, language) }
                ?: state.addonSubtitles.firstOrNull { remoteLanguageMatches(it.lang, language) }
        } ?: tracks.firstOrNull { !it.isForced } ?: state.addonSubtitles.firstOrNull()
    }
    return when (pick) {
        is TrackInfo -> SubtitlesToggle.OnTrack(pick)
        is Subtitle -> SubtitlesToggle.OnAddon(pick)
        else -> SubtitlesToggle.Unavailable
    }
}

internal fun remoteLanguageMatches(trackLanguage: String?, wanted: String): Boolean {
    val track = trackLanguage?.lowercase()?.takeIf { it.isNotBlank() } ?: return false
    val want = wanted.lowercase().takeIf { it.length >= 2 } ?: return false
    return track == want || track.substringBefore('-') == want.substringBefore('-') ||
        track.take(2) == want.take(2)
}
