package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.formatcheck.AudioRoute
import com.nuvio.tv.core.formatcheck.ClipResult
import com.nuvio.tv.core.formatcheck.FormatCheckCatalog
import com.nuvio.tv.core.formatcheck.FormatClip
import com.nuvio.tv.core.formatcheck.FormatFamily
import com.nuvio.tv.core.formatcheck.FormatGroup
import com.nuvio.tv.core.formatcheck.FormatVerdict
import com.nuvio.tv.core.formatcheck.SavedFormatCheck

/** What the screen reports about the TV it is plugged into. Unknown when Android doesn't say. */
data class ScreenFacts(
    val known: Boolean,
    val dolbyVision: Boolean,
    val hdr10: Boolean,
    val hdr10Plus: Boolean,
    val hlg: Boolean
) {
    companion object {
        val UNKNOWN = ScreenFacts(known = false, dolbyVision = false, hdr10 = false, hdr10Plus = false, hlg = false)
    }
}

/** What the audio output says it takes as is. Null fields mean Android didn't say. */
data class SoundFacts(
    val dd: Boolean? = null,
    val ddp: Boolean? = null,
    val trueHd: Boolean? = null,
    val dts: Boolean? = null,
    val dtsHd: Boolean? = null,
    val maxChannels: Int? = null,
    val bluetooth: Boolean = false
)

/** The last bounded speed test on this device. */
data class SpeedFacts(val mbps: Double, val steady: Boolean, val atMs: Long)

/**
 * Builds [DeviceFacts] from what this device has measured: the Format check, the screen and audio output
 * reports and the last speed test. Device-local, never synced.
 *
 * A format counts as failing only when every clip of it failed, as the Format check's own suggestions do, and
 * as slow only when none of its clips played cleanly; a single bad 4K60 clip never marks a whole codec.
 */
object DeviceFactsBuilder {
    /** Plain H.264 clips up to 1080p: the 4K ones and the level 6.2 label fail on many boxes that play H.264 fine. */
    private val AVC_CLIPS = setOf("fc13", "fc14", "fc15", "fc16")
    private const val HI10P_CLIP = "fc20"
    private const val DV_PROFILE_5_CLIP = "fc01"

    fun build(
        formatCheck: SavedFormatCheck?,
        screen: ScreenFacts,
        sound: SoundFacts?,
        speed: SpeedFacts?,
        lowMemory: Boolean,
        capturedAtMs: Long?,
        clips: List<FormatClip> = FormatCheckCatalog.clips
    ): DeviceFacts {
        val results = formatCheck?.results.orEmpty().associateBy { it.clipId }
        val codecs = LinkedHashMap<VideoCodec, CodecVerdict>()
        fun put(codec: VideoCodec, of: List<FormatClip>) {
            verdictOf(of.mapNotNull { results[it.id] })?.let { codecs[codec] = it }
        }
        val video = clips.filter { it.group == FormatGroup.VIDEO || it.group == FormatGroup.HDR }
        put(VideoCodec.AVC, clips.filter { it.id in AVC_CLIPS })
        put(VideoCodec.HEVC, video.filter { FormatFamily.HEVC in it.families })
        put(VideoCodec.AV1, video.filter { FormatFamily.AV1 in it.families })
        put(VideoCodec.VP9, video.filter { FormatFamily.VP9 in it.families })
        put(VideoCodec.VC1, video.filter { FormatFamily.VC1 in it.families })
        put(VideoCodec.MPEG2, video.filter { FormatFamily.MPEG2 in it.families })
        put(VideoCodec.XVID_DIVX, video.filter { FormatFamily.XVID in it.families || FormatFamily.DIVX in it.families })
        val hi10p = verdictOf(listOfNotNull(results[HI10P_CLIP])) ?: CodecVerdict.NOT_CHECKED

        val hdr = LinkedHashSet<HdrFormat>()
        if (!screen.known) {
            // Unknown screen: nothing is hidden for it, as before this check existed.
            hdr += setOf(HdrFormat.DV_HDR10, HdrFormat.DV_ONLY, HdrFormat.HDR10)
        } else {
            if (screen.dolbyVision) {
                hdr += HdrFormat.DV_HDR10
                if (results[DV_PROFILE_5_CLIP]?.verdict != FormatVerdict.FAILED) hdr += HdrFormat.DV_ONLY
            }
            if (screen.hdr10Plus) hdr += HdrFormat.HDR10_PLUS
            if (screen.hdr10) hdr += HdrFormat.HDR10
            if (screen.hlg) hdr += HdrFormat.HLG
        }

        val passthrough = passthrough(sound, formatCheck, clips)
        val channels = when {
            sound == null -> null
            sound.bluetooth -> 2
            else -> sound.maxChannels
        }
        val checkedAt = listOfNotNull(formatCheck?.atMs, speed?.atMs, capturedAtMs).maxOrNull()
        return DeviceFacts(
            hdr = hdr,
            dolbyVisionPlaysAsHdr10 = screen.known && !screen.dolbyVision && screen.hdr10,
            codecs = codecs,
            hi10p = hi10p,
            passthrough = passthrough,
            outputChannels = channels,
            speedMbps = speed?.mbps?.takeIf { it > 0.0 },
            steady = speed?.steady ?: true,
            lowMemory = lowMemory,
            checkedAtMs = checkedAt
        )
    }

    internal fun verdictOf(results: List<ClipResult>): CodecVerdict? {
        val judged = results.filter { it.verdict != FormatVerdict.NOT_TESTED }
        if (judged.isEmpty()) return null
        return when {
            judged.any { it.verdict == FormatVerdict.PLAYED || it.verdict == FormatVerdict.CONFIRMED } -> CodecVerdict.PLAYS
            judged.all { it.verdict == FormatVerdict.FAILED } -> CodecVerdict.FAILS
            else -> CodecVerdict.SLOW
        }
    }

    private fun passthrough(sound: SoundFacts?, formatCheck: SavedFormatCheck?, clips: List<FormatClip>): Set<AudioFormat> {
        if (sound?.bluetooth == true) return emptySet()
        val out = LinkedHashSet<AudioFormat>()
        val reported = sound != null && listOf(sound.dd, sound.ddp, sound.trueHd, sound.dts, sound.dtsHd).any { it != null }
        if (reported) {
            if (sound!!.dd == true) out += AudioFormat.DD
            if (sound.ddp == true) out += setOf(AudioFormat.DDP, AudioFormat.ATMOS)
            if (sound.trueHd == true) out += setOf(AudioFormat.TRUEHD, AudioFormat.ATMOS)
            if (sound.dts == true) out += AudioFormat.DTS
            if (sound.dtsHd == true) out += setOf(AudioFormat.DTS_HD_MA, AudioFormat.DTS_X)
            return out
        }
        // Older Android doesn't say: use what the Format check saw going out as is.
        val sent = formatCheck?.results.orEmpty().filter { it.passthrough == true }.mapNotNull { r -> clips.firstOrNull { it.id == r.clipId }?.audioRoute }
        for (route in sent) {
            out += when (route) {
                AudioRoute.AC3 -> setOf(AudioFormat.DD)
                AudioRoute.EAC3 -> setOf(AudioFormat.DDP, AudioFormat.ATMOS)
                AudioRoute.TRUEHD -> setOf(AudioFormat.TRUEHD, AudioFormat.ATMOS)
                AudioRoute.DTS -> setOf(AudioFormat.DTS)
                AudioRoute.DTS_HD -> setOf(AudioFormat.DTS_HD_MA, AudioFormat.DTS_X)
            }
        }
        return out
    }
}
