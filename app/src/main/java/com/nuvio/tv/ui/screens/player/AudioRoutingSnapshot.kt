package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.nuvio.tv.ui.screens.player.iec.HbrPayload

internal enum class AudioRoutingMode {
    PASSTHROUGH_IEC,
    PASSTHROUGH_DIRECT,
    TRANSCODE_AC3,
    PCM
}

internal data class AudioRoutingSnapshot(
    val mode: AudioRoutingMode,
    val outputFormat: String,
    val isFallback: Boolean
)

internal fun isSurroundOrHbrMime(mime: String?, channelCount: Int): Boolean {
    if (mime == null) return false
    return when (mime) {
        MimeTypes.AUDIO_TRUEHD,
        MimeTypes.AUDIO_DTS_HD,
        MimeTypes.AUDIO_DTS_X,
        MimeTypes.AUDIO_E_AC3_JOC,
        MimeTypes.AUDIO_AC4 -> true
        MimeTypes.AUDIO_E_AC3,
        MimeTypes.AUDIO_AC3,
        MimeTypes.AUDIO_DTS,
        MimeTypes.AUDIO_DTS_EXPRESS -> channelCount > 2
        else -> channelCount > 2
    }
}

internal fun resolveAudioRoutingSnapshot(
    sourceMime: String?,
    sourceChannelCount: Int,
    isIecActive: Boolean,
    isTranscodingAc3: Boolean,
    isAudioPathActive: Boolean,
    sinkMime: String?,
    sinkChannelCount: Int,
    isTunnelled: Boolean = false,
    iecPayload: HbrPayload? = null,
    dtsHdCarrierChannels: Int? = null,
    dtsCoreOnlyBursts: Long = 0L,
    sinkPcmEncoding: Int = Format.NO_VALUE
): AudioRoutingSnapshot? {
    if (sourceMime == null) return null
    val isSourceSurroundOrHbr = isSurroundOrHbrMime(sourceMime, sourceChannelCount)

    val snapshot = when {
        isIecActive -> {
            val way = when (iecPayload) {
                HbrPayload.IEC_BURST -> "passthrough · IEC"
                HbrPayload.MAT -> "passthrough · MAT"
                null -> "passthrough (IEC)"
            }
            val coreOnly = dtsCoreOnlyBursts > 0L
            AudioRoutingSnapshot(
                mode = AudioRoutingMode.PASSTHROUGH_IEC,
                outputFormat = listOfNotNull(
                    way,
                    dtsHdCarrierChannels?.let { "${it}ch carrier" },
                    "core only ×$dtsCoreOnlyBursts".takeIf { coreOnly }
                ).joinToString(" · "),
                isFallback = coreOnly
            )
        }
        isTranscodingAc3 -> {
            AudioRoutingSnapshot(
                mode = AudioRoutingMode.TRANSCODE_AC3,
                outputFormat = "transcode AC-3 5.1",
                isFallback = true
            )
        }
        sinkMime != null && sinkMime != MimeTypes.AUDIO_RAW && PassthroughWaterLevelPacer.isPassthroughMime(sinkMime) -> {
            AudioRoutingSnapshot(
                mode = AudioRoutingMode.PASSTHROUGH_DIRECT,
                outputFormat = "passthrough (direct)",
                isFallback = false
            )
        }
        sinkMime == MimeTypes.AUDIO_RAW || sinkMime != null || isAudioPathActive -> {
            val pcmChannels = sinkChannelCount
            val channelText = when (pcmChannels) {
                1 -> "mono"
                2 -> "2.0"
                6 -> "5.1"
                8 -> "7.1"
                in 3..Int.MAX_VALUE -> "$pcmChannels ch"
                else -> ""
            }
            val baseLabel = if (channelText.isNotEmpty()) "PCM $channelText" else "PCM"
            val isFallback = if (pcmChannels in 1 until sourceChannelCount) {
                true
            } else {
                isSourceSurroundOrHbr && pcmChannels <= 2
            }
            val displayLabel = if (isFallback) "$baseLabel (fallback)" else baseLabel
            AudioRoutingSnapshot(
                mode = AudioRoutingMode.PCM,
                outputFormat = displayLabel,
                isFallback = isFallback
            )
        }
        else -> null
    }
    if (snapshot == null || snapshot.mode == AudioRoutingMode.PASSTHROUGH_IEC) return snapshot
    val label = if (isTunnelled) withTunnelNote(snapshot.outputFormat) else snapshot.outputFormat
    val depth = pcmDepthLabel(sinkPcmEncoding).takeIf { snapshot.mode == AudioRoutingMode.PCM }
    return snapshot.copy(outputFormat = listOfNotNull(label, depth).joinToString(" · "))
}

internal fun pcmDepthLabel(pcmEncoding: Int): String? = when (pcmEncoding) {
    C.ENCODING_PCM_16BIT -> "16-bit"
    C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> "24-bit"
    C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> "32-bit"
    C.ENCODING_PCM_FLOAT -> "float"
    else -> null
}

/** The track's rate, or "96→48 kHz" when the PCM handed to the output runs at another rate. */
internal fun audioRateLabel(sourceRate: Int, pcmOutputRate: Int?): String? {
    fun kHz(rate: Int) = String.format(java.util.Locale.US, "%.3f", rate / 1000.0).trimEnd('0').trimEnd('.')
    if (sourceRate <= 0) return pcmOutputRate?.takeIf { it > 0 }?.let { "${kHz(it)} kHz" }
    if (pcmOutputRate == null || pcmOutputRate <= 0 || pcmOutputRate == sourceRate) return "${kHz(sourceRate)} kHz"
    return "${kHz(sourceRate)}→${kHz(pcmOutputRate)} kHz"
}

internal fun withTunnelNote(label: String): String =
    if (label.endsWith(")")) "${label.dropLast(1)}, tunnelled)" else "$label (tunnelled)"

internal fun PlayerRuntimeController.getAudioRoutingSnapshot(isTunnelled: Boolean = false): AudioRoutingSnapshot? {
    val player = _exoPlayer ?: return null
    val sourceFormat = player.audioFormat ?: return null
    val sourceMime = sourceFormat.sampleMimeType ?: return null

    val sink = playbackSpeedAwareAudioSink
    val sinkFormat = sink?.activeInputFormat
    val ffmpeg = ffmpegAudioRenderer

    val isTranscodingAc3 = ffmpeg?.isTranscodingToAc3() == true ||
        (sourceMime != MimeTypes.AUDIO_AC3 && sinkFormat?.sampleMimeType == MimeTypes.AUDIO_AC3)

    return resolveAudioRoutingSnapshot(
        sourceMime = sourceMime,
        sourceChannelCount = sourceFormat.channelCount,
        isIecActive = sink?.isIecHbrActive() == true,
        isTranscodingAc3 = isTranscodingAc3,
        isAudioPathActive = ffmpeg?.isAudioPathActive() == true,
        sinkMime = sinkFormat?.sampleMimeType,
        sinkChannelCount = sinkFormat?.channelCount ?: -1,
        isTunnelled = isTunnelled,
        iecPayload = sink?.iecHbrPayload(),
        dtsHdCarrierChannels = sink?.dtsHdCarrierChannels(),
        dtsCoreOnlyBursts = sink?.dtsHdOverflowBurstCount() ?: 0L,
        sinkPcmEncoding = sinkFormat?.takeIf { it.sampleMimeType == MimeTypes.AUDIO_RAW }?.pcmEncoding ?: Format.NO_VALUE
    )
}
