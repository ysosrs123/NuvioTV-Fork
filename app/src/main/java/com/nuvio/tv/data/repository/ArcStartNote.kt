package com.nuvio.tv.data.repository

import android.app.job.JobScheduler
import android.content.Context
import android.os.Build
import android.os.Process

/**
 * One line about how this run began, for a freeze or crash in its first seconds: how long the box had been on, how long
 * Android took to start Arc, and which of Arc's background jobs Android was starting at that moment.
 */
object ArcStartNote {
    fun start(context: Context) {
        Thread({ runCatching { ArcBreadcrumbs.note(read(context)) } }, "arc-start-note").apply { isDaemon = true }.start()
    }

    private fun read(context: Context): String {
        val startedMs = Process.getStartElapsedRealtime()
        val askedMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Process.getStartRequestedElapsedRealtime() else null
        return line(startedMs, askedMs, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startingJobs(context) else null)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun startingJobs(context: Context): List<String>? = runCatching {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        scheduler.allPendingJobs
            .filter { scheduler.getPendingJobReason(it.id) == JobScheduler.PENDING_JOB_REASON_EXECUTING }
            .map { "${it.service.className.substringAfterLast('.')} ${it.id}" }
    }.getOrNull()

    /** [jobs] is null where Android does not tell. */
    internal fun line(startedMs: Long, askedMs: Long?, jobs: List<String>?): String = buildString {
        append("start: box up ${startedMs / 1000} s")
        if (askedMs != null && askedMs in 1..startedMs) append(", start took ${startedMs - askedMs} ms")
        if (jobs != null) append(", jobs starting: ${jobs.joinToString().ifEmpty { "none" }}")
    }
}
