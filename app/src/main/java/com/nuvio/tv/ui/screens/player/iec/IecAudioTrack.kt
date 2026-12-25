package com.nuvio.tv.ui.screens.player.iec

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import com.nuvio.tv.core.report.PlaybackRecorder
import com.nuvio.tv.core.report.RecorderEvent
import com.nuvio.tv.ui.screens.player.DirectOpenProbeLock
import java.util.concurrent.atomic.AtomicBoolean

internal enum class HbrPayload {
    IEC_BURST,
    MAT
}

internal fun iecPathName(payload: HbrPayload?): String = when (payload) {
    HbrPayload.IEC_BURST -> "IEC 61937"
    HbrPayload.MAT -> "Dolby MAT"
    null -> "IEC"
}

internal interface IecAudioTrack {
    val sampleRate: Int
    val frameSizeBytes: Int
    val payload: HbrPayload
    val bufferSizeBytes: Int
    fun write(data: ByteArray, offset: Int, size: Int): Int
    fun play()
    fun pause()
    fun flush()
    fun finishStream() = Unit
    fun release()
    fun playbackHeadFrames(): Long
    fun setVolume(volume: Float)
    fun underrunCount(): Int
    fun isPlayHeld(): Boolean = false
    fun outputLatencyUs(): Long = 0L
    fun timestamp(): IecAudioTimestampSample? = null
    fun routedDevice(): android.media.AudioDeviceInfo? = null
}

// As Kodi: output latency below the track of a second or more is not believed.
internal const val IEC_MAX_OUTPUT_LATENCY_US = C.MICROS_PER_SECOND

internal fun iecOutputLatencyUs(reportedLatencyMs: Int, bufferSizeUs: Long): Long {
    if (reportedLatencyMs <= 0) return 0L
    val latencyUs = reportedLatencyMs * 1_000L - bufferSizeUs.coerceAtLeast(0L)
    if (latencyUs <= 0L || latencyUs > IEC_MAX_OUTPUT_LATENCY_US) return 0L
    return latencyUs
}

internal fun interface IecAudioTrackFactory {
    fun open(sampleRate: Int, channelCount: Int, bufferSizeBytes: Int, sessionId: Int): IecAudioTrack?

    fun canOpen(sampleRate: Int, channelCount: Int): Boolean {
        val track = open(sampleRate, channelCount, bufferSizeBytes = 0, sessionId = 0)
        track?.release()
        return track != null
    }

    fun iec61937Ready(): Boolean = false

    fun iec61937ReadyAt(sampleRate: Int): Boolean =
        sampleRate == 192_000 && iec61937Ready()

    fun setReadyListener(listener: (() -> Unit)?) = Unit

    fun markIecUnusable() = Unit

    /** The box played the IEC stream too slowly on this output; kept until the route changes. */
    fun markIecTooSlow() = Unit

    /** E-AC-3 does not reach its real rate on Arc's own track on this output; kept until the route changes. */
    fun eac3TooSlowOnRoute(): Boolean = false

    fun markEac3TooSlow() = Unit

    fun matAvailableAt(sampleRate: Int, channelCount: Int): Boolean = false

    /** IEC bursts on this output are written without the keep-alive; kept until the route changes. */
    fun iecPlainWriterOnRoute(): Boolean = false

    fun markIecPlainWriter() = Unit

    fun startProbe() = Unit

    fun iecProbeRunning(): Boolean = false

    fun openHbr(
        sampleRate: Int,
        channelCount: Int,
        bufferSizeBytes: Int,
        sessionId: Int,
        trueHd: Boolean
    ): IecAudioTrack? = open(sampleRate, channelCount, bufferSizeBytes, sessionId)

    /** As [openHbr], but a refused size goes straight to the minimum instead of stepping down in halves. */
    fun openHbrFullSize(
        sampleRate: Int,
        channelCount: Int,
        bufferSizeBytes: Int,
        sessionId: Int,
        trueHd: Boolean
    ): IecAudioTrack? = openHbr(sampleRate, channelCount, bufferSizeBytes, sessionId, trueHd)
}

internal class PlatformIecAudioTrackFactory : IecAudioTrackFactory {

    override fun startProbe() {
        startIec61937Probe()
    }

    override fun iecProbeRunning(): Boolean = iec61937ProbeRunning.get()

    override fun canOpen(sampleRate: Int, channelCount: Int): Boolean {
        return hbrCanOpen(
            iecUsable = iecUsableAt(sampleRate),
            iecSettled = iecSettledAt(sampleRate),
            matSupported = dolbyMatSupported(sampleRate, channelMaskFor(channelCount))
        )
    }

    override fun iec61937Ready(): Boolean = iec61937Usable && !iecTooSlowOnRoute

    override fun iec61937ReadyAt(sampleRate: Int): Boolean = !iecTooSlowOnRoute && when (sampleRate) {
        176_400 -> iec176400Usable
        192_000 -> iec61937Usable
        else -> false
    }

    override fun markIecTooSlow() {
        iecTooSlowOnRoute = true
        markIecUnusable()
    }

    override fun eac3TooSlowOnRoute(): Boolean = eac3TooSlowOnRoute

    override fun markEac3TooSlow() {
        eac3TooSlowOnRoute = true
    }

    override fun matAvailableAt(sampleRate: Int, channelCount: Int): Boolean =
        dolbyMatSupported(sampleRate, channelMaskFor(channelCount))

    override fun iecPlainWriterOnRoute(): Boolean = iecPlainWriterOnRoute

    override fun markIecPlainWriter() {
        iecPlainWriterOnRoute = true
        plainWriterMarkedListener?.invoke()
    }

    override fun setReadyListener(listener: (() -> Unit)?) {
        iec61937ReadyListener = listener
    }

    override fun markIecUnusable() {
        iec61937Usable = false
        iec176400Usable = false
        iec176400Probed = true
        iec61937ProbeExhausted = true
        iec61937KnownUnusable = true
    }

    override fun open(
        sampleRate: Int,
        channelCount: Int,
        bufferSizeBytes: Int,
        sessionId: Int
    ): IecAudioTrack? = openHbr(sampleRate, channelCount, bufferSizeBytes, sessionId, trueHd = true)

    override fun openHbr(
        sampleRate: Int,
        channelCount: Int,
        bufferSizeBytes: Int,
        sessionId: Int,
        trueHd: Boolean
    ): IecAudioTrack? = openHbrTrack(sampleRate, channelCount, bufferSizeBytes, sessionId, trueHd, stepDown = true)

    override fun openHbrFullSize(
        sampleRate: Int,
        channelCount: Int,
        bufferSizeBytes: Int,
        sessionId: Int,
        trueHd: Boolean
    ): IecAudioTrack? = openHbrTrack(sampleRate, channelCount, bufferSizeBytes, sessionId, trueHd, stepDown = false)

    private fun openHbrTrack(
        sampleRate: Int,
        channelCount: Int,
        bufferSizeBytes: Int,
        sessionId: Int,
        trueHd: Boolean,
        stepDown: Boolean
    ): IecAudioTrack? {
        val mask = channelMaskFor(channelCount)
        val iecSettled = iecSettledAt(sampleRate)
        val steps = hbrOpenSteps(
            trueHd = trueHd,
            iecUsable = iecUsableAt(sampleRate),
            iecSettled = iecSettled,
            matSupported = trueHd && dolbyMatSupported(sampleRate, mask)
        )
        if (trueHd && steps.isEmpty()) {
            Log.i(
                TAG,
                if (iecSettled) {
                    "TrueHD output: no IEC61937 or Dolby MAT at $sampleRate"
                } else {
                    "TrueHD output: IEC61937 $sampleRate not probed yet, waiting"
                }
            )
        }
        for (step in steps) {
            when (step) {
                HbrOpenStep.IEC61937 -> {
                    val track = createTrack(
                        sampleRate,
                        mask,
                        AudioFormat.ENCODING_IEC61937,
                        bufferSizeBytes,
                        sessionId,
                        channelCount * 2,
                        stepDown
                    )
                    if (track != null) {
                        Log.i(
                            TAG,
                            "opened IEC61937 $sampleRate/$channelCount ${bufferDescription(track, sampleRate, channelCount)}"
                        )
                        if (trueHd) Log.i(TAG, "TrueHD output: IEC61937 (MAT in IEC 61937 bursts)")
                        return PlatformIecAudioTrack(
                            track.first,
                            sampleRate,
                            channelCount * 2,
                            HbrPayload.IEC_BURST,
                            track.second
                        )
                    }
                    when (iecOpenFailureImpact(sampleRate, channelCount)) {
                        IecOpenFailureImpact.INVALIDATE_176K -> {
                            iec176400Usable = false
                            Log.w(TAG, "IEC61937 176.4 kHz open failed after probe")
                        }
                        IecOpenFailureImpact.INVALIDATE_192K -> {
                            iec61937Usable = false
                            Log.w(TAG, "IEC61937 open failed after probe")
                        }
                        IecOpenFailureImpact.NONE ->
                            Log.w(TAG, "IEC61937 $sampleRate/$channelCount open failed, 8-channel IEC kept")
                    }
                }
                HbrOpenStep.DOLBY_MAT -> {
                    val mat = dolbyMatEncoding() ?: continue
                    val track = createTrack(sampleRate, mask, mat, bufferSizeBytes, sessionId, channelCount * 2, stepDown)
                    if (track != null) {
                        Log.i(
                            TAG,
                            "opened DOLBY_MAT $sampleRate/$channelCount ${bufferDescription(track, sampleRate, channelCount)}"
                        )
                        Log.i(TAG, "TrueHD output: Dolby MAT (IEC61937 not available)")
                        return PlatformIecAudioTrack(
                            track.first,
                            sampleRate,
                            channelCount * 2,
                            HbrPayload.MAT,
                            track.second
                        )
                    }
                    Log.w(TAG, "DOLBY_MAT refused")
                }
            }
        }
        return null
    }

    private fun createTrack(
        sampleRate: Int,
        channelMask: Int,
        encoding: Int,
        bufferSizeBytes: Int,
        sessionId: Int,
        frameSizeBytes: Int,
        stepDown: Boolean
    ): Pair<AudioTrack, Int>? {
        IecTrackRelease.shared.awaitPending()
        return openIecTrackStepped(
            minBufferBytes = AudioTrack.getMinBufferSize(sampleRate, channelMask, encoding),
            requestedBufferBytes = bufferSizeBytes,
            frameSizeBytes = frameSizeBytes,
            stepDown = stepDown,
            sleep = SystemClock::sleep,
            log = { Log.i(TAG, it) }
        ) { size -> createTrackAtSize(sampleRate, channelMask, encoding, size, sessionId) }
    }

    private fun bufferDescription(track: Pair<AudioTrack, Int>, sampleRate: Int, channelCount: Int): String {
        val bytes = track.second
        val ms = bytes.toLong() * 1000L / (sampleRate.toLong() * channelCount * 2)
        return "buffer=$bytes bytes (${ms} ms) frames=${track.first.bufferSizeInFrames}"
    }

    private fun createTrackAtSize(
        sampleRate: Int,
        channelMask: Int,
        encoding: Int,
        size: Int,
        sessionId: Int
    ): AudioTrack? {
        return try {
            val format = AudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(sampleRate)
                .setChannelMask(channelMask)
                .build()
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val builder = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(size)
                .setTransferMode(AudioTrack.MODE_STREAM)
            if (sessionId != AudioTrack.ERROR && sessionId != 0) {
                builder.setSessionId(sessionId)
            }
            val track = builder.build()
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                return null
            }
            track.pause()
            track.flush()
            track
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val TAG = "IecPassthrough"

        private const val PROBE_ATTEMPTS = 3

        private val PROBE_DELAYS_MS = longArrayOf(0L, 2_000L, 1_000L)

        private const val PROBE_DEFER_RETRY_MS = 2_000L

        @Volatile
        private var iec61937Usable: Boolean = false

        @Volatile
        private var iec61937ProbeExhausted: Boolean = false

        /** IEC 61937 failed on this output: a new player's probe does not hold Dolby MAT back again. */
        @Volatile
        private var iec61937KnownUnusable: Boolean = false

        /** Set when the box played IEC too slowly; a new player's probe keeps it, only a route change or reset clears it. */
        @Volatile
        private var iecTooSlowOnRoute: Boolean = false

        @Volatile
        private var eac3TooSlowOnRoute: Boolean = false

        @Volatile
        private var iecPlainWriterOnRoute: Boolean = false

        @Volatile
        private var plainWriterMarkedListener: (() -> Unit)? = null

        private var plainWriterMarkedOwner: Any? = null

        @Volatile
        private var iec176400Usable: Boolean = false

        @Volatile
        private var iec176400Probed: Boolean = false

        private val iec61937ProbeRunning = AtomicBoolean(false)

        @Volatile
        private var iec61937ReadyListener: (() -> Unit)? = null

        @Volatile
        private var iec61937ProbeResultListener: ((Boolean) -> Unit)? = null

        @Volatile
        private var iec61937ProbeRealFailures: Int = 0

        fun resetIec61937Probe(onResult: ((Boolean) -> Unit)? = null) {
            iec61937Usable = false
            iec176400Usable = false
            iec176400Probed = false
            iec61937ProbeExhausted = false
            iec61937KnownUnusable = false
            iecTooSlowOnRoute = false
            eac3TooSlowOnRoute = false
            iecPlainWriterOnRoute = false
            iec61937ProbeRealFailures = 0
            iec61937ProbeResultListener = onResult
            startIec61937Probe(ignoreLivePassthrough = true)
        }

        private fun reportProbeResult(usable: Boolean) {
            val listener = iec61937ProbeResultListener ?: return
            iec61937ProbeResultListener = null
            listener(usable)
        }

        fun invalidateIec61937ProbeMemo(routeChanged: Boolean = false) {
            iec61937ProbeExhausted = false
            iec61937ProbeRealFailures = 0
            if (routeChanged) {
                iec61937KnownUnusable = false
                iecTooSlowOnRoute = false
                eac3TooSlowOnRoute = false
                iecPlainWriterOnRoute = false
            }
        }

        /** Called when this output first needs the plain writer, so the caller can save it for the route. */
        @Synchronized
        fun setPlainWriterMarkedListener(owner: Any, listener: () -> Unit) {
            plainWriterMarkedOwner = owner
            plainWriterMarkedListener = listener
        }

        @Synchronized
        fun clearPlainWriterMarkedListener(owner: Any) {
            if (plainWriterMarkedOwner !== owner) return
            plainWriterMarkedOwner = null
            plainWriterMarkedListener = null
        }

        /** The output was saved as needing the plain writer in an earlier run. */
        fun restoreIecPlainWriter() {
            iecPlainWriterOnRoute = true
        }

        fun forgetIecPlainWriter() {
            iecPlainWriterOnRoute = false
        }

        internal fun probeFoundIecUsableForTest() {
            iec61937Usable = true
            iec61937KnownUnusable = false
        }

        internal fun clearForTest() {
            iec61937Usable = false
            iec61937ProbeExhausted = false
            iec61937KnownUnusable = false
            iecTooSlowOnRoute = false
            eac3TooSlowOnRoute = false
            iecPlainWriterOnRoute = false
            plainWriterMarkedListener = null
            plainWriterMarkedOwner = null
            iec176400Usable = false
            iec176400Probed = false
            iec61937ProbeRealFailures = 0
        }

        fun startIec61937Probe(ignoreLivePassthrough: Boolean = false) {
            ensurePassthroughLiveClearedHook()
            if (iec61937Usable || iec61937ProbeExhausted) return
            if (!ignoreLivePassthrough && LiveDirectAudioPlayback.probeMustWaitForDecoded()) return
            if (!iec61937ProbeRunning.compareAndSet(false, true)) return
            Thread({
                try {
                    val mask = channelMaskFor(8)
                    val min = AudioTrack.getMinBufferSize(
                        192_000,
                        mask,
                        AudioFormat.ENCODING_IEC61937
                    )
                    if (min <= 0) {
                        Log.i(TAG, "IEC61937 probe: minBufferSize=$min")
                        iec61937ProbeExhausted = true
                        iec61937KnownUnusable = true
                        onIecExhausted(mask)
                        reportProbeResult(false)
                        return@Thread
                    }
                    fun nextAction() = iecProbeAttemptAction(
                        usable = iec61937Usable,
                        passthroughLive = LiveDirectAudioPlayback.isPassthroughLive(),
                        ignoreLivePassthrough = ignoreLivePassthrough,
                        decodedOutput = LiveDirectAudioPlayback.probeMustWaitForDecoded()
                    )
                    var attempt = iec61937ProbeRealFailures
                    var delayedAttempt = attempt
                    var deferLogged = false
                    while (attempt < PROBE_ATTEMPTS) {
                        when (nextAction()) {
                            IecProbeAttemptAction.STOP_USABLE -> return@Thread
                            IecProbeAttemptAction.POSTPONE -> {
                                Log.i(TAG, "IEC61937 probe: postponed, decoded output in use")
                                return@Thread
                            }
                            IecProbeAttemptAction.DEFER -> {
                                if (!deferLogged) {
                                    deferLogged = true
                                    Log.i(
                                        TAG,
                                        "IEC61937 probe: deferred, passthrough track live " +
                                            "(attempt ${attempt + 1} of $PROBE_ATTEMPTS); " +
                                            "checked again every ${PROBE_DEFER_RETRY_MS}ms"
                                    )
                                }
                                try {
                                    Thread.sleep(PROBE_DEFER_RETRY_MS)
                                } catch (_: InterruptedException) {
                                    return@Thread
                                }
                                continue
                            }
                            IecProbeAttemptAction.OPEN -> Unit
                        }
                        // Another output may open during the wait, so what plays is read again after it.
                        if (delayedAttempt != attempt) {
                            delayedAttempt = attempt
                            try {
                                Thread.sleep(PROBE_DELAYS_MS[attempt])
                            } catch (_: InterruptedException) {
                                return@Thread
                            }
                            continue
                        }
                        val opened = synchronized(DirectOpenProbeLock) {
                            if (nextAction() == IecProbeAttemptAction.OPEN) opensNow(192_000, mask, min) else null
                        } ?: continue
                        if (opened) {
                            iec61937Usable = true
                            iec61937KnownUnusable = false
                            iec61937ProbeRealFailures = 0
                            Log.i(TAG, "IEC61937 probe: usable on attempt ${attempt + 1}")
                            // 176.4 kHz is settled first, so a 44.1 kHz TrueHD selection made on this call finds its route.
                            probe176400(mask)
                            iec61937ReadyListener?.invoke()
                            reportProbeResult(true)
                            return@Thread
                        }
                        attempt++
                        iec61937ProbeRealFailures = attempt
                        Log.i(
                            TAG,
                            "IEC61937 probe: not usable, real attempt $attempt of $PROBE_ATTEMPTS"
                        )
                    }
                    iec61937ProbeExhausted = true
                    iec61937KnownUnusable = true
                    onIecExhausted(mask)
                    reportProbeResult(false)
                } finally {
                    iec61937ProbeRunning.set(false)
                }
            }, "iec61937-probe").apply { isDaemon = true }.start()
        }

        // A TrueHD selection made while the probe ran was told there was no route. With
        // IEC 61937 out, Dolby MAT can carry it, so the player is asked to select again.
        private fun onIecExhausted(mask: Int) {
            if (!dolbyMatSupported(192_000, mask)) return
            Log.i(TAG, "TrueHD output: IEC61937 not usable, Dolby MAT available")
            iec61937ReadyListener?.invoke()
        }

        private fun iecUsableAt(sampleRate: Int): Boolean =
            !iecTooSlowOnRoute && if (sampleRate == 176_400) iec176400Usable else iec61937Usable

        internal fun iecSettledAt(sampleRate: Int): Boolean {
            if (iecTooSlowOnRoute || iecUsableAt(sampleRate)) return true
            if (iec61937ProbeExhausted || iec61937KnownUnusable) return true
            return sampleRate == 176_400 && iec61937Usable && iec176400Probed
        }

        private fun dolbyMatSupported(sampleRate: Int, mask: Int): Boolean {
            val mat = dolbyMatEncoding() ?: return false
            return AudioTrack.getMinBufferSize(sampleRate, mask, mat) > 0
        }

        private fun ensurePassthroughLiveClearedHook() {
            LiveDirectAudioPlayback.setOnPassthroughLiveCleared {
                startIec61937Probe()
            }
        }

        private fun opensNow(sampleRate: Int, mask: Int, bufferBytes: Int): Boolean {
            val startedNs = System.nanoTime()
            val track = try {
                createTrackStatic(sampleRate, mask, AudioFormat.ENCODING_IEC61937, bufferBytes)
            } catch (_: Exception) {
                null
            }
            track?.release()
            LiveDirectAudioPlayback.noteProbeClosed()
            PlaybackRecorder.event(
                RecorderEvent.AUDIO_OUTPUT,
                iecProbeLine(sampleRate, usable = track != null, tookMs = (System.nanoTime() - startedNs) / 1_000_000L)
            )
            return track != null
        }

        private fun probe176400(mask: Int) {
            val min = AudioTrack.getMinBufferSize(
                176_400,
                mask,
                AudioFormat.ENCODING_IEC61937
            )
            if (min <= 0) {
                Log.i(TAG, "IEC61937 176.4 probe: minBufferSize=$min")
                iec176400Probed = true
                return
            }
            val opened = synchronized(DirectOpenProbeLock) { opensNow(176_400, mask, min) }
            iec176400Usable = opened
            iec176400Probed = true
            Log.i(TAG, "IEC61937 176.4 probe: ${if (opened) "usable" else "not usable"}")
        }

        private fun channelMaskFor(channelCount: Int): Int {
            return if (channelCount > 2) {
                AudioFormat.CHANNEL_OUT_7POINT1_SURROUND
            } else {
                AudioFormat.CHANNEL_OUT_STEREO
            }
        }

        private fun createTrackStatic(
            sampleRate: Int,
            channelMask: Int,
            encoding: Int,
            bufferSize: Int
        ): AudioTrack? {
            IecTrackRelease.shared.awaitPending()
            return try {
                val format = AudioFormat.Builder()
                    .setEncoding(encoding)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .build()
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
                val track = AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    track.release()
                    null
                } else {
                    track
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun dolbyMatEncoding(): Int? {
            if (Build.VERSION.SDK_INT < 31) return null
            return try {
                AudioFormat::class.java.getField("ENCODING_DOLBY_MAT").getInt(null)
            } catch (_: Exception) {
                null
            }
        }
    }
}

private class PlatformIecAudioTrack(
    private val track: AudioTrack,
    override val sampleRate: Int,
    override val frameSizeBytes: Int,
    override val payload: HbrPayload,
    override val bufferSizeBytes: Int
) : IecAudioTrack {
    private val headTracker = IecPlaybackHeadTracker()
    private val settleGate = IecFlushSettleGate()
    private val audioTimestamp = AudioTimestamp()
    private var sampledLatencyUs: Long = 0L
    private var lastLatencySampleMs: Long = Long.MIN_VALUE
    private val latencyMethod: java.lang.reflect.Method? = try {
        AudioTrack::class.java.getMethod("getLatency")
    } catch (_: Exception) {
        null
    }

    override fun write(data: ByteArray, offset: Int, size: Int): Int {
        return track.write(data, offset, size, AudioTrack.WRITE_NON_BLOCKING)
    }

    override fun play() {
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
            if (!settleGate.mayPlay()) return
            headTracker.onPlay(track.playbackHeadPosition)
            track.play()
        }
    }

    override fun isPlayHeld(): Boolean = settleGate.isHolding()

    override fun pause() {
        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
            track.pause()
        }
    }

    override fun flush() {
        track.pause()
        track.flush()
        headTracker.onFlush()
        settleGate.onFlush()
    }

    override fun finishStream() {
        try {
            track.stop()
        } catch (_: IllegalStateException) {
        }
    }

    override fun underrunCount(): Int = track.underrunCount

    override fun routedDevice(): android.media.AudioDeviceInfo? = track.routedDevice

    override fun release() {
        try {
            track.pause()
            track.flush()
        } catch (_: Exception) {
        }
        track.release()
    }

    override fun playbackHeadFrames(): Long = headTracker.frames(track.playbackHeadPosition)

    override fun timestamp(): IecAudioTimestampSample? {
        return if (track.getTimestamp(audioTimestamp)) {
            IecAudioTimestampSample(audioTimestamp.framePosition, audioTimestamp.nanoTime)
        } else {
            null
        }
    }

    override fun outputLatencyUs(): Long {
        val method = latencyMethod ?: return 0L
        val nowMs = SystemClock.elapsedRealtime()
        if (lastLatencySampleMs != Long.MIN_VALUE &&
            nowMs - lastLatencySampleMs < MIN_LATENCY_SAMPLE_MS
        ) {
            return sampledLatencyUs
        }
        lastLatencySampleMs = nowMs
        val reported = try {
            method.invoke(track) as Int
        } catch (_: Exception) {
            return sampledLatencyUs
        }
        val bufferUs = if (frameSizeBytes > 0 && sampleRate > 0) {
            bufferSizeBytes.toLong() / frameSizeBytes * C.MICROS_PER_SECOND / sampleRate
        } else {
            0L
        }
        sampledLatencyUs = iecOutputLatencyUs(reported, bufferUs)
        return sampledLatencyUs
    }

    override fun setVolume(volume: Float) {
        track.setVolume(volume.coerceIn(0f, 1f))
    }
}

private const val MIN_LATENCY_SAMPLE_MS = 500L

internal const val FULL_SIZE_OPEN_ATTEMPTS = 4

internal const val FULL_SIZE_RETRY_MS = 50L

/**
 * Opens at the asked size, then in frame-aligned halves when [stepDown] (a box short of audio memory often takes half),
 * then at the minimum. Only the full size is retried after a pause: a refusal there usually means the previous output
 * on HDMI is still closing, which is gone a few tens of milliseconds later.
 */
internal fun <T> openIecTrackStepped(
    minBufferBytes: Int,
    requestedBufferBytes: Int,
    frameSizeBytes: Int,
    stepDown: Boolean,
    fullSizeAttempts: Int = FULL_SIZE_OPEN_ATTEMPTS,
    sleep: (Long) -> Unit,
    log: (String) -> Unit = {},
    tryCreate: (Int) -> T?
): Pair<T, Int>? {
    if (minBufferBytes <= 0) return null
    val requested = maxOf(minBufferBytes, requestedBufferBytes)
    if (requested > minBufferBytes) {
        for (attempt in 1..fullSizeAttempts.coerceAtLeast(1)) {
            if (attempt > 1) sleep(FULL_SIZE_RETRY_MS)
            val track = tryCreate(requested)
            if (track != null) {
                if (attempt > 1) log("full buffer open succeeded on attempt $attempt")
                return track to requested
            }
        }
        if (stepDown) {
            val align = frameSizeBytes.coerceAtLeast(1)
            var size = requested / 2 / align * align
            while (size > minBufferBytes) {
                val track = tryCreate(size)
                if (track != null) {
                    log("full buffer open refused, stepped down asked=$requested got=$size")
                    return track to size
                }
                size = size / 2 / align * align
            }
        }
        log("full buffer open refused, trying the minimum size $minBufferBytes")
    }
    return tryCreate(minBufferBytes)?.let { it to minBufferBytes }
}

internal enum class IecProbeAttemptAction { OPEN, DEFER, POSTPONE, STOP_USABLE }

/** Written when the probe has closed its output again, so it opened [tookMs] before the line's own time. */
internal fun iecProbeLine(sampleRate: Int, usable: Boolean, tookMs: Long): String =
    "iec_probe_closed rateHz=$sampleRate usable=$usable openedMsBefore=$tookMs"

internal fun iecProbeAttemptAction(
    usable: Boolean,
    passthroughLive: Boolean,
    ignoreLivePassthrough: Boolean,
    decodedOutput: Boolean = false
): IecProbeAttemptAction {
    if (usable) return IecProbeAttemptAction.STOP_USABLE
    if (decodedOutput && !ignoreLivePassthrough) return IecProbeAttemptAction.POSTPONE
    if (passthroughLive && !ignoreLivePassthrough) return IecProbeAttemptAction.DEFER
    return IecProbeAttemptAction.OPEN
}

// The probe proves only the 8-channel 192 and 176.4 kHz outputs; a stereo open (plain DTS, the HRA carrier) failing
// says nothing about them.
internal enum class IecOpenFailureImpact { NONE, INVALIDATE_192K, INVALIDATE_176K }

internal fun iecOpenFailureImpact(sampleRate: Int, channelCount: Int): IecOpenFailureImpact = when {
    channelCount <= 2 -> IecOpenFailureImpact.NONE
    sampleRate == 176_400 -> IecOpenFailureImpact.INVALIDATE_176K
    sampleRate == 192_000 -> IecOpenFailureImpact.INVALIDATE_192K
    else -> IecOpenFailureImpact.NONE
}

internal enum class HbrOpenStep { IEC61937, DOLBY_MAT }

internal fun hbrOpenSteps(
    trueHd: Boolean,
    iecUsable: Boolean,
    iecSettled: Boolean,
    matSupported: Boolean
): List<HbrOpenStep> = buildList {
    if (iecUsable) add(HbrOpenStep.IEC61937)
    if (trueHd && matSupported && (iecUsable || iecSettled)) add(HbrOpenStep.DOLBY_MAT)
}

internal fun hbrCanOpen(iecUsable: Boolean, iecSettled: Boolean, matSupported: Boolean): Boolean =
    iecUsable || (iecSettled && matSupported)
