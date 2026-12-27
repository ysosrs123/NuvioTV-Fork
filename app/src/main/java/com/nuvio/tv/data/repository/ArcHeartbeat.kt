package com.nuvio.tv.data.repository

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import com.nuvio.tv.core.player.MemoryPressure
import com.nuvio.tv.core.player.PlaybackMemoryFacts
import com.nuvio.tv.core.player.thumbnail.MemoryGovernor
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A small snapshot written once a minute: an app ended by Android for a freeze or for memory gets no last chance to
 * write, so the next report reads what the last minute looked like. One file per run, overwritten; three runs kept.
 */
object ArcHeartbeat {
    private const val FILE_NAME = "arc-heartbeat.txt"
    private const val PREVIOUS_NAME = "arc-heartbeat-previous.txt"
    private const val OLDER_NAME = "arc-heartbeat-older.txt"
    private const val KEPT_NAME = "arc-heartbeat-kept.txt"
    private const val EVERY_S = 60L
    private const val FIRST_AFTER_S = 15L
    private const val SAME_RUN_MAX_MS = 12L * 60 * 60 * 1000
    private const val TRIMS_KEPT = 10
    private const val SLOW_FRAME_MINUTES = 5
    private const val POOLS_SHOWN = 10
    private const val MATCH_BEFORE_MS = 150_000L
    private const val MATCH_AFTER_MS = 10_000L
    private const val PRESSURE_WRITE_GAP_MS = 20_000L
    private const val DETAIL_MOVE_MB = 48L
    private val MEMINFO_FIELDS = listOf("MemAvailable", "Cached", "SwapFree")
    private val PRESSURE_LEVELS = setOf(
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
        ComponentCallbacks2.TRIM_MEMORY_COMPLETE
    )
    internal const val HEADER = "--- Arc last minute before the exit ---"
    internal const val INTRO_PREFIX = "Intro: "
    private const val STEPS_PREFIX = "Start steps: "
    private const val GRAPHICS_KEPT = 10
    private val DETAIL_GRAPHICS = Regex("""^Memory detail: graphics (\d+) MB""")
    private val RUNNING_NUMBER = Regex("[-_ #]?\\d+$")

    @Volatile private var files: List<File> = emptyList()
    @Volatile private var kept: File? = null
    private val nativeTrend = NativeHeapTrend()
    @Volatile private var lastKeyAtMs = 0L
    @Volatile private var executor: java.util.concurrent.ScheduledExecutorService? = null
    private val trims = ArrayDeque<String>(TRIMS_KEPT)
    private var lastGcCount = -1L
    private var lastGcMs = -1L
    private val memory by lazy { MemoryWork.Reader() }
    private var lastWork: MemoryWork? = null
    @Volatile private var startedUpMs = 0L

    @Volatile private var playing: () -> Boolean = { false }
    @Volatile private var writeSoon: (() -> Unit)? = null
    @Volatile private var lastPressureWriteMs = 0L
    @Volatile private var lastWarningMs = 0L
    @Volatile private var fullWritten = false
    @Volatile private var freshReadings = false
    private var detailLine: String? = null
    private var detailAtMs = 0L
    private var detailNativeMb = 0L
    private val openFiles = OpenFilesReading(OpenFilesGuard::lines)
    @Volatile private var earlyWrites = 0
    @Volatile private var seenInFront = false
    private val INTRO_STEPS = setOf("intro_surface", "intro_started", "intro_fallback", "intro_finished")
    private val EARLY_WRITE_STEPS = setOf("activity_create", "first_frame", "prefs_ready", "home_composed", "home_content") + INTRO_STEPS
    // The memory breakdown walks the whole memory map, so an early write takes it only with no entrance on screen.
    private val EARLY_DETAIL_STEPS = setOf("home_content", "intro_finished")
    private val graphicsTrend = ArrayDeque<Long>(GRAPHICS_KEPT)

    fun isPlaying(): Boolean = runCatching(playing).getOrDefault(false)

    fun start(context: Context, isPlaying: () -> Boolean) {
        if (files.isNotEmpty()) return
        playing = isPlaying
        startedUpMs = SystemClock.uptimeMillis()
        val last = File(context.noBackupFilesDir, FILE_NAME)
        if (RunFront.replaceInPlace(runCatching { if (last.exists()) last.readLines() else null }.getOrNull())) {
            runCatching { last.delete() }
        }
        val rotated = RunFiles.rotate(context.noBackupFilesDir, FILE_NAME, PREVIOUS_NAME, OLDER_NAME)
        files = rotated
        kept = File(context.noBackupFilesDir, KEPT_NAME)
        val target = rotated.first()
        val app = context.applicationContext
        ArcSetupSize.attach(runCatching { File(app.applicationInfo.dataDir) }.getOrNull())
        MemoryPressure.register(app)
        MemoryPressure.addListener(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) { level -> noteTrim(level) }
        // A snapshot reads several /proc files (most of a second on a small box); the screen keeps the CPU first.
        val executor = Executors.newSingleThreadScheduledExecutor { r ->
            Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "arc-heartbeat")
                .apply { isDaemon = true }
        }
        this.executor = executor
        executor.scheduleWithFixedDelay({
            runCatching { write(app, target) }
            ArcCrashFile.reclaim()
            runCatching { AddressSpaceTrim.runIfDue(app, runCatching(playing).getOrDefault(false)) }
        }, FIRST_AFTER_S, EVERY_S, TimeUnit.SECONDS)
        writeSoon = { runCatching { executor.execute { runCatching { write(app, target) } } } }
        com.nuvio.tv.core.util.ColdSteps.onStep = { step ->
            if (step == "activity_create" && fullWritten) writeSoon?.invoke()
            if (fullWritten && step in EARLY_DETAIL_STEPS && introOffScreen(com.nuvio.tv.core.util.IntroRun.state)) {
                freshReadings = true
                writeSoon?.invoke()
            } else if (step in INTRO_STEPS && fullWritten) {
                runCatching { executor.execute { runCatching { patchIntro(target) } } }
            } else if (step in EARLY_WRITE_STEPS && !fullWritten && earlyWrites < EARLY_WRITE_STEPS.size &&
                beforeFirstSnapshot(startedUpMs, SystemClock.uptimeMillis())
            ) {
                earlyWrites++
                runCatching {
                    executor.execute {
                        runCatching { if (!fullWritten) writeEarly(target, step) else if (step in INTRO_STEPS) patchIntro(target) }
                    }
                }
            }
        }
    }

    /** Counted from Arc's screen, not the process: Android can start the process in the background long before it is opened. */
    internal fun beforeFirstSnapshot(startedUpMs: Long, nowUpMs: Long): Boolean = nowUpMs - startedUpMs < FIRST_AFTER_S * 1000

    private fun processUpMs(): Long = SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()

    /** A process started for the screen counts from its first moment, before its activity exists. */
    private fun seenInFrontNow(): Boolean {
        if (seenInFront) return true
        val visible = runCatching {
            ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }.importance <=
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
        }.getOrDefault(false)
        if (visible || MemoryPressure.inFront || com.nuvio.tv.core.util.ColdSteps.has("activity_create")) seenInFront = true
        return seenInFront
    }

    /** Before the first full snapshot: only how far the start got, so a freeze in the first seconds still has it. */
    private fun writeEarly(target: File, step: String) {
        val nowMs = SystemClock.elapsedRealtime()
        val nativeMb = Debug.getNativeHeapAllocatedSize() shr 20
        if (step in EARLY_DETAIL_STEPS && introOffScreen(com.nuvio.tv.core.util.IntroRun.state)) readDetail(nowMs, nativeMb)
        val lines = buildList {
            add("time=${System.currentTimeMillis()}")
            add("${RunFiles.PID_PREFIX}${android.os.Process.myPid()}")
            add("Written: ${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())}")
            add("Process up: ${processUpMs() / 1000} s")
            add("Native heap: $nativeMb MB")
            detailLine?.let { add(HeartbeatCadence.withAge(it, nowMs - detailAtMs)) }
            com.nuvio.tv.core.util.ColdSteps.line(com.nuvio.tv.core.util.ColdSteps.snapshot())?.let(::add)
            introLine(com.nuvio.tv.core.util.IntroRun.state)?.let(::add)
            if (seenInFrontNow()) add(RunFront.line(true))
        }
        val temp = File(target.parentFile, "$FILE_NAME.tmp")
        temp.writeText(lines.joinToString("\n"))
        temp.renameTo(target)
    }

    /** An entrance step after the first full snapshot: only the start steps and the intro line change, the rest stays. */
    private fun patchIntro(target: File) {
        val lines = target.takeIf { it.exists() }?.readLines()?.takeIf { it.firstOrNull()?.startsWith("time=") == true } ?: return
        val patched = withIntro(
            lines,
            introLine(com.nuvio.tv.core.util.IntroRun.state),
            com.nuvio.tv.core.util.ColdSteps.line(com.nuvio.tv.core.util.ColdSteps.snapshot())
        )
        val temp = File(target.parentFile, "$FILE_NAME.tmp")
        temp.writeText(patched.joinToString("\n"))
        temp.renameTo(target)
    }

    private fun readDetail(nowMs: Long, nativeMb: Long) {
        MemoryDetail.line()?.let {
            detailLine = it
            detailAtMs = nowMs
            detailNativeMb = nativeMb
            graphicsMb(it)?.let { mb ->
                if (graphicsTrend.size == GRAPHICS_KEPT) graphicsTrend.removeFirst()
                graphicsTrend.addLast(mb)
            }
        }
    }

    /** A strong memory warning writes the snapshot at once, so a low-memory exit has the box as it was moments before. */
    private fun writeAfterWarning(level: Int) {
        if (level !in PRESSURE_LEVELS) return
        val now = SystemClock.elapsedRealtime()
        if (lastPressureWriteMs != 0L && now - lastPressureWriteMs < PRESSURE_WRITE_GAP_MS) return
        lastPressureWriteMs = now
        freshReadings = true
        writeSoon?.invoke()
    }

    /**
     * The last snapshot of the run that ended at [exitMs]: the one written by process [exitPid] when Android named it,
     * else one written within the last couple of minutes before the exit.
     */
    fun linesFor(exitMs: Long, exitPid: Int = 0): List<String>? = linesFor(readable(), exitMs, exitPid)

    private fun readable(): List<File> = files + listOfNotNull(kept)

    /** A key or button press, for "last key N s ago". */
    fun noteKey() {
        lastKeyAtMs = SystemClock.elapsedRealtime()
    }

    /** Time since the last key or button press; [Long.MAX_VALUE] before the first one. */
    fun msSinceKey(): Long = lastKeyAtMs.let { if (it == 0L) Long.MAX_VALUE else SystemClock.elapsedRealtime() - it }

    /** Arc's screen came to the front or went to the back: the native heap at that moment, read off the screen thread. */
    fun noteFront(front: Boolean) {
        runCatching { executor?.execute { runCatching { nativeTrend.moved(front, Debug.getNativeHeapAllocatedSize() shr 20) } } }
    }

    /**
     * Copies the snapshot of an exit not reported yet aside, so later restarts do not rotate it out before the viewer
     * sends the report.
     */
    fun keep(exitMs: Long, exitPid: Int) {
        val target = kept ?: return
        runCatching {
            if (target.exists() && snapshotFor(listOf(target), exitMs, exitPid) != null) return
            val source = files.drop(1).firstOrNull { snapshotFor(listOf(it), exitMs, exitPid) != null } ?: return
            source.copyTo(target, overwrite = true)
        }
    }

    /** Why an exit has no snapshot: later runs replaced it, or none was written before the exit. */
    fun missingLine(exitMs: Long): String = missingLine(readable(), exitMs)

    internal fun missingLine(targets: List<File>, exitMs: Long): String {
        val times = targets.mapNotNull { target ->
            runCatching { if (target.exists()) target.useLines { it.firstOrNull() } else null }.getOrNull()
                ?.removePrefix("time=")?.toLongOrNull()
        }
        val why = if (times.isNotEmpty() && times.all { it > exitMs + MATCH_AFTER_MS }) "rotated out" else "not written"
        return "Last-minute snapshot: none ($why)"
    }

    internal fun linesFor(targets: List<File>, exitMs: Long, exitPid: Int = 0): List<String>? =
        snapshotFor(targets, exitMs, exitPid)?.let { listOf(HEADER) + it.lines }

    /** The snapshot [linesFor] reads, with the time it was written. */
    fun snapshotFor(exitMs: Long, exitPid: Int = 0): Snapshot? = snapshotFor(readable(), exitMs, exitPid)

    internal fun snapshotFor(targets: List<File>, exitMs: Long, exitPid: Int = 0): Snapshot? {
        val read = targets.map { target -> runCatching { if (target.exists()) target.readLines() else null }.getOrNull() }
        val times = read.map { lines -> lines?.firstOrNull()?.removePrefix("time=")?.toLongOrNull() }
        val pids = read.map { it?.let(RunFiles::pidOf) }
        val samePid = RunFiles.byPid(pids, exitPid)
        val index = samePid.takeIf { it >= 0 && times[it]?.let { at -> at - exitMs <= MATCH_AFTER_MS && exitMs - at <= SAME_RUN_MAX_MS } == true }
            ?: times.indices.indexOfFirst { i ->
                val at = times[i]
                at != null && !RunFiles.otherProcess(pids[i], exitPid) &&
                    (exitMs - at in 0..MATCH_BEFORE_MS || at - exitMs in 0..MATCH_AFTER_MS)
            }
        if (index < 0) return null
        val lines = read[index] ?: return null
        val at = times[index] ?: return null
        return Snapshot(at, lines.drop(1).filterNot { it.startsWith(RunFiles.PID_PREFIX) })
    }

    data class Snapshot(val writtenAtMs: Long, val lines: List<String>)

    private fun noteTrim(level: Int) {
        val isPlaying = runCatching(playing).getOrDefault(false)
        lastWarningMs = SystemClock.elapsedRealtime()
        val line = trimEntry(SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()), level, isPlaying, MemoryPressure.inFront)
        synchronized(trims) {
            if (trims.size == TRIMS_KEPT) trims.removeFirst()
            trims.addLast(line)
        }
        writeAfterWarning(level)
    }

    /** The buffer limit a warning cut moved, added to the latest warning. */
    fun noteWarningCut(beforeBytes: Long, afterBytes: Long) {
        synchronized(trims) {
            val last = trims.pollLast() ?: return
            trims.addLast(withCut(last, beforeBytes shr 20, afterBytes shr 20))
        }
    }

    /** Whether the TV was on, Arc's screen in front, and how long since the viewer last pressed a key. */
    internal fun screenLine(interactive: Boolean?, inFront: Boolean, lastKeyAgoMs: Long?): String =
        "Screen: ${when (interactive) { true -> "on"; false -> "off"; null -> "unknown" }}, " +
            "Arc in front ${if (inFront) "yes" else "no"}, " +
            (lastKeyAgoMs?.let { "last key ${it / 1000} s ago" } ?: "no key this run")

    internal fun trimEntry(time: String, level: Int, playing: Boolean, front: Boolean): String =
        "$time level=$level ${if (playing) "playing" else "idle"} ${if (front) "front" else "back"}"

    /** The kernel's own count of the box's memory: what it could hand out, the file cache, and free swap. */
    internal fun meminfoLine(meminfo: String?): String? {
        val kb = HashMap<String, Long>()
        meminfo?.lineSequence()?.forEach { line ->
            val name = line.substringBefore(':', "")
            if (name in MEMINFO_FIELDS) line.substringAfter(':').trim().substringBefore(' ').toLongOrNull()?.let { kb[name] = it }
        }
        if (kb.isEmpty()) return null
        return "Box meminfo: " + MEMINFO_FIELDS.joinToString(", ") { "$it ${kb[it]?.shr(10) ?: "?"} MB" }
    }

    internal fun introOffScreen(state: com.nuvio.tv.core.util.IntroRun.State?): Boolean = state == null || state.ended

    /** How the latest entrance went: `Intro: still mark (mali_utgard), ended`. */
    internal fun introLine(state: com.nuvio.tv.core.util.IntroRun.State?): String? {
        if (state == null) return null
        val reason = state.reason?.let { ReportText.rawLine(it, 60) }
        val what = when (state.stage) {
            com.nuvio.tv.core.util.IntroRun.Stage.Still -> "still mark (${reason ?: "unknown"})"
            com.nuvio.tv.core.util.IntroRun.Stage.Surface -> "surface made, no frame drawn yet"
            com.nuvio.tv.core.util.IntroRun.Stage.Playing -> "surface playing"
            com.nuvio.tv.core.util.IntroRun.Stage.Stopped -> "surface stopped (${reason ?: "unknown"}), still mark"
        }
        return "$INTRO_PREFIX$what, ${if (state.ended) "ended" else "on screen"}"
    }

    /** [lines] with the intro line after the start steps, both replaced when already there. */
    internal fun withIntro(lines: List<String>, intro: String?, steps: String?): List<String> {
        val out = lines.filterNot { it.startsWith(INTRO_PREFIX) }.toMutableList()
        val at = out.indexOfFirst { it.startsWith(STEPS_PREFIX) }
        if (steps != null) {
            if (at >= 0) out[at] = steps else out.add(steps)
        }
        if (intro != null) {
            val after = out.indexOfFirst { it.startsWith(STEPS_PREFIX) }
            if (after >= 0) out.add(after + 1, intro) else out.add(intro)
        }
        return out
    }

    internal fun graphicsMb(detail: String): Long? = DETAIL_GRAPHICS.find(detail)?.groupValues?.get(1)?.toLongOrNull()

    /** The graphics figure of each memory breakdown read this run, oldest first. */
    internal fun graphicsTrendLine(values: List<Long>): String? =
        values.takeIf { it.size >= 2 }?.joinToString(", ", prefix = "Graphics trend: ", postfix = " MB")

    internal fun withCut(entry: String, beforeMb: Long, afterMb: Long): String =
        if (entry.contains(" buffer ")) entry else "$entry buffer $beforeMb>$afterMb MB"

    /** Thread names without their running numbers, largest groups first. */
    internal fun pools(names: List<String>): String =
        names.groupingBy { it.replace(RUNNING_NUMBER, "").ifBlank { "unnamed" } }.eachCount()
            .entries.sortedByDescending { it.value }.take(POOLS_SHOWN)
            .joinToString(", ") { "${it.key} ${it.value}" }

    private fun threadNames(): List<String> {
        var group = Thread.currentThread().threadGroup
        while (group?.parent != null) group = group.parent
        val root = group ?: return emptyList()
        val all = arrayOfNulls<Thread>(root.activeCount() * 2 + 16)
        val n = root.enumerate(all, true)
        return all.take(n).mapNotNull { it?.name }
    }

    private fun write(context: Context, target: File) {
        val runtime = Runtime.getRuntime()
        val gcCount = Debug.getRuntimeStat("art.gc.gc-count")?.toLongOrNull() ?: -1L
        val gcMs = Debug.getRuntimeStat("art.gc.gc-time")?.toLongOrNull() ?: -1L
        val gcLine = if (lastGcCount >= 0 && gcCount >= 0) {
            "GC last minute: ${gcCount - lastGcCount} runs, ${gcMs - lastGcMs} ms"
        } else {
            "GC so far: $gcCount runs, $gcMs ms"
        }
        lastGcCount = gcCount
        lastGcMs = gcMs
        val work = memory.read()
        val workLine = MemoryWork.describe(lastWork, work)
        lastWork = work
        val am = context.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val meminfo = runCatching { File("/proc/meminfo").readText() }.getOrNull()
        val swap = meminfo?.let(MemoryGovernor::parseMeminfo)
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(PowerManager::class.java)?.currentThermalStatus?.toString() ?: "unknown"
        } else "unknown"
        val names = threadNames()
        val nowMs = SystemClock.elapsedRealtime()
        val fresh = freshReadings
        freshReadings = false
        val isPlaying = runCatching(playing).getOrDefault(false)
        val space = if (android.os.Process.is64Bit()) null else runCatching { AddressSpaceSample.read(nowMs, fresh) }.getOrNull()
        val lines = buildList {
            add("time=${System.currentTimeMillis()}")
            add("${RunFiles.PID_PREFIX}${android.os.Process.myPid()}")
            add("Written: ${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())}")
            add("Process up: ${(SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()) / 1000} s")
            add("Threads in process: ${names.size} Java, ${ArcCrashFile.processThreadCount() ?: "unknown"} total")
            add("Java heap: ${(runtime.totalMemory() - runtime.freeMemory()) shr 20} of ${runtime.maxMemory() shr 20} MB")
            val nativeMb = Debug.getNativeHeapAllocatedSize() shr 20
            nativeTrend.add(nativeMb)
            add("Native heap: $nativeMb MB")
            nativeTrend.line()?.let(::add)
            com.nuvio.tv.core.player.PlayerStrays.line()?.let(::add)
            ArcLiveScreens.line()?.let(::add)
            HeapPeak.shared.take()?.let(::add)
            add(gcLine)
            workLine?.let { add("Memory work since the last snapshot: $it") }
            add("Box memory: ${mem.availMem shr 20} MB free, low-memory line ${mem.threshold shr 20} MB, low=${mem.lowMemory}" +
                (swap?.let { ", swap free ${it.swapFreeMb} of ${it.swapTotalMb} MB" } ?: ""))
            meminfoLine(meminfo)?.let(::add)
            add("Thermal status: $thermal")
            val detailReadMs = detailLine?.let { detailAtMs }
            val detailDue = if (isPlaying) {
                HeartbeatCadence.dueWhilePlaying(
                    detailReadMs, detailNativeMb, nativeMb, nowMs, fresh, DETAIL_MOVE_MB, warned = lastWarningMs > detailAtMs
                )
            } else {
                HeartbeatCadence.due(detailReadMs, detailNativeMb, nativeMb, nowMs, fresh, DETAIL_MOVE_MB)
            }
            if (detailDue) readDetail(nowMs, nativeMb)
            detailLine?.let { add(HeartbeatCadence.withAge(it, nowMs - detailAtMs)) }
            graphicsTrendLine(graphicsTrend.toList())?.let(::add)
            AddressSpaceSample.mapsLine(space, nowMs)?.let(::add)
            AddressSpaceSample.kindsLine(space, nowMs)?.let(::add)
            runCatching { NativeMemoryItems.line(context, names) }.getOrNull()?.let(::add)
            addAll(openFiles.lines(isPlaying, nowMs, nativeMb, fresh, DETAIL_MOVE_MB, lastWarningMs))
            com.nuvio.tv.core.image.PictureMemoryRelease.lastReleaseLine(nowMs)?.let(::add)
            add("Playing: ${if (isPlaying) "yes" else "no"}")
            if (isPlaying) addAll(runCatching { PlaybackMemoryFacts.lines() }.getOrDefault(emptyList()))
            add("Threads: ${names.size} (${pools(names)})")
            addAll(ArcSetupSize.lines())
            com.nuvio.tv.core.usenet.UsenetEngineRuns.line()?.let(::add)
            synchronized(trims) { if (trims.isNotEmpty()) add("Memory warnings: ${trims.joinToString("; ")}") }
            add("Recent: ${ArcBreadcrumbs.recent().joinToString("; ")}")
            ArcSlowFrames.lines().takeLast(SLOW_FRAME_MINUTES).takeIf { it.isNotEmpty() }
                ?.let { add("Slow frames: ${it.joinToString("; ")}") }
            com.nuvio.tv.core.util.ColdSteps.line(com.nuvio.tv.core.util.ColdSteps.snapshot())?.let(::add)
            introLine(com.nuvio.tv.core.util.IntroRun.state)?.let(::add)
            add(RunFront.line(seenInFrontNow()))
            add(screenLine(
                interactive = runCatching { context.getSystemService(PowerManager::class.java)?.isInteractive }.getOrNull(),
                inFront = MemoryPressure.inFront,
                lastKeyAgoMs = lastKeyAtMs.takeIf { it > 0L }?.let { SystemClock.elapsedRealtime() - it }
            ))
        }
        val temp = File(target.parentFile, "$FILE_NAME.tmp")
        temp.writeText(lines.joinToString("\n"))
        temp.renameTo(target)
        fullWritten = true
    }
}

/** The native heap at each snapshot, oldest first, and at Arc's last moves to the front and to the back. */
internal class NativeHeapTrend(private val kept: Int = KEPT) {
    private val values = ArrayDeque<Long>(kept)
    @Volatile private var atFront = -1L
    @Volatile private var atBack = -1L

    @Synchronized
    fun add(mb: Long) {
        if (values.size == kept) values.removeFirst()
        values.addLast(mb)
    }

    fun moved(front: Boolean, mb: Long) {
        if (front) atFront = mb else atBack = mb
    }

    @Synchronized
    fun line(): String? {
        if (values.size < 2 && atFront < 0 && atBack < 0) return null
        return buildString {
            append("Native heap trend: ").append(values.joinToString(", ")).append(" MB")
            if (atFront >= 0) append("; at last to-front ").append(atFront).append(" MB")
            if (atBack >= 0) append("; at last to-back ").append(atBack).append(" MB")
        }
    }

    companion object {
        const val KEPT = 10
    }
}
