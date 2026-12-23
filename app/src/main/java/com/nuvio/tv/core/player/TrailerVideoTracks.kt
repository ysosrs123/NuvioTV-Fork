package com.nuvio.tv.core.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.MappingTrackSelector.MappedTrackInfo

private val HDR_CODECS = Regex("^(dvh|dva|dav1|hvc1\\.2|hev1\\.2|vp09\\.02)", RegexOption.IGNORE_CASE)

/** Dolby Vision and HDR come out in the wrong colours on the TextureView a trailer is drawn on. */
@OptIn(UnstableApi::class)
internal fun isHdrTrailerTrack(format: Format): Boolean =
    format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION ||
        ColorInfo.isTransferHdr(format.colorInfo) ||
        format.codecs?.split(',')?.any { HDR_CODECS.containsMatchIn(it.trim()) } == true

/** Marks HDR versions as unusable when the trailer also comes in ordinary colour that this device plays. */
@OptIn(UnstableApi::class)
internal fun preferOrdinaryColour(formats: List<List<Format>>, support: Array<out IntArray>) {
    fun playable(group: Int, track: Int) =
        RendererCapabilities.getFormatSupport(support[group][track]) == C.FORMAT_HANDLED

    val hasOrdinary = formats.withIndex().any { (group, tracks) ->
        tracks.withIndex().any { (track, format) -> playable(group, track) && !isHdrTrailerTrack(format) }
    }
    if (!hasOrdinary) return
    formats.forEachIndexed { group, tracks ->
        tracks.forEachIndexed { track, format ->
            if (isHdrTrailerTrack(format)) {
                support[group][track] = RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
            }
        }
    }
}

@OptIn(UnstableApi::class)
internal class TrailerTrackSelector(context: Context) : DefaultTrackSelector(context) {
    override fun selectAllTracks(
        mappedTrackInfo: MappedTrackInfo,
        rendererFormatSupports: Array<out Array<out IntArray>>,
        rendererMixedMimeTypeAdaptationSupports: IntArray,
        params: Parameters
    ): Array<ExoTrackSelection.Definition?> {
        for (renderer in 0 until mappedTrackInfo.rendererCount) {
            if (mappedTrackInfo.getRendererType(renderer) != C.TRACK_TYPE_VIDEO) continue
            val groups = mappedTrackInfo.getTrackGroups(renderer)
            val formats = List(groups.length) { group -> List(groups[group].length) { groups[group].getFormat(it) } }
            preferOrdinaryColour(formats, rendererFormatSupports[renderer])
        }
        return super.selectAllTracks(
            mappedTrackInfo,
            rendererFormatSupports,
            rendererMixedMimeTypeAdaptationSupports,
            params
        )
    }
}
