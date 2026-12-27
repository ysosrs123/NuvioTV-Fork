package com.nuvio.tv.data.repository

import android.content.Context
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.nuvio.tv.core.report.ReportBusy
import com.nuvio.tv.core.report.StackReadGuard
import java.io.File

/**
 * Android's own dump of a freeze is taken seconds late, often after the screen thread has moved on. This checks the
 * screen thread every second and, once it has not answered for [STALL_MS], saves where it is stuck while the freeze
 * is still on, so a freeze report can show it even though Android ends the app without warning.
 */
object ArcMainWatchdog {
    private const val FILE_NAME = "arc-stalls.txt"
    private const val PREVIOUS_NAME = "arc-stalls-previous.txt"
    private const val OLDER_NAME = "arc-stalls-older.txt"
    private const val CHECK_MS = 1_000L
    private const val STALL_MS = 2_000L
    private const val LOG_AFTER_MS = 4_000L
    private const val MAX_FRAMES = 40
    private const val KEPT = 3
    private const val LOG_LINES = 60
    private const val LOG_WAIT_MS = 1_000L
    private const val MATCH_BEFORE_MS = 60_000L
    private const val MATCH_AFTER_MS = 10_000L
    private const val OTHERS_EVERY_MS = 4_000L
    private const val THREAD_NAME = "arc-main-watchdog"
    private const val MB = 1024L * 1024L

    internal data class Stall(
        val startedAtMs: Long,
        val stuckMs: Long,
        val frames: List<String>,
        val log: List<String> = emptyList(),
        val screens: List<String> = emptyList(),
        val threads: List<String> = emptyList()
    )

    @Volatile private var files: List<File> = emptyList()
    @Volatile private var answeredAt = 0L
    private val kept = ArrayList<Stall>()

    fun start(context: Context) {
        if (files.isNotEmpty()) return
        val rotated = RunFiles.rotate(context.noBackupFilesDir, FILE_NAME, PREVIOUS_NAME, OLDER_NAME)
        files = rotated
        val target = rotated.first()
        val main = Handler(Looper.getMainLooper())
        val answer = Runnable { answeredAt = SystemClock.uptimeMillis() }
        Thread({ watch(target, main, answer) }, THREAD_NAME).apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    /**
     * Stalls of the run that froze at [exitMs], worst first: every stall saved by process [exitPid] when Android named
     * it (a freeze can start long before Android ends the app), else those from the minute before the exit.
     */
    fun linesFor(exitMs: Long, exitPid: Int = 0): List<String>? = linesFor(files, exitMs, exitPid)

    internal fun linesFor(targets: List<File>, exitMs: Long, exitPid: Int = 0): List<String>? {
        val texts = targets.map { runCatching { if (it.exists()) it.readText() else null }.getOrNull() }
        val pids = texts.map { it?.lineSequence()?.toList()?.let(RunFiles::pidOf) }
        val samePid = RunFiles.byPid(pids, exitPid)
        val stalls = if (samePid >= 0) {
            parse(texts[samePid].orEmpty()).filter { it.startedAtMs - exitMs <= MATCH_AFTER_MS }
        } else {
            parse(texts.filterIndexed { i, text -> text != null && !RunFiles.otherProcess(pids[i], exitPid) }.joinToString("\n"))
                .filter { exitMs - it.startedAtMs <= MATCH_BEFORE_MS && it.startedAtMs - exitMs <= MATCH_AFTER_MS }
        }
        if (stalls.isEmpty()) return null
        return stalls.sortedByDescending { it.stuckMs }.flatMapIndexed { index, stall ->
            buildList {
                add("--- Arc watchdog: screen thread stuck ${stall.stuckMs} ms (${index + 1} of ${stalls.size}) ---")
                addAll(stall.frames)
                addAll(stall.threads)
                if (stall.screens.isNotEmpty()) {
                    add(SCREENS_HEADER)
                    addAll(stall.screens)
                }
                if (stall.log.isNotEmpty()) {
                    add(ArcCrashFile.LOG_HEADER)
                    addAll(stall.log)
                }
            }
        }
    }

    internal const val SCREENS_HEADER = "--- Recent screens and playback ---"

    internal fun format(stalls: List<Stall>, pid: Int = 0): String = buildString {
        if (pid > 0) append(RunFiles.PID_PREFIX).append(pid).append('\n')
        stalls.forEach { stall ->
            append("stall=").append(stall.startedAtMs).append(' ').append(stall.stuckMs).append('\n')
            stall.frames.forEach { append("f ").append(it).append('\n') }
            stall.threads.forEach { append("t ").append(it).append('\n') }
            stall.screens.forEach { append("b ").append(it).append('\n') }
            stall.log.forEach { append("l ").append(it).append('\n') }
        }
    }

    internal fun parse(text: String): List<Stall> {
        val stalls = ArrayList<Stall>()
        var head: Pair<Long, Long>? = null
        val frames = ArrayList<String>()
        val log = ArrayList<String>()
        val screens = ArrayList<String>()
        val threads = ArrayList<String>()
        fun flush() {
            head?.let { (at, ms) -> stalls += Stall(at, ms, frames.toList(), log.toList(), screens.toList(), threads.toList()) }
            frames.clear()
            log.clear()
            screens.clear()
            threads.clear()
        }
        text.lineSequence().forEach { line ->
            when {
                line.startsWith("stall=") -> {
                    flush()
                    val parts = line.removePrefix("stall=").split(' ')
                    head = parts.getOrNull(0)?.toLongOrNull()?.let { at -> at to (parts.getOrNull(1)?.toLongOrNull() ?: 0L) }
                }
                line.startsWith("f ") -> frames += line.substring(2)
                line.startsWith("l ") -> log += line.substring(2)
                line.startsWith("b ") -> screens += line.substring(2)
                line.startsWith("t ") -> threads += line.substring(2)
            }
        }
        flush()
        return stalls
    }

    /** Keeps the worst [KEPT] stalls of this run; a stall still going on replaces its own earlier capture. */
    internal fun keep(list: MutableList<Stall>, stall: Stall) {
        list.removeAll { it.startedAtMs == stall.startedAtMs }
        list += stall
        list.sortByDescending { it.stuckMs }
        while (list.size > KEPT) list.removeAt(list.lastIndex)
    }

    private fun watch(target: File, main: Handler, answer: Runnable) {
        val memory = MemoryWork.Reader()
        while (true) {
            val askedAt = SystemClock.uptimeMillis()
            val gcBefore = runCatching { ArcStuckWaits.Gc.read(Debug::getRuntimeStat) }.getOrNull()
            val workBefore = runCatching { memory.read() }.getOrNull()
            noteHeap()
            main.postAtFrontOfQueue(answer)
            var startedWallMs = 0L
            var log: List<String> = emptyList()
            var frames: List<String> = emptyList()
            var others: List<String> = emptyList()
            var othersAtMs = 0L
            while (true) {
                runCatching { Thread.sleep(CHECK_MS) }
                if (answeredAt >= askedAt) break
                val stuckMs = SystemClock.uptimeMillis() - askedAt
                noteHeap()
                if (stuckMs < STALL_MS || Debug.isDebuggerConnected()) continue
                if (startedWallMs == 0L) startedWallMs = System.currentTimeMillis() - stuckMs
                if (log.isEmpty() && stuckMs >= LOG_AFTER_MS) {
                    log = runCatching { ArcLogTail.read(LOG_LINES, LOG_WAIT_MS) }.getOrDefault(emptyList())
                }
                val mainThread = Looper.getMainLooper().thread
                val state = mainThread.state
                val mayRead = StackReadGuard.mayRead()
                val stack = if (mayRead) mainThread.stackTrace.take(MAX_FRAMES) else emptyList()
                if (mayRead) frames = stack.map { "at $it" } else if (frames.isEmpty()) frames = listOf("stack ${StackReadGuard.SKIPPED}")
                if (mayRead && (othersAtMs == 0L || stuckMs - othersAtMs >= OTHERS_EVERY_MS)) {
                    others = runCatching { otherThreads(mainThread) }.getOrDefault(emptyList())
                    othersAtMs = stuckMs
                }
                val gcLine = runCatching {
                    val runtime = Runtime.getRuntime()
                    ArcStuckWaits.gcLine(
                        gcBefore,
                        ArcStuckWaits.Gc.read(Debug::getRuntimeStat),
                        (runtime.totalMemory() - runtime.freeMemory()) / MB,
                        runtime.maxMemory() / MB
                    )
                }.getOrNull()
                val threads = buildList {
                    add(ArcStuckWaits.mainLine(state, stack))
                    gcLine?.let { add(it) }
                    runCatching { MemoryWork.describe(workBefore, memory.read()) }.getOrNull()?.let { add("while stuck: $it") }
                    if (others.isNotEmpty()) {
                        add(ArcStuckWaits.HEADER)
                        addAll(others)
                    }
                }
                runCatching {
                    synchronized(kept) {
                        keep(kept, Stall(startedWallMs, stuckMs, frames, log, ArcBreadcrumbs.recent(), threads))
                        val temp = File(target.parentFile, "$FILE_NAME.tmp")
                        temp.writeText(format(kept, android.os.Process.myPid()))
                        temp.renameTo(target)
                    }
                }
            }
        }
    }

    private fun noteHeap() {
        val runtime = Runtime.getRuntime()
        HeapPeak.shared.note(
            (runtime.totalMemory() - runtime.freeMemory()) / MB,
            System.currentTimeMillis(),
            ReportBusy.flags(thumbnailsWorking = false)
        )
    }

    private fun otherThreads(mainThread: Thread): List<String> {
        val samples = Thread.getAllStackTraces().map { (thread, stack) ->
            ArcStuckWaits.Sample(thread.name, thread.state, stack.take(ArcStuckWaits.MAX_FRAMES))
        }
        return ArcStuckWaits.lines(ArcStuckWaits.chosen(samples, skip = setOf(mainThread.name, THREAD_NAME)))
    }
}
