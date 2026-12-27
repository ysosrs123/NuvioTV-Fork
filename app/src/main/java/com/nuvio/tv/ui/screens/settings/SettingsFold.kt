package com.nuvio.tv.ui.screens.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * One row that stands for several: it says what they are set to and opens them below itself. [rows] are the titles of
 * the rows inside, so a search result can open it.
 */
internal enum class SettingsFold(
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    val section: Enum<*>?,
    val rows: Set<Int>
) {
    SKIP_BY_ITSELF(R.string.settings_fold_skip, R.string.settings_fold_skip_sub, PlaybackSection.SKIP_SEGMENTS, setOf(
        R.string.auto_skip_intro, R.string.auto_skip_recap, R.string.auto_skip_outro, R.string.auto_skip_movie_credits
    )),
    LOADING_SCREEN(R.string.settings_fold_loading, R.string.settings_fold_loading_sub, PlaybackSection.PLAYER_INTERFACE, setOf(
        R.string.playback_loading_overlay, R.string.playback_show_loading_status, R.string.playback_show_loading_source
    )),
    NEXT_OFFERED(R.string.settings_fold_next_offered, R.string.settings_fold_next_offered_sub, PlaybackSection.UP_NEXT, setOf(
        R.string.autoplay_threshold_mode, R.string.autoplay_threshold_pct_title, R.string.autoplay_threshold_min_title
    )),
    MAY_START(R.string.settings_fold_may_start, R.string.settings_fold_may_start_sub, PlaybackSection.STREAM_SELECTION, setOf(
        R.string.autoplay_scope, R.string.autoplay_allowed_sources, R.string.autoplay_allowed_plugins
    )),
    FEWER_SPEAKERS(R.string.settings_fold_fewer_speakers, R.string.settings_fold_fewer_speakers_sub, PlaybackSection.AUDIO, setOf(
        R.string.audio_enable_downmix_title, R.string.audio_number_of_channels,
        R.string.audio_maintain_original_audio_on_downmix_title
    )),
    SOUND_FORMATS(R.string.settings_fold_formats, R.string.settings_fold_formats_sub, PlaybackSection.AUDIO, setOf(
        R.string.audio_surround_format_mode, R.string.audio_surround_allow_ac3, R.string.audio_surround_allow_eac3,
        R.string.audio_surround_allow_truehd, R.string.audio_surround_allow_dts, R.string.audio_surround_allow_dtshd,
        R.string.audio_surround_transcode_denied, R.string.audio_surround_channel_target
    )),
    TEST_SOUND_AGAIN(R.string.settings_fold_test_sound, R.string.settings_fold_test_sound_sub, PlaybackSection.AUDIO, setOf(
        R.string.audio_surround_reset_iec_probe, R.string.audio_forget_rejections_title, R.string.audio_forget_tunnel_stalls_title
    )),
    SUBTITLE_LOOK(R.string.settings_fold_subtitle_look, R.string.settings_fold_subtitle_look_sub, PlaybackSection.SUBTITLES, setOf(
        R.string.subtitle_font_family, R.string.subtitle_style_ass_size, R.string.sub_vertical_offset, R.string.sub_bold,
        R.string.sub_text_color, R.string.sub_bg_color, R.string.subtitle_style_outline, R.string.sub_outline_color,
        R.string.subtitle_shadow, R.string.subtitle_shadow_opacity, R.string.sub_shadow_size, R.string.sub_hdr_style,
        R.string.sub_hdr_text_color, R.string.sub_hdr_brightness
    )),
    SUBTITLE_TIMING(R.string.settings_fold_timing, R.string.settings_fold_timing_sub, PlaybackSection.SUBTITLES, setOf(
        R.string.autosync_setting_title, R.string.autosync_tolerance_title, R.string.audio_sync_setting_title,
        R.string.audio_sync_sampling_title
    )),
    LEAVE_OFF_HOME(R.string.settings_fold_leave_off, R.string.settings_fold_leave_off_sub, LayoutSection.HOME_CONTENT, setOf(
        R.string.layout_hide_unreleased, R.string.layout_watched_titles, R.string.layout_hide_plan_to_watch,
        R.string.layout_hide_watching
    )),
    COMING_UP_FOLLOWS(R.string.settings_fold_coming_up, R.string.settings_fold_coming_up_sub, LayoutSection.HOME_CONTENT, setOf(
        R.string.coming_up_filter_on_hold, R.string.coming_up_filter_not_started, R.string.coming_up_filter_films,
        R.string.calendar_coming_up_hidden
    )),
    HIDE_SPOILERS(R.string.settings_fold_spoilers, R.string.settings_fold_spoilers_sub, LayoutSection.DETAIL_PAGE, setOf(
        R.string.layout_blur_unwatched, R.string.layout_episode_ratings
    )),
    TRAILERS(R.string.settings_fold_trailers, R.string.settings_fold_trailers_sub, LayoutSection.DETAIL_PAGE, setOf(
        R.string.audio_autoplay_trailers, R.string.layout_trailer_continue_from_home, R.string.layout_trailer_play_in_background,
        R.string.layout_trailer_pause_on_scroll, R.string.audio_trailer_delay, R.string.layout_trailer_subtitles,
        R.string.layout_trailer_button, R.string.layout_imdb_trailers
    )),
    MORE_PLAYER(R.string.settings_fold_more, R.string.settings_fold_more_sub, PlaybackSection.PLAYER, setOf(
        R.string.playback_internal_player_engine, R.string.playback_external_forward_subtitles,
        R.string.playback_external_send_skip_segments
    )),
    MORE_SOURCES(R.string.settings_fold_more, R.string.settings_fold_more_sub, PlaybackSection.STREAM_SELECTION, setOf(
        R.string.stream_list_extras, R.string.playback_source_line_badges,
        R.string.playback_source_line_release_group
    )),
    MORE_NEXT(R.string.settings_fold_more, R.string.settings_fold_more_sub, PlaybackSection.UP_NEXT, setOf(
        R.string.autoplay_next_episode_fallback, R.string.autoplay_prefer_binge_group, R.string.autoplay_reuse_binge_group, R.string.autoplay_post_play_movie_threshold
    )),
    MORE_INTERFACE(R.string.settings_fold_more, R.string.settings_fold_more_sub, PlaybackSection.PLAYER_INTERFACE, setOf(
        R.string.playback_chapters, R.string.playback_pause_overlay, R.string.playback_stats_corner, R.string.playback_skip_bar
    )),
    MORE_AUDIO(R.string.settings_fold_more, R.string.settings_fold_more_sub, PlaybackSection.AUDIO, setOf(
        R.string.audio_skip_silence, R.string.audio_decoder_priority, R.string.audio_force_optical_passthrough,
        R.string.settings_fold_fewer_speakers, R.string.audio_enable_downmix_title, R.string.audio_number_of_channels,
        R.string.audio_maintain_original_audio_on_downmix_title, R.string.settings_fold_formats,
        R.string.audio_surround_format_mode, R.string.audio_surround_allow_ac3, R.string.audio_surround_allow_eac3,
        R.string.audio_surround_allow_truehd, R.string.audio_surround_allow_dts, R.string.audio_surround_allow_dtshd,
        R.string.audio_surround_transcode_denied, R.string.audio_surround_channel_target, R.string.settings_fold_test_sound,
        R.string.audio_surround_reset_iec_probe, R.string.audio_forget_rejections_title, R.string.audio_forget_tunnel_stalls_title
    )),
    MORE_SUBTITLES(R.string.settings_fold_more, R.string.settings_fold_more_sub, PlaybackSection.SUBTITLES, setOf(
        R.string.speech_subs_settings_title, R.string.speech_subs_model_title, R.string.sub_libass
    )),
    MORE_VIDEO(R.string.settings_fold_more, R.string.settings_fold_more_sub, PlaybackSection.VIDEO, setOf(
        R.string.playback_resolution_matching, R.string.playback_afr_other_sizes, R.string.playback_afr_seamless_switch,
        R.string.playback_afr_allow_low_rates, R.string.playback_dim_hdr_overlays, R.string.audio_strip_hdr10plus_title,
        R.string.playback_true_black_letterbox
    )),
    MORE_TORRENTS(R.string.settings_fold_more, R.string.settings_fold_more_sub, PlaybackSection.P2P, setOf(
        R.string.settings_p2p_hide_stats_title, R.string.settings_p2p_profile_title, R.string.settings_p2p_cache_size_title,
        R.string.settings_p2p_clear_cache_title
    )),
    MORE_HOME(R.string.settings_fold_more, R.string.settings_fold_more_sub, LayoutSection.HOME_CONTENT, setOf(
        R.string.layout_catalog_type, R.string.layout_overall_ratings, R.string.layout_hero_description_auto_scroll
    )),
    MORE_CONTINUE(R.string.settings_fold_more, R.string.settings_fold_more_sub, LayoutSection.CONTINUE_WATCHING, setOf(
        R.string.layout_use_episode_thumbnails_cw, R.string.layout_cw_episodes_left, R.string.layout_next_up_furthest_episode,
        R.string.layout_show_unaired_next_up, R.string.layout_cw_sort_mode
    )),
    MORE_POSTERS(R.string.settings_fold_more, R.string.settings_fold_more_sub, LayoutSection.POSTER_CARD, setOf(
        R.string.layout_always_show_landscape_clearlogo, R.string.layout_addon_landscape_backdrop_logo,
        R.string.layout_show_library_badge
    )),
    MORE_DETAILS(R.string.settings_fold_more, R.string.settings_fold_more_sub, LayoutSection.DETAIL_PAGE, setOf(
        R.string.layout_detail_button_labels, R.string.layout_episode_options_overlay, R.string.layout_episode_synopsis_under_row,
        R.string.random_episode_title, R.string.layout_prefer_external_meta, R.string.layout_show_full_release_date
    )),
    TMDB_FILLS_IN(R.string.settings_fold_tmdb, R.string.settings_fold_tmdb_sub, null, setOf(
        R.string.tmdb_artwork_title, R.string.tmdb_basic_info_title, R.string.tmdb_details_title, R.string.tmdb_credits_title,
        R.string.tmdb_productions_title, R.string.tmdb_networks_title, R.string.tmdb_episodes_title, R.string.tmdb_season_posters_title,
        R.string.tmdb_trailers_title, R.string.tmdb_more_like_this_title, R.string.tmdb_collections_title
    )),
    WHEN_IDLE(R.string.settings_fold_idle, R.string.settings_fold_idle_sub, null, setOf(
        R.string.ambient_mode_title, R.string.ambient_mode_timeout, R.string.ambient_mode_catalogs,
        R.string.appearance_screensaver_enabled, R.string.appearance_screensaver_timeout, R.string.appearance_screensaver_dim
    )),
    FINE_TUNE_LOOK(R.string.settings_fold_fine_tune, R.string.settings_fold_fine_tune_sub, null, setOf(
        R.string.v2_frost_title, R.string.v2_glass_colour_title, R.string.v2_glass_match_accent_title, R.string.v2_glint_ring_title
    )),
    FIXES(R.string.settings_fold_fixes, R.string.settings_fold_fixes_sub, null, setOf(
        R.string.playback_release_decoder_on_background, R.string.autoplay_eager_ready_title, R.string.seek_thumbnails_hardware_title, R.string.audio_remember_delay_per_device,
        R.string.audio_tunneled, R.string.audio_use_system_passthrough, R.string.audio_dtshd_tv_passthrough,
        R.string.sub_libass_render_mode, R.string.sub_libass_render_scale, R.string.playback_afr_settle_delay,
        R.string.audio_dv5_to_dv81_title, R.string.audio_zero_dovi_l5_title, R.string.audio_inject_hdr10_sei_title,
        R.string.audio_mpv_hwdec_title, R.string.mpv_direct_decode_title, R.string.audio_mpv_hi10p_gnext_sw_title
    ))
}

/** Whether a search result points at a row inside this one. */
internal fun SettingsFold.holds(entry: SettingsSearchEntry): Boolean =
    entry.title in rows && (section == null || section == entry.playback || section == entry.layout)

@Composable
internal fun SettingsFoldRow(
    fold: SettingsFold,
    /** What the rows inside are set to, in a word or two. */
    state: String? = null,
    /** Shown where no word fits: something inside is not as Arc comes. */
    changed: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var open by rememberSaveable(fold) { mutableStateOf(false) }
    val wanted = LocalSettingsJump.current?.target?.entry?.let(fold::holds) == true
    LaunchedEffect(wanted) { if (wanted) open = true }
    val shown = open || wanted
    val openOrClosed = stringResource(if (shown) R.string.layout_open else R.string.layout_closed)
    SettingsActionRow(
        title = stringResource(fold.title),
        subtitle = stringResource(fold.description),
        value = state ?: if (changed) stringResource(R.string.settings_fold_changed) else null,
        valueMaxLines = 2,
        trailingIcon = if (shown) Icons.Default.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight,
        onClick = { open = !shown },
        modifier = Modifier.semantics { stateDescription = openOrClosed }
    )
    if (shown) {
        Column(modifier = Modifier.padding(start = NuvioTheme.spacing.lg), verticalArrangement = Arrangement.spacedBy(if (isFlatSettingsStyle()) 4.dp else NuvioTheme.spacing.sm), content = content)
    }
}
