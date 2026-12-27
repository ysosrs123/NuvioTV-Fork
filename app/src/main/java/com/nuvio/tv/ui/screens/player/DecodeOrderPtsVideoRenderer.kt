package com.nuvio.tv.ui.screens.player

import android.media.MediaCrypto
import android.media.MediaFormat
import android.util.Log
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import com.nuvio.tv.core.player.DecodeOrderTimestamps
import com.nuvio.tv.core.player.H264LevelLabel
import java.nio.ByteBuffer

/**
 * MediaCodec video renderer that repairs presentation times for AVI and VFW-style tracks (VC-1, XviD, DivX).
 *
 * Those containers carry decode-order times, so a hardware decoder hands back display-order pictures with
 * times that step backwards and roughly one frame in three is dropped as late. See [DecodeOrderTimestamps].
 * Every other format passes through untouched.
 *
 * H.264 streams that declare a level above 5.2 without needing it reach the decoder with the level corrected,
 * see [H264LevelLabel].
 *
 * A frame rate the decoder refuses to be told is withheld, see [decoderRefusesDeclaredFrameRate].
 *
 * Also leaves Android's software decoders out of the fallback list when a hardware decoder supports the
 * format, see [hardwareFirstVideoDecoders], and Android's software AV1 decoders out for the streams dav1d takes,
 * see [withoutAndroidSoftwareAv1].
 *
 * Seeks on the Dolby OMX decoder start with a clean picture, see [OmxDvPrimingAdapter].
 *
 * New non-tunneled MediaTek Codec2 decoders wait for the real surface, see [HardwareVideoStartupGate].
 *
 * Buffer state advances only when super consumes the buffer: a held (early) buffer is offered again on the
 * next render pass.
 */
internal class DecodeOrderPtsVideoRenderer(
    builder: MediaCodecVideoRenderer.Builder,
    /** Also ask Amlogic decoders to rebuild the times themselves (vendor keys, ignored elsewhere). */
    private val vendorUnstablePts: Boolean = false,
    private val dav1dLoaded: () -> Boolean = { false },
    private val close: com.nuvio.tv.core.player.VideoCodecClose? = null,
    private val isInBackgroundProvider: () -> Boolean = { false },
) : MediaCodecVideoRenderer(builder) {

    private val startupGate = HardwareVideoStartupGate(
        onSurfaceWaitTimeout = { waitedMs ->
            Log.w(
                STARTUP_GATE_TAG,
                "no video surface after ${waitedMs}ms in foreground; falling back to default Media3 surface behavior"
            )
        }
    )

    private var inputFormat: Format? = null
    private var timestamps: DecodeOrderTimestamps? = null
    private var consumed = 0L
    private var loggedEngage = false

    private var levelRelabel: H264LevelLabel.Relabel? = null
    private var frameRateWithheld = false

    override fun supportsFormat(mediaCodecSelector: MediaCodecSelector, format: Format): Int =
        super.supportsFormat(
            withoutAndroidSoftwareAv1(mediaCodecSelector, format, dav1dLoaded),
            H264LevelLabel.relabel(format)?.format ?: format
        )

    override fun getDecoderInfos(
        mediaCodecSelector: MediaCodecSelector,
        format: Format,
        requiresSecureDecoder: Boolean
    ): List<MediaCodecInfo> = hardwareFirstVideoDecoders(
        format,
        super.getDecoderInfos(
            withoutAndroidSoftwareAv1(mediaCodecSelector, format, dav1dLoaded),
            format,
            requiresSecureDecoder
        )
    )

    override fun getMediaCodecConfiguration(
        codecInfo: MediaCodecInfo,
        format: Format,
        crypto: MediaCrypto?,
        codecOperatingRate: Float
    ): MediaCodecAdapter.Configuration {
        frameRateWithheld = decoderRefusesDeclaredFrameRate(
            codecInfo.name,
            format.sampleMimeType,
            format.width,
            format.height,
            format.frameRate
        )
        if (!frameRateWithheld) {
            return super.getMediaCodecConfiguration(codecInfo, format, crypto, codecOperatingRate)
        }
        Log.i(TAG_DECODER, "frame rate withheld from ${codecInfo.name}: ${format.width}x${format.height} at ${format.frameRate} fps")
        return super.getMediaCodecConfiguration(
            codecInfo,
            format.buildUpon().setFrameRate(Format.NO_VALUE.toFloat()).build(),
            crypto,
            CODEC_OPERATING_RATE_UNSET
        )
    }

    override fun getCodecOperatingRateV23(
        targetPlaybackSpeed: Float,
        format: Format,
        streamFormats: Array<out Format>
    ): Float = if (frameRateWithheld) {
        CODEC_OPERATING_RATE_UNSET
    } else {
        super.getCodecOperatingRateV23(targetPlaybackSpeed, format, streamFormats)
    }

    override fun onInputFormatChanged(formatHolder: FormatHolder): DecoderReuseEvaluation? {
        val relabelled = formatHolder.format?.let(H264LevelLabel::relabel)
        if (relabelled != null) {
            formatHolder.format = relabelled.format
            if (levelRelabel == null) {
                Log.i(
                    LEVEL_TAG,
                    "level ${H264LevelLabel.describe(relabelled.relabel.fromLevelIdc)} declared, decoder gets " +
                        "${H264LevelLabel.describe(relabelled.relabel.toLevelIdc)}: " +
                        "${relabelled.format.width}x${relabelled.format.height} at ${relabelled.format.frameRate} fps"
                )
            }
        }
        levelRelabel = relabelled?.relabel
        val evaluation = super.onInputFormatChanged(formatHolder)
        val format = formatHolder.format
        if (format != null && !sameTrackKind(format, inputFormat)) {
            val depth = DecodeOrderTimestamps.maxReorderFramesFor(format)
            timestamps = depth?.let { DecodeOrderTimestamps(it) }
            consumed = 0L
            loggedEngage = false
        }
        inputFormat = format
        return evaluation
    }

    override fun onQueueInputBuffer(buffer: DecoderInputBuffer) {
        super.onQueueInputBuffer(buffer)
        timestamps?.onInputQueued(buffer.timeUs)
        val relabel = levelRelabel
        val data = buffer.data
        if (relabel != null && data != null && !buffer.isEncrypted) {
            H264LevelLabel.relabelParameterSets(data, data.position(), data.limit(), relabel)
        }
    }

    override fun shouldDiscardDecoderInputBuffer(buffer: DecoderInputBuffer): Boolean {
        if (super.shouldDiscardDecoderInputBuffer(buffer)) return true
        val priming = codec as? OmxDvPrimingAdapter ?: return false
        if (!priming.shouldDiscard(buffer, codecInputFormat, lastResetPositionUs > streamOffsetUs, configuration.tunneling)) {
            return false
        }
        buffer.clear()
        return true
    }

    override fun processOutputBuffer(
        positionUs: Long,
        elapsedRealtimeUs: Long,
        codec: MediaCodecAdapter?,
        buffer: ByteBuffer?,
        bufferIndex: Int,
        bufferFlags: Int,
        sampleCount: Int,
        bufferPresentationTimeUs: Long,
        isDecodeOnlyBuffer: Boolean,
        isLastBuffer: Boolean,
        format: Format
    ): Boolean {
        val repair = timestamps
        val presentationTimeUs = repair?.outputTimeUs(bufferPresentationTimeUs) ?: bufferPresentationTimeUs
        // The caller judged "before the seek position" on the decode-order label.
        val decodeOnly = if (repair != null && repair.engaged) {
            presentationTimeUs < lastResetPositionUs
        } else {
            isDecodeOnlyBuffer
        }
        if (com.nuvio.tv.core.report.PlaybackRecorder.recordingNow) {
            listenForShownFrames()
            noteWantedFrame(presentationTimeUs, positionUs, elapsedRealtimeUs)
        } else if (shownFramesFrom !== this.codec && com.nuvio.tv.core.report.PlaybackRecorder.wantsShownFrames()) {
            listenForShownFrames()
        }
        val wasConsumed = super.processOutputBuffer(
            positionUs,
            elapsedRealtimeUs,
            codec,
            buffer,
            bufferIndex,
            bufferFlags,
            sampleCount,
            presentationTimeUs,
            decodeOnly,
            isLastBuffer,
            format
        )
        if (wasConsumed && repair != null) {
            repair.onOutputConsumed(bufferPresentationTimeUs)
            logProgress(repair, format)
        }
        return wasConsumed
    }

    override fun onEnabled(joining: Boolean, mayRenderStartOfStream: Boolean) {
        super.onEnabled(joining, mayRenderStartOfStream)
        // After super.onEnabled(), which releases a retained codec when tunneling changes.
        startupGate.onEnabled(hasCodec = codec != null, tunneling = configuration.tunneling)
    }

    override fun onCodecInitialized(
        name: String,
        codecConfiguration: MediaCodecAdapter.Configuration,
        initializedTimestampMs: Long,
        initializationDurationMs: Long
    ) {
        super.onCodecInitialized(name, codecConfiguration, initializedTimestampMs, initializationDurationMs)
        startupGate.onCodecInitialized()
        com.nuvio.tv.core.report.PlaybackRecorder.event(
            com.nuvio.tv.core.report.RecorderEvent.TRACK,
            "video_decoder_surface decoder=$name on=${firstSurfaceLabel(codecConfiguration.surface)}"
        )
    }

    private var shownFramesFrom: MediaCodecAdapter? = null

    /**
     * While the viewer records a problem, or once picture and sound are first compared; once per codec, for its lifetime.
     * Tunnelled playback has Media3's own listener on the codec, which must stay.
     */
    private fun listenForShownFrames() {
        val current = codec ?: return
        if (shownFramesFrom === current || configuration.tunneling) return
        val looper = android.os.Looper.myLooper() ?: return
        shownFramesFrom = current
        runCatching {
            current.setOnFrameRenderedListener(
                { _, presentationTimeUs, nanoTime ->
                    // The codec's own time; the frame listener gets it without the stream offset.
                    com.nuvio.tv.core.report.PlaybackRecorder.onFrameShown(presentationTimeUs - outputStreamOffsetUs, nanoTime)
                    // Repaired times differ from the ones the codec reports.
                    if (timestamps == null) {
                        com.nuvio.tv.core.report.PlaybackRecorder.onFrameShownBesideSound(presentationTimeUs, nanoTime)
                    }
                },
                android.os.Handler(looper)
            )
        }
    }

    /** The same sum Media3 makes before it moves the time to a screen tick. */
    private fun noteWantedFrame(presentationTimeUs: Long, positionUs: Long, positionReadAtUs: Long) {
        val readAgeUs = android.os.SystemClock.elapsedRealtimeNanos() / 1_000L - positionReadAtUs
        val earlyUs = ((presentationTimeUs - positionUs) / playbackSpeed.toDouble()).toLong() - readAgeUs
        com.nuvio.tv.core.report.PlaybackRecorder.noteWantedFrame(System.nanoTime() + earlyUs * 1_000L, readAgeUs)
    }

    override fun onProcessedTunneledBuffer(presentationTimeUs: Long) {
        super.onProcessedTunneledBuffer(presentationTimeUs)
        com.nuvio.tv.core.report.PlaybackRecorder.onFrameShown(presentationTimeUs, System.nanoTime())
    }

    override fun onReset() {
        try {
            super.onReset()
        } finally {
            startupGate.onReset()
        }
    }

    // A c2.mtk.* codec first configured off the display stays off the TV's picture pipeline (no HDR mode,
    // about 80 ms A/V offset) once moved to the SurfaceView.
    override fun shouldUsePlaceholderSurface(codecInfo: MediaCodecInfo): Boolean {
        if (!requiresRealSurfaceForInitialCodec(codecInfo.name)) {
            return super.shouldUsePlaceholderSurface(codecInfo)
        }
        return startupGate.shouldAllowOffDisplaySurface(
            hasCodec = codec != null,
            superAllowed = super.shouldUsePlaceholderSurface(codecInfo),
            tunneling = configuration.tunneling,
            nowMs = clock.elapsedRealtime(),
            isInBackground = isInBackgroundProvider()
        )
    }

    override fun shouldUseDetachedSurface(codecInfo: MediaCodecInfo): Boolean {
        if (!requiresRealSurfaceForInitialCodec(codecInfo.name)) {
            return super.shouldUseDetachedSurface(codecInfo)
        }
        return startupGate.shouldAllowOffDisplaySurface(
            hasCodec = codec != null,
            superAllowed = super.shouldUseDetachedSurface(codecInfo),
            tunneling = configuration.tunneling,
            nowMs = clock.elapsedRealtime(),
            isInBackground = isInBackgroundProvider()
        )
    }

    override fun isReady(): Boolean {
        if (!startupGate.isAwaitingRealSurface) {
            return super.isReady()
        }
        return startupGate.isReady(
            superReady = super.isReady(),
            tunneling = configuration.tunneling,
            hasCodec = codec != null,
            nowMs = clock.elapsedRealtime(),
            isInBackground = isInBackgroundProvider()
        )
    }

    // Leaving the screen: the codec is released at once instead of being flushed first and released after.
    override fun onDisabled() {
        if (close?.leaving == true) {
            // Media3 never moves these devices' decoders to another surface, so neither does the release.
            val name = codecInfo?.name
            if (name != null && codecNeedsSetOutputSurfaceWorkaround(name)) {
                val leavingCodec = (codec as? OmxDvPrimingAdapter)?.delegate ?: codec
                (leavingCodec as? com.nuvio.tv.core.player.LeavingScreenCodecAdapter)?.releaseInPlace = true
            }
            releaseCodec()
        }
        super.onDisabled()
    }

    // Every codec flush: seeks, and the drop-to-keyframe path when playback falls far behind.
    override fun resetCodecStateForFlush() {
        timestamps?.flush()
        super.resetCodecStateForFlush()
    }

    override fun onCodecReleased(name: String) {
        shownFramesFrom = null
        timestamps?.flush()
        frameRateWithheld = false
        super.onCodecReleased(name)
    }

    override fun getMediaFormat(
        format: Format,
        codecMimeType: String,
        codecMaxValues: CodecMaxValues,
        codecOperatingRate: Float,
        deviceNeedsNoPostProcessWorkaround: Boolean,
        tunnelingAudioSessionId: Int
    ): MediaFormat {
        val mediaFormat = super.getMediaFormat(
            format,
            codecMimeType,
            codecMaxValues,
            codecOperatingRate,
            deviceNeedsNoPostProcessWorkaround,
            tunnelingAudioSessionId
        )
        if (vendorUnstablePts &&
            DecodeOrderTimestamps.maxReorderFramesFor(format) != null
        ) {
            mediaFormat.setInteger(KEY_AMLOGIC_UNSTABLE_PTS, 1)
            if (format.containerMimeType.equals(MimeTypes.VIDEO_AVI, ignoreCase = true)) {
                mediaFormat.setInteger(KEY_AMLOGIC_AVI_DISCARD, 1)
            }
            Log.i(TAG, "vendor unstable-pts requested: mime=${format.sampleMimeType} container=${format.containerMimeType}")
        }
        return mediaFormat
    }

    private fun logProgress(repair: DecodeOrderTimestamps, format: Format) {
        consumed++
        if (repair.engaged && !loggedEngage) {
            loggedEngage = true
            Log.i(
                TAG,
                "engaged: decode-order times detected, mime=${format.sampleMimeType} " +
                    "container=${format.containerMimeType} frame=$consumed"
            )
        }
        if (repair.engaged && consumed % LOG_EVERY == 0L) {
            Log.i(TAG, "processed=$consumed repaired=${repair.repaired} discarded=${repair.discarded}")
        }
    }

    private fun sameTrackKind(a: Format, b: Format?): Boolean =
        b != null && a.sampleMimeType == b.sampleMimeType && a.containerMimeType == b.containerMimeType &&
            a.customData === b.customData

    private companion object {
        const val TAG = "PTS_REPAIR"
        const val LEVEL_TAG = "H264_LEVEL"
        const val TAG_DECODER = "H264_DECODER"
        const val STARTUP_GATE_TAG = "VIDEO_STARTUP_GATE"
        const val KEY_AMLOGIC_UNSTABLE_PTS = "vendor.unstable-pts.enable"
        const val KEY_AMLOGIC_AVI_DISCARD = "vendor.is-avi-discard.enable"
        const val LOG_EVERY = 500L
    }
}
