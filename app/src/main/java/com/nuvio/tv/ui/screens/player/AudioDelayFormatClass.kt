package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes

/**
 * A receiver usually delays decoded sound, Dolby Digital and the lossless bitstreams differently, so the remembered
 * sound offset is kept per output route and per class. The class follows what is really sent, not the file.
 */
enum class AudioDelayFormatClass(val keySuffix: String) {
    PCM("pcm"),
    /** Dolby Digital and Dolby Digital Plus, Atmos in it included. */
    DOLBY_DIGITAL("dolby_digital"),
    /** TrueHD and all DTS: a DTS-HD film can go out as plain DTS, so they stay together. */
    HD("hd");

    val others: List<AudioDelayFormatClass> get() = entries.filter { it != this }
}

/** Before Dolby Digital had its own value, every bitstream shared this one; it is where both groups start. */
private const val SHARED_BITSTREAM_SUFFIX = "bitstream"

internal fun sharedBitstreamKey(routeKey: String, formatClass: AudioDelayFormatClass): String? =
    if (formatClass == AudioDelayFormatClass.PCM) null else "$routeKey|$SHARED_BITSTREAM_SUFFIX"

private val DOLBY_DIGITAL_MIMES = setOf(MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_AC4)

private fun bitstreamClass(sentMime: String?): AudioDelayFormatClass? = when (sentMime) {
    null -> null
    in DOLBY_DIGITAL_MIMES -> AudioDelayFormatClass.DOLBY_DIGITAL
    else -> AudioDelayFormatClass.HD
}

internal data class AudioDelayClassReading(val routeKey: String, val formatClass: AudioDelayFormatClass)

internal fun audioDelayClassKey(routeKey: String, formatClass: AudioDelayFormatClass): String =
    "$routeKey|${formatClass.keySuffix}"

/** A value saved for the class wins, 0 included; then the one all bitstreams shared, then the whole route's. */
internal fun resolveStoredAudioDelayMs(classMs: Int?, sharedMs: Int?, routeMs: Int?): Int = classMs ?: sharedMs ?: routeMs ?: 0

/** Null while the output is not open yet or Arc's own IEC output is about to take over. */
internal fun resolveAudioDelayFormatClass(
    isBluetooth: Boolean,
    outputConfigured: Boolean,
    iecActive: Boolean,
    iecOpenPending: Boolean,
    directPassthrough: Boolean,
    sentMime: String?
): AudioDelayFormatClass? = when {
    isBluetooth -> AudioDelayFormatClass.PCM
    iecActive || directPassthrough -> bitstreamClass(sentMime)
    !outputConfigured || iecOpenPending -> null
    else -> AudioDelayFormatClass.PCM
}

/** mpv names a passed-through output after its codec, "spdif-eac3" for example; PCM outputs are "s16", "float" and so on. */
internal fun mpvOutputFormatClass(formatName: String?): AudioDelayFormatClass? = when {
    formatName.isNullOrBlank() -> null
    formatName.trim().startsWith("spdif", ignoreCase = true) ->
        if (formatName.contains("ac3", ignoreCase = true)) AudioDelayFormatClass.DOLBY_DIGITAL else AudioDelayFormatClass.HD
    else -> AudioDelayFormatClass.PCM
}

/** Null while mpv's output is not open, or is being reopened. */
internal fun resolveMpvAudioDelayFormatClass(isBluetooth: Boolean, outputFormatName: String?): AudioDelayFormatClass? =
    if (isBluetooth) AudioDelayFormatClass.PCM else mpvOutputFormatClass(outputFormatName)

/** Bluetooth only ever carries PCM; any other route needs a reading taken on that same route. */
internal fun knownAudioDelayFormatClass(
    routeKey: String,
    isBluetooth: Boolean,
    reading: AudioDelayClassReading?
): AudioDelayFormatClass? = when {
    isBluetooth -> AudioDelayFormatClass.PCM
    reading != null && reading.routeKey == routeKey -> reading.formatClass
    else -> null
}

internal fun shouldReapplyAudioDelayClass(
    appliedClass: AudioDelayFormatClass?,
    resolvedClass: AudioDelayFormatClass?
): Boolean = resolvedClass != null && resolvedClass != appliedClass

internal fun audioDelayClassReadStillCurrent(
    playerBefore: Any?,
    playerNow: Any?,
    streamBefore: String?,
    streamNow: String?,
    routeBefore: String?,
    routeNow: String?
): Boolean = passthroughReadStillCurrent(playerBefore, playerNow, streamBefore, streamNow) && routeBefore == routeNow

internal fun audioDelayClassLogName(formatClass: AudioDelayFormatClass?): String = formatClass?.keySuffix ?: "unknown"
