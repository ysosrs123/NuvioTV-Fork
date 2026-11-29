package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportOtherKindTest {
    @Test fun `only Something else on its own asks what kind`() {
        assertTrue(ReportProblem.asksWhatKind(listOf(ReportProblem.Other)))
        assertFalse(ReportProblem.asksWhatKind(listOf(ReportProblem.Other, ReportProblem.NoSound)))
        assertFalse(ReportProblem.asksWhatKind(listOf(ReportProblem.WontStart, ReportProblem.Other)))
        assertFalse(ReportProblem.asksWhatKind(emptyList()))
    }

    @Test fun `the kinds chosen travel with the report after something_else`() {
        assertEquals(
            listOf("something_else", "other_subtitles", "other_sound_quality"),
            reportProblemKeys(listOf(ReportProblem.Other), listOf(ReportOtherKind.SoundQuality, ReportOtherKind.Subtitles))
        )
        assertEquals(listOf("something_else"), reportProblemKeys(listOf(ReportProblem.Other), emptyList()))
    }

    @Test fun `kinds left over from an earlier visit are dropped once another problem is ticked`() {
        assertEquals(
            listOf("no_sound", "something_else"),
            reportProblemKeys(listOf(ReportProblem.NoSound, ReportProblem.Other), listOf(ReportOtherKind.Slow))
        )
    }
}
