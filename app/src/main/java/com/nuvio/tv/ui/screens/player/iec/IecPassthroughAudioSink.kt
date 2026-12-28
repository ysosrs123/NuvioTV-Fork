package com.nuvio.tv.ui.screens.player.iec

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.extractor.DtsUtil
import com.nuvio.tv.core.player.dvmkv.DtsStreamType
import com.nuvio.tv.ui.screens.player.PassthroughWaterLevelPacer
import com.nuvio.tv.ui.screens.player.StartSteps
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal class IecPassthroughAudioSink(
    sink: AudioSink,
    private val trackFactory: IecAudioTrackFactory = PlatformIecAudioTrackFactory(),
    private val hbrIecEnabled: Boolean = true,
    private val nanoTime: () -> Long = System::nanoTime,
    private val onDiagnosticEvent: ((String) -> Unit)? = null,
    private val onIecFailed: (() -> Unit)? = null,
    private val keepAliveEnabled: Boolean = true,
    private val keepAliveThreadEnabled: Boolean = true,
    private val trueHdAtmosPauseBursts: Boolean = false,
    private val audioOutputReady: () -> Boolean = { true },
    private val probeOnSpeakerRoute: Boolean = false,
    private val dtsHdIecEnabled: Boolean = true,
    // True while the output takes plain DTS but not DTS-HD: DTS-HD then goes out as its DTS core.
    private val dtsHdAsCore: () -> Boolean = { false },
    private val trueHdBufferTargetMs: Int = IEC_BUFFER_TARGET_MS,
    private val outputRouteKey: (() -> String?)? = null,
    private val dtsKeepAliveEnabled: Boolean = true,
    private val onIecBecameReady: (() -> Unit)? = null,
    stallMemory: IecOutputStallWatch.Memory = IecOutputStallWatch.LocalMemory(),
    private val trackRelease: IecTrackRelease = IecTrackRelease(),
    private val onFallbackStuck: ((IecFallbackStartWatch.Step) -> Unit)? = null,
    private val trueHdResumeBlankEnabled: Boolean = false,
    private val trueHdSilenceEnabled: Boolean = false,
    private val dtsHdHoldPauseEnabled: Boolean = false,
    private val dolbyIecEnabled: Boolean = false,
    private val dolbyHoldSilence: Boolean = false,
    private val dolbyHoldAtmosSilence: Boolean = false,
    private val prerollMs: Int = 0,
    // The player was built to decode, so nothing here ever goes out as a bitstream.
    private val decodedOnly: Boolean = false
) : ForwardingAudioSink(sink) {

    private val matPacker = TrueHdMatPacker()
    private val fallbackStart = IecFallbackStartWatch()
    private var iecTrack: IecAudioTrack? = null
    private var iecBufferSizeBytes: Int = 0
    private var iecOutputSampleRate: Int = IEC_SAMPLE_RATE
    private var mode: Mode = Mode.FORWARD
    private val pendingFrames = ArrayDeque<ByteArray>()
    // Content frames still queued in the track, so a keep-alive pause can play them again on resume.
    private val writtenHistory = ArrayDeque<WrittenFrame>()
    private var replayFramesPending = 0
    // A pause found a content frame half written; the replay waits until the keep-alive tick has finished it.
    private var requeueAfterPartial = false
    // The receiver already had the units after a replayed TrueHD frame, so it is blanked up to the next major sync.
    private var resumeBlankFrames = 0
    private var blankedFrame: ByteArray? = null
    private var blankScratch: ByteArray? = null
    private var reportedHeadFrames = NO_REPORTED_HEAD
    private val uncommitted = ArrayDeque<UncommittedAu>()
    private val sourceCopies = SourceCopyPool()
    private val replays = ArrayDeque<Replay>()
    private var replayEndOfStream: Boolean = false
    private val sourcesOnFrame = ArrayDeque<Int>()
    private var sourcesSinceFrame: Int = 0
    private val dtsBurstPool = ArrayDeque<ByteArray>()
    private var pendingOffset: Int = 0
    private var leftover: ByteArray = ByteArray(0)
    private var trueHdScratch: ByteArray = ByteArray(0)
    private var startPtsUs: Long = C.TIME_UNSET
    private var seekPositionUs: Long = C.TIME_UNSET
    private var firstBufferPtsUs: Long = C.TIME_UNSET
    private var discardedAuSinceReset: Int = 0
    private var writtenBytes: Long = 0L
    private var headAnchorFrames: Long = 0L
    private var playing: Boolean = false
    @Volatile
    private var handledEndOfStream: Boolean = false
    private var endHeadFrames: Long = HEAD_NOT_MOVED
    private var endHeadMovedNanos: Long = NEVER
    private var endStillLogged: Boolean = false
    @Volatile private var queueLowMs: Int = QUEUE_NOT_MEASURED
    private var queueCheckedNanos: Long = 0L
    private var shortEndStartedNanos: Long = NEVER
    private var shortEndNanos: Long = 0L
    private var keepAliveForTrack: Boolean = keepAliveEnabled
    // TrueHD IEC bursts written as fast as the track takes them: no keep-alive, no write-ahead cap, no session id.
    private var plainWriter: Boolean = false
    private var plainHeadMoved: Boolean = false
    private var plainStartHeadFrames: Long = 0L
    private var audioSessionId: Int = 0
    private var volume: Float = 1f
    @Volatile
    private var dtsChannelCount: Int = 8
    private var dtsCarrierOverride: Int? = null
    private var dtsCarrierKnown = false
    private var dtsCarrierLossless = false
    // Plain DTS on the own track: IEC 61937 bursts at the stream's own rate, stereo, as Kodi and VLC send it.
    @Volatile
    private var dtsCore = false
    private var coreIecFailed = false
    private var dtsHdAsCoreNow = false
    private var dtsHdAsCoreCheckedAtNanos = NEVER
    private var dtsFillerCore: DtsSilence.CoreHeader? = null
    // AC-3 and E-AC-3 on the own track, so the keep-alive holds the receiver's Dolby mode through a pause.
    private var dolbyBursts: DolbyIecBursts? = null
    private var dolbyPause: ByteArray? = null
    private var dolbySilence: ByteArray? = null
    private var dolbyHoldLayout: DolbyLayout? = null
    private var dolbyIecFailed = false
    private var dolbyScratch: ByteArray = ByteArray(0)
    private val dtsDuration = DtsHdFrameDurationEstimator()
    private val uhdAudioChunkId = AtomicInteger()
    private var configuredFormat: Format? = null
    private var configuredBufferSize: Int = 0
    private var configuredOutputChannels: IntArray? = null
    @Volatile
    private var iecFailedThisSession: Boolean = false
    // Read by error recovery after the player has reset the sink, so reset() leaves them alone.
    @Volatile
    private var iecChosenForFormat: Boolean = false
    @Volatile
    private var configuredHbr: Boolean = false
    private var writeStallStartedNanos: Long = WRITE_STALL_NOT_STARTED
    @Volatile
    private var totalWriteStalls: Long = 0L
    @Volatile
    private var clockHeadMs: Int = CLOCK_NOT_READ
    @Volatile
    private var iecHeadAdvanced = false
    @Volatile
    private var clockLatencyMs: Int = CLOCK_NOT_READ
    private var stallCounted = false
    internal val writeStallCount: Long get() = totalWriteStalls
    private var dtsCoreOnlyBursts: Long = 0L
    // DTS-HD bursts that did not fit their carrier and went out as core. The plain DTS route sends core by design and is not counted here.
    @Volatile
    private var dtsHdOverflowBursts: Long = 0L
    private var dtsDroppedBursts: Long = 0L
    internal val dtsCoreOnlyBurstCount: Long get() = dtsCoreOnlyBursts
    internal val dtsHdOverflowBurstCount: Long get() = dtsHdOverflowBursts
    internal val dtsDroppedBurstCount: Long get() = dtsDroppedBursts
    internal val pooledSourceCopies: Int get() = sourceCopies.pooled
    private var reopenedAtNanos: Long = NEVER
    private var reopensForFormat: Int = 0
    private var deadOutputSinceNanos: Long = NEVER
    private var outputCheckedAtNanos: Long = NEVER
    private var fillerWriteCode: Int = 0

    // TrueHD keep-alive: the track is never paused or flushed once it plays. Content is held back
    // while paused, and padding-only MAT frames keep the HDMI bitstream going, so the receiver and
    // the TV never lose the format. The ledger keeps those frames out of the media clock.
    private val writeLock = Any()
    private val fillerLedger = IecKeepAliveLedger()
    private var fillerFrame: ByteArray = ByteArray(0)
    // TrueHD silence or Atmos pause bursts instead of the empty frames; see TrueHdKeepAliveFiller.
    private var trueHdFiller: TrueHdKeepAliveFiller? = null
    private var contentSinceFiller: Boolean = false
    // DTS-HD holds on pause bursts; a short gap while playing keeps the core silence.
    private var dtsHoldPause: ByteArray? = null
    private var dtsGapSilence: ByteArray? = null
    private var fillerOffset: Int = 0
    private var fillerFramesWritten: Long = 0L
    @Volatile
    private var fillerWhilePlaying: Long = 0L
    private var contentSinceHold: Boolean = false
    private var realEndBytes: Long = 0L
    @Volatile
    private var trackStarted: Boolean = false
    private var stallHeadFrames: Long = -1L
    private var heldSinceNanos: Long = NOT_HELD
    // TrueHD holds at the low-water mark until this output underruns while held, then at the Dolby held level.
    private var underrunsAtHold = NOT_COUNTED
    private var trueHdHeldRaised = false
    // The film's sound has gone into this track; before that only the pre-roll's filler has.
    private var contentOnTrack = false
    private var underrunsWhilePlaying = NOT_COUNTED
    private var lastCapHeldNanos: Long = NEVER
    private var playCapRaisedNanos: Long = NEVER
    private var ac3HoldStopped = false
    // Pause bursts or silence go out while the player still buffers, so the receiver has locked when the film starts.
    private var prerollStartedNanos: Long = NEVER
    private var prerollTried: Boolean = false
    private var playRequested: Boolean = false
        set(value) {
            if (field != value) StartSteps.soundLeadIn(value)
            field = value
        }
    private var loggedClockSource = IecAudioTimestampClock.SOURCE_NONE
    // An audio track change mid-film: play came before the new track's first sound, so the pre-roll runs first.
    private var switchHold: Boolean = false
    private val headRate = IecHeadRateCheck()
    private val flushedHead = IecFlushedHeadGuard()
    private var headRateUnderruns = -1
    private var headAheadSinceNanos: Long = NEVER
    private var heldTooLong: Boolean = false
    private var capHeadFrames: Long = -1L
    private var capHeadMovedNanos: Long = HEAD_NOT_MOVED
    private val outputStall = IecOutputStallWatch(stallMemory)
    @Volatile
    private var keepAliveThread: Thread? = null
    private var lastHealthNanos: Long = 0L
    private var lastHealthUnderruns: Int = -1
    private var tunnelingRequested: Boolean = false
    private val iecReadyDelivered = AtomicBoolean(false)
    @Volatile
    private var routeAllowsIec: Boolean = true
    private var lastRouteKey: String? = null
    @Volatile
    private var routeCheckedAtNanos: Long = NEVER

    // Set when a selection was told an HBR format had no IEC route only because the probe had
    // not finished. Without it the ready notice would make the player reselect tracks and flush
    // its decoders for nothing.
    @Volatile
    private var hbrAnsweredBeforeProbe: Boolean = false
    private val timestampClock = IecAudioTimestampClock(nanoTime)

    init {
        attachReadyListener()
        LiveDirectAudioPlayback.setDecodedOnlyPlayer(decodedOnly)
        if (probeAllowed(hbrIecAllowed(fresh = true))) trackFactory.startProbe()
    }

    val isIecActive: Boolean
        get() = mode != Mode.FORWARD && iecTrack != null

    /** The current format is TrueHD or DTS-HD and goes, or went until it failed, through the own IEC track. */
    val iecInvolved: Boolean
        get() = configuredHbr && (iecChosenForFormat || iecFailedThisSession)

    fun iecOutputRateHz(): Int? = iecTrack?.sampleRate

    // Read-only figures for the stats overlay, which samples them off the playback thread.
    fun iecUnderrunCount(): Int? = runCatching { iecTrack?.underrunCount() }.getOrNull()

    /** Channels of the open DTS-HD carrier, 2 or 8. Null for TrueHD, plain DTS and when the own track is closed. */
    fun dtsHdCarrierChannels(): Int? =
        if (isIecActive && mode == Mode.DTS_HD && !dtsCore) Iec61937Packer.dtsHdChannelMask(dtsChannelCount) else null

    fun iecTrackIdentity(): Int? = iecTrack?.let { System.identityHashCode(it) }

    /** Filler frames that went in mid-content while playing; pauses and seeks are not counted. */
    fun iecFillerWhilePlaying(): Long? = if (isKeepAliveActive) fillerWhilePlaying else null

    /** The least sound that was queued in the output since the last call, or null with nothing measured. */
    fun takeIecQueueLowMs(): Int? {
        val low = queueLowMs
        queueLowMs = QUEUE_NOT_MEASURED
        return low.takeIf { it >= 0 }
    }

    private fun noteQueueLevel(track: IecAudioTrack, now: Long) {
        if (!playing || now - queueCheckedNanos < QUEUE_CHECK_NANOS) return
        queueCheckedNanos = now
        val head = checkedHeadFrames(track) ?: return
        val queuedMs = ((writtenFrames - head) * 1000L / track.sampleRate)
            .coerceIn(0L, 60_000L).toInt()
        val low = queueLowMs
        if (low < 0 || queuedMs < low) queueLowMs = queuedMs
    }

    fun iecClockSteadied(): Boolean = isIecActive && steadyGuard && timestampClock.isSteadied

    /** The steady clock took over because this box's position kept jumping, not from the start. */
    fun iecClockSteadiedForJumps(): Boolean = isIecActive && steadyGuard && timestampClock.isSteadiedForJumps

    /** The output has played some of this track; the IEC route never reaches the inner sink's advancing callback. */
    fun iecAudioPlayed(): Boolean = isIecActive && iecHeadAdvanced

    /** The output's own played position and delay at the last position read, or null before one. */
    fun iecClockReading(): IecClockReading? {
        val source = timestampClock.lastSource
        val headMs = clockHeadMs
        if (!isIecActive || source == IecAudioTimestampClock.SOURCE_NONE || headMs < 0) return null
        return IecClockReading(
            headMs = headMs,
            latencyMs = clockLatencyMs,
            source = source,
            writeStalls = totalWriteStalls.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        )
    }

    fun iecPayload(): HbrPayload? = if (isIecActive) iecTrack?.payload else null

    fun iecRoutedDevice(): android.media.AudioDeviceInfo? =
        runCatching { iecTrack?.routedDevice() }.getOrNull()

    private val writtenFrames: Long
        get() = iecTrack?.let { writtenBytes / it.frameSizeBytes } ?: 0L

    private val realEndFrames: Long
        get() = iecTrack?.let { realEndBytes / it.frameSizeBytes } ?: 0L

    /** The track plays on through pauses and seeks; see [keepAliveTick]. */
    val isKeepAliveActive: Boolean
        get() = keepAliveForTrack && iecTrack != null && trackStarted &&
            (mode == Mode.TRUEHD || (mode != Mode.FORWARD && fillerFrame.isNotEmpty()))

    fun claimsHbr(format: Format): Boolean {
        return hbrIecAllowed() && !iecFailedThisSession && iecCarries(format) && iecAvailable(format)
    }

    override fun getFormatSupport(format: Format): Int {
        if (hbrIecRoute(format)) return AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        return super.getFormatSupport(format)
    }

    override fun supportsFormat(format: Format): Boolean {
        if (hbrIecRoute(format)) return true
        return super.supportsFormat(format)
    }

    private fun hbrIecRoute(format: Format): Boolean {
        if (iecFailedThisSession || !iecCarries(format)) return false
        if (iecAvailable(format)) return true
        if (hbrIecAllowed() && !trackFactory.iec61937Ready()) hbrAnsweredBeforeProbe = true
        return false
    }

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        attachReadyListener()
        deliverIecReadyIfProbeAlreadySucceeded()
        if (com.nuvio.tv.core.formatcheck.FormatCheckSession.active && mode != Mode.FORWARD &&
            iecTrack != null && inputFormat == configuredFormat
        ) {
            return
        }
        // The last player's track may still be closing; the output takes one track at a time.
        trackRelease.awaitPending()
        configuredFormat = inputFormat
        fallbackStart.disarm()
        configuredBufferSize = specifiedBufferSize
        configuredOutputChannels = outputChannels
        dropReplays()
        releaseIec()
        dtsCarrierOverride = null
        dtsCarrierKnown = false
        dtsCarrierLossless = false
        dtsCore = false
        configuredHbr = iecCarries(inputFormat)
        plainWriter = isTrueHd(inputFormat) && trackFactory.iecPlainWriterOnRoute()
        iecChosenForFormat = false
        reopenedAtNanos = NEVER
        reopensForFormat = 0
        // Decoded sound that stands in until the probe has passed must not hold the probe back.
        LiveDirectAudioPlayback.takeOverDecodedOutput(
            this,
            inputFormat.sampleMimeType == MimeTypes.AUDIO_RAW && !hbrAnsweredBeforeProbe
        )
        LiveDirectAudioPlayback.setPassthroughLive(false)
        val hbrAllowed = hbrIecAllowed(fresh = true)
        if (probeAllowed(hbrAllowed)) trackFactory.startProbe()
        val tunnelReady = !tunnelingRequested
        val tryCustomHbr = hbrAllowed && !iecFailedThisSession && tunnelReady &&
            (isTrueHd(inputFormat) || (iecCarries(inputFormat) && trackFactory.iec61937Ready()))
        if (tryCustomHbr) {
            val opened = openIec(inputFormat)
            if (opened) {
                iecChosenForFormat = true
                mode = if (isTrueHd(inputFormat)) Mode.TRUEHD else Mode.DTS_HD
                dtsChannelCount = inputFormat.channelCount.takeIf { it > 0 } ?: 8
                dtsDuration.clockSampleRate = clockSampleRateFor(iecOutputSampleRate)
                android.util.Log.i(
                    "IecPassthrough",
                    "HBR active payload=${iecTrack?.payload} mime=${inputFormat.sampleMimeType} " +
                        "path=${iecPathName(iecTrack?.payload)} rate=$iecOutputSampleRate"
                )
                onDiagnosticEvent?.invoke(
                    "iec_hbr_active payload=${iecTrack?.payload} mime=${inputFormat.sampleMimeType}"
                )
                refreshPassthroughLive()
                return
            }
        }
        if (hbrAllowed && tunnelReady && tryDtsCoreIec(inputFormat)) {
            refreshPassthroughLive()
            return
        }
        if (hbrAllowed && tunnelReady && tryDolbyIec(inputFormat)) {
            refreshPassthroughLive()
            return
        }
        mode = Mode.FORWARD
        if (isHbrPassthrough(inputFormat)) {
            android.util.Log.i(
                "IecPassthrough",
                "HBR RAW mime=${inputFormat.sampleMimeType} (compressed, not PCM)"
            )
            onDiagnosticEvent?.invoke(
                "iec_hbr_raw_fallback mime=${inputFormat.sampleMimeType} " +
                    "iecFailedThisSession=$iecFailedThisSession tunnelReady=$tunnelReady"
            )
        }
        super.configure(passthroughLayout(inputFormat), specifiedBufferSize, outputChannels)
        refreshPassthroughLive()
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        maybeFinishPreroll()
        if (mode == Mode.FORWARD) {
            return forwardBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        holdPlayForSwitch()
        maybeReportHealth()
        if (headRunsOffRate()) {
            reopenOffRate()
            if (mode == Mode.FORWARD) return forwardBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        notePts(presentationTimeUs)
        if (!drainPending()) return false
        if (mode == Mode.FORWARD) {
            return forwardBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        val accepted = queueForIec(buffer, presentationTimeUs, encodedAccessUnitCount)
        maybeStartPreroll()
        drainPending()
        if (mode == Mode.FORWARD) return true
        return accepted
    }

    private fun notePts(presentationTimeUs: Long) {
        if (firstBufferPtsUs == C.TIME_UNSET && presentationTimeUs != C.TIME_UNSET) {
            firstBufferPtsUs = presentationTimeUs
        }
        if ((mode == Mode.DTS_HD || mode == Mode.DOLBY) && startPtsUs == C.TIME_UNSET && presentationTimeUs != C.TIME_UNSET) {
            startPtsUs = presentationTimeUs
        }
    }

    private fun queueForIec(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        rememberSource(buffer, presentationTimeUs, encodedAccessUnitCount)
        return when (mode) {
            Mode.TRUEHD -> handleTrueHd(buffer, presentationTimeUs)
            Mode.DTS_HD -> handleDtsHd(buffer, presentationTimeUs)
            Mode.DOLBY -> handleDolby(buffer)
            Mode.FORWARD -> forwardBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        maybeFinishPreroll()
        if (!isIecActive) {
            val positionUs = super.getCurrentPositionUs(sourceEnded)
            if (fallbackStart.isArmed) checkFallbackStarted(positionUs, sourceEnded)
            return positionUs
        }
        val track = iecTrack ?: return AudioSink.CURRENT_POSITION_NOT_SET
        val head: Long
        val written: Long
        val sample: IecAudioTimestampSample?
        synchronized(writeLock) {
            val realEnd = realEndFrames
            val rawHead = track.playbackHeadFrames()
            if (playing) reportedHeadFrames = rawHead
            val played = minOf(rawHead, realEnd)
            head = fillerLedger.contentFrames(played) - headAnchorFrames
            if (head > 0L) iecHeadAdvanced = true
            written = (fillerLedger.contentFrames(realEnd) - headAnchorFrames).coerceAtLeast(0L)
            sample = track.timestamp()?.let { stamp ->
                val adjusted =
                    fillerLedger.contentFrames(minOf(stamp.framePosition, realEnd)) - headAnchorFrames
                if (adjusted < 0L) null else stamp.copy(framePosition = adjusted)
            }
        }
        val latencyUs = track.outputLatencyUs()
        if (startPtsUs != C.TIME_UNSET) {
            val headUs = IecAudioTimestampClock.framesToUs(head.coerceAtLeast(0L), track.sampleRate)
            clockHeadMs = ((startPtsUs + headUs) / 1_000L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
            clockLatencyMs = (latencyUs / 1_000L).coerceIn(0L, 60_000L).toInt()
        }
        val clockPositionUs = timestampClock.positionUs(
            sampleRate = track.sampleRate,
            headFrames = head.coerceAtLeast(0L),
            writtenFrames = written,
            startPtsUs = startPtsUs,
            latencyUs = latencyUs,
            playHeld = track.isPlayHeld(),
            timestamp = sample,
            playing = playing,
            guardJumps = steadyGuard,
            steadyFromStart = steadyFromStart
        )
        noteClockSource()
        return clockPositionUs
    }

    // One line each time the picture's clock changes where it reads from, and the first one after each play.
    private fun noteClockSource() {
        val source = timestampClock.lastSource
        if (source == loggedClockSource) return
        loggedClockSource = source
        if (source == IecAudioTimestampClock.SOURCE_NONE || !playing) return
        val line = "iec_clock source=${IecAudioTimestampClock.sourceName(source)}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    override fun play() {
        if (isIecActive && prerollHolds()) {
            playRequested = true
            return
        }
        playRequested = false
        switchHold = false
        prerollStartedNanos = NEVER
        loggedClockSource = IecAudioTimestampClock.SOURCE_NONE
        playing = true
        if (isIecActive) {
            val track = iecTrack ?: return
            synchronized(writeLock) {
                heldSinceNanos = NOT_HELD
                if (heldTooLong) awaitHeadMove()
                heldTooLong = false
                startTrack(track)
                if (requeueAfterPartial) finishDeferredRequeue()
            }
            notePlainStart(track)
            if (isKeepAliveActive) {
                try {
                    drainPending()
                } catch (_: AudioSink.WriteException) {
                } catch (_: AudioSink.InitializationException) {
                }
            }
        } else {
            super.play()
        }
    }

    override fun pause() {
        playRequested = false
        switchHold = false
        playing = false
        writeStallStartedNanos = WRITE_STALL_NOT_STARTED
        deadOutputSinceNanos = NEVER
        timestampClock.reset()
        headRate.reset()
        if (isIecActive) {
            if (isKeepAliveActive) {
                val partial = synchronized(writeLock) {
                    requeueAfterPartial = true
                    finishDeferredRequeue()
                    contentSinceHold = false
                    heldSinceNanos = nanoTime()
                    underrunsAtHold = NOT_COUNTED
                    forgetPlayingUnderruns()
                    pendingOffset
                }
                onDiagnosticEvent?.invoke("iec_keepalive_hold reason=pause partial=$partial ${keepAliveState()}")
            } else {
                iecTrack?.pause()
            }
        } else {
            super.pause()
        }
    }

    override fun flush() {
        seekPositionUs = C.TIME_UNSET
        clearReplays()
        fallbackStart.onFlush()
        if (isIecActive) {
            if (isKeepAliveActive) {
                synchronized(writeLock) {
                    finishPartialFrame()
                    resetIecState(keepTrack = true, keepCounters = true)
                    contentSinceHold = false
                    // Content written before the seek still plays out; the new timeline starts after it.
                    headAnchorFrames = fillerLedger.contentFrames(realEndFrames)
                    if (!playing) heldSinceNanos = nanoTime()
                }
                onDiagnosticEvent?.invoke("iec_keepalive_hold reason=flush ${keepAliveState()}")
            } else {
                resetIecState(keepTrack = true)
                iecTrack?.let {
                    it.flush()
                    flushedHead.onFlush()
                    notePlainStart(it)
                }
            }
        } else {
            super.flush()
        }
    }

    override fun handleDiscontinuity() {
        if (isKeepAliveActive) {
            // The track is not flushed, so what was written still plays out; the new timeline starts after it.
            synchronized(writeLock) {
                finishPartialFrame()
                resetIecState(keepTrack = true, keepCounters = true)
                headAnchorFrames = fillerLedger.contentFrames(realEndFrames)
            }
        } else if (isIecActive) {
            synchronized(writeLock) {
                val played = minOf(iecTrack?.playbackHeadFrames() ?: 0L, realEndFrames)
                headAnchorFrames = fillerLedger.contentFrames(played)
            }
            synchronized(writeLock) {
                clearUncommitted()
                matPacker.reset()
                dolbyBursts?.reset()
                while (pendingFrames.isNotEmpty()) recycleFrame(pendingFrames.removeFirst())
                clearWrittenHistory()
                pendingOffset = 0
                clearResumeBlank()
            }
            leftover = ByteArray(0)
            startPtsUs = C.TIME_UNSET
            firstBufferPtsUs = C.TIME_UNSET
            discardedAuSinceReset = 0
            dtsDuration.clearPts()
            writeStallStartedNanos = WRITE_STALL_NOT_STARTED
            timestampClock.reset()
        } else {
            super.handleDiscontinuity()
        }
    }

    /**
     * The next buffer's time does not follow on from the last one: sound is missing from the stream. Writes the sound
     * before the jump, then starts a new timeline behind it. The track runs on, so the receiver keeps its lock.
     * False while that sound still waits for room.
     */
    fun startAfterJump(): Boolean {
        if (!isIecActive) return true
        maybeFinishPreroll()
        if (mode == Mode.DOLBY) queueDolbyGroup()
        if (!drainPending()) return false
        if (!isIecActive) return true
        handleDiscontinuity()
        synchronized(writeLock) { headAnchorFrames = fillerLedger.contentFrames(realEndFrames) }
        return true
    }

    override fun reset() {
        try {
            playRequested = false
            switchHold = false
            clearReplays()
            fallbackStart.disarm()
            seekPositionUs = C.TIME_UNSET
            releaseIec(closeTrackInBackground = true)
            mode = Mode.FORWARD
            tunnelingRequested = false
            trackFactory.setReadyListener(null)
            super.reset()
        } finally {
            LiveDirectAudioPlayback.clearDecodedOutput(this)
        }
        LiveDirectAudioPlayback.setPassthroughLive(false)
    }

    override fun release() {
        try {
            playRequested = false
            switchHold = false
            clearReplays()
            fallbackStart.disarm()
            seekPositionUs = C.TIME_UNSET
            releaseIec(closeTrackInBackground = true)
            mode = Mode.FORWARD
            trackFactory.setReadyListener(null)
            super.release()
        } finally {
            LiveDirectAudioPlayback.clearDecodedOutput(this)
        }
        LiveDirectAudioPlayback.setPassthroughLive(false)
    }

    override fun playToEndOfStream() {
        try {
            if (!isIecActive) {
                forwardEndOfStream()
                return
            }
            leftover = ByteArray(0)
            if (mode == Mode.DOLBY) queueDolbyGroup()
            drainPending()
            if (isIecActive) {
                handledEndOfStream = true
            } else {
                forwardEndOfStream()
            }
        } catch (e: AudioSink.InitializationException) {
            throw AudioSink.WriteException(e.audioTrackState, e.format, e.isRecoverable).apply { initCause(e) }
        }
    }

    // isEnded() must not throw, so a failed hand-over at the end is only logged here.
    override fun isEnded(): Boolean {
        if (!isIecActive) return forwardIsEnded()
        if (handledEndOfStream) {
            try {
                drainPending(stallIsFatal = false)
            } catch (e: AudioSink.WriteException) {
                onDiagnosticEvent?.invoke("iec_end_of_stream_write_failed code=${e.errorCode}")
                return false
            } catch (e: AudioSink.InitializationException) {
                onDiagnosticEvent?.invoke("iec_end_of_stream_init_failed state=${e.audioTrackState}")
                return false
            }
        }
        if (!isIecActive) return forwardIsEnded()
        if (handledEndOfStream) finishShortStream()
        return handledEndOfStream && (!hasPendingData() || endStandsStill())
    }

    /** Everything is written and the output has stopped short of it: the last bit will not play any more. */
    private fun endStandsStill(): Boolean {
        val track = iecTrack ?: return false
        if (!playing || pendingFrames.isNotEmpty() || leftover.isNotEmpty() || track.isPlayHeld()) {
            endHeadFrames = HEAD_NOT_MOVED
            return false
        }
        val head = track.playbackHeadFrames()
        val now = nanoTime()
        if (head != endHeadFrames) {
            endHeadFrames = head
            endHeadMovedNanos = now
            return false
        }
        if (head <= 0L || now - endHeadMovedNanos < END_STILL_NANOS) return false
        if (!endStillLogged) {
            endStillLogged = true
            val line = "iec_end_still leftMs=${(realEndFrames - head) * 1000L / track.sampleRate} ${keepAliveState()}"
            android.util.Log.i("IecPassthrough", line)
            onDiagnosticEvent?.invoke(line)
        }
        return true
    }

    override fun hasPendingData(): Boolean {
        if (!isIecActive) return replays.isNotEmpty() || super.hasPendingData()
        val track = iecTrack ?: return false
        if (pendingFrames.isNotEmpty() || leftover.isNotEmpty()) return true
        if (shortEndStartedNanos != NEVER) return nanoTime() - shortEndStartedNanos < shortEndNanos
        return synchronized(writeLock) { realEndFrames > track.playbackHeadFrames() }
    }

    // A track holding less than its buffer never starts by itself, so the end of the stream would never play out.
    private fun finishShortStream() {
        if (shortEndStartedNanos != NEVER || isKeepAliveActive || !playing) return
        val track = iecTrack ?: return
        if (pendingFrames.isNotEmpty() || track.isPlayHeld()) return
        val written = synchronized(writeLock) { writtenBytes }
        if (written <= 0L || written >= iecBufferSizeBytes || track.playbackHeadFrames() != 0L) return
        track.finishStream()
        shortEndStartedNanos = nanoTime()
        shortEndNanos = written / track.frameSizeBytes * 1_000_000_000L / track.sampleRate + SHORT_END_MARGIN_NANOS
        val line = "iec_short_end written=$written buffer=$iecBufferSizeBytes waitMs=${shortEndNanos / 1_000_000L}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    override fun setAudioSessionId(audioSessionId: Int) {
        this.audioSessionId = audioSessionId
        if (!isIecActive) super.setAudioSessionId(audioSessionId)
    }

    override fun enableTunnelingV21() {
        tunnelingRequested = true
        super.enableTunnelingV21()
    }

    override fun disableTunneling() {
        tunnelingRequested = false
        super.disableTunneling()
    }

    override fun setVolume(volume: Float) {
        this.volume = volume
        if (isIecActive) {
            if (!plainWriter) iecTrack?.setVolume(volume)
        } else {
            super.setVolume(volume)
        }
    }

    override fun getAudioTrackBufferSizeUs(): Long {
        if (!isIecActive) return super.getAudioTrackBufferSizeUs()
        val track = iecTrack ?: return C.TIME_UNSET
        val bytes = iecBufferSizeBytes
        if (bytes <= 0 || track.frameSizeBytes <= 0) return C.TIME_UNSET
        return bytes.toLong() / track.frameSizeBytes * C.MICROS_PER_SECOND / track.sampleRate
    }

    /**
     * The stream is one Arc's IEC output carries and the IEC track is about to open: the probe is still running, or it
     * has passed and the sink has not switched over yet. A PCM track opened meanwhile is a stand-in.
     */
    fun iecOpenPending(): Boolean {
        val format = configuredFormat ?: return false
        return hbrIecEnabled && iecCarries(format) && !isIecActive && !iecFailedThisSession &&
            (trackFactory.iec61937Ready() || trackFactory.iecProbeRunning())
    }

    private fun refreshPassthroughLive() {
        val format = configuredFormat
        val hbrWaitingOnIec = format != null &&
            iecCarries(format) &&
            hbrIecAllowed() &&
            !isIecActive &&
            !iecFailedThisSession &&
            !trackFactory.iec61937Ready()
        val live = isIecActive || (
            mode == Mode.FORWARD &&
                format != null &&
                LiveDirectAudioPlayback.isDirectPassthroughFormat(format) &&
                !hbrWaitingOnIec
        )
        LiveDirectAudioPlayback.setPassthroughLive(live)
    }

    private fun hbrIecAllowed(fresh: Boolean = false): Boolean {
        if (!hbrIecEnabled) return false
        val readRoute = outputRouteKey ?: return true
        val now = nanoTime()
        if (fresh || routeCheckedAtNanos == NEVER || now - routeCheckedAtNanos >= ROUTE_RECHECK_NANOS) {
            val routeKey = runCatching { readRoute() }.getOrNull()
            lastRouteKey = routeKey
            val allowed = IecOutputRoutePolicy.allowsCustomIec(routeKey, trackFactory.iec61937Ready())
            if (!allowed && routeAllowsIec) {
                android.util.Log.i("IecPassthrough", "HBR skipped on route=$routeKey")
            }
            routeAllowsIec = allowed
            routeCheckedAtNanos = now
        }
        return routeAllowsIec
    }

    // Manual mode on a playback box whose HDMI output reads as a speaker and lists nothing (SilentHdmiBox): the probe
    // runs, the track is used only after a pass.
    private fun probeAllowed(hbrAllowed: Boolean): Boolean = !decodedOnly && (
        hbrAllowed ||
            (hbrIecEnabled && IecOutputRoutePolicy.probesOnRoute(lastRouteKey, probeOnSpeakerRoute))
        )

    private fun attachReadyListener() {
        trackFactory.setReadyListener { deliverIecReady() }
    }

    private fun deliverIecReadyIfProbeAlreadySucceeded() {
        if (hbrIecEnabled && trackFactory.iec61937Ready()) deliverIecReady()
    }

    private fun deliverIecReady() {
        if (!hbrAnsweredBeforeProbe) return
        if (!iecReadyDelivered.compareAndSet(false, true)) return
        onIecBecameReady?.invoke()
    }

    private fun iecCarries(format: Format): Boolean =
        carriesOnIec(format.sampleMimeType, dtsHdIecEnabled) &&
            !(format.sampleMimeType == MimeTypes.AUDIO_DTS_HD && dtsHdGoesAsCore())

    /**
     * A DTS-HD stream the own track would send as its DTS core here, so a passthrough setting that refuses DTS-HD but
     * takes DTS can still let it through instead of decoding it.
     */
    fun takesDtsHdAsCore(format: Format): Boolean =
        format.sampleMimeType == MimeTypes.AUDIO_DTS_HD && dtsHdIecEnabled && dtsHdGoesAsCore() &&
            !coreIecFailed && !iecFailedThisSession && hbrIecAllowed() && trackFactory.iec61937Ready() &&
            (format.sampleRate == 48_000 || format.sampleRate == 44_100) &&
            super.getFormatSupport(format) == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY

    private fun dtsHdGoesAsCore(): Boolean {
        val now = nanoTime()
        if (dtsHdAsCoreCheckedAtNanos == NEVER || now - dtsHdAsCoreCheckedAtNanos >= ROUTE_RECHECK_NANOS) {
            dtsHdAsCoreNow = runCatching { dtsHdAsCore() }.getOrDefault(false)
            dtsHdAsCoreCheckedAtNanos = now
        }
        return dtsHdAsCoreNow
    }

    private fun iecAvailable(format: Format): Boolean {
        if (!hbrIecAllowed()) return false
        return if (isTrueHd(format)) {
            val channels = hbrIecChannelCount(format)
            val preferred = iecSampleRateFor(format)
            if (isFortyFourOneTrueHd(format)) {
                trackFactory.canOpen(preferred, channels)
            } else {
                trackFactory.canOpen(preferred, channels) ||
                    (preferred != IEC_SAMPLE_RATE && trackFactory.canOpen(IEC_SAMPLE_RATE, channels))
            }
        } else {
            trackFactory.iec61937Ready()
        }
    }

    private fun openIec(format: Format): Boolean {
        outputStall.useRoute(runCatching { outputRouteKey?.invoke() }.getOrNull())
        val preferredRate = iecSampleRateFor(format)
        if (openIecAt(format, preferredRate)) return true
        if (isFortyFourOneTrueHd(format)) return false
        return preferredRate != IEC_SAMPLE_RATE && openIecAt(format, IEC_SAMPLE_RATE)
    }

    private fun isFortyFourOneTrueHd(format: Format): Boolean {
        return isTrueHd(format) && format.sampleRate == 44_100
    }

    private fun iecSampleRateFor(format: Format): Int {
        if (format.sampleRate != 44_100) return IEC_SAMPLE_RATE
        return if (isTrueHd(format) || trackFactory.iec61937ReadyAt(IEC_SAMPLE_RATE_44K1)) {
            IEC_SAMPLE_RATE_44K1
        } else {
            IEC_SAMPLE_RATE
        }
    }

    private fun clockSampleRateFor(iecRate: Int): Int =
        if (iecRate == IEC_SAMPLE_RATE_44K1) 44_100 else 48_000

    private fun openIecAt(format: Format, sampleRate: Int): Boolean {
        val channelCount = hbrIecChannelCount(format)
        val frameBytes = if (format.sampleMimeType == MimeTypes.AUDIO_TRUEHD) {
            TrueHdMatPacker.MAT_BUFFER_SIZE
        } else {
            Iec61937Packer.dtsHdIecPeriod(channelCount, 512) shl 2
        }
        val trueHd = format.sampleMimeType == MimeTypes.AUDIO_TRUEHD
        val bufferBytes = frameBytes * if (trueHd) 2 else 4
        val bytesPerMs = sampleRate / 1000 * channelCount * 2
        val standardBytes = maxOf(bufferBytes, IEC_BUFFER_TARGET_MS * bytesPerMs)
        val deepBytes = if (trueHd && trueHdBufferTargetMs > IEC_BUFFER_TARGET_MS) {
            maxOf(bufferBytes, trueHdBufferTargetMs * bytesPerMs)
        } else {
            0
        }
        fun open(bytes: Int) = trackFactory.openHbr(
            sampleRate = sampleRate,
            channelCount = channelCount,
            bufferSizeBytes = bytes,
            sessionId = if (plainWriter) 0 else audioSessionId,
            trueHd = trueHd
        )
        var deep = false
        var track: IecAudioTrack? = null
        if (deepBytes > 0) {
            // No smaller steps here: a refused deep queue goes to the standard track, which steps down itself.
            val candidate = trackFactory.openHbrFullSize(
                sampleRate = sampleRate,
                channelCount = channelCount,
                bufferSizeBytes = deepBytes,
                sessionId = if (plainWriter) 0 else audioSessionId,
                trueHd = trueHd
            ) ?: return false
            if (candidate.bufferSizeBytes >= deepBytes) {
                deep = true
                track = candidate
            } else {
                val got = candidate.bufferSizeBytes
                candidate.release()
                track = open(standardBytes) ?: return false
                val line = "iec_deep_queue_refused asked=$deepBytes got=$got now=${track.bufferSizeBytes} keepAlive=on"
                android.util.Log.w("IecPassthrough", line)
                onDiagnosticEvent?.invoke(line)
            }
        }
        if (track == null) track = open(standardBytes) ?: return false
        keepAliveForTrack = iecKeepAliveFor(keepAliveEnabled, deep, plainWriter)
        if (deep) {
            val line = "iec_deep_queue buffer=${track.bufferSizeBytes} ms=$trueHdBufferTargetMs keepAlive=off"
            android.util.Log.i("IecPassthrough", line)
            onDiagnosticEvent?.invoke(line)
        }
        track.setVolume(if (plainWriter) 1f else volume)
        iecTrack = track
        notePlainStart(track)
        LiveDirectAudioPlayback.noteOwnTrackOpened()
        iecBufferSizeBytes = track.bufferSizeBytes
        iecOutputSampleRate = sampleRate
        return true
    }

    private fun hbrIecChannelCount(format: Format): Int {
        if (format.sampleMimeType == MimeTypes.AUDIO_TRUEHD) return 8
        dtsCarrierOverride?.let { return it }
        val count = format.channelCount
        return if (count > 0) Iec61937Packer.dtsHdChannelMask(count) else 8
    }

    private fun handleTrueHd(buffer: ByteBuffer, presentationTimeUs: Long): Boolean {
        val carried = leftover.size
        if (carried == 0 && buffer.hasArray()) {
            val array = buffer.array()
            val start = buffer.arrayOffset() + buffer.position()
            consumeTrueHd(array, start, start + buffer.remaining(), 0, presentationTimeUs)
        } else {
            val end = appendTrueHd(leftover, buffer)
            consumeTrueHd(trueHdScratch, 0, end, carried, presentationTimeUs)
        }
        buffer.position(buffer.limit())
        return true
    }

    private fun consumeTrueHd(
        data: ByteArray,
        start: Int,
        end: Int,
        carried: Int,
        presentationTimeUs: Long
    ) {
        var offset = start
        var discardedInBuffer = 0
        while (offset + 10 <= end) {
            val auSize = TrueHdMatPacker.trueHdAccessUnitSize(data, offset)
            if (auSize < 10) {
                onDiagnosticEvent?.invoke(
                    "iec_truehd_resync auSize=$auSize dropped=${end - offset}"
                )
                offset = end
                break
            }
            if (offset + auSize > end) break
            val auStart = offset - start
            val wasSynced = matPacker.isSynced
            val syncsBefore = matPacker.majorSyncs
            val frameReady = matPacker.packAccessUnit(data, offset, auSize)
            if (trueHdFiller != null && matPacker.majorSyncs != syncsBefore) followTrueHdStream()
            offset += auSize
            if (startPtsUs == C.TIME_UNSET && presentationTimeUs != C.TIME_UNSET) {
                if (matPacker.isSynced) {
                    anchorTrueHd(presentationTimeUs, auStart >= carried, discardedInBuffer)
                } else if (!wasSynced) {
                    discardedAuSinceReset++
                    if (auStart >= carried) discardedInBuffer++
                }
            }
            if (frameReady) {
                while (matPacker.hasFrame()) {
                    val mat = matPacker.pollFrame()!!
                    queueFrame(if (iecTrack?.payload == HbrPayload.MAT) mat else Iec61937Packer.packTrueHdInPlace(mat))
                }
            }
        }
        val tail = end - offset
        leftover = if (tail <= 0) {
            ByteArray(0)
        } else {
            data.copyOfRange(offset, end)
        }
    }

    private fun appendTrueHd(prefix: ByteArray, buffer: ByteBuffer): Int {
        val need = prefix.size + buffer.remaining()
        if (trueHdScratch.size < need) trueHdScratch = ByteArray(need)
        System.arraycopy(prefix, 0, trueHdScratch, 0, prefix.size)
        val pos = buffer.position()
        buffer.get(trueHdScratch, prefix.size, buffer.remaining())
        buffer.position(pos)
        return need
    }

    private fun anchorTrueHd(bufferPtsUs: Long, startedInBuffer: Boolean, discardedInBuffer: Int) {
        val offsetUs = if (startedInBuffer) {
            discardedInBuffer * 40L * C.MICROS_PER_SECOND / matPacker.baseSampleRate()
        } else {
            0L
        }
        val contentStartUs = bufferPtsUs + offsetUs
        val leadInFrames = queueTrueHdLeadIn(contentStartUs)
        startPtsUs = contentStartUs - leadInFrames * trueHdFrameUs()
        seekPositionUs = C.TIME_UNSET
        val deltaUs = if (firstBufferPtsUs != C.TIME_UNSET) contentStartUs - firstBufferPtsUs else 0L
        val line = "iec_anchor mode=TRUEHD bufferPts=$bufferPtsUs discardedAu=$discardedAuSinceReset " +
            "inBuffer=$discardedInBuffer anchorPts=$contentStartUs deltaUs=$deltaUs " +
            "leftoverFallback=${!startedInBuffer} leadInFrames=$leadInFrames clockStartPts=$startPtsUs"
        onDiagnosticEvent?.invoke(line)
        android.util.Log.i("IecPassthrough", line)
    }

    /**
     * The position the player starts or restarts from: a first start, a resume from a saved position or a seek.
     * TrueHD can only start at a major sync, which usually lies a little past it, so [anchorTrueHd] puts padding
     * ahead of the content and the clock starts here. Media3 reports it before the track is configured.
     */
    fun onPositionReset(positionUs: Long) {
        seekPositionUs = positionUs
    }

    private fun trueHdFrameUs(): Long {
        val track = iecTrack ?: return 0L
        if (track.frameSizeBytes <= 0 || track.sampleRate <= 0) return 0L
        return TrueHdMatPacker.MAT_BUFFER_SIZE.toLong() / track.frameSizeBytes * C.MICROS_PER_SECOND / track.sampleRate
    }

    private fun trueHdPaddingFrame(track: IecAudioTrack): ByteArray {
        val frame = TrueHdMatPacker.paddingOnlyFrame()
        return if (track.payload == HbrPayload.MAT) frame else Iec61937Packer.packTrueHdInPlace(frame)
    }

    /**
     * Written as content, so the filler ledger counts the lead-in as playing time. After a seek the keep-alive keeps
     * the track running; on the first start the track has not played yet and the lead-in simply goes in first.
     */
    private fun queueTrueHdLeadIn(contentStartUs: Long): Int {
        val track = iecTrack ?: return 0
        if (!keepAliveForTrack || seekPositionUs == C.TIME_UNSET) return 0
        if (trackStarted && !isKeepAliveActive) return 0
        val leadUs = contentStartUs - seekPositionUs
        val frameUs = trueHdFrameUs()
        if (leadUs <= 0L || leadUs > MAX_TRUEHD_LEAD_IN_US || frameUs <= 0L) return 0
        val frames = ((leadUs + frameUs / 2) / frameUs).toInt()
        synchronized(writeLock) {
            val filler = trueHdFiller ?: if (trackStarted) null else trueHdFillerFor(track)
            val lead = filler?.leadInFrames(frames)
            repeat(frames) { index ->
                val frame = lead?.get(index)
                    ?: fillerFrame.takeIf { held -> held.isNotEmpty() }?.copyOf()
                    ?: trueHdPaddingFrame(track)
                pendingFrames.add(frame)
                sourcesOnFrame.add(0)
            }
        }
        return frames
    }

    private fun tryDtsCoreIec(format: Format): Boolean {
        if (coreIecFailed || iecFailedThisSession) return false
        val coreOfHd = format.sampleMimeType == MimeTypes.AUDIO_DTS_HD && dtsHdIecEnabled && dtsHdGoesAsCore()
        if (!(coreOfHd || carriesDtsCoreOnIec(format.sampleMimeType, dtsHdIecEnabled)) ||
            !trackFactory.iec61937Ready()
        ) {
            return false
        }
        if (format.sampleRate != 48_000 && format.sampleRate != 44_100) return false
        // Only a route change: the own track is used where Android's own DTS output would be.
        if (super.getFormatSupport(format) != AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY) return false
        if (!openDtsCoreTrack(format)) return false
        mode = Mode.DTS_HD
        dtsCore = true
        dtsChannelCount = 2
        android.util.Log.i(
            "IecPassthrough",
            "DTS active payload=${iecTrack?.payload} path=${iecPathName(iecTrack?.payload)} rate=$iecOutputSampleRate " +
                "coreOfHd=$coreOfHd"
        )
        onDiagnosticEvent?.invoke("iec_dts_active rate=$iecOutputSampleRate coreOfHd=$coreOfHd")
        return true
    }

    private fun openDtsCoreTrack(format: Format): Boolean {
        val sampleRate = format.sampleRate
        val track = trackFactory.openHbr(
            sampleRate = sampleRate,
            channelCount = 2,
            bufferSizeBytes = maxOf(
                Iec61937Packer.dtsCoreBurstBytes(DTS_CORE_MAX_SAMPLES) * 4,
                IEC_BUFFER_TARGET_MS * sampleRate / 1000 * 4
            ),
            sessionId = audioSessionId,
            trueHd = false
        ) ?: return false
        track.setVolume(volume)
        iecTrack = track
        LiveDirectAudioPlayback.noteOwnTrackOpened()
        iecBufferSizeBytes = track.bufferSizeBytes
        iecOutputSampleRate = sampleRate
        return true
    }

    private fun handleDtsCore(buffer: ByteBuffer): Boolean {
        if (!buffer.hasRemaining()) return true
        val position = buffer.position()
        val head = ByteArray(buffer.remaining().coerceAtMost(16))
        buffer.get(head)
        buffer.position(position)
        val littleEndian = dtsCoreLittleEndian(head)
        val sampleCount = try {
            DtsUtil.parseDtsAudioSampleCount(head)
        } catch (_: Exception) {
            0
        }
        val burstBytes = Iec61937Packer.dtsCoreBurstBytes(sampleCount)
        if (littleEndian == null || burstBytes == 0) {
            return fallbackToWrappedSink("dts_core_unsupported samples=$sampleCount")
        }
        val burst = acquireDtsBurst(burstBytes)
        val size = buffer.remaining()
        if (!Iec61937Packer.packDtsCoreInto(buffer, sampleCount, littleEndian, burst)) {
            if (!packCoreOfHdFrame(buffer, head, sampleCount, littleEndian, burst)) {
                recycleFrame(burst)
                return fallbackToWrappedSink("dts_core_too_big size=$size burst=$burstBytes")
            }
            dtsCoreOnlyBursts++
            noteDtsOverflow("iec_dts_core_of_hd_frame", dtsCoreOnlyBursts, size, sampleCount)
        }
        queueFrame(burst)
        noteDtsFillerLayout(head)
        return true
    }

    /** A DTS-HD frame on the core route (the stream was labelled plain DTS): the core goes out, the extension is left. */
    private fun packCoreOfHdFrame(
        buffer: ByteBuffer,
        head: ByteArray,
        sampleCount: Int,
        littleEndian: Boolean,
        burst: ByteArray
    ): Boolean {
        val coreSize = try {
            DtsUtil.getDtsFrameSize(head)
        } catch (_: Exception) {
            C.LENGTH_UNSET
        }
        if (coreSize < DTS_CORE_MIN_FRAME_BYTES || !dtsExtensionFollows(buffer, coreSize, littleEndian)) return false
        val core = buffer.duplicate()
        core.limit(core.position() + coreSize)
        if (!Iec61937Packer.packDtsCoreInto(core, sampleCount, littleEndian, burst)) return false
        buffer.position(buffer.limit())
        return true
    }

    /** Up to three zero bytes can stand between the core and the extension, which starts on a 32-bit boundary. */
    private fun dtsExtensionFollows(buffer: ByteBuffer, coreSize: Int, littleEndian: Boolean): Boolean {
        val sync = if (littleEndian) DTS_EXTENSION_SYNC_LE else DTS_EXTENSION_SYNC_BE
        val bytes = buffer.duplicate().order(java.nio.ByteOrder.BIG_ENDIAN)
        val start = buffer.position()
        val aligned = (coreSize + 3) and 3.inv()
        if (coreSize + 4 <= buffer.remaining() && bytes.getInt(start + coreSize) == sync) return true
        if (aligned + 4 > buffer.remaining() || bytes.getInt(start + aligned) != sync) return false
        return (coreSize until aligned).all { bytes.get(start + it) == 0.toByte() }
    }

    private fun tryDolbyIec(format: Format): Boolean {
        val goes = dolbyGoesOnOwnIec(
            mimeType = format.sampleMimeType,
            sampleRate = format.sampleRate,
            enabled = dolbyIecEnabled,
            iecReady = trackFactory.iec61937Ready(),
            failed = dolbyIecFailed || iecFailedThisSession ||
                (format.sampleMimeType != MimeTypes.AUDIO_AC3 && trackFactory.eac3TooSlowOnRoute()),
            androidPassesItThrough = { androidPassesThrough(format) }
        )
        if (!goes || !openDolbyTrack(format)) return false
        mode = Mode.DOLBY
        val line = "iec_dolby_active mime=${format.sampleMimeType} rate=$iecOutputSampleRate payload=${iecTrack?.payload}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
        return true
    }

    private fun androidPassesThrough(format: Format): Boolean =
        super.getFormatSupport(format) == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY

    private fun openDolbyTrack(format: Format): Boolean {
        val bursts = DolbyIecBursts(
            eac3 = format.sampleMimeType != MimeTypes.AUDIO_AC3,
            followLayout = dolbyHoldSilence
        )
        val sampleRate = if (bursts.eac3) IEC_SAMPLE_RATE else DolbyIecBursts.SAMPLE_RATE
        val track = trackFactory.openHbr(
            sampleRate = sampleRate,
            channelCount = 2,
            bufferSizeBytes = maxOf(bursts.burstBytes * 4, IEC_BUFFER_TARGET_MS * sampleRate / 1000 * 4),
            sessionId = audioSessionId,
            trueHd = false
        ) ?: return false
        track.setVolume(volume)
        iecTrack = track
        dolbyBursts = bursts
        keepAliveForTrack = keepAliveEnabled
        LiveDirectAudioPlayback.noteOwnTrackOpened()
        iecBufferSizeBytes = track.bufferSizeBytes
        iecOutputSampleRate = sampleRate
        return true
    }

    private fun handleDolby(buffer: ByteBuffer): Boolean {
        val bursts = dolbyBursts ?: return fallbackToWrappedSink("dolby_no_bursts")
        val data: ByteArray
        val start: Int
        val size = buffer.remaining()
        if (buffer.hasArray()) {
            data = buffer.array()
            start = buffer.arrayOffset() + buffer.position()
        } else {
            if (dolbyScratch.size < size) dolbyScratch = ByteArray(size)
            buffer.duplicate().get(dolbyScratch, 0, size)
            data = dolbyScratch
            start = 0
        }
        val failure = bursts.feed(data, start, start + size, ::acquireDtsBurst) { burst, beforeThisBuffer ->
            synchronized(writeLock) { pendingFrames.add(burst) }
            noteFrameQueued(heldBack = if (beforeThisBuffer) 1 else 0)
        }
        if (failure != null) return fallbackToWrappedSink("dolby_$failure")
        buffer.position(buffer.limit())
        return true
    }

    private fun queueDolbyGroup() {
        val burst = dolbyBursts?.takeGroup(::acquireDtsBurst) ?: return
        synchronized(writeLock) { pendingFrames.add(burst) }
        noteFrameQueued()
    }

    /** Pause bursts the length of a content burst: the receiver keeps Dolby Digital, Dolby Digital Plus or Atmos. */
    private fun dolbyPauseFiller(track: IecAudioTrack): ByteArray? {
        val bursts = dolbyBursts ?: return null
        val pause = Iec61937Packer.packPauseFrame(
            size = bursts.burstBytes,
            carrierFrameBytes = track.frameSizeBytes,
            repPeriod = bursts.pauseRepPeriod,
            carrierSampleRate = track.sampleRate,
            encodedSampleRate = DolbyIecBursts.SAMPLE_RATE
        )
        val line = "iec_dolby_filler kind=pause burst=${pause.size}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
        dolbyPause = pause
        return pause
    }

    /**
     * A pause in plain 2.0 or 5.1 holds on encoded silence, and so does the wait before the film's first sound, for
     * outputs that show pause bursts as no signal. Atmos, 7.1 and anything else stay on pause bursts: plain silence
     * would take the receiver out of them. [dolbyHoldAtmosSilence] holds Atmos on plain 5.1 silence all the same.
     */
    private fun nextDolbyFiller(pause: ByteArray): ByteArray =
        if (playing && contentSinceHold) pause else dolbyHoldBurst() ?: pause

    private fun dolbyHoldBurst(): ByteArray? {
        if (!dolbyHoldSilence) return null
        val bursts = dolbyBursts ?: return null
        val atmos = configuredFormat?.sampleMimeType == MimeTypes.AUDIO_E_AC3_JOC
        val layout = when {
            atmos -> DolbyLayout.ATMOS
            contentOnTrack -> bursts.layout
            else -> bursts.layoutSoFar.takeIf { it != DolbyLayout.UNKNOWN } ?: return null
        }
        if (layout != dolbyHoldLayout) {
            dolbyHoldLayout = layout
            val held = if (layout == DolbyLayout.ATMOS && dolbyHoldAtmosSilence) DolbyLayout.SURROUND else layout
            dolbySilence = DolbySilence.burst(bursts.eac3, held)
            val line = "iec_dolby_hold kind=${if (dolbySilence != null) "silence" else "pause"} layout=${layout.label}"
            android.util.Log.i("IecPassthrough", line)
            onDiagnosticEvent?.invoke(line)
        }
        return dolbySilence
    }

    /** Kodi's speaker layout for Android's own DTS outputs; falls back to the format's own when refused. */
    private fun passthroughLayout(format: Format): Format {
        val channels = kodiPassthroughChannels(format) ?: return format
        if (channels == format.channelCount) return format
        val adjusted = format.buildUpon().setChannelCount(channels).build()
        return if (super.getFormatSupport(adjusted) == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY) adjusted else format
    }

    private fun moveDtsCarrierIfNeeded(buffer: ByteBuffer, head: ByteArray): Boolean {
        val format = configuredFormat ?: return false
        if (dtsCarrierLossless || format.sampleMimeType?.startsWith("audio/vnd.dts.uhd") == true) return false
        val maxTwoChannelBytes = Iec61937Packer.dtsHdMaxAccessUnitBytes(
            Iec61937Packer.dtsHdIecPeriod(2, peekDtsCoreSampleCount(head))
        )
        val wanted = Iec61937Packer.dtsHdCarrierChannels(buffer, maxTwoChannelBytes) ?: return false
        if (wanted == 8) {
            dtsCarrierLossless = true
        } else if (dtsCarrierKnown) {
            return false
        }
        dtsCarrierKnown = true
        val current = Iec61937Packer.dtsHdChannelMask(dtsChannelCount)
        if (wanted == current) return false
        moveDtsCarrier(format, from = current, to = wanted)
        return true
    }

    private fun moveDtsCarrier(format: Format, from: Int, to: Int) {
        val queued = takeUncommitted()
        resetIecState(keepTrack = false)
        dtsCarrierOverride = to
        var opened = openIec(format)
        if (!opened) {
            dtsCarrierOverride = from
            opened = openIec(format)
        }
        if (!opened) {
            synchronized(writeLock) { uncommitted.addAll(queued) }
            fallbackToWrappedSink("carrier_move from=$from to=$to")
            return
        }
        dtsChannelCount = dtsCarrierOverride ?: to
        dtsDuration.clockSampleRate = clockSampleRateFor(iecOutputSampleRate)
        android.util.Log.i(
            "IecPassthrough",
            "DTS-HD carrier from=$from to=$to used=$dtsChannelCount rate=$iecOutputSampleRate"
        )
        onDiagnosticEvent?.invoke("iec_dts_carrier from=$from to=$to used=$dtsChannelCount")
        for (au in queued) {
            notePts(au.ptsUs)
            queueForIec(au.buffer(), au.ptsUs, au.count)
        }
        refreshPassthroughLive()
    }

    private fun handleDtsHd(buffer: ByteBuffer, presentationTimeUs: Long): Boolean {
        if (dtsCore) return handleDtsCore(buffer)
        val position = buffer.position()
        val head = ByteArray(buffer.remaining().coerceAtMost(8))
        buffer.get(head)
        buffer.position(position)
        if (moveDtsCarrierIfNeeded(buffer, head)) {
            buffer.position(buffer.limit())
            return true
        }
        val sampleCount = resolveDtsSampleCount(head, buffer, presentationTimeUs)
        if (dtsFillerCore == null) {
            val coreHead = ByteArray(buffer.remaining().coerceAtMost(16))
            buffer.get(coreHead)
            buffer.position(position)
            noteDtsFillerLayout(coreHead)
        }
        val period = Iec61937Packer.dtsHdIecPeriod(dtsChannelCount, sampleCount)
        val size = buffer.remaining()
        val burst = acquireDtsBurst(period shl 2)
        when (Iec61937Packer.packDtsHdCheckedInto(buffer, period, burst)) {
            DtsHdPackResult.PACKED -> Unit
            DtsHdPackResult.PACKED_CORE_ONLY -> {
                dtsCoreOnlyBursts++
                dtsHdOverflowBursts++
                noteDtsOverflow("iec_dts_burst_core_only", dtsCoreOnlyBursts, size, period)
            }
            DtsHdPackResult.DROPPED -> {
                // Silence of the same length in its place, so the sound after it stays in time with the picture.
                discardLastSource()
                fillDroppedDtsBurst(burst, sampleCount)
                dtsDroppedBursts++
                noteDtsOverflow("iec_dts_burst_dropped", dtsDroppedBursts, size, period)
            }
        }
        queueFrame(burst)
        return true
    }

    private fun fillDroppedDtsBurst(burst: ByteArray, sampleCount: Int) {
        val silence = dtsSilenceBurst()
        if (silence != null && silence.size == burst.size) {
            silence.copyInto(burst)
        } else {
            Iec61937Packer.packPauseInto(burst, sampleCount)
        }
    }

    private fun noteDtsOverflow(event: String, count: Long, size: Int, period: Int) {
        if (count != 1L && count % DTS_OVERFLOW_REPORT_EVERY != 0L) return
        val line = "$event size=$size burst=${period shl 2} count=$count channels=$dtsChannelCount"
        android.util.Log.w("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    // The unit just remembered for a replay never reaches a frame.
    private fun discardLastSource() = synchronized(writeLock) {
        if (sourcesSinceFrame <= 0 || uncommitted.isEmpty()) return@synchronized
        sourceCopies.recycle(uncommitted.removeLast().bytes)
        sourcesSinceFrame--
    }

    // The first core header picks the silent frame; a core it cannot match leaves the old pause in place.
    private fun noteDtsFillerLayout(head: ByteArray) {
        if (dtsFillerCore != null) return
        dtsFillerCore = DtsSilence.parseCore(head) ?: return
        val track = iecTrack ?: return
        if (trackStarted) synchronized(writeLock) { armKeepAlive(track) }
    }

    /**
     * DTS-HD (HRA, MA, DTS:X) holds on a pause burst the size of a silent burst: the core silence alone would drop
     * the receiver to plain DTS and back. A DTS core on its own keeps its silence, which is the same stream.
     */
    private fun dtsHoldFiller(track: IecAudioTrack): ByteArray? {
        val silence = dtsSilenceBurst() ?: return null
        val core = dtsFillerCore
        if (!dtsHdHoldPauseEnabled || dtsCore || core == null) return silence
        val pause = Iec61937Packer.packPauseFrame(
            size = silence.size,
            carrierFrameBytes = track.frameSizeBytes,
            repPeriod = Iec61937Packer.DTS_PAUSE_REP_PERIOD,
            carrierSampleRate = track.sampleRate,
            encodedSampleRate = core.sampleRate
        )
        dtsHoldPause = pause
        dtsGapSilence = silence
        val line = "iec_dts_filler kind=pause burst=${pause.size}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
        return pause
    }

    private fun dtsSilenceBurst(): ByteArray? {
        if (!dtsKeepAliveEnabled) return null
        val frame = DtsSilence.frameFor(dtsFillerCore ?: return null) ?: return null
        if (dtsCore) {
            val burst = ByteArray(Iec61937Packer.dtsCoreBurstBytes(DtsSilence.SAMPLE_COUNT))
            val packed = Iec61937Packer.packDtsCoreInto(ByteBuffer.wrap(frame), DtsSilence.SAMPLE_COUNT, false, burst)
            return if (packed) burst else null
        }
        val period = Iec61937Packer.dtsHdIecPeriod(dtsChannelCount, DtsSilence.SAMPLE_COUNT)
        return Iec61937Packer.packDtsHd(frame, period)
    }

    private fun resolveDtsSampleCount(head: ByteArray, buffer: ByteBuffer, ptsUs: Long): Int {
        if (hasDtsCoreSyncWord(head)) {
            val parsed = try {
                DtsUtil.parseDtsAudioSampleCount(head)
            } catch (_: Exception) {
                0
            }
            if (parsed > 0) {
                dtsDuration.observeKnownCount(parsed)
                return parsed
            }
        }
        val fromUhd = sampleCountFromUhdHeader(head, buffer)
        if (fromUhd > 0) {
            dtsDuration.notePts(ptsUs)
            return fromUhd
        }
        return dtsDuration.resolveFromPts(ptsUs)
    }

    // The core's own sample count, without touching the duration estimate; 512 when there is no core to read.
    private fun peekDtsCoreSampleCount(head: ByteArray): Int {
        if (!hasDtsCoreSyncWord(head)) return 512
        val parsed = try {
            DtsUtil.parseDtsAudioSampleCount(head)
        } catch (_: Exception) {
            0
        }
        return if (parsed > 0) parsed else 512
    }

    private fun sampleCountFromUhdHeader(head: ByteArray, buffer: ByteBuffer): Int {
        if (head.size < 4) return 0
        val word = (head[0].toInt() and 0xFF shl 24) or
            (head[1].toInt() and 0xFF shl 16) or
            (head[2].toInt() and 0xFF shl 8) or
            (head[3].toInt() and 0xFF)
        val frameType = DtsUtil.getFrameType(word)
        if (frameType != DtsUtil.FRAME_TYPE_UHD_SYNC &&
            frameType != DtsUtil.FRAME_TYPE_UHD_NON_SYNC
        ) {
            return 0
        }
        val position = buffer.position()
        val accessUnit = ByteArray(buffer.remaining())
        buffer.get(accessUnit)
        buffer.position(position)
        try {
            val header = DtsUtil.parseDtsUhdHeader(accessUnit, uhdAudioChunkId)
            dtsDuration.rememberUhdDurationUs(header.frameDurationUs)
        } catch (_: Exception) {
        }
        val cached = dtsDuration.sampleCountFromUhdCache()
        if (cached > 0) dtsDuration.observeKnownCount(cached)
        return cached
    }

    private fun acquireDtsBurst(size: Int): ByteArray {
        val pooled = synchronized(dtsBurstPool) { dtsBurstPool.poll() }
        return if (pooled != null && pooled.size == size) pooled else ByteArray(size)
    }

    private fun recycleFrame(frame: ByteArray) {
        if (mode == Mode.TRUEHD) {
            matPacker.recycleFrame(frame)
        } else {
            synchronized(dtsBurstPool) { if (dtsBurstPool.size < FRAME_POOL_LIMIT) dtsBurstPool.add(frame) }
        }
    }

    private fun drainPending(stallIsFatal: Boolean = true): Boolean {
        val track = iecTrack ?: return true
        if (playing) synchronized(writeLock) { startTrack(track) }
        val keepAlive = isKeepAliveActive
        // Paused: content waits here while the filler keeps the output alive, otherwise it would play.
        if (keepAlive && !playing) return false
        while (true) {
            val frame = synchronized(writeLock) { pendingFrames.firstOrNull() } ?: break
            while (pendingOffset < frame.size) {
                var capHeld = false
                val written = synchronized(writeLock) {
                    if (keepAlive) {
                        if (!writeFiller(track)) {
                            return@synchronized if (fillerWriteCode == WRITE_ERROR_DEAD_OBJECT) fillerWriteCode else 0
                        }
                        val head = track.playbackHeadFrames()
                        val queued = writtenFrames - head
                        noteOutputStall(track, head, queued)
                        if (mode == Mode.DOLBY) notePlayingUnderruns(track)
                        if (queued >= keepAliveCapFrames(track) && headMoving(head)) {
                            capHeld = true
                            lastCapHeldNanos = nanoTime()
                            return@synchronized 0
                        }
                    }
                    val source = contentSource(track, frame)
                    val count = track.write(source, pendingOffset, source.size - pendingOffset)
                    if (count > 0) {
                        contentSinceFiller = true
                        contentOnTrack = true
                        pendingOffset += count
                        writtenBytes += count
                        if (pendingOffset == frame.size) realEndBytes = writtenBytes
                        if (playing) contentSinceHold = true
                    }
                    count
                }
                if (written == WRITE_ERROR_DEAD_OBJECT) return reopenAfterDeadOutput(stallIsFatal)
                if (written < 0) {
                    return fallbackToWrappedSink("write_error code=$written")
                }
                if (written == 0) {
                    if (playing) {
                        val now = nanoTime()
                        val headNow = track.playbackHeadFrames()
                        if (plainWriter && headNow != plainStartHeadFrames) plainHeadMoved = true
                        if (writeStallStartedNanos == WRITE_STALL_NOT_STARTED ||
                            ((keepAlive || plainWriter) && headNow != stallHeadFrames)
                        ) {
                            writeStallStartedNanos = now
                            stallHeadFrames = headNow
                            stallCounted = false
                        }
                        val stalledFor = now - writeStallStartedNanos
                        if (!capHeld && !stallCounted && stalledFor >= WRITE_STALL_COUNT_NANOS) {
                            stallCounted = true
                            totalWriteStalls++
                        }
                        val budget = when {
                            !plainWriter -> WRITE_STALL_BUDGET_NANOS
                            plainHeadMoved -> PLAIN_WRITE_STALL_BUDGET_NANOS
                            else -> PLAIN_FIRST_MOVE_STALL_BUDGET_NANOS
                        }
                        if (stallIsFatal && stalledFor >= budget) {
                            return fallbackToWrappedSink("write_stall_ms=${stalledFor / 1_000_000L}")
                        }
                    }
                    return false
                }
                writeStallStartedNanos = WRITE_STALL_NOT_STARTED
            }
            synchronized(writeLock) { completeContentFrame(track) }
            // Resumed before the tick could finish the frame a pause left half written: its replay goes in now.
            if (requeueAfterPartial) synchronized(writeLock) { finishDeferredRequeue() }
        }
        return true
    }

    /**
     * Starts the track on filler before the film's first play, once the first sound is queued: the receiver locks on
     * during the buffering. Not on a resume or a seek, where the track already runs.
     */
    private fun maybeStartPreroll() {
        if (prerollMs <= 0 || prerollTried || playing || (playRequested && !switchHold) || !keepAliveForTrack) return
        val track = iecTrack ?: return
        if (trackStarted) return
        prerollTried = true
        synchronized(writeLock) {
            armKeepAlive(track)
            if (fillerFrame.isEmpty()) return
            track.play()
            if (track.isPlayHeld()) return
            trackStarted = true
            awaitHeadMove()
            contentSinceHold = false
            val now = nanoTime()
            heldSinceNanos = now
            prerollStartedNanos = now
        }
        val line = "iec_preroll_start mode=${if (dtsCore) "DTS" else mode} ms=$prerollMs ${keepAliveState()}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    /**
     * A new audio track while the film plays opens a fresh output, and play arrives before its first sound. The play
     * is held back like a first start, so the receiver locks on during the pre-roll instead of cutting the new track.
     */
    private fun holdPlayForSwitch() {
        if (!playing || prerollMs <= 0 || prerollTried || trackStarted || !keepAliveForTrack || iecTrack == null) return
        playing = false
        playRequested = true
        switchHold = true
        val line = "iec_preroll_switch mode=${if (dtsCore) "DTS" else mode}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    /** The first play waits until the pre-roll has run its time; a longer buffering costs nothing extra. */
    private fun prerollHolds(): Boolean {
        val started = prerollStartedNanos
        return started != NEVER && nanoTime() - started < prerollMs * 1_000_000L
    }

    private fun maybeFinishPreroll() {
        if (!playRequested || prerollHolds()) return
        val started = prerollStartedNanos
        val line = "iec_preroll_done heldMs=${if (started == NEVER) 0L else (nanoTime() - started) / 1_000_000L}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
        play()
    }

    private fun notePlainStart(track: IecAudioTrack) {
        plainHeadMoved = false
        plainStartHeadFrames = track.playbackHeadFrames()
    }

    private fun startTrack(track: IecAudioTrack) {
        track.play()
        if (trackStarted || track.isPlayHeld()) return
        trackStarted = true
        awaitHeadMove()
        armKeepAlive(track)
    }

    private fun trueHdFillerFor(track: IecAudioTrack): TrueHdKeepAliveFiller? {
        if (!trueHdSilenceEnabled) return null
        val filler = TrueHdKeepAliveFiller(
            iecBursts = track.payload != HbrPayload.MAT,
            carrierSampleRate = track.sampleRate,
            carrierFrameBytes = track.frameSizeBytes,
            atmosPauseBursts = trueHdAtmosPauseBursts
        )
        // Before the first major sync the layout and Atmos are unknown: empty frames until followTrueHdStream knows.
        filler.match(matPacker.ratebits(), matPacker.numSubstreams(), matPacker.isAtmos())
        trueHdFiller = filler
        logTrueHdFiller(filler)
        return filler
    }

    // Called on the playback thread after each content major sync; takes the lock only when the stream changed.
    private fun followTrueHdStream() {
        val filler = trueHdFiller ?: return
        val ratebits = matPacker.ratebits()
        val substreams = matPacker.numSubstreams()
        val atmos = matPacker.isAtmos()
        if (substreams <= 0 || filler.matches(ratebits, substreams, atmos)) return
        synchronized(writeLock) {
            if (trueHdFiller === filler && filler.match(ratebits, substreams, atmos)) logTrueHdFiller(filler)
        }
    }

    private fun logTrueHdFiller(filler: TrueHdKeepAliveFiller) {
        val line = "iec_truehd_filler ${filler.label}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    private fun armKeepAlive(track: IecAudioTrack) {
        if (!keepAliveForTrack || fillerFrame.isNotEmpty()) return
        fillerFrame = when (mode) {
            Mode.TRUEHD -> {
                // With a TrueHD filler the first write fetches its first frame; the empty frame only marks it armed.
                // A first-start lead-in may have made the filler already.
                if (trueHdFiller == null) trueHdFillerFor(track)
                trueHdPaddingFrame(track)
            }
            Mode.DTS_HD -> dtsHoldFiller(track) ?: return
            Mode.DOLBY -> dolbyPauseFiller(track) ?: return
            Mode.FORWARD -> return
        }
        fillerOffset = 0
        onDiagnosticEvent?.invoke(
            "iec_keepalive_armed mode=${if (dtsCore) "DTS" else mode} payload=${track.payload} " +
                "capMs=${keepAliveCapFrames(track) * 1000L / track.sampleRate} " +
                "lowWaterMs=${keepAliveLowWaterFrames(track) * 1000L / track.sampleRate}"
        )
        if (keepAliveThreadEnabled) startKeepAliveThread()
    }

    private fun startKeepAliveThread() {
        if (keepAliveThread != null) return
        val thread = Thread({
            while (!Thread.currentThread().isInterrupted) {
                try {
                    Thread.sleep(KEEP_ALIVE_TICK_MS)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                try {
                    keepAliveTick()
                } catch (_: Exception) {
                }
            }
        }, "iec-keepalive")
        thread.isDaemon = true
        thread.priority = Thread.NORM_PRIORITY + 2
        keepAliveThread = thread
        thread.start()
    }

    private fun stopKeepAliveThread() {
        keepAliveThread?.interrupt()
        keepAliveThread = null
    }

    /**
     * Tops the track up with a padding-only MAT frame whenever less than [KEEP_ALIVE_LOW_WATER_MS]
     * (less on a small track, see [IecKeepAliveLevels]) of audio is queued: during a pause or a seek,
     * and when the playback thread is late. Runs on the keep-alive thread, or from a test.
     */
    internal fun keepAliveTick() {
        val track = iecTrack ?: return
        synchronized(writeLock) {
            if (track !== iecTrack || !isKeepAliveActive || heldTooLong) return
            if (fillerWriteCode == WRITE_ERROR_DEAD_OBJECT) return
            if (heldSinceNanos != NOT_HELD && nanoTime() - heldSinceNanos >= KEEP_ALIVE_MAX_HOLD_NANOS) {
                // A very long pause: let the output rest as it did before. Resuming re-announces once.
                heldTooLong = true
                track.pause()
                onDiagnosticEvent?.invoke("iec_keepalive_released reason=held_too_long ${keepAliveState()}")
                return
            }
            // A content frame half written by the playback thread must not be split by filler. Paused, the playback
            // thread writes nothing, so the tick finishes it, and the replay a pause left waiting goes in after it.
            if (pendingOffset > 0) {
                if (playing) return
                finishDeferredRequeue()
                if (pendingOffset > 0) return
            }
            // While playing, a low reading with content still waiting is the head jumping, not a gap.
            if (playing && fillerOffset == 0 && pendingFrames.isNotEmpty()) return
            // A tick tops up to the low-water mark, since one DTS burst lasts about one tick.
            var written = 0
            do {
                if (fillerOffset == 0) {
                    val head = track.playbackHeadFrames()
                    val queued = writtenFrames - head
                    noteOutputStall(track, head, queued)
                    if (queued >= keepAliveTopUpFrames(track, queued)) return
                }
                // Filler while playing counts once per tick.
                if (!writeFiller(track, whole = true, countWhilePlaying = written == 0)) return
                written++
            } while (written < FILLER_FRAMES_PER_TICK)
        }
    }

    /** Completes a half-written content frame so that filler, or the next seek's content, starts on a burst boundary. */
    private fun finishPartialFrame() {
        val track = iecTrack ?: return
        if (pendingOffset == 0 || pendingFrames.isEmpty()) return
        val frame = pendingFrames.first()
        val source = contentSource(track, frame)
        while (pendingOffset < frame.size) {
            val count = track.write(source, pendingOffset, source.size - pendingOffset)
            if (count <= 0) return
            pendingOffset += count
            writtenBytes += count
        }
        realEndBytes = writtenBytes
        completeContentFrame(track)
    }

    private fun finishDeferredRequeue() {
        finishPartialFrame()
        if (pendingOffset > 0 || !requeueAfterPartial) return
        requeueAfterPartial = false
        requeueUnplayedContent()
    }

    private fun completeContentFrame(track: IecAudioTrack) {
        val frame = pendingFrames.removeFirst()
        pendingOffset = 0
        blankedFrame = null
        if (isKeepAliveActive) {
            writtenHistory.addLast(WrittenFrame(frame, realEndBytes - frame.size, realEndBytes))
            val headBytes = replayFromFrames(track) * track.frameSizeBytes
            while (writtenHistory.isNotEmpty() &&
                (writtenHistory.first().endByte <= headBytes || writtenHistory.size > WRITTEN_HISTORY_LIMIT)
            ) {
                recycleFrame(writtenHistory.removeFirst().bytes)
            }
        } else {
            recycleFrame(frame)
        }
        if (replayFramesPending > 0) replayFramesPending-- else noteFrameWritten()
    }

    /**
     * With the keep-alive the sound queued at a pause plays out over the still picture, so resume would start
     * ahead of it. That part goes back in front of the queue and is marked as filler for the clock. After a hold on
     * real silence the receiver has played it out in full, so it goes back silent instead of being heard twice.
     */
    private fun requeueUnplayedContent() {
        val track = iecTrack ?: return
        val frameSize = track.frameSizeBytes
        val headBytes = replayFromFrames(track) * frameSize
        val replay = ArrayList<WrittenFrame>()
        while (writtenHistory.isNotEmpty() && writtenHistory.last().endByte > headBytes) {
            replay.add(0, writtenHistory.removeLast())
        }
        if (replay.isEmpty()) return
        blankedFrame = null
        if (mode == Mode.TRUEHD && trueHdResumeBlankEnabled) resumeBlankFrames = MAX_RESUME_BLANK_FRAMES
        val startByte = replay.first().startByte
        fillerLedger.markFiller(startByte / frameSize, realEndBytes / frameSize)
        val silence = if (mode == Mode.DOLBY) dolbyHoldBurst() else null
        val silent = silence != null && replay.all { it.bytes.size == silence.size }
        for (frame in replay.asReversed()) {
            if (silent) System.arraycopy(silence!!, 0, frame.bytes, 0, frame.bytes.size)
            pendingFrames.addFirst(frame.bytes)
        }
        replayFramesPending += replay.size
        val line = "iec_keepalive_replay frames=${replay.size} " +
            "ms=${(realEndBytes - startByte) / frameSize * 1000L / track.sampleRate}" + if (silent) " silent=true" else ""
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    private fun contentSource(track: IecAudioTrack, frame: ByteArray): ByteArray {
        blankedFrame?.let { return it }
        if (pendingOffset != 0 || resumeBlankFrames <= 0 || mode != Mode.TRUEHD ||
            frame.size != TrueHdMatPacker.MAT_BUFFER_SIZE
        ) {
            return frame
        }
        val scratch = blankScratch ?: ByteArray(TrueHdMatPacker.MAT_BUFFER_SIZE).also { blankScratch = it }
        val found = TrueHdMatPacker.blankUntilMajorSync(frame, scratch, iecSwapped = track.payload != HbrPayload.MAT)
        if (found) noteTrueHdResume(wholeFrames = MAX_RESUME_BLANK_FRAMES - resumeBlankFrames)
        resumeBlankFrames = if (found) 0 else resumeBlankFrames - 1
        // A whole frame of padding after the hold's silence drops some receivers out (no signal, a click): the
        // silence carries on instead, so only the part before the major sync stays blank.
        if (!found) holdSilenceFrame()?.let { System.arraycopy(it, 0, scratch, 0, scratch.size) }
        blankedFrame = scratch
        return scratch
    }

    private fun noteTrueHdResume(wholeFrames: Int) {
        val line = "iec_truehd_resume framesToSync=$wholeFrames fill=${trueHdFiller?.kind?.label ?: "none"} ${keepAliveState()}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    private fun holdSilenceFrame(): ByteArray? {
        val filler = trueHdFiller ?: return null
        if (filler.kind != TrueHdKeepAliveFiller.Kind.SILENCE) return null
        return filler.nextFrame().takeIf { it.size == TrueHdMatPacker.MAT_BUFFER_SIZE }
    }

    private fun clearResumeBlank() {
        resumeBlankFrames = 0
        blankedFrame = null
    }

    // A pause can arrive after the head moved on over a frame the player never showed; replay from what it saw.
    private fun replayFromFrames(track: IecAudioTrack): Long {
        val head = track.playbackHeadFrames()
        val reported = reportedHeadFrames
        return if (reported == NO_REPORTED_HEAD) head else minOf(head, reported)
    }

    private fun clearWrittenHistory() {
        while (writtenHistory.isNotEmpty()) recycleFrame(writtenHistory.removeFirst().bytes)
        replayFramesPending = 0
        reportedHeadFrames = NO_REPORTED_HEAD
    }

    /** Writes the rest of a started filler frame, or a whole one. False while a frame is still partly written. */
    private fun writeFiller(track: IecAudioTrack, whole: Boolean = false, countWhilePlaying: Boolean = true): Boolean {
        if (fillerFrame.isEmpty()) return true
        if (fillerOffset == 0 && !whole) return true
        if (fillerOffset == 0) nextFillerFrame()
        while (fillerOffset < fillerFrame.size) {
            val count = track.write(fillerFrame, fillerOffset, fillerFrame.size - fillerOffset)
            fillerWriteCode = count
            if (count <= 0) return false
            val before = writtenFrames
            fillerOffset += count
            writtenBytes += count
            fillerLedger.add(before, writtenFrames)
        }
        fillerOffset = 0
        fillerFramesWritten++
        if (countWhilePlaying && playing && contentSinceHold) fillerWhilePlaying++
        return true
    }

    private fun nextFillerFrame() {
        // A gap while the film plays (a late playback thread) is not a hold: the cheap filler, no restart.
        val playingGap = playing && contentSinceHold
        dtsHoldPause?.let { pause ->
            fillerFrame = if (playingGap) dtsGapSilence ?: pause else pause
            return
        }
        dolbyPause?.let { pause ->
            fillerFrame = nextDolbyFiller(pause)
            return
        }
        val filler = trueHdFiller ?: return
        if (playingGap) {
            fillerFrame = filler.emptyFrame()
            return
        }
        if (contentSinceFiller) {
            contentSinceFiller = false
            filler.startHold()
            // The receiver restarts on the silence, so the film's next units need their own major sync.
            if (filler.kind == TrueHdKeepAliveFiller.Kind.SILENCE && trueHdResumeBlankEnabled) {
                resumeBlankFrames = MAX_RESUME_BLANK_FRAMES
            }
        }
        fillerFrame = filler.nextFrame()
    }

    // By default a started AudioTrack only plays once its buffer is full, so the queue cap only holds while the head
    // has moved within the last KEEP_ALIVE_HEAD_IDLE_NANOS.
    private fun headMoving(head: Long): Boolean {
        val now = nanoTime()
        if (head != capHeadFrames) {
            if (capHeadFrames >= 0L) capHeadMovedNanos = now
            capHeadFrames = head
        }
        return capHeadMovedNanos != HEAD_NOT_MOVED && now - capHeadMovedNanos < KEEP_ALIVE_HEAD_IDLE_NANOS
    }

    private fun awaitHeadMove() {
        capHeadFrames = -1L
        capHeadMovedNanos = HEAD_NOT_MOVED
        outputStall.reset()
    }

    private fun noteOutputStall(track: IecAudioTrack, head: Long, queued: Long) {
        val floorMs = outputStall.note(head, queued, track.sampleRate, nanoTime(), learn = !playing)
        if (floorMs <= 0L) return
        val line = "iec_output_floor ms=$floorMs playing=$playing ${keepAliveState()}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    // Held: the low-water mark, or what an output that stops with more than that queued needs to keep going.
    private fun keepAliveTopUpFrames(track: IecAudioTrack, queued: Long): Long {
        val lowWater = keepAliveLowWaterFrames(track)
        if (playing) {
            // An output that needs more than the low-water mark queued stops short of the film's last sound, so filler
            // follows it at the level the film had.
            val endWaits = handledEndOfStream && realEndFrames > writtenFrames - queued
            return if (endWaits) keepAliveCapFrames(track) else lowWater
        }
        val ac3 = mode == Mode.DOLBY && dolbyBursts?.eac3 == false
        if (ac3 && contentOnTrack && outputStall.stalled(nanoTime())) {
            noteAc3HoldStopped(track)
            return FILL_TRACK
        }
        ac3HoldStopped = false
        val max = IecKeepAliveLevels.heldMaxFrames(track.sampleRate, trackBufferFrames(track))
        val held = outputStall.heldLevel(queued, lowWater, max, track.sampleRate, nanoTime())
        if (mode == Mode.TRUEHD) noteHeldUnderruns(track)
        // The AM9 runs dry at the play cap in a film that started behind 200 ms of pause bursts, not behind 96 ms, so
        // the pre-roll stays at the low-water mark.
        val raised = if (mode == Mode.DOLBY) contentOnTrack else mode == Mode.TRUEHD && trueHdHeldRaised
        if (!raised) return held
        val dolbyHeld = maxOf(
            IecKeepAliveLevels.dolbyHeldFrames(track.sampleRate, trackBufferFrames(track)),
            outputStall.playCapFrames(track.sampleRate) -
                (if (ac3) 0L else PLAY_CAP_ABOVE_HELD_MS) * track.sampleRate / 1000L
        )
        return maxOf(held, minOf(dolbyHeld, max))
    }

    /**
     * Android switches off a track that ran dry and only starts it again once its whole buffer is full, so a few more
     * bursts leave an AC-3 pause standing. The next hold on this output starts from a higher level.
     */
    private fun noteAc3HoldStopped(track: IecAudioTrack) {
        if (ac3HoldStopped) return
        ac3HoldStopped = true
        outputStall.raisePlayCap(track.sampleRate)
        val capMs = keepAliveCapFrames(track) * 1000L / track.sampleRate
        val line = "iec_hold_refill capMs=$capMs ${keepAliveState()}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    /**
     * An output that keeps more inside itself than the play cap leaves queued runs dry while the film's sound waits
     * here. Such an underrun raises the cap; one after a gap in the film's sound does not.
     */
    private fun notePlayingUnderruns(track: IecAudioTrack) {
        val count = runCatching { track.underrunCount() }.getOrDefault(0)
        val before = underrunsWhilePlaying
        underrunsWhilePlaying = count
        if (before == NOT_COUNTED || count <= before) return
        val now = nanoTime()
        if (lastCapHeldNanos == NEVER || now - lastCapHeldNanos > PLAY_CAP_HELD_RECENTLY_NANOS) return
        if (playCapRaisedNanos != NEVER && now - playCapRaisedNanos < PLAY_CAP_SETTLE_NANOS) return
        val capMs = outputStall.raisePlayCap(track.sampleRate)
        if (capMs <= 0L) return
        playCapRaisedNanos = now
        val line = "iec_play_cap ms=$capMs underruns=$count ${keepAliveState()}"
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    private fun forgetPlayingUnderruns() {
        underrunsWhilePlaying = NOT_COUNTED
        lastCapHeldNanos = NEVER
    }

    // Some outputs (the Shield) underrun with 80 ms of MAT frames queued while the AM9 holds there; the first
    // underrun during a hold raises the level for the rest of this track.
    private fun noteHeldUnderruns(track: IecAudioTrack) {
        if (trueHdHeldRaised) return
        val count = runCatching { track.underrunCount() }.getOrDefault(0)
        if (underrunsAtHold == NOT_COUNTED) {
            underrunsAtHold = count
            return
        }
        if (count <= underrunsAtHold) return
        trueHdHeldRaised = true
        onDiagnosticEvent?.invoke("iec_truehd_held_raised underruns=$count heldMs=$KEEP_ALIVE_DOLBY_HELD_MS")
    }

    private fun keepAliveState(): String {
        val track = iecTrack ?: return "track=none"
        val queuedMs = checkedHeadFrames(track)?.let { (writtenFrames - it) * 1000L / track.sampleRate }
        val floorMs = outputStall.floorMs
        return "queuedMs=${queuedMs ?: "head_pinned"} filler=$fillerFramesWritten" +
            if (floorMs > 0L) " floorMs=$floorMs" else ""
    }

    private fun keepAliveCapFrames(track: IecAudioTrack): Long =
        IecKeepAliveLevels.capFrames(
            track.sampleRate,
            trackBufferFrames(track),
            outputStall.floorFrames(track.sampleRate),
            outputStall.playCapFrames(track.sampleRate)
        )

    private fun keepAliveLowWaterFrames(track: IecAudioTrack): Long =
        IecKeepAliveLevels.lowWaterFrames(track.sampleRate, trackBufferFrames(track))

    private fun trackBufferFrames(track: IecAudioTrack): Long =
        if (track.frameSizeBytes > 0) track.bufferSizeBytes.toLong() / track.frameSizeBytes else 0L

    /**
     * The output went away under the track (HDMI hotplug, TV input switch). Opens a new IEC track once and
     * carries on there with the units the old track had not taken; RAW only when that open fails, when the
     * output is not back within [IEC_REOPEN_OUTPUT_WAIT_NANOS] of playing, or on another loss soon after.
     */
    private fun reopenAfterDeadOutput(stallIsFatal: Boolean): Boolean {
        val reason = "write_error code=$WRITE_ERROR_DEAD_OBJECT"
        val format = configuredFormat ?: return fallbackToWrappedSink(reason)
        val now = nanoTime()
        if (reopensForFormat >= MAX_REOPENS_PER_FORMAT ||
            (reopenedAtNanos != NEVER && now - reopenedAtNanos < IEC_REOPEN_BACKOFF_NANOS)
        ) {
            return fallbackToWrappedSink("$reason reopen=again_too_soon")
        }
        // The first check waits one poll, so a link that is still going down is not mistaken for one that is back.
        if (outputCheckedAtNanos == NEVER) {
            outputCheckedAtNanos = now
            return false
        }
        if (now - outputCheckedAtNanos < IEC_REOPEN_POLL_NANOS) return false
        outputCheckedAtNanos = now
        if (!audioOutputReady()) {
            if (!playing) return false
            if (deadOutputSinceNanos == NEVER) deadOutputSinceNanos = now
            val waited = now - deadOutputSinceNanos
            if (waited < IEC_REOPEN_OUTPUT_WAIT_NANOS) return false
            return fallbackToWrappedSink("$reason reopen=output_not_back_ms=${waited / 1_000_000L}")
        }
        val lost = "head=${iecTrack?.playbackHeadFrames()} written=$writtenFrames ${keepAliveState()} " +
            "stalls=$totalWriteStalls"
        val queued = takeUncommitted()
        val endOfStreamRequested = handledEndOfStream
        outputStall.forget()
        resetIecState(keepTrack = false)
        reopenedAtNanos = now
        reopensForFormat++
        val reopened = when {
            dtsCore -> openDtsCoreTrack(format)
            mode == Mode.DOLBY -> openDolbyTrack(format)
            else -> openIec(format)
        }
        if (!reopened) {
            synchronized(writeLock) { uncommitted.addAll(queued) }
            handledEndOfStream = endOfStreamRequested
            return fallbackToWrappedSink("$reason reopen=failed")
        }
        dtsDuration.clockSampleRate = clockSampleRateFor(iecOutputSampleRate)
        android.util.Log.i(
            "IecPassthrough",
            "IEC output lost; reopened reason=$reason payload=${iecTrack?.payload} rate=$iecOutputSampleRate " +
                "replay=${queued.size} $lost"
        )
        onDiagnosticEvent?.invoke(
            "iec_reopened reason=$reason mime=${format.sampleMimeType} payload=${iecTrack?.payload} replay=${queued.size}"
        )
        for (au in queued) {
            notePts(au.ptsUs)
            queueForIec(au.buffer(), au.ptsUs, au.count)
        }
        if (endOfStreamRequested) {
            leftover = ByteArray(0)
            handledEndOfStream = true
        }
        refreshPassthroughLive()
        return drainPending(stallIsFatal)
    }

    private fun fallbackToWrappedSink(reason: String, markIecUnusable: Boolean = true): Boolean {
        val queued = takeUncommitted()
        val format = configuredFormat
        val endOfStreamRequested = handledEndOfStream
        android.util.Log.w(
            "IecPassthrough",
            (if (reason.startsWith("head_rate")) "IEC played off rate" else "IEC write failed") +
                "; falling back to RAW reason=$reason head=${iecTrack?.playbackHeadFrames()} " +
                "written=$writtenFrames ${keepAliveState()} stalls=$totalWriteStalls"
        )
        onDiagnosticEvent?.invoke(
            "iec_fallback_to_raw reason=$reason mime=${format?.sampleMimeType} replay=${queued.size}"
        )
        // Plain DTS failing on the own track only sends that stream to Android's output; TrueHD and DTS-HD keep IEC.
        if (dtsCore) {
            coreIecFailed = true
        } else if (mode == Mode.DOLBY) {
            dolbyIecFailed = true
        } else if (markIecUnusable) {
            trackFactory.markIecUnusable()
            iecFailedThisSession = true
            onIecFailed?.invoke()
        }
        resetIecState(keepTrack = false)
        mode = Mode.FORWARD
        dtsCore = false
        if (format != null) {
            super.reset()
            try {
                super.configure(passthroughLayout(format), configuredBufferSize, configuredOutputChannels)
            } catch (e: AudioSink.ConfigurationException) {
                onDiagnosticEvent?.invoke(
                    "iec_fallback_configure_refused mime=${format.sampleMimeType} reason=$reason"
                )
                refreshPassthroughLive()
                throw AudioSink.WriteException(WRITE_ERROR_FALLBACK_REFUSED, format, true)
                    .apply { initCause(e) }
            }
            if (playing) super.play()
            for (au in queued) {
                val bytes = au.buffer()
                replays.add(Replay(bytes, au.ptsUs, au.count))
            }
            replayEndOfStream = endOfStreamRequested
            val handedOff = drainReplays()
            if (!handedOff) {
                onDiagnosticEvent?.invoke("iec_replay_pending count=${replays.size}")
            }
            refreshPassthroughLive()
            return handedOff
        }
        refreshPassthroughLive()
        return true
    }

    // The wrapped sink may take a replayed buffer only in part; it then expects that same
    // buffer again before anything new, so the rest of the queue waits here.
    private fun drainReplays(): Boolean {
        while (replays.isNotEmpty()) {
            val replay = replays.first()
            if (!super.handleBuffer(replay.buffer, replay.ptsUs, replay.count)) return false
            replays.removeFirst()
        }
        if (replayEndOfStream) {
            replayEndOfStream = false
            super.playToEndOfStream()
        }
        return true
    }

    private fun forwardBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        if (!drainReplays()) return false
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    private fun forwardEndOfStream() {
        if (replays.isEmpty()) {
            super.playToEndOfStream()
            return
        }
        replayEndOfStream = true
        drainReplays()
    }

    private fun forwardIsEnded(): Boolean = replays.isEmpty() && !replayEndOfStream && super.isEnded()

    private fun clearReplays() {
        replays.clear()
        replayEndOfStream = false
    }

    private fun dropReplays() {
        if (replays.isNotEmpty()) super.flush()
        clearReplays()
    }

    // The keep-alive thread drains these queues under writeLock, so every change from the playback thread takes it too.
    private fun rememberSource(buffer: ByteBuffer, ptsUs: Long, count: Int) {
        val size = buffer.remaining()
        if (size <= 0) return
        val copy = UncommittedAu(sourceCopies.copyOf(buffer), size, ptsUs, count)
        synchronized(writeLock) {
            uncommitted.add(copy)
            sourcesSinceFrame++
        }
    }

    private fun queueFrame(frame: ByteArray) {
        synchronized(writeLock) {
            pendingFrames.add(frame)
            noteFrameQueued()
        }
    }

    // [heldBack] units already remembered belong to the next frame.
    private fun noteFrameQueued(heldBack: Int = 0) = synchronized(writeLock) {
        val kept = heldBack.coerceIn(0, sourcesSinceFrame)
        sourcesOnFrame.add(sourcesSinceFrame - kept)
        sourcesSinceFrame = kept
    }

    private fun noteFrameWritten() = synchronized(writeLock) {
        if (sourcesOnFrame.isEmpty()) return@synchronized
        var drop = sourcesOnFrame.removeFirst()
        while (drop > 0 && uncommitted.isNotEmpty()) {
            sourceCopies.recycle(uncommitted.removeFirst().bytes)
            drop--
        }
    }

    // Taken out in one step: once out of the queue the keep-alive thread cannot hand a copy back to the pool while it
    // still waits to be replayed.
    private fun takeUncommitted(): List<UncommittedAu> = synchronized(writeLock) {
        val taken = ArrayList(uncommitted)
        clearUncommitted()
        taken
    }

    private fun clearUncommitted() = synchronized(writeLock) {
        uncommitted.clear()
        sourcesOnFrame.clear()
        sourcesSinceFrame = 0
    }

    private fun resetIecState(
        keepTrack: Boolean,
        keepCounters: Boolean = false,
        closeTrackInBackground: Boolean = false
    ) {
        // The keep-alive tick may finish a half-written frame while paused, so the queue is cleared under its lock.
        synchronized(writeLock) {
            clearUncommitted()
            matPacker.reset()
            dolbyBursts?.reset()
            while (pendingFrames.isNotEmpty()) recycleFrame(pendingFrames.removeFirst())
            clearWrittenHistory()
            pendingOffset = 0
            requeueAfterPartial = false
            clearResumeBlank()
            forgetPlayingUnderruns()
        }
        leftover = ByteArray(0)
        startPtsUs = C.TIME_UNSET
        firstBufferPtsUs = C.TIME_UNSET
        discardedAuSinceReset = 0
        if (keepTrack) dtsDuration.clearPts() else dtsDuration.reset()
        if (!keepTrack) {
            uhdAudioChunkId.set(0)
            dtsFillerCore = null
        }
        if (!keepCounters) {
            synchronized(writeLock) {
                writtenBytes = 0L
                realEndBytes = 0L
                headAnchorFrames = 0L
                fillerLedger.clear()
                fillerOffset = 0
            }
        }
        handledEndOfStream = false
        endHeadFrames = HEAD_NOT_MOVED
        endStillLogged = false
        shortEndStartedNanos = NEVER
        writeStallStartedNanos = WRITE_STALL_NOT_STARTED
        timestampClock.reset()
        if (!keepTrack) {
            timestampClock.release()
            deadOutputSinceNanos = NEVER
            outputCheckedAtNanos = NEVER
            fillerWriteCode = 0
            stopKeepAliveThread()
            synchronized(writeLock) {
                iecTrack?.let {
                    if (closeTrackInBackground) {
                        trackRelease.release(it) { LiveDirectAudioPlayback.noteOwnTrackClosed() }
                    } else {
                        it.release()
                        LiveDirectAudioPlayback.noteOwnTrackClosed()
                    }
                }
                iecTrack = null
                trackStarted = false
                iecHeadAdvanced = false
                fillerFrame = ByteArray(0)
                trueHdFiller = null
                dolbyBursts = null
                dolbyPause = null
                dolbySilence = null
                dolbyHoldLayout = null
                contentSinceFiller = false
                dtsHoldPause = null
                dtsGapSilence = null
                fillerFramesWritten = 0L
                fillerWhilePlaying = 0L
                contentSinceHold = false
                heldSinceNanos = NOT_HELD
                underrunsAtHold = NOT_COUNTED
                trueHdHeldRaised = false
                contentOnTrack = false
                playCapRaisedNanos = NEVER
                ac3HoldStopped = false
                heldTooLong = false
                prerollStartedNanos = NEVER
                prerollTried = false
                awaitHeadMove()
            }
            iecBufferSizeBytes = 0
            iecOutputSampleRate = IEC_SAMPLE_RATE
            totalWriteStalls = 0L
            dtsCoreOnlyBursts = 0L
            dtsHdOverflowBursts = 0L
            dtsDroppedBursts = 0L
            lastHealthNanos = 0L
            lastHealthUnderruns = -1
            headRate.reset()
            headRateUnderruns = -1
            flushedHead.clear()
        }
    }

    private fun checkedHeadFrames(track: IecAudioTrack): Long? =
        flushedHead.headFrames(track.playbackHeadFrames(), writtenFrames)

    /**
     * TrueHD, DTS-HD and E-AC-3; an underrun, a held output or a pause starts the measurement over. With E-AC-3 an
     * underrun counts instead once the play cap is at its top: nothing else Arc can queue keeps that output going.
     * A track whose writes fail is left to the lost-output path.
     */
    private fun headRunsOffRate(): Boolean {
        if (dtsCore || (mode == Mode.DOLBY && dolbyBursts?.eac3 != true)) return false
        val track = iecTrack ?: return false
        val underruns = track.underrunCount()
        val head = checkedHeadFrames(track)
        if (head == null) {
            headRate.reset()
            headRateUnderruns = underruns
            headAheadSinceNanos = NEVER
            return false
        }
        val underran = underruns != headRateUnderruns
        val ranDry = underran && headRateUnderruns >= 0 && mode == Mode.DOLBY &&
            outputStall.playCapAtTop(track.sampleRate)
        val steady = playing && trackStarted && heldSinceNanos == NOT_HELD && (!underran || ranDry) &&
            outputCheckedAtNanos == NEVER
        headRateUnderruns = underruns
        if (headOvercounts(head, track.sampleRate, steady)) return true
        val queued = writtenFrames - head
        val full = pendingFrames.isNotEmpty() || queued * 4 >= keepAliveCapFrames(track) * 3 ||
            queued * 2 >= trackBufferFrames(track)
        val measured = headRate.windowsMeasured
        val off = headRate.note(nanoTime(), head, iecOutputSampleRate, steady, full, ranDry)
        if (headRate.windowsMeasured != measured) {
            val line = "iec_head_rate rate=${String.format(java.util.Locale.US, "%.3f", headRate.lastRate)} " +
                "full=${headRate.lastWindowFull} off=${headRate.offWindows} payload=${track.payload} " +
                "queuedMs=${queued * 1000L / track.sampleRate} underruns=$underruns"
            android.util.Log.i("IecPassthrough", line)
            // The report's event list is short; a healthy window there would push out the real events.
            if (headRate.lastWindowSlow) onDiagnosticEvent?.invoke(line)
        }
        return off
    }

    /**
     * Some boxes count played E-AC-3 several times too fast, seen at exactly four. A head well past everything written
     * can't be a place in the film: the clock then runs ahead of the sound and the queue always looks empty.
     */
    private fun headOvercounts(head: Long, sampleRate: Int, steady: Boolean): Boolean {
        if (mode != Mode.DOLBY || !steady || head - writtenFrames <= sampleRate) {
            headAheadSinceNanos = NEVER
            return false
        }
        val now = nanoTime()
        if (headAheadSinceNanos == NEVER) headAheadSinceNanos = now
        return now - headAheadSinceNanos >= HEAD_AHEAD_NANOS
    }

    /**
     * The box takes the IEC stream off its real rate, or counts it wrongly. TrueHD in IEC bursts on a keep-alive track first moves to the
     * plain writer where the box has no Dolby MAT. After that, TrueHD in IEC bursts moves to Dolby MAT where the box
     * has it (the track factory picks MAT once IEC is marked unusable). DTS-HD and E-AC-3 go to RAW without marking
     * IEC unusable, E-AC-3 for as long as the route stays; MAT running off rate too goes to RAW.
     */
    private fun reopenOffRate() {
        val track = iecTrack
        val lostMs = if (track != null && track.sampleRate > 0) {
            ((writtenFrames - (checkedHeadFrames(track) ?: writtenFrames)) * 1000L / track.sampleRate)
                .coerceAtLeast(0L)
        } else {
            0L
        }
        val overcounts = headAheadSinceNanos != NEVER
        headAheadSinceNanos = NEVER
        val rate = if (overcounts) "over" else String.format(java.util.Locale.US, "%.2f", headRate.lastRate)
        val reason = "head_rate=$rate lost_ms=$lostMs"
        val format = configuredFormat
        if (format == null || mode != Mode.TRUEHD) {
            if (mode == Mode.DOLBY) trackFactory.markEac3TooSlow()
            fallbackToWrappedSink(reason, markIecUnusable = false)
            if (format != null && mode == Mode.FORWARD) fallbackStart.arm()
            return
        }
        if (track?.payload != HbrPayload.IEC_BURST) {
            fallbackToWrappedSink(reason)
            if (mode == Mode.FORWARD) fallbackStart.arm()
            return
        }
        val step = offRateNextStep(
            trueHd = true,
            payload = track.payload,
            keepAliveOn = keepAliveForTrack,
            plainTried = plainWriter,
            matAvailable = trackFactory.matAvailableAt(iecOutputSampleRate, hbrIecChannelCount(format))
        )
        if (step == OffRateStep.PLAIN_IEC) {
            plainWriter = true
            trackFactory.markIecPlainWriter()
            val line = "iec_plain_writer reason=$reason"
            android.util.Log.i("IecPassthrough", line)
            onDiagnosticEvent?.invoke(line)
            reopenIecReplaying(format, reason, "plain")
            return
        }
        trackFactory.markIecTooSlow()
        reopenIecReplaying(format, reason, "no_mat")
    }

    private fun reopenIecReplaying(format: Format, reason: String, failedTag: String) {
        val queued = takeUncommitted()
        val endOfStreamRequested = handledEndOfStream
        resetIecState(keepTrack = false)
        if (!openIec(format)) {
            synchronized(writeLock) { uncommitted.addAll(queued) }
            handledEndOfStream = endOfStreamRequested
            fallbackToWrappedSink("$reason reopen=$failedTag")
            if (mode == Mode.FORWARD) fallbackStart.arm()
            return
        }
        android.util.Log.i(
            "IecPassthrough",
            "IEC head off rate; reopened reason=$reason payload=${iecTrack?.payload} rate=$iecOutputSampleRate " +
                "replay=${queued.size}"
        )
        onDiagnosticEvent?.invoke(
            "iec_reopened reason=$reason mime=${format.sampleMimeType} payload=${iecTrack?.payload} replay=${queued.size}"
        )
        for (au in queued) {
            notePts(au.ptsUs)
            queueForIec(au.buffer(), au.ptsUs, au.count)
        }
        if (endOfStreamRequested) {
            leftover = ByteArray(0)
            handledEndOfStream = true
        }
        refreshPassthroughLive()
    }

    private fun checkFallbackStarted(positionUs: Long, sourceEnded: Boolean) {
        val step = fallbackStart.note(nanoTime(), positionUs, playing && !sourceEnded) ?: return
        val line = "iec_fallback_not_moving step=${step.label} positionUs=$positionUs"
        android.util.Log.w("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
        onFallbackStuck?.invoke(step)
    }

    private fun maybeReportHealth() {
        val track = iecTrack ?: return
        val underruns = track.underrunCount()
        val now = System.nanoTime()
        noteQueueLevel(track, now)
        if (underruns == lastHealthUnderruns && now - lastHealthNanos < HEALTH_INTERVAL_NANOS) return
        lastHealthNanos = now
        lastHealthUnderruns = underruns
        val line = "iec_health mode=${if (dtsCore) "DTS" else mode} payload=${track.payload} underruns=$underruns " +
            "head=${checkedHeadFrames(track) ?: "pinned"} written=$writtenFrames " +
            "pending=${pendingFrames.size} stalls=$totalWriteStalls playing=$playing " +
            "keepAlive=$isKeepAliveActive ${keepAliveState()}" +
            if (dtsCoreOnlyBursts > 0L || dtsDroppedBursts > 0L) {
                " dtsCoreOnly=$dtsCoreOnlyBursts dtsDropped=$dtsDroppedBursts"
            } else {
                ""
            }
        android.util.Log.i("IecPassthrough", line)
        onDiagnosticEvent?.invoke(line)
    }

    private fun releaseIec(closeTrackInBackground: Boolean = false) {
        resetIecState(keepTrack = false, closeTrackInBackground = closeTrackInBackground)
        mode = Mode.FORWARD
        dtsCore = false
    }

    private class UncommittedAu(val bytes: ByteArray, val size: Int, val ptsUs: Long, val count: Int) {
        fun buffer(): ByteBuffer = ByteBuffer.wrap(bytes, 0, size).slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    private class Replay(val buffer: ByteBuffer, val ptsUs: Long, val count: Int)

    private class WrittenFrame(val bytes: ByteArray, val startByte: Long, val endByte: Long)

    private val steadyGuard: Boolean
        get() = iecSteadyGuard(
            trueHd = mode == Mode.TRUEHD,
            dtsHd = mode == Mode.DTS_HD && !dtsCore,
            amlogic = AMLOGIC_BOX,
            forced = timestampClock.steadyForced,
            off = timestampClock.steadyOff
        )

    private val steadyFromStart: Boolean
        get() = iecSteadyFromStart(
            trueHd = mode == Mode.TRUEHD,
            dtsHd = mode == Mode.DTS_HD && !dtsCore,
            amlogic = AMLOGIC_BOX,
            off = timestampClock.steadyOff
        )

    private enum class Mode { FORWARD, TRUEHD, DTS_HD, DOLBY }

    companion object {
        private val AMLOGIC_BOX: Boolean by lazy { isAmlogicBox() }
        const val IEC_SAMPLE_RATE = 192_000
        const val IEC_SAMPLE_RATE_44K1 = 176_400
        internal const val IEC_BUFFER_TARGET_MS = 1_000
        internal const val WRITE_STALL_BUDGET_NANOS = 500_000_000L
        // A full track on the plain writer can refuse writes for a long while as the output holds a large chunk.
        internal const val PLAIN_WRITE_STALL_BUDGET_NANOS = 2_000_000_000L
        // Before the head first moves after a play or seek the receiver may still be relocking on a full track.
        internal const val PLAIN_FIRST_MOVE_STALL_BUDGET_NANOS = 10_000_000_000L
        /** A full buffer refuses writes for moments as it plays: only this long without a write counts as a stall. */
        internal const val WRITE_STALL_COUNT_NANOS = 200_000_000L
        private const val WRITE_STALL_NOT_STARTED = Long.MIN_VALUE
        internal const val WRITE_ERROR_FALLBACK_REFUSED = -1_000
        internal const val WRITE_ERROR_DEAD_OBJECT = -6
        internal const val IEC_REOPEN_BACKOFF_NANOS = 30_000_000_000L
        internal const val IEC_REOPEN_OUTPUT_WAIT_NANOS = 5_000_000_000L
        internal const val IEC_REOPEN_POLL_NANOS = 500_000_000L
        internal const val MAX_REOPENS_PER_FORMAT = 5
        private const val NEVER = Long.MIN_VALUE
        private const val QUEUE_NOT_MEASURED = -1
        private const val CLOCK_NOT_READ = -1
        private const val QUEUE_CHECK_NANOS = 250_000_000L
        private const val SHORT_END_MARGIN_NANOS = 200_000_000L
        internal const val END_STILL_NANOS = 1_000_000_000L
        private const val ROUTE_RECHECK_NANOS = 1_000_000_000L
        private const val HEALTH_INTERVAL_NANOS = 5_000_000_000L
        private const val FRAME_POOL_LIMIT = 8
        private const val DTS_OVERFLOW_REPORT_EVERY = 500L
        private const val NOT_HELD = Long.MIN_VALUE
        private const val NOT_COUNTED = -1
        // Content queued in the track while playing; what is left of it after a seek plays out first.
        internal const val KEEP_ALIVE_CAP_MS = 240L
        // Below this the keep-alive adds filler (a padding-only MAT frame, or a silent DTS core) so the output never runs dry.
        internal const val KEEP_ALIVE_LOW_WATER_MS = 80L
        internal const val KEEP_ALIVE_DOLBY_HELD_MS = 200L
        private const val PLAY_CAP_ABOVE_HELD_MS = 40L
        private const val FILL_TRACK = Long.MAX_VALUE
        private const val PLAY_CAP_HELD_RECENTLY_NANOS = 100_000_000L
        // The output stops and starts again around an underrun; what it counts meanwhile belongs to the same one.
        private const val PLAY_CAP_SETTLE_NANOS = 1_000_000_000L
        internal const val KEEP_ALIVE_TICK_MS = 10L
        internal const val FILLER_FRAMES_PER_TICK = 16
        internal const val WRITTEN_HISTORY_LIMIT = 64
        // TrueHD carries a major sync at least every 128 units, a little over five MAT frames.
        internal const val MAX_RESUME_BLANK_FRAMES = 6
        internal const val MAX_TRUEHD_LEAD_IN_US = 250_000L
        private const val NO_REPORTED_HEAD = -1L
        internal const val KEEP_ALIVE_MAX_HOLD_NANOS = 30L * 60L * 1_000_000_000L
        internal const val KEEP_ALIVE_HEAD_IDLE_NANOS = 200_000_000L
        private const val HEAD_NOT_MOVED = Long.MIN_VALUE
        private const val DTS_CORE_MAX_SAMPLES = 2048
        private const val DTS_CORE_MIN_FRAME_BYTES = 96
        private const val HEAD_AHEAD_NANOS = 500_000_000L
        private const val DTS_EXTENSION_SYNC_BE = 0x64582025
        private const val DTS_EXTENSION_SYNC_LE = 0x58642520

        fun isTrueHd(format: Format): Boolean {
            return format.sampleMimeType == MimeTypes.AUDIO_TRUEHD
        }

        fun isHbrPassthrough(format: Format): Boolean {
            return PassthroughWaterLevelPacer.isHbrMime(format.sampleMimeType)
        }

        /** With [dtsHdIecEnabled] off, DTS-HD and DTS:X go through Android's own path; TrueHD stays on IEC. */
        fun carriesOnIec(mimeType: String?, dtsHdIecEnabled: Boolean): Boolean {
            if (!PassthroughWaterLevelPacer.isHbrMime(mimeType)) return false
            return dtsHdIecEnabled || mimeType == MimeTypes.AUDIO_TRUEHD
        }

        /** An output that lists plain DTS and not DTS-HD; an empty list is unknown and keeps the wide route. */
        fun outputTakesDtsOnly(encodings: Set<Int>): Boolean =
            C.ENCODING_DTS in encodings && C.ENCODING_DTS_HD !in encodings

        /** Plain DTS goes on the own track too, unless System Passthrough sends DTS to Android's output. */
        fun carriesDtsCoreOnIec(mimeType: String?, dtsHdIecEnabled: Boolean): Boolean =
            dtsHdIecEnabled && mimeType == MimeTypes.AUDIO_DTS

        /**
         * Kodi's speaker layout for Android's own DTS and DTS-HD outputs: stereo, 7.1 for lossless.
         * Null leaves other formats as they are.
         */
        fun kodiPassthroughChannels(format: Format): Int? = when (format.sampleMimeType) {
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_EXPRESS -> 2
            MimeTypes.AUDIO_DTS_HD -> {
                val type = DtsStreamType.of(format)
                when {
                    type != null -> if (type.isLossless) 8 else 2
                    format.channelCount > 2 -> 8
                    else -> 2
                }
            }
            else -> null
        }

        /** True for 16-bit little-endian, false for big-endian, null for 14-bit or no sync word. */
        internal fun dtsCoreLittleEndian(head: ByteArray): Boolean? {
            if (head.size < 4) return null
            val b0 = head[0].toInt() and 0xFF
            val b1 = head[1].toInt() and 0xFF
            val b2 = head[2].toInt() and 0xFF
            val b3 = head[3].toInt() and 0xFF
            return when {
                b0 == 0x7F && b1 == 0xFE && b2 == 0x80 && b3 == 0x01 -> false
                b0 == 0xFE && b1 == 0x7F && b2 == 0x01 && b3 == 0x80 -> true
                else -> null
            }
        }

        private fun hasDtsCoreSyncWord(head: ByteArray): Boolean {
            if (head.size < 4) return false
            val b0 = head[0].toInt() and 0xFF
            val b1 = head[1].toInt() and 0xFF
            val b2 = head[2].toInt() and 0xFF
            val b3 = head[3].toInt() and 0xFF
            return (b0 == 0x7F && b1 == 0xFE && b2 == 0x80 && b3 == 0x01) ||
                (b0 == 0xFE && b1 == 0x7F && b2 == 0x01 && b3 == 0x80) ||
                (b0 == 0x1F && b1 == 0xFF && b2 == 0xE8 && b3 == 0x00) ||
                (b0 == 0xFF && b1 == 0x1F && b2 == 0x00 && b3 == 0xE8)
        }

    }
}

internal enum class OffRateStep { PLAIN_IEC, MAT_OR_RAW, RAW }

/** What follows an off-rate trip: the plain writer once for TrueHD IEC bursts without Dolby MAT, then MAT or RAW. */
internal fun offRateNextStep(
    trueHd: Boolean,
    payload: HbrPayload?,
    keepAliveOn: Boolean,
    plainTried: Boolean,
    matAvailable: Boolean
): OffRateStep = when {
    !trueHd || payload != HbrPayload.IEC_BURST -> OffRateStep.RAW
    keepAliveOn && !plainTried && !matAvailable -> OffRateStep.PLAIN_IEC
    else -> OffRateStep.MAT_OR_RAW
}

internal fun iecKeepAliveFor(enabled: Boolean, deep: Boolean, plain: Boolean): Boolean = enabled && !deep && !plain

/**
 * AC-3 and E-AC-3 (Atmos too) at 48 kHz go on the own track only where the IEC check passed and Android would pass the
 * stream through itself. System passthrough, Force AC-3, Bluetooth and a stream already off IEC are kept out by the
 * caller before this; tunnelling keeps the stream on Android's output.
 */
internal fun dolbyGoesOnOwnIec(
    mimeType: String?,
    sampleRate: Int,
    enabled: Boolean,
    iecReady: Boolean,
    failed: Boolean,
    androidPassesItThrough: () -> Boolean
): Boolean = enabled && iecReady && !failed && sampleRate == DolbyIecBursts.SAMPLE_RATE &&
    DolbyIecBursts.carries(mimeType) && androidPassesItThrough()

/**
 * The switch for Dolby on the own track: `setprop debug.nuvio.iec.dolby off` keeps AC-3 and E-AC-3 on Android's
 * output. Off on small boxes, whose long pauses the keep-alive queue cannot ride out, and while surround is transcoded
 * to AC-3.
 */
/**
 * How long the own track sends filler before a film starts: `setprop debug.nuvio.iec.preroll off` (or 0) skips it, a
 * number sets it in milliseconds, up to [IEC_PREROLL_MAX_MS].
 */
internal fun iecPrerollMs(property: String?): Int {
    val value = property?.trim().orEmpty()
    if (value.isEmpty()) return IEC_PREROLL_DEFAULT_MS
    if (value == "off") return 0
    return value.toIntOrNull()?.coerceIn(0, IEC_PREROLL_MAX_MS) ?: IEC_PREROLL_DEFAULT_MS
}

/**
 * A test, off unless `setprop debug.nuvio.iec.dolby_hold silence` is set: plain Dolby Digital and Dolby Digital Plus
 * hold on encoded silence while paused instead of pause bursts. `silence_atmos` does so for Atmos as well.
 */
internal fun dolbyHoldSilenceEnabled(property: String?): Boolean = when (property?.trim()) {
    "silence", "silence_atmos" -> true
    "pause" -> false
    else -> DOLBY_HOLD_SILENCE_DEFAULT
}

internal fun dolbyHoldAtmosSilenceEnabled(property: String?): Boolean = property?.trim() == "silence_atmos"

internal const val DOLBY_HOLD_SILENCE_DEFAULT = false

internal const val IEC_PREROLL_DEFAULT_MS = 1_000
internal const val IEC_PREROLL_MAX_MS = 2_000

internal fun dolbyOwnIecEnabled(property: String?, smallBox: Boolean, transcodesToAc3: Boolean): Boolean =
    property?.trim() != "off" && !smallBox && !transcodesToAc3

internal data class IecSteadyPlan(val guardJumps: Boolean, val steadyFromStart: Boolean)

/**
 * TrueHD always has the jump guard. Lossless sound (TrueHD, DTS-HD; not a DTS core sent on its own) takes the steady
 * clock from the start where it was measured to help (Amlogic); `setprop debug.nuvio.iec.steady 1` tries it on other
 * boxes, `off` keeps the old clock: the jump guard for TrueHD only, nothing from the start.
 */
internal fun iecSteadyPlan(trueHd: Boolean, dtsHd: Boolean, amlogic: Boolean, forced: Boolean, off: Boolean = false): IecSteadyPlan =
    IecSteadyPlan(
        guardJumps = iecSteadyGuard(trueHd, dtsHd, amlogic, forced, off),
        steadyFromStart = iecSteadyFromStart(trueHd, dtsHd, amlogic, off)
    )

/** Read on every position read, so plain booleans rather than a plan object. */
internal fun iecSteadyGuard(trueHd: Boolean, dtsHd: Boolean, amlogic: Boolean, forced: Boolean, off: Boolean): Boolean =
    trueHd || (!off && dtsHd && (amlogic || forced))

internal fun iecSteadyFromStart(trueHd: Boolean, dtsHd: Boolean, amlogic: Boolean, off: Boolean): Boolean =
    !off && (trueHd || dtsHd) && amlogic

internal fun isAmlogicBox(
    socManufacturer: String? = if (android.os.Build.VERSION.SDK_INT >= 31) android.os.Build.SOC_MANUFACTURER else null,
    hardware: String? = android.os.Build.HARDWARE
): Boolean = socManufacturer.equals("Amlogic", ignoreCase = true) || hardware?.contains("amlogic", ignoreCase = true) == true
