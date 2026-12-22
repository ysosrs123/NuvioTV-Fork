package com.nuvio.tv.ui.streamchoice

import android.content.res.Resources
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.AudioFormat
import com.nuvio.tv.core.streamrules.CodecVerdict
import com.nuvio.tv.core.streamrules.DeviceFacts
import com.nuvio.tv.core.streamrules.HdrFormat
import com.nuvio.tv.core.streamrules.SoundSystem
import com.nuvio.tv.core.streamrules.VideoCodec
import com.nuvio.tv.core.streamrules.ViewingStyle
import kotlin.math.roundToInt

/** One line of Check this TV: a label and what was found. */
data class TvFactLine(val label: String, val value: String)

/** The style Check this TV suggests, and whether very large files may still buffer at the measured speed. */
data class StyleSuggestion(val style: ViewingStyle, val largeFilesMayBuffer: Boolean)

/**
 * Plain words for what this TV can do, built from [DeviceFacts] and the audio route. Every line says
 * "not checked yet" rather than guessing.
 */
object TvFactsText {
    private val CODEC_ORDER = listOf(VideoCodec.HEVC, VideoCodec.AV1, VideoCodec.AVC, VideoCodec.VC1, VideoCodec.VP9, VideoCodec.MPEG2, VideoCodec.XVID_DIVX)
    private val AUDIO_ORDER = listOf(AudioFormat.ATMOS, AudioFormat.TRUEHD, AudioFormat.DTS_X, AudioFormat.DTS_HD_MA, AudioFormat.DTS, AudioFormat.DDP, AudioFormat.DD)

    /** Remuxes above this speed play without the "may buffer" note. */
    private const val REMUX_SAFE_MBPS = 120.0

    fun suggest(facts: DeviceFacts?): StyleSuggestion {
        val speed = facts?.speedMbps
        val style = when {
            facts?.lowMemory == true -> ViewingStyle.LOW_POWER
            speed != null && speed < 12.0 -> ViewingStyle.DATA_SAVER
            speed != null && speed < 30.0 -> ViewingStyle.HD_1080
            else -> ViewingStyle.RECOMMENDED
        }
        val buffer = style == ViewingStyle.RECOMMENDED && speed != null && speed < REMUX_SAFE_MBPS
        return StyleSuggestion(style, buffer)
    }

    /** What Automatic resolves to on this TV, the same reading the engine makes. */
    fun automaticSound(facts: DeviceFacts?): SoundSystem {
        if (facts == null || !facts.known) return SoundSystem.AV_RECEIVER
        return when {
            facts.passthrough.any { it == AudioFormat.TRUEHD || it == AudioFormat.DTS_HD_MA } -> SoundSystem.AV_RECEIVER
            facts.passthrough.any { it == AudioFormat.DDP || it == AudioFormat.ATMOS } -> SoundSystem.SOUNDBAR
            (facts.outputChannels ?: 2) <= 2 -> SoundSystem.TV_SPEAKERS
            else -> SoundSystem.SOUNDBAR
        }
    }

    fun lines(res: Resources, facts: DeviceFacts?, routeKey: String?): List<TvFactLine> {
        val sep = res.getString(R.string.stream_reason_separator)
        val unknown = res.getString(R.string.stream_check_unknown)
        return listOf(
            TvFactLine(res.getString(R.string.stream_check_picture), picture(res, facts) ?: unknown),
            TvFactLine(res.getString(R.string.stream_check_video), video(res, facts, sep) ?: unknown),
            TvFactLine(res.getString(R.string.stream_check_sound_goes), soundGoes(res, facts, routeKey, sep) ?: unknown),
            TvFactLine(res.getString(R.string.stream_check_sound_formats), soundFormats(res, facts) ?: unknown),
            TvFactLine(res.getString(R.string.stream_check_internet), internet(res, facts) ?: unknown)
        )
    }

    /** The line under "What this TV can play": the summary once the formats are checked, else the speed on its own. */
    fun rowSubtitle(res: Resources, facts: DeviceFacts?, formatsChecked: Boolean): String {
        if (formatsChecked) summary(res, facts)?.let { return it }
        val mbps = facts?.speedMbps?.roundToInt() ?: return res.getString(R.string.stream_choice_tv_check_subtitle)
        return res.getString(R.string.stream_choice_tv_speed_only_subtitle, mbps)
    }

    /** The short summary under "What this TV can play": best picture, best sound, speed. */
    fun summary(res: Resources, facts: DeviceFacts?): String? {
        facts ?: return null
        val parts = listOfNotNull(
            when {
                HdrFormat.DV_HDR10 in facts.hdr -> res.getString(R.string.stream_reason_dolby_vision)
                HdrFormat.HDR10_PLUS in facts.hdr -> "HDR10+"
                HdrFormat.HDR10 in facts.hdr -> "HDR10"
                else -> null
            },
            AUDIO_ORDER.firstOrNull { it in facts.passthrough }?.let(ReasonText::audioName),
            facts.speedMbps?.let { res.getString(R.string.stream_check_speed, it.roundToInt()) }
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(res.getString(R.string.stream_reason_separator))
    }

    private fun picture(res: Resources, facts: DeviceFacts?): String? {
        facts ?: return null
        if (!facts.known) return null
        val names = buildList {
            if (HdrFormat.DV_HDR10 in facts.hdr) add(res.getString(R.string.stream_reason_dolby_vision))
            if (HdrFormat.HDR10 in facts.hdr) add("HDR10")
            if (HdrFormat.HDR10_PLUS in facts.hdr) add("HDR10+")
            if (HdrFormat.HLG in facts.hdr) add("HLG")
        }
        return if (names.isEmpty()) res.getString(R.string.stream_check_sdr_only) else names.joinToString(", ")
    }

    private fun video(res: Resources, facts: DeviceFacts?, sep: String): String? {
        facts ?: return null
        fun group(verdict: CodecVerdict): List<String> = CODEC_ORDER.filter { facts.verdict(it) == verdict }.map(ReasonText::codecName) +
            if (facts.hi10p == verdict) listOf("Hi10P") else emptyList()
        val plays = group(CodecVerdict.PLAYS)
        val slow = group(CodecVerdict.SLOW)
        val fails = group(CodecVerdict.FAILS)
        if (plays.isEmpty() && slow.isEmpty() && fails.isEmpty()) return null
        val unchecked = CODEC_ORDER.filter { facts.verdict(it) == CodecVerdict.NOT_CHECKED && it != VideoCodec.XVID_DIVX }.map(ReasonText::codecName)
        return listOfNotNull(
            plays.takeIf { it.isNotEmpty() }?.let { res.getString(R.string.stream_check_plays, it.joinToString(", ")) },
            slow.takeIf { it.isNotEmpty() }?.let { res.getString(R.string.stream_check_slow, it.joinToString(", ")) },
            fails.takeIf { it.isNotEmpty() }?.let { res.getString(R.string.stream_check_fails, it.joinToString(", ")) },
            unchecked.takeIf { it.isNotEmpty() }?.let { res.getString(R.string.stream_check_not_checked, it.joinToString(", ")) }
        ).joinToString(sep)
    }

    private fun soundGoes(res: Resources, facts: DeviceFacts?, routeKey: String?, sep: String): String? {
        val route = routeKey?.let { routeName(res, it) }
        val channels = facts?.outputChannels?.let {
            if (it <= 2) res.getString(R.string.stream_check_stereo_out) else res.getString(R.string.stream_check_channels, it)
        }
        return listOfNotNull(route, channels).takeIf { it.isNotEmpty() }?.joinToString(sep)
    }

    private fun soundFormats(res: Resources, facts: DeviceFacts?): String? {
        facts ?: return null
        val sent = AUDIO_ORDER.filter { it in facts.passthrough }.map(ReasonText::audioName)
        return if (sent.isEmpty()) res.getString(R.string.stream_check_decoded)
        else res.getString(R.string.stream_check_pass_through, sent.joinToString(", "))
    }

    private fun internet(res: Resources, facts: DeviceFacts?): String? {
        facts ?: return null
        val mbps = facts.speedMbps?.roundToInt() ?: return null
        return if (facts.steady) res.getString(R.string.stream_check_speed_steady, mbps)
        else res.getString(R.string.stream_check_speed_unsteady, mbps)
    }

    internal fun routeName(res: Resources, routeKey: String): String? {
        val type = routeKey.substringAfter("type:", "").substringBefore('|')
        return when {
            type.startsWith("hdmi_earc") || type.startsWith("hdmi_arc") -> res.getString(R.string.stream_check_route_earc)
            type.startsWith("hdmi") -> res.getString(R.string.stream_check_route_hdmi)
            type.startsWith("bluetooth") || type.startsWith("ble") -> res.getString(R.string.stream_check_route_bluetooth)
            type.startsWith("usb") -> res.getString(R.string.stream_check_route_usb)
            type.contains("speaker") -> res.getString(R.string.stream_check_route_speakers)
            else -> null
        }
    }
}
