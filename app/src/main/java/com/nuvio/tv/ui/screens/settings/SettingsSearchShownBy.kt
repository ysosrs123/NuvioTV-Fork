package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.R

/** Rows a page leaves out until another setting is on or chosen, each with that setting. A search for such a row ends there. */
internal val SETTINGS_ROW_SHOWN_BY: Map<Int, Int> = mapOf(
    R.string.audio_surround_allow_ac3 to R.string.audio_surround_format_mode,
    R.string.audio_surround_allow_eac3 to R.string.audio_surround_format_mode,
    R.string.audio_surround_allow_truehd to R.string.audio_surround_format_mode,
    R.string.audio_surround_allow_dts to R.string.audio_surround_format_mode,
    R.string.audio_surround_allow_dtshd to R.string.audio_surround_format_mode,
    R.string.audio_surround_transcode_denied to R.string.audio_surround_format_mode,
    R.string.audio_number_of_channels to R.string.audio_enable_downmix_title,
    R.string.audio_maintain_original_audio_on_downmix_title to R.string.audio_enable_downmix_title,
    R.string.autoplay_regex_title to R.string.autoplay_stream_selection,
    R.string.autoplay_scope to R.string.autoplay_stream_selection,
    R.string.autoplay_allowed_sources to R.string.autoplay_scope,
    R.string.playback_source_line_badges to R.string.playback_speculative_stream_search,
    R.string.playback_source_line_release_group to R.string.playback_speculative_stream_search,
    R.string.still_watching_setting_title to R.string.autoplay_next_episode,
    R.string.autoplay_threshold_pct_title to R.string.autoplay_threshold_mode,
    R.string.autoplay_threshold_min_title to R.string.autoplay_threshold_mode,
    R.string.autoplay_reuse_binge_group to R.string.autoplay_prefer_binge_group,
    R.string.autoplay_post_play_movie_threshold to R.string.autoplay_post_play_recommendations,
    R.string.playback_buffer_ahead to R.string.playback_buffer_custom,
    R.string.playback_buffer_initial to R.string.playback_buffer_custom,
    R.string.playback_buffer_after_rebuffer to R.string.playback_buffer_custom,
    R.string.playback_buffer_back to R.string.playback_buffer_custom,
    R.string.playback_buffer_managed to R.string.playback_buffer_custom,
    R.string.playback_buffer_target to R.string.playback_buffer_custom,
    R.string.playback_buffer_allow_large to R.string.playback_buffer_custom,
    R.string.playback_cache_auto_size to R.string.playback_cache_vod,
    R.string.playback_cache_vod_size to R.string.playback_cache_auto_size,
    R.string.playback_net_chunk_size to R.string.playback_net_connections
)

/** The search entry of the setting this row waits for, on the same page. */
internal fun SettingsSearchEntry.shownBy(): SettingsSearchEntry? = SETTINGS_ROW_SHOWN_BY[title]?.let { switch ->
    SETTINGS_SEARCH_ENTRIES.firstOrNull { it.title == switch && it.category == category && it.playback == playback && it.modes == modes }
}
