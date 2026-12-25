package com.nuvio.tv.core.player

import androidx.media3.common.MimeTypes

object SurroundFormatResolver {

    fun routeKeyIsHdmiArc(routeKey: String?): Boolean {
        if (routeKey == null) return false
        val type = routeKey.substringAfter("type:", missingDelimiterValue = "")
            .substringBefore("|")
        return type == "hdmi_arc"
    }

    data class DirectSupport(
        val ac3: Boolean,
        val eac3: Boolean,
        val trueHd: Boolean,
        val dts: Boolean,
        val dtsHd: Boolean
    )

    data class Resolution(
        val policy: AudioPassthroughPolicy,
        val transcodePreferred: Boolean,
        val inferredChannelTarget: Int?,
        val surroundAacToAc3: Boolean = false
    ) {
        companion object {
            val INERT = Resolution(AudioPassthroughPolicy.ALLOW_ALL, false, null)
        }
    }

    private val groupRepresentativeMimes = listOf(
        MimeTypes.AUDIO_AC3,
        MimeTypes.AUDIO_E_AC3,
        MimeTypes.AUDIO_TRUEHD,
        MimeTypes.AUDIO_DTS,
        MimeTypes.AUDIO_DTS_HD
    )

    /**
     * True where the settings alone say DTS-HD goes out as its DTS core: Manual with DTS ticked and DTS-HD not, and
     * Auto with the TV soundbar switch on, as ARC carries plain DTS but not DTS-HD.
     */
    fun dtsHdAsCoreByChoice(
        manualMode: Boolean,
        allowDts: Boolean,
        allowDtsHd: Boolean,
        tvArcSoundbar: Boolean,
        softwareDecodersAvailable: Boolean
    ): Boolean = if (manualMode) allowDts && !allowDtsHd else tvArcSoundbar && softwareDecodersAvailable

    private const val SURROUND_AAC_ON_ANY_STEREO_OUTPUT = false

    fun resolve(
        manualMode: Boolean,
        allowAc3: Boolean,
        allowEac3: Boolean,
        allowTrueHd: Boolean,
        allowDts: Boolean,
        allowDtsHd: Boolean,
        manualTranscodePreferred: Boolean,
        manualChannelTargetChannels: Int?,
        direct: DirectSupport?,
        rawMaxPcmChannels: Int?,
        routeIsBluetooth: Boolean,
        routeIsHdmiArc: Boolean,
        softwareDecodersAvailable: Boolean,
        forceOpticalActive: Boolean,
        learnedDeniedGroups: Set<AudioPassthroughPolicy.Group>,
        tvArcSoundbar: Boolean = false,
        downmixChosen: Boolean = false
    ): Resolution {
        if (routeIsBluetooth) return Resolution.INERT

        if (!manualMode && forceOpticalActive) return Resolution.INERT

        // Plain ARC carries 2-ch PCM and compressed 5.1 only, whatever the HAL claims.
        val arcSoundbar = !manualMode && (tvArcSoundbar || routeIsHdmiArc)
        // Manual keeps the viewer's own passthrough list; the ticked soundbar only limits what decoded sound may be.
        val manualArcSoundbar = manualMode && tvArcSoundbar
        val maxPcmChannels = if (arcSoundbar || manualArcSoundbar) 2 else rawMaxPcmChannels

        val policy = if (manualMode) {
            AudioPassthroughPolicy(
                allowAc3 = allowAc3,
                allowEac3 = allowEac3,
                allowTrueHd = allowTrueHd,
                allowDts = allowDts,
                allowDtsHd = allowDtsHd,
                softwareDecodersAvailable = softwareDecodersAvailable,
                learnedDeniedGroups = learnedDeniedGroups
            )
        } else if (direct == null) {
            AudioPassthroughPolicy(
                allowTrueHd = !arcSoundbar,
                allowDtsHd = !arcSoundbar,
                softwareDecodersAvailable = softwareDecodersAvailable,
                learnedDeniedGroups = learnedDeniedGroups
            )
        } else {
            val dtsHdAllowed = when {
                arcSoundbar -> direct.dts && !direct.dtsHd
                direct.dtsHd -> true
                direct.dts -> !(maxPcmChannels != null && maxPcmChannels > 2)
                else -> false
            }
            AudioPassthroughPolicy(
                allowAc3 = direct.ac3,
                allowEac3 = direct.eac3,
                allowTrueHd = direct.trueHd && !arcSoundbar,
                allowDts = direct.dts,
                allowDtsHd = dtsHdAllowed,
                softwareDecodersAvailable = softwareDecodersAvailable,
                learnedDeniedGroups = learnedDeniedGroups
            )
        }

        val anythingDenied = groupRepresentativeMimes.any { policy.deniesPassthrough(it) }

        val transcodePreferred = when {
            !anythingDenied || manualChannelTargetChannels == 2 -> false
            manualMode -> manualTranscodePreferred || (manualArcSoundbar && allowAc3 && !downmixChosen)
            downmixChosen -> false
            maxPcmChannels != null && maxPcmChannels > 2 -> false
            maxPcmChannels == 2 -> direct?.ac3 ?: arcSoundbar
            maxPcmChannels == null && routeIsHdmiArc -> direct?.ac3 == true
            else -> false
        }

        val inferredChannelTarget = when {
            manualChannelTargetChannels != null -> manualChannelTargetChannels
            !anythingDenied -> null
            maxPcmChannels != null -> when {
                maxPcmChannels >= 8 -> 8
                maxPcmChannels >= 6 -> 6
                else -> 2
            }
            routeIsHdmiArc -> 2
            else -> null
        }

        // Decoded surround AAC, FLAC or Opus would reach the soundbar as stereo; Dolby Digital 5.1 keeps the channels.
        val stereoOnlyOutput = if (manualMode) {
            (manualTranscodePreferred || (manualArcSoundbar && !downmixChosen)) && maxPcmChannels == 2
        } else {
            !downmixChosen && (arcSoundbar || (SURROUND_AAC_ON_ANY_STEREO_OUTPUT && maxPcmChannels == 2))
        }
        val surroundAacToAc3 = softwareDecodersAvailable &&
            manualChannelTargetChannels == null &&
            stereoOnlyOutput &&
            !policy.deniesPassthrough(MimeTypes.AUDIO_AC3) &&
            (direct?.ac3 ?: (arcSoundbar || manualArcSoundbar))

        return Resolution(policy, transcodePreferred, inferredChannelTarget, surroundAacToAc3)
    }
}
