package com.nuvio.tv.ui.streamchoice

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.AudioFormat
import com.nuvio.tv.core.streamrules.BestMatch
import com.nuvio.tv.core.streamrules.HdrFormat
import com.nuvio.tv.core.streamrules.Reason
import com.nuvio.tv.core.streamrules.ReasonKind
import com.nuvio.tv.core.streamrules.SoundSystem
import com.nuvio.tv.core.streamrules.SourceType
import com.nuvio.tv.core.streamrules.StreamFlag
import com.nuvio.tv.core.streamrules.Tier
import com.nuvio.tv.core.streamrules.TraitKeys
import com.nuvio.tv.core.streamrules.TrustedList
import com.nuvio.tv.core.streamrules.VideoCodec
import com.nuvio.tv.core.streamrules.ViewingStyle

/**
 * Turns the engine's [Reason] and [Tier] values into viewer text. The engine never builds display text;
 * every screen that explains a pick (stream list, player sources panel, details source line) asks here.
 */
object ReasonText {
    /** One reason, or null for a reason that adds nothing on its own (a remux folded into its resolution). */
    fun reason(res: Resources, reason: Reason): String? = when (reason.kind) {
        ReasonKind.RESOLUTION -> resolution(res, reason.arg)
        ReasonKind.REMUX -> res.getString(R.string.stream_reason_remux)
        ReasonKind.DOLBY_VISION -> res.getString(R.string.stream_reason_dolby_vision)
        ReasonKind.PLAYS_AS_HDR10 -> res.getString(R.string.stream_reason_plays_as_hdr10)
        ReasonKind.HDR10_PLUS -> res.getString(R.string.stream_reason_hdr10_plus)
        ReasonKind.HDR10 -> res.getString(R.string.stream_reason_hdr10)
        ReasonKind.ATMOS -> res.getString(R.string.stream_reason_atmos)
        ReasonKind.LOSSLESS -> channels(reason.arg)?.let { res.getString(R.string.stream_reason_lossless_channels, it) }
            ?: res.getString(R.string.stream_reason_lossless)
        ReasonKind.CORE_TRACK -> res.getString(R.string.stream_reason_core_track)
        ReasonKind.STEREO -> res.getString(R.string.stream_reason_stereo)
        ReasonKind.READY_TO_PLAY -> res.getString(R.string.stream_reason_ready)
        ReasonKind.NEEDS_DOWNLOAD -> res.getString(R.string.stream_reason_needs_download)
        ReasonKind.FITS_SPEED -> reason.arg?.let { res.getString(R.string.stream_reason_fits_speed, it) }
        ReasonKind.MAY_BUFFER -> res.getString(R.string.stream_reason_may_buffer)
        ReasonKind.SOURCE_PRIORITY -> reason.arg?.let { res.getString(R.string.stream_reason_source_priority, it) }
        ReasonKind.PREFERRED -> reason.arg?.let { res.getString(R.string.stream_reason_preferred, traitName(res, it)) }
        ReasonKind.ADDON_ORDER -> reason.arg?.let { res.getString(R.string.stream_reason_addon_order, it) }
        ReasonKind.TRUSTED_GROUP -> trustedGroup(res, reason.arg)
        ReasonKind.SEADEX_BEST -> res.getString(
            if (reason.arg == BestMatch.GROUP.name) R.string.stream_reason_seadex_group else R.string.stream_reason_seadex_release
        )
        ReasonKind.LOW_QUALITY_GROUP -> reason.arg?.takeIf { it.isNotBlank() }
            ?.let { res.getString(R.string.stream_reason_group, it, res.getString(R.string.stream_reason_low_quality)) }
            ?: res.getString(R.string.stream_reason_low_quality)
        ReasonKind.SMALL_FOR_LABEL -> reason.arg?.takeIf { it.isNotBlank() }
            ?.let { res.getString(R.string.stream_reason_small_for_label_mbps, it) }
            ?: res.getString(R.string.stream_reason_small_for_label)
        ReasonKind.ANOTHER_TITLE -> reason.arg?.let { res.getString(R.string.stream_reason_another_title, it) }
        ReasonKind.DEBRID_MAY_REFUSE -> res.getString(R.string.stream_reason_debrid_may_refuse)
        ReasonKind.INCOMPLETE_PACK -> res.getString(R.string.stream_reason_incomplete_pack)
        ReasonKind.UNTRUSTED_4K_ENCODE -> res.getString(R.string.stream_reason_untrusted_4k_encode)
        ReasonKind.TOP_GROUP -> reason.arg?.takeIf { it.isNotBlank() }?.let { res.getString(R.string.stream_reason_top_group, it) }
            ?: res.getString(R.string.stream_reason_seadex_release)
        ReasonKind.FAILS_ON_THIS_TV -> res.getString(R.string.stream_reason_fails_on_tv, traitName(res, reason.arg))
        ReasonKind.SLOW_ON_THIS_TV -> res.getString(R.string.stream_reason_slow_on_tv, traitName(res, reason.arg))
        ReasonKind.DOLBY_VISION_ONLY -> res.getString(R.string.stream_reason_dolby_vision_only)
        ReasonKind.NEVER_CHOICE -> reason.arg?.let { res.getString(R.string.stream_reason_never, traitName(res, it)) }
        ReasonKind.MISSING_MUST -> reason.arg?.let { res.getString(R.string.stream_reason_missing_must, traitName(res, it)) }
    }

    /** "FraMeSToR · a top remux group", from the engine's "group|LIST|tier". */
    fun trustedGroup(res: Resources, arg: String?): String? {
        val parts = arg?.split('|') ?: return null
        val group = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return null
        val list = TraitKeys.enumOrNull<TrustedList>(parts.getOrNull(1)) ?: return null
        val tier = parts.getOrNull(2)?.toIntOrNull() ?: 3
        return res.getString(R.string.stream_reason_group, group, trustedListText(res, list, tier))
    }

    fun trustedListText(res: Resources, list: TrustedList, tier: Int): String {
        if (list == TrustedList.GOOD_SMALL_FILES) return res.getString(R.string.stream_trusted_small_files)
        val kind = res.getString(trustedListRes(list))
        return when {
            tier <= 1 -> res.getString(R.string.stream_trusted_tier_1, kind)
            tier == 2 -> res.getString(R.string.stream_trusted_tier_2, kind)
            else -> res.getString(R.string.stream_trusted_tier_3, kind)
        }
    }

    fun trustedListRes(list: TrustedList): Int = when (list) {
        TrustedList.REMUX -> R.string.stream_trusted_list_remux
        TrustedList.UHD_BLURAY -> R.string.stream_trusted_list_uhd_bluray
        TrustedList.HD_BLURAY -> R.string.stream_trusted_list_hd_bluray
        TrustedList.WEB -> R.string.stream_trusted_list_web
        TrustedList.ASIAN -> R.string.stream_trusted_list_asian
        TrustedList.ANIME_BLURAY -> R.string.stream_trusted_list_anime_bluray
        TrustedList.ANIME_WEB -> R.string.stream_trusted_list_anime_web
        TrustedList.GERMAN_REMUX -> R.string.stream_trusted_list_german_remux
        TrustedList.GERMAN_BLURAY -> R.string.stream_trusted_list_german_bluray
        TrustedList.GERMAN_WEB -> R.string.stream_trusted_list_german_web
        TrustedList.FRENCH_REMUX -> R.string.stream_trusted_list_french_remux
        TrustedList.FRENCH_UHD_BLURAY -> R.string.stream_trusted_list_french_uhd_bluray
        TrustedList.FRENCH_HD_BLURAY -> R.string.stream_trusted_list_french_hd_bluray
        TrustedList.FRENCH_WEB -> R.string.stream_trusted_list_french_web
        TrustedList.GOOD_SMALL_FILES -> R.string.stream_trusted_list_small_files
    }

    /**
     * The "why this one" line: reasons joined in the engine's order, a remux folded into its resolution
     * ("4K remux"), at most [max] parts.
     */
    fun line(res: Resources, reasons: List<Reason>, max: Int = 5): String {
        val parts = ArrayList<String>(reasons.size)
        val remux = reasons.any { it.kind == ReasonKind.REMUX }
        for (reason in reasons) {
            val text = when {
                reason.kind == ReasonKind.REMUX && reasons.any { it.kind == ReasonKind.RESOLUTION && !it.arg.isNullOrBlank() } -> null
                reason.kind == ReasonKind.RESOLUTION && remux ->
                    resolution(res, reason.arg)?.let { res.getString(R.string.stream_reason_resolution_remux, it) }
                else -> reason(res, reason)
            }
            if (!text.isNullOrBlank() && text !in parts) parts += text
            if (parts.size == max) break
        }
        return parts.joinToString(res.getString(R.string.stream_reason_separator))
    }

    /** The first reason a stream was hidden, for the folded "Hidden" row. */
    fun hiddenWhy(res: Resources, reasons: List<Reason>): String? = reasons.firstNotNullOfOrNull { reason(res, it) }

    /** The list heading for a tier; hidden tiers carry their count. */
    fun tier(res: Resources, tier: Tier, count: Int = 0): String = when (tier) {
        Tier.BEST -> res.getString(R.string.stream_tier_best)
        Tier.GOOD -> res.getString(R.string.stream_tier_good)
        Tier.MAY_BUFFER -> res.getString(R.string.stream_tier_may_buffer)
        Tier.OTHER -> res.getString(R.string.stream_tier_other)
        Tier.HIDDEN_BY_STYLE -> res.getString(R.string.stream_tier_hidden_style, count)
        Tier.HIDDEN_FOR_TV -> res.getString(R.string.stream_tier_hidden_tv, count)
    }

    /** The "Best match" mark (fork #229). */
    fun bestMatch(res: Resources): String = res.getString(R.string.stream_tier_best)

    fun whyLabel(res: Resources): String = res.getString(R.string.stream_reason_why)

    fun sortedFor(res: Resources, style: ViewingStyle): String = res.getString(R.string.stream_tier_sorted_for, styleName(res, style))

    /** The details-page line under a viewing style: "Best match: 4K remux · Dolby Vision". */
    fun detailsLine(res: Resources, reasons: List<Reason>): String? =
        line(res, reasons.filter { it.kind in DETAILS_KINDS }, max = 3).takeIf { it.isNotBlank() }
            ?.let { res.getString(R.string.stream_reason_details_line, it) }

    fun styleName(res: Resources, style: ViewingStyle): String = res.getString(styleNameRes(style))

    fun styleDescription(res: Resources, style: ViewingStyle): String = res.getString(styleDescriptionRes(style))

    fun soundName(res: Resources, sound: SoundSystem): String = res.getString(soundNameRes(sound))

    fun soundDescription(res: Resources, sound: SoundSystem): String = res.getString(soundDescriptionRes(sound))



    /** The typical film size and picture rating shown beside a style; null for Custom. */
    fun styleSize(res: Resources, style: ViewingStyle): String? {
        val size = when (style) {
            ViewingStyle.HOME_CINEMA -> res.getString(R.string.stream_style_size_range, 40, 70)
            ViewingStyle.STREAMING_4K -> res.getString(R.string.stream_style_size_range, 15, 35)
            ViewingStyle.HD_1080 -> res.getString(R.string.stream_style_size_range, 4, 15)
            ViewingStyle.DATA_SAVER -> res.getString(R.string.stream_style_size_range, 1, 4)
            ViewingStyle.LOW_POWER -> res.getString(R.string.stream_style_size_range, 5, 20)
            ViewingStyle.RECOMMENDED -> res.getString(R.string.stream_style_size_recommended)
            ViewingStyle.QUICK_START -> res.getString(R.string.stream_style_size_quick_start)
            ViewingStyle.ANIME -> res.getString(R.string.stream_style_size_episode_range, 1, 4)
            ViewingStyle.CUSTOM -> return null
        }
        val picture = when (style) {
            ViewingStyle.HOME_CINEMA -> 10
            ViewingStyle.STREAMING_4K -> 8
            ViewingStyle.HD_1080, ViewingStyle.LOW_POWER -> 7
            ViewingStyle.DATA_SAVER -> 5
            else -> null
        }
        return if (picture == null) size else size + "\n" + res.getString(R.string.stream_style_picture_of, picture, 10)
    }

    /** The order the styles are offered in. */
    val STYLES: List<ViewingStyle> = listOf(
        ViewingStyle.RECOMMENDED, ViewingStyle.HOME_CINEMA, ViewingStyle.STREAMING_4K, ViewingStyle.HD_1080,
        ViewingStyle.DATA_SAVER, ViewingStyle.LOW_POWER, ViewingStyle.QUICK_START, ViewingStyle.ANIME, ViewingStyle.CUSTOM
    )

    fun styleNameRes(style: ViewingStyle): Int = when (style) {
        ViewingStyle.RECOMMENDED -> R.string.stream_style_recommended
        ViewingStyle.HOME_CINEMA -> R.string.stream_style_home_cinema
        ViewingStyle.STREAMING_4K -> R.string.stream_style_streaming_4k
        ViewingStyle.HD_1080 -> R.string.stream_style_hd_1080
        ViewingStyle.DATA_SAVER -> R.string.stream_style_data_saver
        ViewingStyle.LOW_POWER -> R.string.stream_style_low_power
        ViewingStyle.QUICK_START -> R.string.stream_style_quick_start
        ViewingStyle.ANIME -> R.string.stream_style_anime
        ViewingStyle.CUSTOM -> R.string.stream_style_custom
    }

    fun styleDescriptionRes(style: ViewingStyle): Int = when (style) {
        ViewingStyle.RECOMMENDED -> R.string.stream_style_recommended_description
        ViewingStyle.HOME_CINEMA -> R.string.stream_style_home_cinema_description
        ViewingStyle.STREAMING_4K -> R.string.stream_style_streaming_4k_description
        ViewingStyle.HD_1080 -> R.string.stream_style_hd_1080_description
        ViewingStyle.DATA_SAVER -> R.string.stream_style_data_saver_description
        ViewingStyle.LOW_POWER -> R.string.stream_style_low_power_description
        ViewingStyle.QUICK_START -> R.string.stream_style_quick_start_description
        ViewingStyle.ANIME -> R.string.stream_style_anime_description
        ViewingStyle.CUSTOM -> R.string.stream_style_custom_description
    }

    fun soundNameRes(sound: SoundSystem): Int = when (sound) {
        SoundSystem.AUTOMATIC -> R.string.stream_sound_automatic
        SoundSystem.TV_SPEAKERS -> R.string.stream_sound_tv_speakers
        SoundSystem.SOUNDBAR -> R.string.stream_sound_soundbar
        SoundSystem.AV_RECEIVER -> R.string.stream_sound_av_receiver
    }

    fun soundDescriptionRes(sound: SoundSystem): Int = when (sound) {
        SoundSystem.AUTOMATIC -> R.string.stream_sound_automatic_description
        SoundSystem.TV_SPEAKERS -> R.string.stream_sound_tv_speakers_description
        SoundSystem.SOUNDBAR -> R.string.stream_sound_soundbar_description
        SoundSystem.AV_RECEIVER -> R.string.stream_sound_av_receiver_description
    }





    /**
     * A friendly name for a reason argument. The engine passes enum names ("AV1", "REMUX", "DV_ONLY", "HI10P"),
     * "2160p", group names and words; names of formats stay as their makers write them.
     */
    fun traitName(res: Resources, arg: String?): String {
        if (arg.isNullOrBlank()) return ""
        if (arg == "HI10P") return "Hi10P"
        enumValues<VideoCodec>().firstOrNull { it.name == arg }?.let { return codecName(it) }
        enumValues<HdrFormat>().firstOrNull { it.name == arg }?.let {
            return when (it) {
                HdrFormat.DV_ONLY -> res.getString(R.string.stream_trait_dv_only)
                HdrFormat.DV_HDR10 -> res.getString(R.string.stream_trait_dv_hdr10)
                HdrFormat.HDR10_PLUS -> "HDR10+"
                HdrFormat.HDR10 -> "HDR10"
                HdrFormat.HLG -> "HLG"
            }
        }
        enumValues<AudioFormat>().firstOrNull { it.name == arg }?.let { return audioName(it) }
        enumValues<SourceType>().firstOrNull { it.name == arg }?.let {
            return when (it) {
                SourceType.REMUX -> "Remux"
                SourceType.BLURAY -> "Blu-ray"
                SourceType.WEB_DL -> "WEB-DL"
                SourceType.WEBRIP -> "WEBRip"
                SourceType.HDTV -> "HDTV"
                SourceType.DVD -> "DVD"
                SourceType.CAM -> res.getString(R.string.stream_trait_cam)
                SourceType.TELESYNC -> res.getString(R.string.stream_trait_telesync)
                SourceType.SCREENER -> res.getString(R.string.stream_trait_screener)
                SourceType.UNKNOWN -> arg
            }
        }
        enumValues<StreamFlag>().firstOrNull { it.name == arg }?.let {
            return when (it) {
                StreamFlag.THREE_D -> res.getString(R.string.stream_trait_three_d)
                StreamFlag.AI_UPSCALE -> res.getString(R.string.stream_trait_ai_upscale)
                StreamFlag.IMAX -> "IMAX"
                StreamFlag.OPEN_MATTE -> "Open Matte"
                StreamFlag.HARDCODED_SUBS -> res.getString(R.string.stream_trait_hardcoded_subs)
                StreamFlag.SAMPLE -> res.getString(R.string.stream_trait_sample)
                StreamFlag.DISC_IMAGE -> res.getString(R.string.stream_trait_disc_image)
                StreamFlag.EXTENDED -> res.getString(R.string.stream_trait_extended)
                StreamFlag.REPACK -> "REPACK"
                StreamFlag.DUBBED -> res.getString(R.string.stream_trait_dubbed)
                StreamFlag.MULTI -> res.getString(R.string.stream_trait_multi)
            }
        }
        return when (arg) {
            "Sdr" -> res.getString(R.string.stream_trait_sdr)
            "Interlaced" -> res.getString(R.string.stream_trait_interlaced)
            "HighFrameRate" -> res.getString(R.string.stream_trait_high_frame_rate)
            "ReadyToPlay" -> res.getString(R.string.stream_trait_ready)
            "Stereo" -> res.getString(R.string.stream_reason_stereo)
            "Hi10p" -> "Hi10P"
            "UnknownGroup" -> res.getString(R.string.stream_trait_unknown_group)
            "OriginalLanguage" -> res.getString(R.string.stream_trait_original_language)
            else -> resolutionArg(arg)?.let { resolution(res, it) } ?: arg
        }
    }

    fun codecName(codec: VideoCodec): String = when (codec) {
        VideoCodec.AV1 -> "AV1"
        VideoCodec.HEVC -> "HEVC"
        VideoCodec.AVC -> "H.264"
        VideoCodec.VC1 -> "VC-1"
        VideoCodec.VP9 -> "VP9"
        VideoCodec.MPEG2 -> "MPEG-2"
        VideoCodec.XVID_DIVX -> "XviD and DivX"
        VideoCodec.UNKNOWN -> "?"
    }

    fun audioName(format: AudioFormat): String = when (format) {
        AudioFormat.TRUEHD -> "Dolby TrueHD"
        AudioFormat.ATMOS -> "Atmos"
        AudioFormat.DTS_X -> "DTS:X"
        AudioFormat.DTS_HD_MA -> "DTS-HD MA"
        AudioFormat.DTS -> "DTS"
        AudioFormat.DDP -> "Dolby Digital Plus"
        AudioFormat.DD -> "Dolby Digital"
        AudioFormat.AAC -> "AAC"
        AudioFormat.OPUS -> "Opus"
        AudioFormat.FLAC -> "FLAC"
        AudioFormat.PCM -> "PCM"
    }

    private val DETAILS_KINDS = setOf(
        ReasonKind.RESOLUTION, ReasonKind.REMUX, ReasonKind.DOLBY_VISION, ReasonKind.PLAYS_AS_HDR10,
        ReasonKind.HDR10_PLUS, ReasonKind.HDR10, ReasonKind.ATMOS, ReasonKind.LOSSLESS
    )

    private fun resolutionArg(arg: String): String? = arg.removeSuffix("p").takeIf { arg.endsWith("p") && it.toIntOrNull() != null }

    private fun resolution(res: Resources, arg: String?): String? {
        val p = arg?.toIntOrNull() ?: return null
        return if (p >= 2160) res.getString(R.string.stream_reason_resolution_4k) else res.getString(R.string.stream_reason_resolution_p, p.toString())
    }

    /** "7.1" or "5.1" from the engine's channel count; a whole number reads as "2.0". */
    private fun channels(arg: String?): String? {
        val value = arg?.toFloatOrNull() ?: return null
        if (value <= 0f) return null
        return String.format(java.util.Locale.ROOT, "%.1f", value)
    }
}

@Composable
fun reasonLine(reasons: List<com.nuvio.tv.core.streamrules.Reason>, max: Int = 5): String =
    ReasonText.line(LocalContext.current.resources, reasons, max)

@Composable
fun tierHeading(tier: Tier, count: Int = 0): String = ReasonText.tier(LocalContext.current.resources, tier, count)
