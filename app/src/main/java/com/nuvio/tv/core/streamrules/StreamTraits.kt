package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter

enum class SourceType { REMUX, BLURAY, WEB_DL, WEBRIP, HDTV, DVD, CAM, TELESYNC, SCREENER, UNKNOWN }

enum class HdrFormat { DV_ONLY, DV_HDR10, HDR10_PLUS, HDR10, HLG }

enum class VideoCodec { AV1, HEVC, AVC, VC1, VP9, MPEG2, XVID_DIVX, UNKNOWN }

enum class AudioFormat { TRUEHD, ATMOS, DTS_X, DTS_HD_MA, DTS, DDP, DD, AAC, OPUS, FLAC, PCM }

enum class StreamFlag {
    THREE_D, AI_UPSCALE, IMAX, OPEN_MATTE, HARDCODED_SUBS, SAMPLE, DISC_IMAGE,
    EXTENDED, REPACK, DUBBED, MULTI
}

enum class Readiness { READY, NEEDS_DOWNLOAD, CHECKING, UNKNOWN }

enum class SourceKind { MEDIA_SERVER, ADDON, DEBRID, USENET, PLUGIN }

data class SourceKey(val kind: SourceKind, val id: String)

data class StreamTraits(
    val resolution: Int?,
    val source: SourceType,
    val hdr: Set<HdrFormat>,
    val videoCodec: VideoCodec,
    val hi10p: Boolean,
    val interlaced: Boolean,
    val highFrameRate: Boolean,
    val audio: Set<AudioFormat>,
    val channels: Float?,
    val languages: Set<String>,
    val group: String?,
    val sizeBytes: Long?,
    val bitrateMbps: Double?,
    val flags: Set<StreamFlag>,
    val readiness: Readiness,
    val origin: SourceKey,
    val legacy: DirectDebridStreamFilter.StreamFacts,
    /** Known only from flags in the add-on's text, while no language is named. Counts for the order, never against a source. */
    val flagLanguages: Set<String> = emptySet(),
    /** The add-on lists more than one audio language. For the filter only: it changes no order. */
    val severalAudio: Boolean = false,
    val spoken: SpokenLanguages = SpokenLanguages()
) {
    val isSdr: Boolean get() = hdr.isEmpty()
    val lossless: Boolean get() = audio.any { it == AudioFormat.TRUEHD || it == AudioFormat.DTS_HD_MA || it == AudioFormat.DTS_X || it == AudioFormat.FLAC || it == AudioFormat.PCM }
    val hasCoreTrack: Boolean get() = audio.any { it == AudioFormat.DD || it == AudioFormat.DDP || it == AudioFormat.DTS || it == AudioFormat.AAC || it == AudioFormat.OPUS }
}
