package com.nuvio.tv.core.util

import android.app.job.JobInfo
import android.app.job.JobScheduler

fun JobScheduler.hasPendingJob(jobId: Int): Boolean =
    runCatching { getPendingJob(jobId) != null }.getOrDefault(false)

/**
 * Whether the job waits as it is scheduled now. Older versions kept repeating jobs over a restart of the box: they were
 * overdue by then, so Android started them in the first busy minute. One kept that way has to be scheduled again.
 */
fun JobScheduler.hasPendingJobForThisBoot(jobId: Int): Boolean =
    runCatching { getPendingJob(jobId)?.isPersisted == false }.getOrDefault(false)

fun JobScheduler.scheduleSafely(job: JobInfo): Boolean =
    runCatching { schedule(job) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
