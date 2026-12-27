package com.nuvio.tv.data.repository

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.nuvio.tv.core.logging.redactLinksForLog
import java.io.File

/**
 * Android 11 keeps no crash record an app may read after a native crash, but the dead process's own log lines
 * (Fatal signal, abort message, the crash handler's backtrace) can still be in the log when Arc starts again. They
 * are read at once on the next start, before the small log ring turns over, and kept beside the exit for a report.
 */
object ArcDeadProcessLog {
    private const val DIR_NAME = "dead-process-logs"
    private const val FILES_KEPT = 4
    private const val EXITS_READ = 2
    private const val RECENT_MS = 7L * 24 * 60 * 60 * 1000
    private const val READ_LINES = 3_000
    private const val READ_TIMEOUT_MS = 2_000L
    private const val CAPTURE_WAIT_MS = 9_000L
    internal const val TAIL_LINES = 40
    internal const val TRAIL_LINES = 10
    internal const val MAX_BYTES = 16 * 1024
    private const val TIME_LENGTH = 18
    internal const val HEADER = "--- Android log of the crashed run ---"

    private val IMPORTANT = Regex(
        """Fatal signal|Abort message|backtrace:|/DEBUG|#\d{2,3} pc |signal \d+ \(|Cause:|pid: \d+, tid:|""" +
            """ F/|FORTIFY|CHECK failed|Runtime aborting|libc\s*:"""
    )

    /** The drawing code names the graphics driver's error in lines of its own just before it stops the process. */
    private val GL_ERROR = Regex("""\bGL error:""")
    private const val GL_ERRORS_KEPT = 10
    private val GL_ERROR_LINES = listOf("OpenGLRenderer:E", "*:S")

    private val DUMPED_THREAD = Regex("""^\S+ \S+ (F/[^(]*\(\s*\d+\)): .*"[^"]*" prio=\d+ tid=\d+ """)
    private val ABORTING_THREAD = Regex("""^\S+ \S+ (F/[^(]*\(\s*\d+\)): .*Aborting thread:""")

    private var dir: File? = null
    private val captured = java.util.concurrent.CountDownLatch(1)

    fun start(context: Context) {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.R) return
        val target = File(context.noBackupFilesDir, DIR_NAME)
        dir = target
        Thread({
            try {
                runCatching { captureNew(context, target) }
            } finally {
                captured.countDown()
            }
        }, "arc-dead-process-log").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }.start()
    }

    /** The kept lines for a native crash exit, or null when none were read. Waits for a read still running. */
    fun linesFor(exitMs: Long, pid: Int): List<String>? {
        val target = dir ?: return null
        runCatching { captured.await(CAPTURE_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }
        return linesFor(target, exitMs, pid)
    }

    internal fun linesFor(target: File, exitMs: Long, pid: Int): List<String>? = runCatching {
        File(target, fileName(exitMs, pid)).takeIf { it.isFile }?.readLines()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun captureNew(context: Context, target: File) {
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 8)
            .filter { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE && now - it.timestamp <= RECENT_MS }
            .sortedByDescending { it.timestamp }
            .take(EXITS_READ)
        if (exits.isEmpty()) return
        target.mkdirs()
        exits.forEach { exit ->
            val file = File(target, fileName(exit.timestamp, exit.pid))
            if (file.exists()) return@forEach
            val lines = (crashOf(readLog("crash"), exit.pid) + readLog("main", exit.pid) +
                readLog("main", exit.pid, GL_ERROR_LINES)).distinct().sortedBy { it.take(TIME_LENGTH) }
            val kept = pick(lines.map { it.redactLinksForLog() })
            if (kept.isNotEmpty()) file.writeText((listOf(HEADER) + kept).joinToString("\n"))
            else file.writeText("$HEADER\nno log lines of the crashed run were left")
        }
        prune(target)
    }

    /**
     * Android's crash handler is a process of its own, so its lines (cause, abort message, frames) carry its number and
     * name the crashed process only in their text. Picks both, and leaves out other crashes still in the log.
     */
    internal fun crashOf(lines: List<String>, pid: Int): List<String> {
        val crashed = Regex("""\bpid: $pid, tid: """)
        val writers = lines.filter { crashed.containsMatchIn(it) }
            .mapNotNullTo(HashSet<Int>()) { HANDLER.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        writers += pid
        return lines.filter { line -> WRITER.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { it in writers } == true }
    }

    private val WRITER = Regex("""^\S+ \S+ [A-Z]/.*?\(\s*(\d+)\): ?""")
    private val HANDLER = Regex("""^\S+ \S+ F/DEBUG\s*\(\s*(\d+)\):""")

    /** With [only] the whole buffer is searched for those tags; a thread dump alone can fill the last [READ_LINES]. */
    private fun readLog(buffer: String, pid: Int? = null, only: List<String> = emptyList()): List<String> {
        val lines = ArrayList<String>()
        val process = runCatching {
            ProcessBuilder(
                listOf("logcat", "-d", "-b", buffer, "-v", "time") +
                    (if (only.isEmpty()) listOf("-t", READ_LINES.toString()) else emptyList()) +
                    listOfNotNull(pid?.let { "--pid=$it" }) + only
            )
                .redirectErrorStream(true)
                .start()
        }.getOrNull() ?: return emptyList()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().useLines { seq -> seq.forEach { synchronized(lines) { lines += it } } }
            }
        }.apply { isDaemon = true; start() }
        reader.join(READ_TIMEOUT_MS)
        process.destroy()
        return synchronized(lines) { lines.filter { it.isNotBlank() && !it.startsWith("---------") && !it.startsWith("logcat:") } }
    }

    /**
     * Android dumps every thread when it stops a process, usually the one that stopped it first, and that one again at
     * the end with its error. Only the first and that last part are kept.
     */
    internal fun firstDumpedThread(lines: List<String>): List<String> {
        val threads = HashMap<String, Int>()
        return lines.filter { line ->
            ABORTING_THREAD.find(line)?.let { threads[it.groupValues[1]] = 0 }
            DUMPED_THREAD.find(line)?.let { threads.merge(it.groupValues[1], 1, Int::plus) }
            threads.none { (writer, seen) -> seen > 1 && line.startsWith(writer, TIME_LENGTH + 1) }
        }
    }

    /**
     * The graphics driver's errors first, then the crash lines, the last screens and the last lines of the run, each
     * text once, within [MAX_BYTES].
     */
    internal fun pick(all: List<String>, tail: Int = TAIL_LINES, maxBytes: Int = MAX_BYTES): List<String> {
        val lines = firstDumpedThread(all)
        val glErrors = lines.filter { GL_ERROR.containsMatchIn(it) }.distinctBy { it.drop(TIME_LENGTH) }.takeLast(GL_ERRORS_KEPT)
        val important = lines.filter { IMPORTANT.containsMatchIn(it) }
        val trail = lines.filter { ArcBreadcrumbs.LOG_TAG in it }.takeLast(TRAIL_LINES)
        val last = lines.asReversed().distinctBy { it.drop(TIME_LENGTH) }.take(tail).asReversed().filter { it !in important }
        val out = ArrayList<String>()
        var bytes = 0
        for (line in (glErrors + important + trail + last).distinct()) {
            val size = line.length + 1
            if (bytes + size > maxBytes) break
            out += line
            bytes += size
        }
        return out
    }

    internal fun fileName(exitMs: Long, pid: Int): String = "$exitMs-$pid.txt"

    internal fun prune(target: File, keep: Int = FILES_KEPT) {
        val files = target.listFiles { f -> f.isFile && f.name.endsWith(".txt") }?.sortedByDescending { it.name } ?: return
        files.drop(keep).forEach { runCatching { it.delete() } }
    }
}
