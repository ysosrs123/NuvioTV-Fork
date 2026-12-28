package com.nuvio.tv.core.sync.androidtv

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.nuvio.tv.core.util.hasPendingJobForThisBoot
import com.nuvio.tv.core.util.scheduleSafely
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val TAG = "TvChannelSync"
private const val JOB_ID_PERIODIC = 10_010
private const val JOB_ID_IMMEDIATE = 10_011
// Each run starts Arc's whole process when it is not running. What the row is made from only changes while Arc runs, and
// leaving Arc refreshes the row at once; this run is for a new episode's air date and a row the launcher lost.
internal const val PERIODIC_INTERVAL_MS = 6 * 60 * 60_000L
// Runs in the last hours of each interval, never soon after it was scheduled.
internal const val PERIODIC_FLEX_MS = 2 * 60 * 60_000L

internal const val IMMEDIATE_DEADLINE_MS = 5_000L

// Android delivers onStartJob on the main thread, so keep the boot/install refresh out of a cold start.
internal const val AFTER_START_MIN_LATENCY_MS = 30_000L
internal const val AFTER_START_DEADLINE_MS = 60_000L

internal data class ImmediateJobTiming(val minLatencyMs: Long, val deadlineMs: Long)

internal fun immediateJobTiming(afterAppStart: Boolean): ImmediateJobTiming =
    if (afterAppStart) {
        ImmediateJobTiming(AFTER_START_MIN_LATENCY_MS, AFTER_START_DEADLINE_MS)
    } else {
        ImmediateJobTiming(0L, IMMEDIATE_DEADLINE_MS)
    }

/**
 * Background job that keeps the Continue Watching preview channel in sync when the app
 * is not in the foreground. Reads from the CW enrichment cache on disk, which is
 * populated by the HomeViewModel CW pipeline during normal app usage.
 *
 * This ensures the launcher channel stays up-to-date even when the app is backgrounded,
 * using the same enriched data and settings-aware filtering as the in-app UI.
 *
 * Dependencies are obtained via Hilt EntryPoint since JobService is not a supported
 * Hilt injection target.
 */
class TvChannelRefreshJobService : JobService() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface TvChannelJobEntryPoint {
        fun channelSyncService(): AndroidTvChannelSyncService
        fun channelManager(): AndroidTvChannelManager
    }

    private var jobScope: CoroutineScope? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext, TvChannelJobEntryPoint::class.java
        )
        val syncService = entryPoint.channelSyncService()
        val manager = entryPoint.channelManager()

        if (!manager.isSupported() || syncService.isAppInForeground) {
            Log.d(TAG, "Background job skipped: ${if (manager.isSupported()) "Arc is in front" else "no channels"}")
            return false
        }

        jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        jobScope!!.launch {
            try {
                // Read from CW enrichment cache and reconcile with current settings.
                // The cache is on disk so it's available even when the app hasn't been
                // in the foreground recently.
                syncService.reconcileFromCache()
                Log.d(TAG, "Background job: reconciled from CW cache")
            } catch (e: Exception) {
                Log.w(TAG, "Background job reconcile failed", e)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobScope?.cancel()
        return true // reschedule on stop
    }

    companion object {
        /**
         * While Arc is in front a refresh job would only start and stop again, and every stop makes Android finish the
         * app's pending settings writes on the screen thread.
         */
        fun cancelWhileInFront(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            scheduler.cancel(JOB_ID_PERIODIC)
            scheduler.cancel(JOB_ID_IMMEDIATE)
        }

        /** Not kept over a restart of the box: the boot receiver starts Arc's process, which schedules it again. */
        fun schedulePeriodic(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (scheduler.hasPendingJobForThisBoot(JOB_ID_PERIODIC, PERIODIC_INTERVAL_MS)) return
            val job = JobInfo.Builder(
                JOB_ID_PERIODIC,
                ComponentName(context, TvChannelRefreshJobService::class.java)
            )
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(PERIODIC_INTERVAL_MS, PERIODIC_FLEX_MS)
                .build()
            if (!scheduler.scheduleSafely(job)) return
            Log.d(TAG, "Scheduled periodic TV channel refresh every ${PERIODIC_INTERVAL_MS / 3_600_000}h")
        }

        /** [afterAppStart] for refreshes asked for by a reboot or an update, which can arrive during a cold start. */
        fun scheduleImmediate(context: Context, afterAppStart: Boolean = false) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val timing = immediateJobTiming(afterAppStart)
            val builder = JobInfo.Builder(
                JOB_ID_IMMEDIATE,
                ComponentName(context, TvChannelRefreshJobService::class.java)
            )
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setOverrideDeadline(timing.deadlineMs)
            if (timing.minLatencyMs > 0L) builder.setMinimumLatency(timing.minLatencyMs)
            val job = builder.build()
            if (!scheduler.scheduleSafely(job)) return
            Log.d(TAG, "Scheduled immediate TV channel refresh")
        }
    }
}
