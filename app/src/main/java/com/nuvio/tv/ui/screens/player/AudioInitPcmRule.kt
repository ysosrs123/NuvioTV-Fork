package com.nuvio.tv.ui.screens.player

/**
 * What a refused sound output (AudioTrack init failure) may still try on one stream. The viewer's own choice goes
 * first: the same output twice more, forced Dolby Digital included. After that the stream is decoded to PCM once,
 * whatever the decoder setting, and a forced Dolby Digital output is let go for that rebuild so the app's decoders
 * take the track.
 */
internal object AudioInitPcmRule {

    /** Why a stream was moved to PCM. A refused output or a missing decoder keeps the film on PCM for its later rebuilds. */
    enum class Reason { REFUSED_OUTPUT, NO_DEVICE_DECODER, OUTPUT_BUSY, OTHER }

    fun reasonForInitFailure(outputBusy: Boolean): Reason = if (outputBusy) Reason.OUTPUT_BUSY else Reason.REFUSED_OUTPUT

    fun keepsPcmForStream(reason: Reason): Boolean = reason == Reason.REFUSED_OUTPUT || reason == Reason.NO_DEVICE_DECODER

    /** Whether a new build of [url] starts on PCM. */
    fun startsAsPcm(url: String, iecDecodeUrls: Set<String>, keptPcmUrls: Set<String>): Boolean =
        url in iecDecodeUrls || url in keptPcmUrls

    fun pcmFallbackAvailable(pcmTried: Boolean, tunnelingEnabled: Boolean): Boolean =
        !pcmTried && !tunnelingEnabled

    /** A safe-audio rebuild starts the retry count over; the same output was already tried twice before it. */
    fun sameOutputRetryAllowed(pcmTried: Boolean, safeAudioActive: Boolean): Boolean =
        !pcmTried && !safeAudioActive

    fun forcedDolbyDigitalActive(
        settingOn: Boolean,
        decoderPriority: Int,
        bluetoothOutput: Boolean,
        pcmTried: Boolean
    ): Boolean = settingOn && decoderPriority != 0 && !bluetoothOutput && !pcmTried
}
