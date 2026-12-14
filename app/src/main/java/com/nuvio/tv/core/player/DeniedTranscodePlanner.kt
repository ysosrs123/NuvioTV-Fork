package com.nuvio.tv.core.player

import androidx.media3.common.MimeTypes

object DeniedTranscodePlanner {

    private val candidateMimeTypes = listOf(
        MimeTypes.AUDIO_E_AC3,
        MimeTypes.AUDIO_E_AC3_JOC,
        MimeTypes.AUDIO_TRUEHD,
        MimeTypes.AUDIO_DTS,
        MimeTypes.AUDIO_DTS_HD
    )

    fun effectiveTranscodeMimes(
        policy: AudioPassthroughPolicy,
        transcodeDeniedToAc3: Boolean,
        forcePassthroughActive: Boolean,
        surroundAacToAc3: Boolean = false
    ): Set<String> {
        if (!transcodeDeniedToAc3 && !surroundAacToAc3) return emptySet()
        if (forcePassthroughActive) return emptySet()
        if (!policy.softwareDecodersAvailable) return emptySet()
        if (policy.deniesPassthrough(MimeTypes.AUDIO_AC3)) return emptySet()
        val denied = if (transcodeDeniedToAc3) candidateMimeTypes.filter { policy.deniesPassthrough(it) } else emptyList()
        return if (surroundAacToAc3) (denied + surroundToAc3MimeTypes).toSet() else denied.toSet()
    }

    val surroundToAc3MimeTypes = listOf(MimeTypes.AUDIO_AAC, MimeTypes.AUDIO_FLAC, MimeTypes.AUDIO_OPUS)
}
