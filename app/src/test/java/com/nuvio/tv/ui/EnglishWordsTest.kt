package com.nuvio.tv.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Arc's English says "film", and "source" for something that can be played. */
class EnglishWordsTest {
    /** Streaming as an activity or a service, technical terms and names of others. */
    private val meantThatWay = setOf(
        "assessment_grounds_parallel_cannot",
        "assessment_grounds_vod_off",
        "assessment_grounds_vod_writes",
        "audio_autoplay_trailers_sub_direct_only",
        "calendar_film_digital",
        "calendar_streaming",
        "collections_editor_emoji_category_streaming",
        "collections_editor_tmdb_director_title_placeholder",
        "collections_editor_tmdb_movie_title_placeholder",
        "collections_editor_tmdb_person_title_placeholder",
        "collections_editor_tmdb_tv_title_placeholder",
        "debug_generate_library_subtitle",
        "essential_addon_setup_subtitle",
        "essential_p2p_streams",
        "film_share_apps",
        "formats_line_disc_sub",
        "genre_tv_movie",
        "layout_autoplay_trailer_expanded_sub_direct_only",
        "layout_autoplay_trailer_sub_direct_only",
        "layout_cw_sort_streaming",
        "licenses_attributions_justwatch_body",
        "licenses_attributions_sources_body",
        "licenses_attributions_tmdb_body",
        "licenses_attributions_tmdb_title",
        "p2p_consent_body",
        "p2p_consent_title",
        "p2p_download_subtitle",
        "playback_cache_vod_sub",
        "playback_net_custom_sub",
        "player_error_card_proxy_mpv",
        "player_error_card_proxy_rejected",
        "player_error_card_proxy_unreachable",
        "player_error_no_stream_url",
        "player_error_usenet_damaged_parts",
        "player_stream_error_invalid_url",
        "player_torrent_preparing_stream",
        "proxy_dialog_subtitle",
        "proxy_note",
        "proxy_subtitle",
        "proxy_title",
        "scout_country_setting_sub",
        "scout_country_top",
        "scout_country_why_top",
        "sentry_not_sent_body",
        "servers_failure_stream_limit",
        "servers_play_method_direct_stream",
        "settings_p2p_subtitle",
        "settings_p2p_title",
        "stream_style_streaming_4k",
        "usenet_profile_description",
        "usenet_search_user_agent_description"
    )

    @Test
    fun `no text says movie or stream by habit`() {
        val dir = listOf(File("src/main/res/values"), File("app/src/main/res/values")).first { it.isDirectory }
        val text = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        val old = Regex("""\b(movies?|streams?)\b""", RegexOption.IGNORE_CASE)
        val found = dir.listFiles { file -> file.extension == "xml" }!!.sorted().flatMap { file ->
            text.findAll(file.readText()).filter { old.containsMatchIn(it.groupValues[2]) }.map { it.groupValues[1] }
        }
        assertEquals("Say film or source, or add it here with a reason", emptyList<String>(), found - meantThatWay)
    }
}
