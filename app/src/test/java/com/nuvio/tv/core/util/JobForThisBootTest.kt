package com.nuvio.tv.core.util

import android.app.job.JobInfo
import android.app.job.JobScheduler
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JobForThisBootTest {
    private fun scheduler(pending: JobInfo?) = mockk<JobScheduler> { every { getPendingJob(7) } returns pending }

    @Test
    fun `a waiting job is left alone`() {
        assertTrue(scheduler(mockk { every { isPersisted } returns false }).hasPendingJobForThisBoot(7))
    }

    @Test
    fun `a job kept over a restart by an older version is scheduled again`() {
        assertFalse(scheduler(mockk { every { isPersisted } returns true }).hasPendingJobForThisBoot(7))
    }

    @Test
    fun `a repeating job from before an update is scheduled again when its interval changed`() {
        val quarterHourly = mockk<JobInfo> { every { isPersisted } returns false; every { intervalMillis } returns 900_000L }
        assertFalse(scheduler(quarterHourly).hasPendingJobForThisBoot(7, intervalMs = 21_600_000L))
        assertTrue(scheduler(quarterHourly).hasPendingJobForThisBoot(7, intervalMs = 900_000L))
        assertTrue(scheduler(quarterHourly).hasPendingJobForThisBoot(7))
    }

    @Test
    fun `no job, or a scheduler that refuses, means schedule it`() {
        assertFalse(scheduler(null).hasPendingJobForThisBoot(7))
        assertFalse(mockk<JobScheduler> { every { getPendingJob(7) } throws SecurityException() }.hasPendingJobForThisBoot(7))
    }
}
