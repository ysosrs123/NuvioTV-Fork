package com.nuvio.tv.data.repository

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.build.IssueReports
import com.nuvio.tv.core.report.ProvenOutsideTally
import com.nuvio.tv.data.remote.dto.AppReportCrashDto
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.InputStream
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

enum class UnexpectedExitKind(val key: String) {
    Crash("crash"),
    NativeCrash("native_crash"),
    NotResponding("anr"),
    LowMemory("low_memory")
}

data class UnexpectedExit(
    val kind: UnexpectedExitKind,
    val reasonCode: Int,
    val importance: Int,
    val status: Int,
    val description: String?,
    val timestampMs: Long,
    val hasTrace: Boolean = false,
    val pid: Int = 0
)

internal data class ExitRecord(
    val reason: Int,
    val importance: Int,
    val status: Int,
    val description: String?,
    val timestampMs: Long,
    val pid: Int = 0
)

internal object ExitRules {
    const val RECENT_MS = 7L * 24 * 60 * 60 * 1000

    fun unexpected(record: ExitRecord): UnexpectedExit? {
        if (record.importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return null
        val kind = when (record.reason) {
            ApplicationExitInfo.REASON_CRASH -> UnexpectedExitKind.Crash
            ApplicationExitInfo.REASON_CRASH_NATIVE -> UnexpectedExitKind.NativeCrash
            ApplicationExitInfo.REASON_ANR -> UnexpectedExitKind.NotResponding
            ApplicationExitInfo.REASON_LOW_MEMORY -> UnexpectedExitKind.LowMemory
            else -> return null
        }
        return UnexpectedExit(
            kind, record.reason, record.importance, record.status, record.description, record.timestampMs, pid = record.pid
        )
    }

    /**
     * What an exit report carries when the viewer includes details: Arc's own capture first, then the facts, the last
     * snapshot and Android's trace. The facts always go, so a freeze Android kept no trace for still says which build,
     * which box and what happened in the minute before. A native crash puts Android's record before the snapshot: the
     * signal, the cause and the crashing frames are short, and the issue shows only the first lines.
     */
    fun traceLines(
        own: List<String>,
        facts: List<String>,
        heartbeat: List<String>,
        android: List<String>,
        nativeCrash: Boolean = false
    ): List<String> =
        ExitTrace.capped((if (nativeCrash) own + facts + android + heartbeat else own + facts + heartbeat + android).asSequence())

    /** Only Arc's very last exit is offered, and each one once. */
    fun forPrompt(records: List<ExitRecord>, handledMs: Long): UnexpectedExit? =
        records.maxByOrNull { it.timestampMs }?.let(::unexpected)?.takeIf { it.timestampMs > handledMs }

    /** Android 10 and older keep no exit records, so Arc's own crash file stands in for one. */
    fun savedCrash(savedAtMs: Long?, handledMs: Long): UnexpectedExit? =
        savedAtMs?.takeIf { it > handledMs }?.let {
            UnexpectedExit(
                UnexpectedExitKind.Crash, REASON_CRASH, ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND,
                status = 0, description = null, timestampMs = it, hasTrace = true
            )
        }

    private const val REASON_CRASH = 4

    /**
     * A low-memory exit while Arc sat idle and small: Arc's snapshot from just before the exit says nothing was
     * playing, Arc held under a fifth of the box's memory and under 350 MB, and its Java heap was well below its limit. The box ran short
     * as a whole, which a report can't fix, so the prompt stays quiet; Settings still offers the exit. Anything missing
     * or unreadable keeps the prompt.
     */
    fun boxShortWhileArcIdle(exit: UnexpectedExit, snapshot: ArcHeartbeat.Snapshot?, boxTotalMb: Long): Boolean {
        if (exit.kind != UnexpectedExitKind.LowMemory || snapshot == null || boxTotalMb <= 0L) return false
        if (exit.timestampMs - snapshot.writtenAtMs !in -SNAPSHOT_AFTER_EXIT_MS..SNAPSHOT_BEFORE_EXIT_MS) return false
        val lines = snapshot.lines
        if ("Playing: no" !in lines) return false
        val heap = lines.firstNotNullOfOrNull { JAVA_HEAP.matchEntire(it) } ?: return false
        val heapUsedMb = heap.groupValues[1].toLong()
        val heapMaxMb = heap.groupValues[2].toLong()
        if (heapMaxMb <= 0L || heapUsedMb * 100 >= heapMaxMb * IDLE_HEAP_MAX_PERCENT) return false
        val detail = currentDetail(lines)?.let { ARC_TOTAL.find(it) } ?: return false
        val arcMb = detail.groupValues[1].toLong() + detail.groupValues[2].toLong()
        if (picturesBig(lines, boxTotalMb)) return false
        return arcMb < minOf(boxTotalMb * IDLE_ARC_MAX_PERCENT / 100, IDLE_ARC_MAX_MB)
    }

    const val PICTURES_MAX_PERCENT = 8
    const val PICTURES_MAX_MB = 150L
    const val PICTURES_MAX_UNSIZED = 300
    private val PICTURES_COUNT = Regex("""^Picture buffers: (\d+)""")
    private val PICTURES_TOTAL = Regex("""^Picture buffers: .*\btotal (\d+) MB""")
    private val BUFFER_BUDGET = Regex("""\bbudget (\d+) MB""")
    private val BUFFER_HELD = Regex("""\bheld (\d+) of (\d+) MB""")

    /**
     * Picture buffers are graphics memory, which Arc's size may leave out on some boxes: over [PICTURES_MAX_MB] (or
     * [PICTURES_MAX_PERCENT] of a small box) of them is Arc's own load, whatever its size says. Where the box hides
     * their sizes, [PICTURES_MAX_UNSIZED] of them count as that much.
     */
    private fun picturesBig(lines: List<String>, boxTotalMb: Long): Boolean {
        val line = lines.firstOrNull { it.startsWith("Picture buffers: ") } ?: return false
        val total = PICTURES_TOTAL.find(line)?.groupValues?.get(1)?.toLongOrNull()
            ?: return (PICTURES_COUNT.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0) >= PICTURES_MAX_UNSIZED
        return total >= minOf(boxTotalMb * PICTURES_MAX_PERCENT / 100, PICTURES_MAX_MB)
    }

    /** The player's buffer held more than its own budget: Arc's fault, never the box's. */
    private fun bufferOverBudget(lines: List<String>): Boolean {
        val line = lines.firstOrNull { it.startsWith("Buffer: ") } ?: return false
        val budget = BUFFER_BUDGET.find(line)?.groupValues?.get(1)?.toLongOrNull() ?: return false
        val held = BUFFER_HELD.find(line)?.groupValues?.get(1)?.toLongOrNull() ?: return false
        return held > budget
    }

    const val SNAPSHOT_BEFORE_EXIT_MS = 120_000L
    private const val SNAPSHOT_AFTER_EXIT_MS = 10_000L
    const val IDLE_ARC_MAX_PERCENT = 20
    const val IDLE_ARC_MAX_MB = 350L
    const val IDLE_HEAP_MAX_PERCENT = 60
    private val JAVA_HEAP = Regex("""Java heap: (\d+) of (\d+) MB""")
    private val AGED_LINE = Regex("""\(read (\d+) s ago\)$""")

    /**
     * A detail line the snapshot reused from an earlier minute says too little about the moment of the exit, except
     * while a film plays: there one is read that seldom, and again when memory moves or Android warns.
     */
    private fun currentDetail(lines: List<String>): String? {
        val detail = lines.firstOrNull { it.startsWith("Memory detail:") } ?: return null
        val ageS = AGED_LINE.find(detail)?.let { it.groupValues[1].toLongOrNull() ?: return null } ?: return detail
        return detail.takeIf { "Playing: yes" in lines && ageS * 1000 <= HeartbeatCadence.MAX_AGE_PLAYING_MS }
    }

    private val ARC_TOTAL = Regex("""\btotal (\d+) MB, swapped (\d+) MB""")

    fun forSettings(records: List<ExitRecord>, reportedMs: Long, nowMs: Long): UnexpectedExit? =
        records.sortedByDescending { it.timestampMs }
            .firstNotNullOfOrNull(::unexpected)
            ?.takeIf { it.timestampMs > reportedMs && nowMs - it.timestampMs <= RECENT_MS }

    const val BOX_RUNTIME_CHECK = "box_runtime_crash"
    const val BOX_RUNTIME_MIN_CRASHES = 3
    private val RUNTIME_THREADS = listOf("HeapTaskDaemon", "Profile Saver", "ReferenceQueueD", "FinalizerDaemon")
    private val RUNTIME_ABORTS = listOf(Regex("Scudo ERROR: corrupted chunk header"), Regex("conversion on invalid type"))
    private val FRAME = Regex("""^#\d+ pc [0-9a-f]+\s+(\S+)(?: \((.*)\))?""")

    /**
     * A native crash that keeps happening inside Android's own runtime on this box, never in Arc's code or its
     * libraries: the crashing thread is one of the runtime's own, or the abort names a broken heap. With [nativeCrashes]
     * native crashes in the last week, it points at the box. The report still goes; the viewer only sees why.
     */
    fun boxRuntimeCrash(androidLines: List<String>, nativeCrashes: Int, ownLibraries: Set<String>): Boolean {
        if (nativeCrashes < BOX_RUNTIME_MIN_CRASHES || ownLibraries.isEmpty()) return false
        if (!onlyOtherFrames(androidLines, ownLibraries)) return false
        val thread = crashThread(androidLines)
        val abort = androidLines.firstOrNull { it.startsWith("Abort: ") }.orEmpty()
        return RUNTIME_THREADS.any { thread.startsWith(it) } || RUNTIME_ABORTS.any { it.containsMatchIn(abort) }
    }

    private fun crashThread(androidLines: List<String>): String =
        androidLines.firstOrNull { it.startsWith("Thread: ") }?.removePrefix("Thread: ")?.trim().orEmpty()

    /** The crash has frames, and none of them is in Arc's code or its libraries. */
    private fun onlyOtherFrames(androidLines: List<String>, ownLibraries: Set<String>): Boolean {
        if (ownLibraries.isEmpty()) return false
        val frames = androidLines.mapNotNull { FRAME.find(it) }
        if (frames.isEmpty()) return false
        return frames.none { frame ->
            val file = frame.groupValues[1]
            file in ownLibraries || file.startsWith("base.") || "com.nuvio" in frame.groupValues[2]
        }
    }

    const val FIRMWARE_THREAD = "dvfp-vsync"

    /**
     * A native crash on the Dolby Vision thread of Ugoos firmware, with no Arc frame anywhere. Arc never creates that
     * thread; the firmware runs it inside the app while its FEL setting is on.
     */
    fun firmwareCrash(
        androidLines: List<String>,
        ownLibraries: Set<String>,
        fingerprint: String?,
        display: String?,
        brand: String?,
        manufacturer: String?,
        model: String?,
    ): ExitFinding.FirmwareCrash? {
        val thread = crashThread(androidLines)
        if (!thread.startsWith(FIRMWARE_THREAD)) return null
        val ugoosBuild = listOf(fingerprint, display).any { it?.contains("eng.ugoos", ignoreCase = true) == true }
        val ugoosBox = brand.equals("UGOOS", ignoreCase = true) || manufacturer.equals("UGOOS", ignoreCase = true)
        if (!ugoosBuild && !ugoosBox) return null
        if (!onlyOtherFrames(androidLines, ownLibraries)) return null
        val testFirmware = ugoosBuild || fingerprint?.let { ":userdebug/" in it || "test-keys" in it } == true
        val name = model?.trim().orEmpty().let { if (it.startsWith("ugoos", ignoreCase = true)) it else "Ugoos $it".trim() }
        return ExitFinding.FirmwareCrash(FIRMWARE_THREAD, testFirmware, name)
    }

    const val NORMAL_HEAP_MAX_PERCENT = 75
    const val GROWTH_MAX_MB = 50L
    const val SHORT_SPARE_MB = 200L
    private val BOX_MEMORY = Regex("""Box memory: (\d+) MB free, low-memory line (\d+) MB, low=(true|false)""")
    private val NATIVE_TREND = Regex("""Native heap trend: ([\d, ]+) MB""")

    /**
     * A low-memory exit where Arc's snapshot from just before shows the box short of memory while Arc itself was
     * normal by the same measure as [boxShortWhileArcIdle] (its size with swap under a fifth of the box and under
     * [IDLE_ARC_MAX_MB]), its Java heap well below its limit, its native heap not growing over the last minutes, its
     * picture buffers modest and its player buffer within its own budget. Anything missing or unreadable finds
     * nothing. A finding is proof enough that the prompt stays quiet: a report can't fix a box that ran short.
     */
    fun lowMemoryArcNormal(exit: UnexpectedExit, snapshot: ArcHeartbeat.Snapshot?, boxTotalMb: Long): ExitFinding.LowMemory? {
        if (exit.kind != UnexpectedExitKind.LowMemory || snapshot == null || boxTotalMb <= 0L) return null
        if (exit.timestampMs - snapshot.writtenAtMs !in -SNAPSHOT_AFTER_EXIT_MS..SNAPSHOT_BEFORE_EXIT_MS) return null
        val lines = snapshot.lines
        val detail = currentDetail(lines)?.let { ARC_TOTAL.find(it) } ?: return null
        val arcMb = detail.groupValues[1].toLong() + detail.groupValues[2].toLong()
        if (arcMb >= minOf(boxTotalMb * IDLE_ARC_MAX_PERCENT / 100, IDLE_ARC_MAX_MB)) return null
        val heap = lines.firstNotNullOfOrNull { JAVA_HEAP.matchEntire(it) } ?: return null
        val heapUsedMb = heap.groupValues[1].toLong()
        val heapMaxMb = heap.groupValues[2].toLong()
        if (heapMaxMb <= 0L || heapUsedMb * 100 >= heapMaxMb * NORMAL_HEAP_MAX_PERCENT) return null
        val trend = lines.firstNotNullOfOrNull { NATIVE_TREND.find(it) }?.groupValues?.get(1)
            ?.split(',')?.mapNotNull { it.trim().toLongOrNull() }.orEmpty()
        if (trend.size >= 2 && trend.last() - trend.min() > GROWTH_MAX_MB) return null
        if (picturesBig(lines, boxTotalMb) || bufferOverBudget(lines)) return null
        val box = lines.firstNotNullOfOrNull { BOX_MEMORY.find(it) } ?: return null
        val spareMb = box.groupValues[1].toLong() - box.groupValues[2].toLong()
        if (box.groupValues[3] != "true" && spareMb >= SHORT_SPARE_MB) return null
        return ExitFinding.LowMemory(arcMb, boxTotalMb, spareMb.coerceAtLeast(0L))
    }
}

/** What Arc's own facts show about an exit it can't fix, for the check before a crash report is sent. */
sealed class ExitFinding(val key: String) {
    data class LowMemory(val arcMb: Long, val boxTotalMb: Long, val spareMb: Long) : ExitFinding("box_low_memory")
    data class FirmwareCrash(val thread: String, val testFirmware: Boolean, val boxName: String) : ExitFinding("firmware_crash")
}

/** What Android kept about how Arc last ended. Nothing is read until the app asks, and nothing leaves the box without Send. */
@Singleton
class ArcExitReports @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs by lazy { context.applicationContext.getSharedPreferences("issue_reports", Context.MODE_PRIVATE) }
    private val _promptEnabled = MutableStateFlow(true)
    val promptEnabled: StateFlow<Boolean> = _promptEnabled.asStateFlow()

    val androidTellsExits: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    suspend fun load() = withContext(Dispatchers.IO) {
        _promptEnabled.value = prefs.getBoolean(KEY_PROMPT_ENABLED, true)
    }

    fun setPromptEnabled(enabled: Boolean) {
        _promptEnabled.value = enabled
        prefs.edit().putBoolean(KEY_PROMPT_ENABLED, enabled).apply()
    }

    suspend fun exitToOffer(): UnexpectedExit? = withContext(Dispatchers.IO) {
        if (!IssueReports.available || !prefs.getBoolean(KEY_PROMPT_ENABLED, true)) return@withContext null
        val handled = maxOf(prefs.getLong(KEY_OFFERED_MS, 0L), prefs.getLong(KEY_REPORTED_MS, 0L))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext ExitRules.savedCrash(ArcCrashFile.savedAtMs(), handled)
        val records = exitInfos().map { it.toRecord() }
        ExitRules.forPrompt(records, prefs.getLong(KEY_REPORTED_MS, 0L))?.let { ArcHeartbeat.keep(it.timestampMs, it.pid) }
        val exit = ExitRules.forPrompt(records, handled) ?: return@withContext null
        if (exit.kind == UnexpectedExitKind.LowMemory) {
            val snapshot = ArcHeartbeat.snapshotFor(exit.timestampMs, exit.pid)
            val boxMb = boxTotalMb()
            val held = when {
                ExitRules.boxShortWhileArcIdle(exit, snapshot, boxMb) -> HELD_IDLE
                ExitRules.lowMemoryArcNormal(exit, snapshot, boxMb) != null -> HELD_SHORT
                else -> null
            }
            if (held != null) {
                markOffered(exit)
                ProvenOutsideTally.count(context, held)
                return@withContext null
            }
        }
        if (exit.kind == UnexpectedExitKind.Crash && ArcCrashFile.noArcFrames(ArcCrashFile.linesFor(exit.timestampMs))) {
            markOffered(exit)
            ProvenOutsideTally.count(context, HELD_NO_ARC_FRAMES)
            return@withContext null
        }
        exit.withTraceFlag()
    }

    private fun boxTotalMb(): Long = runCatching {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        info.totalMem shr 20
    }.getOrDefault(0L)

    suspend fun unreportedExit(): UnexpectedExit? = withContext(Dispatchers.IO) {
        if (!IssueReports.available) return@withContext null
        val reported = prefs.getLong(KEY_REPORTED_MS, 0L)
        val now = System.currentTimeMillis()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return@withContext ExitRules.savedCrash(ArcCrashFile.savedAtMs(), reported)?.takeIf { now - it.timestampMs <= ExitRules.RECENT_MS }
        }
        ExitRules.forSettings(exitInfos().map { it.toRecord() }, reported, now)?.withTraceFlag()
    }

    fun markOffered(exit: UnexpectedExit) = raise(KEY_OFFERED_MS, exit.timestampMs)

    fun markReported(exit: UnexpectedExit) = raise(KEY_REPORTED_MS, exit.timestampMs)

    /** Whether a native crash gets the "box itself" notice before sending: see [ExitRules.boxRuntimeCrash]. */
    suspend fun boxRuntimeCrash(exit: UnexpectedExit): Boolean = withContext(Dispatchers.IO) {
        if (exit.kind != UnexpectedExitKind.NativeCrash || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@withContext false
        runCatching {
            val lines = androidTrace(exit) ?: return@runCatching false
            ExitRules.boxRuntimeCrash(lines, recentExits()[UnexpectedExitKind.NativeCrash] ?: 0, ownLibraries())
        }.getOrDefault(false)
    }

    /** What Arc found for this exit before the report goes: see [ExitRules.lowMemoryArcNormal] and [ExitRules.firmwareCrash]. */
    suspend fun whatArcFound(exit: UnexpectedExit): ExitFinding? = withContext(Dispatchers.IO) {
        runCatching {
            when (exit.kind) {
                UnexpectedExitKind.LowMemory ->
                    ExitRules.lowMemoryArcNormal(exit, ArcHeartbeat.snapshotFor(exit.timestampMs, exit.pid), boxTotalMb())
                UnexpectedExitKind.NativeCrash -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@runCatching null
                    val lines = androidTrace(exit) ?: return@runCatching null
                    ExitRules.firmwareCrash(
                        lines, ownLibraries(), Build.FINGERPRINT, Build.DISPLAY, Build.BRAND, Build.MANUFACTURER, Build.MODEL
                    )
                }
                else -> null
            }
        }.getOrNull()
    }

    /** The native libraries inside Arc's own APK files. */
    private fun ownLibraries(): Set<String> {
        val info = context.applicationInfo
        val apks = listOfNotNull(info.sourceDir) + info.splitSourceDirs.orEmpty()
        val names = HashSet<String>()
        apks.forEach { path ->
            runCatching {
                java.util.zip.ZipFile(path).use { zip ->
                    zip.entries().asSequence().map { it.name }
                        .filter { it.startsWith("lib/") && it.endsWith(".so") }
                        .forEach { names += it.substringAfterLast('/') }
                }
            }
        }
        runCatching { java.io.File(info.nativeLibraryDir).list()?.let { names += it } }
        return names
    }

    suspend fun details(exit: UnexpectedExit, includeTrace: Boolean, checkShown: String? = null): AppReportCrashDto = withContext(Dispatchers.IO) {
        AppReportCrashDto(
            reason = exit.kind.key,
            reasonCode = exit.reasonCode,
            importance = exit.importance,
            status = exit.status,
            description = ReportText.clean(exit.description, EXIT_DESCRIPTION_MAX),
            exitedAtMs = exit.timestampMs,
            traceLines = if (includeTrace && exit.hasTrace) {
                readTrace(exit)?.let { lines -> listOfNotNull(checkShown?.let { "Check shown: $it, sent anyway" }) + lines }
            } else null,
            checkShown = checkShown
        )
    }

    private fun raise(key: String, timestampMs: Long) {
        if (timestampMs > prefs.getLong(key, 0L)) prefs.edit().putLong(key, timestampMs).apply()
    }

    private fun exitInfos(): List<ApplicationExitInfo> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return runCatching {
            context.getSystemService(ActivityManager::class.java)
                ?.getHistoricalProcessExitReasons(context.packageName, 0, EXIT_HISTORY)
                .orEmpty()
                .filter { it.processName == context.packageName }
        }.getOrDefault(emptyList())
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun ApplicationExitInfo.toRecord() = ExitRecord(reason, importance, status, description, timestamp, pid)

    /** The facts can always be sent, so every exit offers its details, whether or not a trace was kept. */
    private fun UnexpectedExit.withTraceFlag(): UnexpectedExit = copy(hasTrace = true)

    private fun readTrace(exit: UnexpectedExit): List<String>? {
        val facts = ExitFacts.lines(
            exit, BuildConfig.GIT_COMMIT, Build.FINGERPRINT, Build.VERSION.SECURITY_PATCH, recentExits(),
            ended = ArcBuildLog.at(exit.timestampMs),
            sender = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            gpu = runCatching { com.nuvio.tv.ui.brand.IntroSurfaceGuard.cachedGpu(context) }.getOrNull()
                .let { ExitFacts.gpuLine(it?.renderer, it?.vendor) }
        ) + listOfNotNull(exitSizeLine(exit), subreasonLine(exit), exitNoteLine(exit))
        val heartbeat = ArcHeartbeat.linesFor(exit.timestampMs, exit.pid) ?: listOf(ArcHeartbeat.missingLine(exit.timestampMs))
        val own = when (exit.kind) {
            UnexpectedExitKind.Crash -> ArcCrashFile.linesFor(exit.timestampMs).orEmpty()
            UnexpectedExitKind.NotResponding -> ArcMainWatchdog.linesFor(exit.timestampMs, exit.pid).orEmpty()
            else -> emptyList()
        }
        val android = when (exit.kind) {
            UnexpectedExitKind.NotResponding -> androidTrace(exit).orEmpty()
            UnexpectedExitKind.NativeCrash ->
                androidTrace(exit)?.takeIf { it.isNotEmpty() } ?: ArcDeadProcessLog.linesFor(exit.timestampMs, exit.pid).orEmpty()
            else -> emptyList()
        }
        val freeze = if (exit.kind == UnexpectedExitKind.NotResponding) ExitFacts.freezeLines(android) else emptyList()
        return ExitRules.traceLines(own, facts + freeze, heartbeat, android, nativeCrash = exit.kind == UnexpectedExitKind.NativeCrash)
            .takeIf { it.isNotEmpty() }
    }

    /** Arc's own size as Android last measured it before a low-memory exit. Other apps' sizes are not open to Arc. */
    private fun exitSizeLine(exit: UnexpectedExit): String? {
        if (exit.kind != UnexpectedExitKind.LowMemory || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val info = exitInfos().firstOrNull { it.timestamp == exit.timestampMs } ?: return null
        return ExitFacts.sizeLine(info.pss, info.rss)
    }

    /** Android's finer reason for the exit; only its own text shows it before Android 14. */
    private fun subreasonLine(exit: UnexpectedExit): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val info = exitInfos().firstOrNull { it.timestamp == exit.timestampMs } ?: return null
        return ExitFacts.subreasonLine(runCatching { info.toString() }.getOrNull())
    }

    /** What Arc noted as running when the run ended, such as the subtitle sync decoder. */
    private fun exitNoteLine(exit: UnexpectedExit): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val info = exitInfos().firstOrNull { it.timestamp == exit.timestampMs } ?: return null
        return ArcExitNote.line(runCatching { info.processStateSummary }.getOrNull())
    }

    private fun androidTrace(exit: UnexpectedExit): List<String>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val info = exitInfos().firstOrNull { it.timestamp == exit.timestampMs } ?: return null
        return runCatching {
            info.traceInputStream?.use { stream ->
                if (exit.kind == UnexpectedExitKind.NativeCrash) ExitTrace.nativeLines(stream) else ExitTrace.textLines(stream)
            }
        }.getOrNull()
    }

    private fun recentExits(): Map<UnexpectedExitKind, Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyMap()
        val since = System.currentTimeMillis() - ExitRules.RECENT_MS
        return exitInfos().map { it.toRecord() }.filter { it.timestampMs >= since }
            .mapNotNull(ExitRules::unexpected).groupingBy { it.kind }.eachCount()
    }

    private companion object {
        const val KEY_PROMPT_ENABLED = "exit_prompt_enabled"
        const val KEY_OFFERED_MS = "exit_offered_ms"
        const val KEY_REPORTED_MS = "exit_reported_ms"
        const val EXIT_HISTORY = 16
        const val EXIT_DESCRIPTION_MAX = 500
        const val HELD_IDLE = "box_low_memory_idle"
        const val HELD_SHORT = "box_low_memory"
        const val HELD_NO_ARC_FRAMES = "crash_no_arc_code"
    }
}

internal object ExitTrace {
    const val MAX_BYTES = 200 * 1024
    private const val LINE_MAX = 2_000
    private const val RAW_TEXT_MAX = 2L * 1024 * 1024

    fun textLines(input: InputStream): List<String> =
        capped(ordered(LimitedStream(input, RAW_TEXT_MAX).bufferedReader(Charsets.UTF_8).readLines()).asSequence())

    private val THREAD_HEADER = Regex("""^"[^"]*".* tid=\d+""")
    private val IDLE_STATE = Regex(""" tid=\d+ (Waiting|TimedWaiting|Sleeping|Native|WaitingInMainSignalCatcherLoop)(\s|$)""")
    private val NATIVE_STATE = Regex(""" tid=\d+ Native(\s|$)""")
    private val DRAWING_THREAD = Regex("""^"(RenderThread|hwuiTask\d*|GPU completion|ExoPlayer:FrameReleaseChoreographer)"""")

    /**
     * An ANR dump with the main thread first, then threads in Arc's own code, then other busy threads, then the
     * threads that were waiting: those in native code first (one of them may hold the lock the screen waits for, as in
     * a driver call), the rest last, so the size cap cuts from the least useful end. The threads that draw the screen
     * count as busy even while they wait in native code: a stuck frame is usually waiting on one of them.
     */
    fun ordered(lines: List<String>): List<String> {
        val firstThread = lines.indexOfFirst { THREAD_HEADER.containsMatchIn(it) }
        if (firstThread < 0) return lines
        val blocks = ArrayList<List<String>>()
        var start = firstThread
        for (i in firstThread + 1..lines.size) {
            if (i == lines.size || THREAD_HEADER.containsMatchIn(lines[i])) {
                blocks += lines.subList(start, i)
                start = i
            }
        }
        val main = blocks.filter { it.first().startsWith("\"main\"") }
        val rest = blocks - main.toSet()
        val app = rest.filter { block -> block.any { "com.nuvio." in it } }
        val others = rest - app.toSet()
        val idle = others.filter { IDLE_STATE.containsMatchIn(it.first()) && !DRAWING_THREAD.containsMatchIn(it.first()) }
        val busy = others - idle.toSet()
        val inNative = idle.filter { NATIVE_STATE.containsMatchIn(it.first()) }
        val resting = idle - inNative.toSet()
        return lines.subList(0, firstThread) + (main + app + busy + inNative + resting).flatten()
    }

    /** Android 12 and newer keeps a native crash as a binary record, so only its named fields are read, never its memory. */
    fun nativeLines(input: InputStream): List<String> = capped(TombstoneRecord.lines(input.buffered()).asSequence())

    fun capped(lines: Sequence<String>): List<String> {
        val kept = ArrayList<String>()
        var used = 0
        for (line in lines) {
            val clean = cleanLine(line) ?: continue
            val size = clean.toByteArray(Charsets.UTF_8).size + 1
            if (used + size > MAX_BYTES) break
            used += size
            kept += clean
        }
        return kept
    }

    /**
     * Every line is cleaned like a recorded event, so Arc's own log lines lose media-server names too. A thread's own
     * name is kept as it is: names such as DefaultDispatcher-worker-12 looked like keys to the cleaner.
     */
    fun cleanLine(line: String): String? {
        val end = if (line.startsWith('"')) line.indexOf('"', 1) else -1
        val name = if (end > 0) line.substring(0, end + 1) else null
        if (name == null || "://" in name || '@' in name) return ReportText.eventLine(line, LINE_MAX)
        val rest = ReportText.eventLine(line.substring(end + 1), LINE_MAX).orEmpty()
        return (if (rest.isEmpty()) name else "$name $rest").take(LINE_MAX)
    }

    private class LimitedStream(private val source: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            if (left <= 0) return -1
            return source.read().also { if (it >= 0) left -= 1 }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (left <= 0) return -1
            return source.read(buffer, offset, minOf(length.toLong(), left).toInt()).also { if (it > 0) left -= it }
        }
    }
}

/** Reads tombstone.proto fields one at a time from the stream, so a large record is skipped over and never held in memory. */
internal object TombstoneRecord {
    private const val FIELD_TID = 6
    private const val FIELD_SIGNAL = 10
    private const val FIELD_ABORT = 14
    private const val FIELD_CAUSES = 15
    private const val FIELD_THREADS = 16
    private const val FIELD_LOG_BUFFERS = 18
    private const val FIELD_MAX_BYTES = 512 * 1024
    private const val FRAMES_MAX = 96
    private const val CAUSES_MAX = 4
    private const val LOG_LINES_KEPT = 40
    private const val LOG_MESSAGE_MAX = 300
    private const val BUILD_IDS_MAX = 6
    private const val OWN_LIBRARY = "com.nuvio"
    private val PRIORITIES = mapOf(2L to 'V', 3L to 'D', 4L to 'I', 5L to 'W', 6L to 'E', 7L to 'F')

    /**
     * The signal and fault address, Android's own reading of the cause, the abort message, the crashing thread and,
     * last, the crashing process's final log lines: a native crash carries no other log.
     */
    fun lines(input: InputStream): List<String> {
        val out = ArrayList<String>()
        val causes = ArrayList<String>()
        val logs = ArrayList<String>()
        val reader = Proto(input)
        var tid = 0L
        var thread: List<String>? = null
        runCatching {
            while (true) {
                val (field, wire) = reader.tag() ?: break
                when {
                    field == FIELD_TID && wire == Proto.VARINT -> tid = reader.varint()
                    field == FIELD_SIGNAL && wire == Proto.BYTES -> reader.message()?.let { signalLines(it) }?.let(out::addAll)
                    field == FIELD_ABORT && wire == Proto.BYTES -> reader.message()?.let { "Abort: ${String(it, Charsets.UTF_8)}" }?.let(out::add)
                    field == FIELD_CAUSES && wire == Proto.BYTES && causes.size < CAUSES_MAX ->
                        reader.message()?.let { causeLine(it) }?.let(causes::add)
                    field == FIELD_THREADS && wire == Proto.BYTES && thread == null -> reader.message()?.let { threadLines(it, tid) }?.let { thread = it }
                    field == FIELD_LOG_BUFFERS && wire == Proto.BYTES -> reader.message()?.let { logLines(it) }?.let(logs::addAll)
                    else -> reader.skip(wire)
                }
            }
        }
        out.addAll(causes)
        thread?.let(out::addAll)
        if (logs.isNotEmpty()) {
            out += "--- Process log before the crash ---"
            out.addAll(logs)
        }
        return out
    }

    private fun signalLines(bytes: ByteArray): List<String> {
        var number = 0L
        var name = ""
        var code = 0L
        var codeName = ""
        var hasFaultAddress = false
        var faultAddress = 0L
        each(bytes) { reader, field, wire ->
            when {
                field == 1 && wire == Proto.VARINT -> number = reader.varint()
                field == 2 && wire == Proto.BYTES -> name = reader.text()
                field == 3 && wire == Proto.VARINT -> code = reader.varint()
                field == 4 && wire == Proto.BYTES -> codeName = reader.text()
                field == 8 && wire == Proto.VARINT -> hasFaultAddress = reader.varint() != 0L
                field == 9 && wire == Proto.VARINT -> faultAddress = reader.varint()
                else -> reader.skip(wire)
            }
        }
        return listOfNotNull(
            "Signal $number ($name), code $code ($codeName)",
            if (hasFaultAddress) String.format(Locale.ROOT, "Fault address: 0x%x", faultAddress) else null
        )
    }

    /** Android's own words, such as "null pointer dereference" or a use after free found by the memory checker. */
    private fun causeLine(bytes: ByteArray): String? {
        var text = ""
        each(bytes) { reader, field, wire ->
            if (field == 1 && wire == Proto.BYTES) text = reader.text() else reader.skip(wire)
        }
        return text.takeIf { it.isNotBlank() }?.let { "Cause: $it" }
    }

    /** The last [LOG_LINES_KEPT] lines of one log buffer, "10:22:33.123 W/Tag: message". */
    private fun logLines(bytes: ByteArray): List<String> {
        var name = ""
        val kept = ArrayDeque<String>(LOG_LINES_KEPT)
        each(bytes) { reader, field, wire ->
            when {
                field == 1 && wire == Proto.BYTES -> name = reader.text()
                field == 2 && wire == Proto.BYTES -> reader.message()?.let { logLine(it) }?.let {
                    if (kept.size == LOG_LINES_KEPT) kept.removeFirst()
                    kept.addLast(it)
                }
                else -> reader.skip(wire)
            }
        }
        val prefix = if (name.isBlank() || name == "main") "" else "[$name] "
        return kept.map { prefix + it }
    }

    private fun logLine(bytes: ByteArray): String? {
        var time = ""
        var priority = 0L
        var tag = ""
        var message = ""
        each(bytes) { reader, field, wire ->
            when {
                field == 1 && wire == Proto.BYTES -> time = reader.text()
                field == 4 && wire == Proto.VARINT -> priority = reader.varint()
                field == 5 && wire == Proto.BYTES -> tag = reader.text()
                field == 6 && wire == Proto.BYTES -> message = reader.text()
                else -> reader.skip(wire)
            }
        }
        if (message.isBlank() && tag.isBlank()) return null
        val clock = time.substringAfterLast(' ')
        val text = message.replace('\n', ' ').trim().take(LOG_MESSAGE_MAX)
        return "$clock ${PRIORITIES[priority] ?: '?'}/$tag: $text"
    }

    private fun threadLines(entry: ByteArray, tid: Long): List<String>? {
        var key = 0L
        var body: ByteArray? = null
        each(entry) { reader, field, wire ->
            when {
                field == 1 && wire == Proto.VARINT -> key = reader.varint()
                field == 2 && wire == Proto.BYTES -> body = reader.message()
                else -> reader.skip(wire)
            }
        }
        if (key != tid) return null
        val lines = ArrayList<String>()
        var name = ""
        val frames = ArrayList<String>()
        val notes = ArrayList<String>()
        val buildIds = LinkedHashMap<String, String>()
        body?.let { thread ->
            each(thread) { reader, field, wire ->
                when {
                    field == 2 && wire == Proto.BYTES -> name = reader.text()
                    field == 4 && wire == Proto.BYTES && frames.size < FRAMES_MAX ->
                        reader.message()?.let { frames += frameLine(frames.size, it, buildIds) }
                    field == 7 && wire == Proto.BYTES -> reader.text().takeIf { it.isNotBlank() }?.let { notes += "Note: $it" }
                    else -> reader.skip(wire)
                }
            }
        }
        lines += "Thread: $name"
        lines += notes
        lines += frames
        buildIds.entries.take(BUILD_IDS_MAX).forEach { lines += "Build id: ${it.key} ${it.value}" }
        return lines
    }

    private fun frameLine(index: Int, bytes: ByteArray, buildIds: MutableMap<String, String>): String {
        var relPc = 0L
        var function = ""
        var offset = 0L
        var file = ""
        var buildId = ""
        each(bytes) { reader, field, wire ->
            when {
                field == 1 && wire == Proto.VARINT -> relPc = reader.varint()
                field == 4 && wire == Proto.BYTES -> function = reader.text()
                field == 5 && wire == Proto.VARINT -> offset = reader.varint()
                field == 6 && wire == Proto.BYTES -> file = reader.text()
                field == 8 && wire == Proto.BYTES -> buildId = reader.text()
                else -> reader.skip(wire)
            }
        }
        val library = file.substringAfterLast('/')
        if (buildId.isNotBlank() && OWN_LIBRARY in file) buildIds.putIfAbsent(library, buildId)
        val named = if (function.isBlank()) "" else " ($function+$offset)"
        return String.format(Locale.ROOT, "#%02d pc %016x  %s%s", index, relPc, library, named)
    }

    private inline fun each(bytes: ByteArray, onField: (Proto, Int, Int) -> Unit) {
        val reader = Proto(ByteArrayInputStream(bytes))
        try {
            while (true) {
                val (field, wire) = reader.tag() ?: break
                onField(reader, field, wire)
            }
        } catch (_: EOFException) {
        }
    }

    private class Proto(private val input: InputStream) {
        fun tag(): Pair<Int, Int>? {
            val first = input.read()
            if (first < 0) return null
            val value = varint(first)
            return (value ushr 3).toInt() to (value and 7).toInt()
        }

        fun varint(): Long = varint(input.read())

        private fun varint(firstByte: Int): Long {
            var byte = firstByte
            var shift = 0
            var value = 0L
            while (true) {
                if (byte < 0 || shift > 63) throw EOFException()
                value = value or ((byte and 0x7f).toLong() shl shift)
                if (byte and 0x80 == 0) return value
                shift += 7
                byte = input.read()
            }
        }

        fun message(): ByteArray? {
            val length = varint()
            if (length < 0 || length > FIELD_MAX_BYTES) {
                drop(length)
                return null
            }
            val bytes = ByteArray(length.toInt())
            var read = 0
            while (read < bytes.size) {
                val count = input.read(bytes, read, bytes.size - read)
                if (count < 0) throw EOFException()
                read += count
            }
            return bytes
        }

        fun text(): String = message()?.let { String(it, Charsets.UTF_8) }.orEmpty()

        fun skip(wire: Int) {
            when (wire) {
                VARINT -> varint()
                FIXED64 -> drop(8)
                BYTES -> drop(varint())
                FIXED32 -> drop(4)
                else -> throw EOFException()
            }
        }

        private fun drop(count: Long) {
            if (count < 0) throw EOFException()
            var left = count
            while (left > 0) {
                val skipped = input.skip(left)
                if (skipped > 0) {
                    left -= skipped
                } else {
                    if (input.read() < 0) throw EOFException()
                    left -= 1
                }
            }
        }

        companion object {
            const val VARINT = 0
            const val FIXED64 = 1
            const val BYTES = 2
            const val FIXED32 = 5
        }
    }
}

/** A few lines at the top of every crash and freeze report: which build, which Android, how often Arc ended lately. */
internal object ExitFacts {
    private val SIGNALS = mapOf(
        4 to "SIGILL", 5 to "SIGTRAP", 6 to "SIGABRT", 7 to "SIGBUS", 8 to "SIGFPE", 9 to "SIGKILL", 11 to "SIGSEGV", 13 to "SIGPIPE"
    )

    private val SUBREASON = Regex("""\bsubreason=(\d+)(?: \(([A-Z0-9_ ]+)\))?""")

    fun subreasonLine(exitInfoText: String?): String? {
        val match = exitInfoText?.let { SUBREASON.find(it) } ?: return null
        val name = match.groupValues[2].takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        return "Android exit subreason: ${match.groupValues[1]}$name"
    }

    private val DUMPED_AT = Regex("""dumping pid: \d+ at (\d+)""")
    private val MAIN_THREAD = Regex("""^"main" .*tid=1\b""")
    private val SCHEDSTAT = Regex("""schedstat=\( (\d+) (\d+) \d+ \)""")

    /** From Android's own dump: how long the box was on, and whether the screen thread ran or waited for a free processor. */
    fun freezeLines(android: List<String>): List<String> = buildList {
        android.firstNotNullOfOrNull { DUMPED_AT.find(it) }?.let { add("Box up at the freeze: ${it.groupValues[1].toLong() / 1000} s") }
        val main = android.indexOfFirst { MAIN_THREAD.containsMatchIn(it) }
        if (main < 0) return@buildList
        val stat = android.drop(main).take(MAIN_HEADER_LINES).firstNotNullOfOrNull { SCHEDSTAT.find(it) } ?: return@buildList
        fun seconds(ns: String) = String.format(Locale.ROOT, "%.1f", ns.toLong() / 1e9)
        add("Screen thread since the start: ran ${seconds(stat.groupValues[1])} s, waited ${seconds(stat.groupValues[2])} s for a free processor")
    }

    private const val MAIN_HEADER_LINES = 8

    /** The GPU as Android named it when Arc last read it; a report never reads it anew. */
    fun gpuLine(renderer: String?, vendor: String?): String {
        val name = renderer?.let { ReportText.rawLine(it, GPU_NAME_MAX) } ?: return "GPU: unknown (not read yet)"
        val maker = vendor?.let { ReportText.rawLine(it, GPU_NAME_MAX) }?.takeUnless { name.contains(it, ignoreCase = true) }
        return "GPU: $name" + (maker?.let { ", $it" } ?: "")
    }

    private const val GPU_NAME_MAX = 80

    fun sizeLine(pssKb: Long, rssKb: Long): String? {
        if (pssKb <= 0L && rssKb <= 0L) return null
        fun mb(kb: Long) = if (kb > 0L) "${kb shr 10} MB" else "unknown"
        return "Arc size at the exit: ${mb(pssKb)} PSS, ${mb(rssKb)} resident"
    }

    fun lines(
        exit: UnexpectedExit,
        commit: String,
        fingerprint: String?,
        securityPatch: String?,
        recent: Map<UnexpectedExitKind, Int>,
        ended: ArcBuildLog.Entry? = null,
        sender: String = "",
        gpu: String? = null
    ): List<String> = buildList {
        add("--- Arc facts ---")
        val other = ended?.takeIf { it.commit != commit || (sender.isNotEmpty() && it.label != sender) }
        add("Build commit: ${(other?.commit ?: commit).ifBlank { "unknown" }}")
        if (other != null) add("Ended on: ${other.label}, report sent from $sender")
        add("Android build: ${fingerprint ?: "unknown"}, security patch ${securityPatch ?: "unknown"}")
        gpu?.let(::add)
        if (exit.kind == UnexpectedExitKind.NativeCrash) {
            add("Signal: ${SIGNALS[exit.status] ?: "unknown"} (${exit.status})")
        }
        if (recent.isNotEmpty()) {
            add("Unexpected exits in the last 7 days: " + UnexpectedExitKind.entries.filter { (recent[it] ?: 0) > 0 }
                .joinToString(", ") { "${it.key} ${recent[it]}" })
        }
    }
}
