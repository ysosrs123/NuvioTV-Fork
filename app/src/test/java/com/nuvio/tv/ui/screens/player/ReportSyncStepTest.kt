package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportSyncStepTest {
    private val full = ReportSyncAnswers(ReportSyncOrder.Late, ReportSyncGap.Half, ReportSyncScope.Everything)

    @Test fun `only a ticked Sound out of sync asks how`() {
        assertTrue(ReportProblem.asksHowOutOfSync(listOf(ReportProblem.OutOfSync)))
        assertTrue(ReportProblem.asksHowOutOfSync(listOf(ReportProblem.Stutter, ReportProblem.OutOfSync, ReportProblem.Other)))
        assertFalse(ReportProblem.asksHowOutOfSync(listOf(ReportProblem.NoSound, ReportProblem.Other)))
        assertFalse(ReportProblem.asksHowOutOfSync(emptyList()))
    }

    @Test fun `the two follow-up pages never both apply`() {
        val all = ReportProblem.entries
        for (a in all) for (b in all) {
            val ticked = listOf(a, b).distinct()
            assertFalse(ReportProblem.asksWhatKind(ticked) && ReportProblem.asksHowOutOfSync(ticked))
        }
    }

    @Test fun `the answers travel after the ticked problems`() {
        assertEquals(
            listOf("sound_out_of_sync", "sync_sound_late", "sync_gap_half_second", "sync_everything"),
            reportProblemKeys(listOf(ReportProblem.OutOfSync), emptyList(), full)
        )
    }

    @Test fun `not sure sends nothing for that question`() {
        assertEquals(
            listOf("sound_out_of_sync", "sync_sound_early"),
            reportProblemKeys(listOf(ReportProblem.OutOfSync), emptyList(), ReportSyncAnswers(order = ReportSyncOrder.Early))
        )
        assertEquals(listOf("sound_out_of_sync"), reportProblemKeys(listOf(ReportProblem.OutOfSync), emptyList()))
    }

    @Test fun `answers left over are dropped once Sound out of sync is unticked`() {
        assertEquals(listOf("no_sound"), reportProblemKeys(listOf(ReportProblem.NoSound), emptyList(), full))
    }

    @Test fun `every problem with every answer stays inside the report's limit`() {
        assertTrue(reportProblemKeys(ReportProblem.offered(started = true), emptyList(), full).size <= 12)
    }

    @Test fun `each press shows the next answer and ends on not sure again`() {
        val seen = generateSequence(nextAnswer(ReportSyncOrder.entries, null)) { nextAnswer(ReportSyncOrder.entries, it) }.toList()
        assertEquals(ReportSyncOrder.entries.toList(), seen)
        assertEquals(null, nextAnswer(ReportSyncScope.entries, ReportSyncScope.Everything))
    }
}
