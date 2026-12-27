package com.nuvio.tv.core.report

import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import com.nuvio.tv.core.player.MemoryPressure
import com.nuvio.tv.core.player.thumbnail.FilmFrameCadence
import com.nuvio.tv.data.repository.ReportText
import java.io.FileInputStream
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class RecorderSnapshot internal constructor(
    val enabled: Boolean,
    val samples: RecorderSamples?,
    val events: List<RecorderEventLine>,
    val marks: List<RecorderMark> = emptyList(),
    val recording: RecordingInfo? = null
)

/** The cheap extras a sample can carry; every field is [RECORDER_UNKNOWN] when it was not read. */
internal class SampleExtras(
    val skippedFrames: Int = RECORDER_UNKNOWN,
    val frameLeadUs: Int = RECORDER_UNKNOWN,
    val audioJitterAvgMs: Int = RECORDER_UNKNOWN,
    val audioJitterMaxMs: Int = RECORDER_UNKNOWN,
    val fillerCount: Int = RECORDER_UNKNOWN,
    val audioPositionMs: Int = RECORDER_UNKNOWN,
    val speedPercent: Int = RECORDER_UNKNOWN,
    val connections: Int = RECORDER_UNKNOWN,
    val audioQueueMs: Int = RECORDER_UNKNOWN,
    val busyFlags: Int = RECORDER_UNKNOWN,
    val audioHeadMs: Int = RECORDER_UNKNOWN,
    val audioLatencyMs: Int = RECORDER_UNKNOWN,
    val audioClockSource: Int = RECORDER_UNKNOWN,
    val audioWriteStalls: Int = RECORDER_UNKNOWN,
    val videoPath: Int = RECORDER_UNKNOWN,
    val pictureHolds: Int = RECORDER_UNKNOWN,
    val clockCorrections: Int = RECORDER_UNKNOWN,
    val pictureOffsetMs: Int = RECORDER_UNKNOWN
)

data class RecordingStatus(
    val active: Boolean = false,
    val marks: Int = 0,
    val startedAtElapsedMs: Long = 0L,
    val finished: Boolean = false
)

data class RecordingSummary(val lengthMs: Long, val marks: Int)

private class RecordingRun(
    val startedAtElapsedMs: Long,
    val startedAtWallMs: Long
) {
    val samples = SampleRing(RECORDING_SAMPLE_CAPACITY, withFrameBuckets = true, withScreenTiming = true)
    val events = EventRing(RECORDING_EVENT_CAPACITY)
    val marks = RecordingMarks()
    var endedAtElapsedMs = 0L
    var end: RecordingEnd? = null
    var lastFreeCheckMs = 0L
}

/**
 * Keeps the last five minutes of playback in memory, for a report the viewer chooses to send. The player's progress
 * tick feeds it; the file reads run on the shared IO pool, one at a time, so a slow read skips a sample.
 * A recording the viewer starts keeps up to thirty minutes of the same numbers, plus their marks.
 */
internal object PlaybackRecorder {
    const val ENGINE_EXO = 1
    const val ENGINE_MPV = 2

    /** How the picture reached the screen, per sample; says which frame columns could be measured. */
    const val VIDEO_PATH_DECODER = 1
    const val VIDEO_PATH_TUNNEL = 2
    const val VIDEO_PATH_NATIVE_FEL = 3
    const val VIDEO_PATH_MPV = 4

    private const val MIN_SAMPLE_GAP_MS = 950L
    private const val LONGEST_CPU_INTERVAL_MS = 5_000L
    private const val SEEK_MERGE_MS = 2_000L
    private const val FREE_CHECK_EVERY_MS = 10_000L
    private const val LONGEST_WATCHED_GAP_MS = 3_000L
    private const val CLOCK_JUMP_MIN_MS = 30
    private val NO_EXTRAS = SampleExtras()

    private val lock = Any()
    private var samples: SampleRing? = null
    private var events: EventRing? = null
    private var appContext: Context? = null
    private var recording: RecordingRun? = null
    private var finished: RecordingRun? = null

    @Volatile private var enabled = false
    @Volatile private var listening = false
    @Volatile private var recordingOn = false
    @Volatile private var lastPositionMs = -1L
    @Volatile private var autoStop: RecordingEnd? = null
    private var lastSampleAtMs = 0L
    private var lastEngine = 0
    private var mpvPlaying: Boolean? = null
    private var mpvStalled = false
    private var seekFromMs = 0L
    @Volatile private var lastNetwork: String? = null
    @Volatile private var beganAtMs = 0L

    private var lastTunnelled: Boolean? = null
    private var lastSkipped = RECORDER_UNKNOWN
    private var lastFiller = RECORDER_UNKNOWN
    private var lastUnderruns = RECORDER_UNKNOWN
    private var lastClockSource = RECORDER_UNKNOWN
    private var lastWriteStalls = RECORDER_UNKNOWN
    private var lastHolds = RECORDER_UNKNOWN
    private var lastCorrections = RECORDER_UNKNOWN
    private var watchedMs = 0L
    private var lastWatchedAtMs = 0L

    private val audioAdvance = AudioAdvanceWatch()
    private val jumps = ClockJumpQueue()
    private val frameBuckets = FrameBucketCounter()
    private val frameLead = FrameLeadTracker()
    private val releaseTiming = ReleaseTimingCounter()
    private val releaseScratch = IntArray(RELEASE_BUCKET_COUNT)
    private val screenTiming = ScreenTimingCounter()
    private val screenScratch = IntArray(SCREEN_TIMING_COUNT)
    @Volatile private var settleFromMs = 0L
    private var pendingSettling = RECORDER_UNKNOWN
    /** The sound route as the player describes it, for the first line of a recording. */
    @Volatile var routeSource: (() -> String?)? = null
    private val bucketScratch = IntArray(FRAME_BUCKET_COUNT)
    private val statusFlow = MutableStateFlow(RecordingStatus())
    val status: StateFlow<RecordingStatus> = statusFlow

    @Volatile private var thermalStatus = RECORDER_UNKNOWN
    private var thermalListener: Any? = null
    private val trimListener: (Int) -> Unit = { level -> event(RecorderEvent.MEMORY_TRIM, "level=$level") }

    private val executor = Dispatchers.IO.asExecutor()
    private val busy = AtomicBoolean(false)
    private val statBuffer = ByteArray(1024)
    private val memBuffer = ByteArray(1024)
    private val statValues = LongArray(2)
    private var lastCpuTicks = -1L
    private var lastCpuAtMs = 0L
    private val vmBuffer = ByteArray(8192)
    private val pressureBuffer = ByteArray(256)
    private val vmNow = LongArray(SystemPressure.COUNTERS)
    private val vmBefore = LongArray(SystemPressure.COUNTERS) { -1L }
    private val tickGap = ScreenTickGap()
    @Volatile private var heldUpMs = 0L
    private var lastGcCount = RECORDER_UNKNOWN
    private var lastGcMs = RECORDER_UNKNOWN
    private var lastGcBlockingMs = RECORDER_UNKNOWN
    private var lastReclaimLineAtMs = 0L

    private var pendingTimeMs = 0L
    private var pendingReadyAheadMs = 0
    private var pendingDropped = 0
    private var pendingUnderruns = 0
    private var pendingBufferCapKb = 0
    private var pendingLoader = 0
    private var pendingTunnelled = 0
    private var pendingPlaying = 0
    private var pendingExtras = NO_EXTRAS
    private var pendingFramesTimed = true
    private var pendingWatchedMs = 0
    private var pendingCues = RECORDER_UNKNOWN
    private var pendingPictureCues = RECORDER_UNKNOWN
    private val cues = java.util.concurrent.atomic.AtomicInteger(0)
    private val pictureCues = java.util.concurrent.atomic.AtomicInteger(0)

    private val clockTicks: Long by lazy { runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(100L) }
    private val pageKb: Long by lazy { runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) / 1024L }.getOrDefault(4L) }

    private val sampleTask = Runnable {
        try {
            collectPending()
        } catch (_: Exception) {
        } finally {
            busy.set(false)
        }
    }

    fun begin(context: Context, isEnabled: Boolean) {
        appContext = context.applicationContext
        beganAtMs = SystemClock.elapsedRealtime()
        lastTunnelled = null
        lastSkipped = RECORDER_UNKNOWN
        lastFiller = RECORDER_UNKNOWN
        lastUnderruns = RECORDER_UNKNOWN
        lastClockSource = RECORDER_UNKNOWN
        lastWriteStalls = RECORDER_UNKNOWN
        lastHolds = RECORDER_UNKNOWN
        lastCorrections = RECORDER_UNKNOWN
        audioAdvance.reset()
        watchedMs = 0L
        lastWatchedAtMs = 0L
        frameLead.reset()
        restartFrameGaps()
        tickGap.forget()
        heldUpMs = 0L
        syncEnabled(isEnabled)
    }

    /** Minutes held for the playback open now, not an earlier film still in the ring; null with nothing held. */
    fun keptMinutes(): Int? {
        val now = SystemClock.elapsedRealtime()
        val held = synchronized(lock) { samples?.snapshot(now) } ?: return null
        return recorderKeptMinutes(held.coveredMsWithin(now - beganAtMs))
    }

    fun end(offMain: Boolean = false) {
        stopListening(offMain)
        lastEngine = 0
        mpvPlaying = null
        mpvStalled = false
    }

    /** The player screen is gone: nothing recorded here can be sent from anywhere else. */
    fun playerClosed() {
        routeSource = null
        if (recordingOn) stopRecording(RecordingEnd.PLAYER_CLOSED)
        discardRecording()
    }

    /** Cheap gate for the tick, and the place a changed off-switch takes effect. */
    fun isSampleDue(isEnabled: Boolean): Boolean {
        if (!syncEnabled(isEnabled)) return false
        return SystemClock.elapsedRealtime() - lastSampleAtMs >= MIN_SAMPLE_GAP_MS
    }

    /**
     * Every progress tick of the player screen, about twice a second, before any sample is due. Two ticks
     * [SystemPressure.HELD_UP_MS] or more apart while the film played mean the screen's thread was held up; the next
     * sample writes that down with what it can see of the cause.
     */
    fun noteTick(playing: Boolean) {
        val gap = tickGap.note(SystemClock.elapsedRealtime(), playing)
        if (gap > heldUpMs) heldUpMs = gap
    }

    /** The film position at the last progress tick; event lines carry it. */
    fun notePosition(positionMs: Long) {
        lastPositionMs = positionMs
    }

    val isRecording: Boolean get() = recordingOn

    /** Whether an event written now is kept, so costly details can be skipped when it is not. */
    val keepsEvents: Boolean get() = enabled || recordingOn

    fun recordingElapsedMs(): Long {
        val run = synchronized(lock) { recording } ?: return 0L
        return (SystemClock.elapsedRealtime() - run.startedAtElapsedMs).coerceAtLeast(0L)
    }

    /** False when the box is already short of storage. */
    fun startRecording(): Boolean {
        val context = appContext ?: return false
        if (recordingOn) return true
        val free = runCatching { context.cacheDir.usableSpace }.getOrDefault(-1L)
        if (recordingStopReason(0L, free) != null) return false
        discardRecording()
        val run = RecordingRun(SystemClock.elapsedRealtime(), System.currentTimeMillis())
        synchronized(lock) { recording = run }
        restartFrameGaps()
        screenTiming.startRecording()
        autoStop = null
        recordingOn = true
        syncEnabled(true)
        statusFlow.value = RecordingStatus(active = true, marks = 0, startedAtElapsedMs = run.startedAtElapsedMs)
        runCatching { routeSource?.invoke() }.getOrNull()?.let { event(RecorderEvent.SOUND_ROUTE, "at_start $it") }
        return true
    }

    /** Adds a mark and returns how many there are now; null when nothing is recording. */
    fun mark(positionMs: Long): Int? {
        val run = synchronized(lock) { recording } ?: return null
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        val position = if (positionMs >= 0L) positionMs else lastPositionMs
        val added = synchronized(lock) { run.marks.add(wall, position, now - run.startedAtElapsedMs) }
        if (added != null) eventAt(RecorderEvent.MARK, "n=${run.marks.size}", wall, position)
        statusFlow.value = statusFlow.value.copy(marks = run.marks.size)
        return run.marks.size
    }

    fun stopRecording(end: RecordingEnd = RecordingEnd.STOPPED) {
        val run = synchronized(lock) {
            val current = recording ?: return
            recording = null
            current.end = end
            current.endedAtElapsedMs = SystemClock.elapsedRealtime()
            finished = current
            current
        }
        recordingOn = false
        statusFlow.value = RecordingStatus(active = false, marks = run.marks.size, finished = true)
    }

    /** Forgets a finished recording, after it was sent or given up. */
    fun discardRecording() {
        synchronized(lock) { finished = null }
        statusFlow.value = RecordingStatus()
    }

    /** Length and mark count of a stopped recording that is waiting to be sent. */
    fun finishedSummary(): RecordingSummary? = synchronized(lock) {
        finished?.let { RecordingSummary((it.endedAtElapsedMs - it.startedAtElapsedMs).coerceAtLeast(0L), it.marks.size) }
    }

    /** The reason a recording ended without the viewer asking, once. */
    fun takeAutoStop(): RecordingEnd? = autoStop.also { autoStop = null }

    fun frameLeadUs(totalUs: Long, count: Int): Int = frameLead.update(totalUs, count)

    /** The playing film's frame rate, for the release-time bands; 0 or less when not known. */
    fun noteFilmFps(fps: Float) {
        releaseTiming.framePeriodNs = if (fps >= 5f) (1_000_000_000.0 / fps).toLong() else 0L
        screenTiming.framePeriodNs = releaseTiming.framePeriodNs
    }

    private fun restartFrameGaps() {
        frameBuckets.restart()
        releaseTiming.restart()
        screenTiming.restart()
        syncGap.restart()
    }

    private fun settleFromNow() {
        settleFromMs = SystemClock.elapsedRealtime()
    }

    /** Called for each rendered frame; folds the gap into a count for the next sample. */
    fun onFrame(releaseTimeNs: Long = 0L, presentationUs: Long = 0L) {
        val now = System.nanoTime()
        FilmFrameCadence.counter.onFrame(now, releaseTimeNs)
        if (!enabled && !recordingOn) return
        frameBuckets.onFrame(now)
        releaseTiming.onFrame(now, releaseTimeNs)
        if (recordingOn) screenTiming.onHandedOver(presentationUs, releaseTimeNs)?.let { event(RecorderEvent.UNEVEN_FRAME, it) }
    }

    /** The viewer is recording a problem. The screen's own timing is followed only then, never for the always-on five minutes. */
    val recordingNow: Boolean get() = recordingOn

    /** Playback thread, just before a frame is fitted to the screen's ticks. */
    fun noteWantedFrame(wantedNs: Long, readAgeUs: Long) {
        if (recordingOn) screenTiming.onWanted(wantedNs, readAgeUs)
    }

    /** `adb shell setprop debug.arc.syncgap 0` before the film starts leaves the measuring out, to see what it costs. */
    private val syncGap = SyncGap {
        com.nuvio.tv.core.player.thumbnail.HardwareThumbSwitch.systemProperty(SyncGap.PROPERTY)?.trim() != "0"
    }

    /** Playback thread, for each picture the player looks at: the next ones are needed to compare picture and sound. */
    fun wantsShownFrames(): Boolean = (enabled || recordingOn) && syncGap.wantsFrames(System.nanoTime())

    /** The same picture and moment as [onFrameShown], with the time as the sound output counts it. */
    fun onFrameShownBesideSound(pictureUs: Long, shownNs: Long) {
        if (!enabled && !recordingOn) return
        syncGap.onShown(pictureUs, shownNs)?.let { event(RecorderEvent.SYNC_GAP, it) }
    }

    /** Picture less sound in ms as they leave the box, null until measured since the last start or jump. */
    fun syncGapMs(): Int? = syncGap.gapMs

    /** The decoder reports a frame on screen; [shownNs] is in [System.nanoTime] time. */
    fun onFrameShown(presentationUs: Long, shownNs: Long) {
        if (recordingOn) screenTiming.onShown(presentationUs, shownNs)
    }

    /** One tick of the screen, taken once a sample. */
    fun onScreenTick(timeNs: Long, refreshHz: Float) {
        if (refreshHz >= 5f) screenTiming.onTick(timeNs, (1_000_000_000.0 / refreshHz).toLong())
    }

    /** Playback thread, each time the picture reads the sound position. */
    fun noteSoundPosition(positionUs: Long) {
        if (!enabled && !recordingOn) return
        val now = System.nanoTime()
        if (recordingOn) screenTiming.onSoundPosition(positionUs, now)
        syncGap.onSound(positionUs, now)
    }

    /** A new player starts drawing: its first frame has no gap to the last one of the player before. */
    fun playerAttached() {
        FilmFrameCadence.counter.drain()
        restartFrameGaps()
        settleFromNow()
    }

    /** A subtitle change reached the screen; [picture] for picture subtitles such as PGS. */
    fun noteCues(shown: Int, picture: Boolean) {
        if (shown <= 0 || (!enabled && !recordingOn)) return
        cues.incrementAndGet()
        if (picture) pictureCues.incrementAndGet()
    }

    /** Playback thread: the audio clock moved by [sizeMs] more or less than the wall clock allowed. */
    fun noteClockJump(sizeMs: Long) {
        if (!enabled && !recordingOn) return
        jumps.offer(sizeMs.coerceIn(-100_000L, 100_000L).toInt(), System.currentTimeMillis(), lastPositionMs)
    }

    fun sample(
        engine: Int,
        readyAheadMs: Long,
        loaderActive: Int,
        droppedFrames: Int,
        audioUnderruns: Int,
        bufferCapBytes: Long,
        tunnelled: Boolean,
        playing: Boolean,
        extras: SampleExtras = NO_EXTRAS,
        framesTimed: Boolean = true
    ) {
        if (engine != lastEngine) {
            lastEngine = engine
            event(RecorderEvent.OPEN, if (engine == ENGINE_EXO) "engine=EXO" else "engine=MPV")
        }
        noteSampleChanges(tunnelled, extras)
        noteUnderruns(audioUnderruns, extras.audioQueueMs)
        if (!busy.compareAndSet(false, true)) return
        val now = SystemClock.elapsedRealtime()
        if (enabled || recordingOn) {
            audioAdvance.update(now, playing, extras.audioPositionMs)?.let { event(RecorderEvent.AUDIO_ADVANCING, it) }
        }
        if (playing && lastWatchedAtMs != 0L && now - lastWatchedAtMs in 1L..LONGEST_WATCHED_GAP_MS) {
            watchedMs += now - lastWatchedAtMs
        }
        lastWatchedAtMs = if (playing) now else 0L
        lastSampleAtMs = now
        pendingTimeMs = now
        pendingReadyAheadMs = readyAheadMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        pendingLoader = loaderActive
        pendingDropped = droppedFrames
        pendingUnderruns = audioUnderruns
        pendingBufferCapKb = if (bufferCapBytes < 0L) RECORDER_UNKNOWN else (bufferCapBytes / 1024L).toInt()
        pendingTunnelled = if (tunnelled) 1 else 0
        pendingPlaying = if (playing) 1 else 0
        pendingExtras = extras
        pendingFramesTimed = framesTimed
        pendingSettling = if (settleFromMs != 0L && now - settleFromMs in 0L until SETTLE_MS) 1 else 0
        pendingWatchedMs = watchedMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        pendingCues = if (engine == ENGINE_EXO) cues.getAndSet(0) else RECORDER_UNKNOWN
        pendingPictureCues = if (engine == ENGINE_EXO) pictureCues.getAndSet(0) else RECORDER_UNKNOWN
        try {
            executor.execute(sampleTask)
        } catch (_: RuntimeException) {
            busy.set(false)
        }
    }

    private fun noteSampleChanges(tunnelled: Boolean, extras: SampleExtras) {
        if (!enabled && !recordingOn) return
        val previousTunnel = lastTunnelled
        lastTunnelled = tunnelled
        if (previousTunnel != null && previousTunnel != tunnelled) event(RecorderEvent.TUNNEL, "tunnelled=$tunnelled")
        if (extras.skippedFrames >= 0) {
            if (lastSkipped >= 0 && extras.skippedFrames > lastSkipped) {
                event(RecorderEvent.SKIPPED, "count=${extras.skippedFrames - lastSkipped} total=${extras.skippedFrames}")
            }
            lastSkipped = extras.skippedFrames
        }
        if (extras.fillerCount >= 0) {
            if (lastFiller >= 0 && extras.fillerCount > lastFiller) {
                event(RecorderEvent.FILLER, "count=${extras.fillerCount - lastFiller} total=${extras.fillerCount}")
            }
            lastFiller = extras.fillerCount
        }
        clockSourceChange(lastClockSource, extras.audioClockSource)?.let { event(RecorderEvent.AUDIO_CLOCK, "source=$it") }
        if (clockSourceLabel(extras.audioClockSource) != null) lastClockSource = extras.audioClockSource
        if (extras.audioWriteStalls >= 0) {
            val added = underrunsAdded(lastWriteStalls, extras.audioWriteStalls)
            lastWriteStalls = extras.audioWriteStalls
            if (added > 0) event(RecorderEvent.WRITE_STALL, "count=$added total=${extras.audioWriteStalls}")
        }
        if (extras.pictureHolds >= 0) {
            val added = underrunsAdded(lastHolds, extras.pictureHolds)
            lastHolds = extras.pictureHolds
            if (added > 0) event(RecorderEvent.PICTURE_HOLD, "count=$added total=${extras.pictureHolds}")
        }
        if (extras.clockCorrections >= 0) {
            val added = underrunsAdded(lastCorrections, extras.clockCorrections)
            lastCorrections = extras.clockCorrections
            if (added > 0) event(RecorderEvent.CLOCK_CORRECTION, "count=$added total=${extras.clockCorrections}")
        }
        jumps.drain { sizeMs, wallMs, positionMs ->
            if (abs(sizeMs) >= CLOCK_JUMP_MIN_MS) eventAt(RecorderEvent.CLOCK_JUMP, "ms=$sizeMs", wallMs, positionMs)
        }
    }

    /** A count that went down belongs to a new output and starts over without a line. */
    private fun noteUnderruns(total: Int, queueLowMs: Int) {
        if (!enabled && !recordingOn) return
        if (total < 0) return
        val added = underrunsAdded(lastUnderruns, total)
        lastUnderruns = total
        if (added > 0) {
            event(RecorderEvent.UNDERRUN, "count=$added total=$total" + if (queueLowMs >= 0) " queueLowMs=$queueLowMs" else "")
        }
    }

    /** Cheap when nothing records; the storage read happens at most every ten seconds. */
    fun checkRecordingLimits() {
        val run = synchronized(lock) { recording } ?: return
        val now = SystemClock.elapsedRealtime()
        var free = -1L
        if (now - run.lastFreeCheckMs >= FREE_CHECK_EVERY_MS) {
            run.lastFreeCheckMs = now
            free = runCatching { appContext?.cacheDir?.usableSpace ?: -1L }.getOrDefault(-1L)
        }
        val reason = recordingStopReason(now - run.startedAtElapsedMs, free) ?: return
        autoStop = reason
        stopRecording(reason)
    }

    fun event(kind: RecorderEvent, detail: String = "") {
        if (restartsFrameGap(kind)) restartFrameGaps()
        if (kind == RecorderEvent.PAUSE) tickGap.forget()
        if (startsSettling(kind, detail)) settleFromNow()
        eventAt(kind, detail, System.currentTimeMillis(), lastPositionMs)
    }

    private fun eventAt(kind: RecorderEvent, detail: String, wallMs: Long, positionMs: Long) {
        if (!keepsEvents) return
        val line = ReportText.withoutServerNames(detail)
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            events?.add(now, kind, line, wallMs, positionMs)
            val run = recording ?: return@synchronized
            run.events.add(now, kind, line, wallMs, positionMs)
        }
    }

    /** Holding the seek button sends one seek per step; those become one line. */
    fun seek(fromMs: Long, toMs: Long) {
        restartFrameGaps()
        settleFromNow()
        if (!enabled && !recordingOn) return
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        synchronized(lock) {
            val primary = events ?: recording?.events ?: return
            val previous = primary.lastTimeOf(RecorderEvent.SEEK)
            val merge = previous != null && now - previous <= SEEK_MERGE_MS
            if (!merge) seekFromMs = fromMs
            val detail = "fromMs=${if (merge) seekFromMs else fromMs} toMs=$toMs"
            for (ring in listOfNotNull(events, recording?.events)) {
                if (merge && ring.lastTimeOf(RecorderEvent.SEEK) != null) {
                    ring.replaceLast(now, detail, wall, toMs)
                } else {
                    ring.add(now, RecorderEvent.SEEK, detail, wall, toMs)
                }
            }
        }
    }

    fun noteMpvState(playing: Boolean, stalled: Boolean) {
        val previous = mpvPlaying
        mpvPlaying = playing
        if (previous != null && previous != playing) event(if (playing) RecorderEvent.PLAY else RecorderEvent.PAUSE)
        if (stalled != mpvStalled) {
            mpvStalled = stalled
            event(RecorderEvent.STALL, if (stalled) "cache_wait_start" else "cache_wait_end")
        }
    }

    fun noteNetwork(kind: String, validated: Boolean) {
        if (!listening) return
        val key = "kind=$kind validated=$validated"
        if (key == lastNetwork) return
        lastNetwork = key
        event(RecorderEvent.NETWORK, key)
    }

    fun snapshot(): RecorderSnapshot {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            val run = recording ?: finished
            if (run != null) {
                val ended = run.endedAtElapsedMs.takeIf { run.end != null } ?: now
                return RecorderSnapshot(
                    enabled = true,
                    samples = run.samples.snapshot(now),
                    events = run.events.snapshot(now),
                    marks = run.marks.snapshot(),
                    recording = RecordingInfo(
                        startedAtWallMs = run.startedAtWallMs,
                        lengthMs = (ended - run.startedAtElapsedMs).coerceAtLeast(0L),
                        end = run.end
                    )
                )
            }
            return RecorderSnapshot(
                enabled = enabled,
                samples = samples?.snapshot(now),
                events = events?.snapshot(now).orEmpty()
            )
        }
    }

    private fun syncEnabled(isEnabled: Boolean): Boolean {
        val want = isEnabled || recordingOn
        if (want != enabled) {
            enabled = want
            if (!want) {
                stopListening()
                synchronized(lock) {
                    samples = null
                    events = null
                }
                lastCpuTicks = -1L
                tickGap.forget()
                heldUpMs = 0L
            }
        }
        if (want && !listening) startListening()
        return want
    }

    private fun startListening() {
        val context = appContext ?: return
        synchronized(lock) {
            if (samples == null) samples = liveSampleRing()
            if (events == null) events = EventRing()
        }
        listening = true
        MemoryPressure.register(context)
        MemoryPressure.addListener(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE, trimListener)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching { registerThermal(context) }
        PlaybackOutputWatch.start(context)
    }

    private fun stopListening(offMain: Boolean = false) {
        if (!listening) return
        listening = false
        lastNetwork = null
        MemoryPressure.removeListener(trimListener)
        PlaybackOutputWatch.stop()
        val context = appContext
        if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching { unregisterThermal(context, offMain) }
        thermalStatus = RECORDER_UNKNOWN
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun registerThermal(context: Context) {
        val power = context.getSystemService(PowerManager::class.java) ?: return
        val listener = PowerManager.OnThermalStatusChangedListener { status -> thermalStatus = status }
        power.addThermalStatusListener(Executor { it.run() }, listener)
        thermalListener = listener
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun unregisterThermal(context: Context, offMain: Boolean) {
        val listener = thermalListener as? PowerManager.OnThermalStatusChangedListener ?: return
        thermalListener = null
        val remove = { context.getSystemService(PowerManager::class.java)?.removeThermalStatusListener(listener); Unit }
        if (offMain) com.nuvio.tv.core.player.ExitSideWork.post("thermal listener", remove) else remove()
    }

    private fun collectPending() {
        val now = pendingTimeMs
        var cpu = RECORDER_UNKNOWN
        var rssKb = RECORDER_UNKNOWN
        val statLength = readInto("/proc/self/stat", statBuffer)
        if (statLength > 0 && ProcParsers.parseStat(statBuffer, statLength, statValues)) {
            if (lastCpuTicks >= 0L && now - lastCpuAtMs <= LONGEST_CPU_INTERVAL_MS) {
                cpu = ProcParsers.cpuTenths(statValues[0] - lastCpuTicks, clockTicks, now - lastCpuAtMs)
            }
            lastCpuTicks = statValues[0]
            lastCpuAtMs = now
            rssKb = (statValues[1] * pageKb).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        val runtime = Runtime.getRuntime()
        val javaKb = ((runtime.totalMemory() - runtime.freeMemory()) / 1024L).toInt()
        val nativeKb = (Debug.getNativeHeapAllocatedSize() / 1024L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val memLength = readInto("/proc/meminfo", memBuffer)
        val memAvailableKb = if (memLength > 0) ProcParsers.parseMemAvailableKb(memBuffer, memLength) else RECORDER_UNKNOWN
        val swapFreeKb = if (memLength > 0) ProcParsers.parseSwapFreeKb(memBuffer, memLength) else RECORDER_UNKNOWN
        val gcCount = runtimeStat("art.gc.gc-count")
        val gcMs = runtimeStat("art.gc.gc-time")
        val gcBlockingMs = runtimeStat("art.gc.blocking-gc-time")
        notePressure(now, cpu, gcCount, gcMs, gcBlockingMs)
        val extras = pendingExtras
        frameBuckets.drainInto(bucketScratch)
        val buckets = bucketScratch.takeIf { pendingFramesTimed }
        releaseTiming.drainInto(releaseScratch)
        val releases = releaseScratch.takeIf { pendingFramesTimed }
        screenTiming.drainInto(screenScratch)
        val onScreen = screenScratch.takeIf { pendingFramesTimed || pendingTunnelled == 1 }
        synchronized(lock) {
            samples?.add(
                timeMs = now,
                readyAheadMs = pendingReadyAheadMs,
                droppedFrames = pendingDropped,
                audioUnderruns = pendingUnderruns,
                ownCpuTenths = cpu,
                rssKb = rssKb,
                javaHeapKb = javaKb,
                nativeHeapKb = nativeKb,
                memAvailableKb = memAvailableKb,
                bufferCapKb = pendingBufferCapKb,
                thermalStatus = thermalStatus,
                loaderActive = pendingLoader,
                tunnelled = pendingTunnelled,
                playing = pendingPlaying,
                skippedFrames = extras.skippedFrames,
                frameLeadUs = extras.frameLeadUs,
                audioJitterAvgMs = extras.audioJitterAvgMs,
                audioJitterMaxMs = extras.audioJitterMaxMs,
                fillerCount = extras.fillerCount,
                audioPositionMs = extras.audioPositionMs,
                speedPercent = extras.speedPercent,
                connections = extras.connections,
                watchedMs = pendingWatchedMs,
                swapFreeKb = swapFreeKb,
                gcCount = gcCount,
                gcMs = gcMs,
                gcBlockingMs = gcBlockingMs,
                audioQueueMs = extras.audioQueueMs,
                busyFlags = extras.busyFlags,
                subtitleCues = pendingCues,
                subtitlePictureCues = pendingPictureCues,
                audioHeadMs = extras.audioHeadMs,
                audioLatencyMs = extras.audioLatencyMs,
                audioClockSource = extras.audioClockSource,
                audioWriteStalls = extras.audioWriteStalls,
                videoPath = extras.videoPath,
                pictureHolds = extras.pictureHolds,
                clockCorrections = extras.clockCorrections,
                pictureOffsetMs = extras.pictureOffsetMs,
                frameBuckets = buckets,
                releaseBuckets = releases,
                settling = pendingSettling
            )
            recording?.let { current ->
                current.samples.add(
                    timeMs = now,
                    readyAheadMs = pendingReadyAheadMs,
                    droppedFrames = pendingDropped,
                    audioUnderruns = pendingUnderruns,
                    ownCpuTenths = cpu,
                    rssKb = rssKb,
                    javaHeapKb = javaKb,
                    nativeHeapKb = nativeKb,
                    memAvailableKb = memAvailableKb,
                    bufferCapKb = pendingBufferCapKb,
                    thermalStatus = thermalStatus,
                    loaderActive = pendingLoader,
                    tunnelled = pendingTunnelled,
                    playing = pendingPlaying,
                    skippedFrames = extras.skippedFrames,
                    frameLeadUs = extras.frameLeadUs,
                    audioJitterAvgMs = extras.audioJitterAvgMs,
                    audioJitterMaxMs = extras.audioJitterMaxMs,
                    fillerCount = extras.fillerCount,
                    audioPositionMs = extras.audioPositionMs,
                    speedPercent = extras.speedPercent,
                    connections = extras.connections,
                    watchedMs = pendingWatchedMs,
                    swapFreeKb = swapFreeKb,
                    gcCount = gcCount,
                    gcMs = gcMs,
                    gcBlockingMs = gcBlockingMs,
                    audioQueueMs = extras.audioQueueMs,
                    busyFlags = extras.busyFlags,
                    subtitleCues = pendingCues,
                    subtitlePictureCues = pendingPictureCues,
                    audioHeadMs = extras.audioHeadMs,
                    audioLatencyMs = extras.audioLatencyMs,
                    audioClockSource = extras.audioClockSource,
                    audioWriteStalls = extras.audioWriteStalls,
                    videoPath = extras.videoPath,
                    pictureHolds = extras.pictureHolds,
                    clockCorrections = extras.clockCorrections,
                    pictureOffsetMs = extras.pictureOffsetMs,
                    frameBuckets = buckets,
                    releaseBuckets = releases,
                    screenTiming = onScreen,
                    settling = pendingSettling
                )
            }
        }
    }

    /**
     * Runs once a sample on the recorder's own thread. When the screen's ticks were held up since the last sample
     * ([noteTick]), the line says how long, how busy Arc was, what collections ran and whether the box was short of
     * memory in that time. Long collections and hard memory reclaim get lines of their own.
     */
    private fun notePressure(now: Long, cpu: Int, gcCount: Int, gcMs: Int, gcBlockingMs: Int) {
        val playing = pendingPlaying == 1
        val vmRead = SystemPressure.readText("/proc/vmstat", vmBuffer)?.let { SystemPressure.parseVmstat(it, vmNow) } == true
        val delta = if (vmRead) SystemPressure.deltas(vmBefore, vmNow) else null
        val gap = heldUpMs
        heldUpMs = 0L
        val gcAdded = if (lastGcMs >= 0 && gcMs >= lastGcMs) gcMs - lastGcMs else RECORDER_UNKNOWN
        val blockingAdded = if (lastGcBlockingMs >= 0 && gcBlockingMs >= lastGcBlockingMs) gcBlockingMs - lastGcBlockingMs else RECORDER_UNKNOWN
        if (gap > 0L) {
            event(
                RecorderEvent.HELD_UP,
                SystemPressure.heldUpLine(
                    gap, cpu, gcAdded, blockingAdded,
                    delta?.let(SystemPressure::reclaimText) ?: "reclaim=unknown",
                    SystemPressure.readText("/proc/pressure/memory", pressureBuffer)?.let(SystemPressure::parsePressure),
                    SystemPressure.readText("/proc/pressure/cpu", pressureBuffer)?.let(SystemPressure::parsePressure)
                )
            )
        } else if (playing && delta != null && SystemPressure.reclaimNotable(delta) &&
            now - lastReclaimLineAtMs >= SystemPressure.RECLAIM_LINE_EVERY_MS
        ) {
            lastReclaimLineAtMs = now
            event(RecorderEvent.MEMORY_RECLAIM, SystemPressure.reclaimText(delta))
        }
        val averageGc = SystemPressure.averageGcMs(lastGcCount, gcCount, lastGcMs, gcMs)
        if (averageGc >= SystemPressure.LONG_GC_MS) {
            event(RecorderEvent.LONG_GC, "ms=$averageGc count=${gcCount - lastGcCount} blockingMs=$blockingAdded")
        }
        if (vmRead) vmNow.copyInto(vmBefore)
        lastGcCount = gcCount
        lastGcMs = gcMs
        lastGcBlockingMs = gcBlockingMs
    }

    private fun runtimeStat(name: String): Int =
        runCatching { Debug.getRuntimeStat(name)?.toLongOrNull() }.getOrNull()
            ?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: RECORDER_UNKNOWN

    private fun readInto(path: String, buffer: ByteArray): Int = try {
        FileInputStream(path).use { it.read(buffer) }
    } catch (_: Exception) {
        -1
    }
}
