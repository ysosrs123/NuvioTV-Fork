package com.nuvio.tv.ui.screens.player

/**
 * A receiver usually delays decoded sound and a Dolby or DTS bitstream differently, so the remembered sound offset
 * is kept per output route and per class.
 */
internal enum class AudioDelayFormatClass(val keySuffix: String) {
    PCM("pcm"),
    BITSTREAM("bitstream");

    val other: AudioDelayFormatClass get() = if (this == PCM) BITSTREAM else PCM
}

internal data class AudioDelayClassReading(val routeKey: String, val formatClass: AudioDelayFormatClass)

internal fun audioDelayClassKey(routeKey: String, formatClass: AudioDelayFormatClass): String =
    "$routeKey|${formatClass.keySuffix}"

/** A value saved for the class wins, 0 included; without one the value saved for the whole route applies. */
internal fun resolveStoredAudioDelayMs(classMs: Int?, routeMs: Int?): Int = classMs ?: routeMs ?: 0

/** Null while the output is not open yet or Arc's own IEC output is about to take over. */
internal fun resolveAudioDelayFormatClass(
    isBluetooth: Boolean,
    outputConfigured: Boolean,
    iecActive: Boolean,
    iecOpenPending: Boolean,
    directPassthrough: Boolean
): AudioDelayFormatClass? = when {
    isBluetooth -> AudioDelayFormatClass.PCM
    iecActive || directPassthrough -> AudioDelayFormatClass.BITSTREAM
    !outputConfigured || iecOpenPending -> null
    else -> AudioDelayFormatClass.PCM
}

/** mpv names a passed-through output after its codec, "spdif-eac3" for example; PCM outputs are "s16", "float" and so on. */
internal fun mpvOutputFormatClass(formatName: String?): AudioDelayFormatClass? = when {
    formatName.isNullOrBlank() -> null
    formatName.trim().startsWith("spdif", ignoreCase = true) -> AudioDelayFormatClass.BITSTREAM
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
