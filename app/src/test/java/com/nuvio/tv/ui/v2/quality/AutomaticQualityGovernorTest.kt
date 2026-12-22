package com.nuvio.tv.ui.v2.quality

import org.junit.Assert.*
import org.junit.Test

class AutomaticQualityGovernorTest {
    private fun observer() = AutomaticQualityGovernor().apply {
        resume(0)
        context(0, true, "home", false, VisualQualityTier.ENHANCED)
    }
    private fun busy(g: AutomaticQualityGovernor, start: Long = 31_000_000_000L, jank: (Int) -> Boolean = { true }) {
        repeat(1_300) { g.frame(start + it * 16_666_667L, jank(it)) }
    }
    private fun transition(g: AutomaticQualityGovernor, allowed: Boolean = true) {
        g.context(60_000_000_000L, allowed, "settings", true, VisualQualityTier.ENHANCED)
    }

    @Test fun sustainedMissesWaitForDifferentIdleUtilityDestination() {
        val g=observer(); busy(g)
        assertNull(g.takeReduction(55_000_000_000L))
        transition(g)
        assertNull(g.takeReduction(61_000_000_000L))
        assertEquals(VisualQualityTier.PERFORMANCE, g.takeReduction(62_000_000_000L))
        assertNull(g.takeReduction(63_000_000_000L))
    }
    @Test fun startupAndOccasionalTransitionSpikesDoNotDowngrade() {
        val g=observer(); busy(g, start=1_000_000_000L)
        busy(g, jank={ it % 120 == 0 }); transition(g)
        assertNull(g.takeReduction(62_000_000_000L))
    }
    @Test fun idleWindowsDoNotAccumulateActiveWork() {
        val g=observer()
        repeat(30) { g.frame(31_000_000_000L + it * 1_000_000_000L, true) }
        transition(g)
        assertNull(g.takeReduction(62_000_000_000L))
    }
    @Test fun playbackOrManualContextDiscardsPendingReduction() {
        val g=observer(); busy(g)
        g.context(55_000_000_000L, false, "player", false, VisualQualityTier.ENHANCED)
        transition(g)
        assertNull(g.takeReduction(62_000_000_000L))
    }
    @Test fun heldOrRecentInputDefersApplyingReduction() {
        val g=observer(); busy(g); transition(g)
        g.input(60_000_000_000L, 20, true)
        assertNull(g.takeReduction(64_000_000_000L))
        g.input(64_000_000_000L, 20, false)
        assertNull(g.takeReduction(65_000_000_000L))
        assertEquals(VisualQualityTier.PERFORMANCE, g.takeReduction(66_000_000_000L))
    }
    @Test fun backgroundAndPerformanceTierNeverProduceReduction() {
        val g=observer(); busy(g); transition(g); g.pause(61_000_000_000L)
        assertNull(g.takeReduction(63_000_000_000L))
        g.resume(64_000_000_000L)
        g.context(64_000_000_000L,true,"settings",true,VisualQualityTier.PERFORMANCE)
        busy(g, start=100_000_000_000L)
        assertNull(g.takeReduction(123_000_000_000L))
    }
    @Test fun anIdleGapBreaksConsecutiveBusyWindows() {
        val g = observer()
        repeat(650) { g.frame(31_000_000_000L + it * 16_666_667L, true) }
        repeat(650) { g.frame(44_000_000_000L + it * 16_666_667L, true) }
        transition(g)
        assertNull(g.takeReduction(62_000_000_000L))
    }
    @Test fun returningFromBackgroundRequiresFreshEvidence() {
        val g = observer(); busy(g); g.pause(55_000_000_000L)
        g.resume(56_000_000_000L); transition(g)
        assertNull(g.takeReduction(62_000_000_000L))
    }

    private fun dropped(g: AutomaticQualityGovernor = observer()): AutomaticQualityGovernor {
        busy(g); transition(g)
        assertEquals(VisualQualityTier.PERFORMANCE, g.takeReduction(62_000_000_000L))
        assertEquals("drop ENHANCED>PERFORMANCE route=home before=100", g.takeVerdict())
        g.context(63_000_000_000L, true, "home", false, VisualQualityTier.PERFORMANCE)
        return g
    }
    private fun toSettings(g: AutomaticQualityGovernor, at: Long, tier: VisualQualityTier = VisualQualityTier.PERFORMANCE) {
        g.context(at, true, "settings", true, tier)
    }

    @Test fun aDropThatDidNotHelpIsUndoneOnlyOnAnIdleSettingsVisit() {
        val g = dropped(); busy(g, start = 64_000_000_000L)
        assertEquals("check ENHANCED>PERFORMANCE route=home before=100 after=100 kept=false", g.takeVerdict())
        assertNull(g.takeRestore(88_000_000_000L))
        toSettings(g, 90_000_000_000L)
        assertNull(g.takeRestore(91_000_000_000L))
        assertEquals(QualityRestore(VisualQualityTier.PERFORMANCE, VisualQualityTier.ENHANCED), g.takeRestore(92_000_000_000L))
        assertNull(g.takeRestore(93_000_000_000L))
        assertTrue(g.dropsHeld)
    }
    @Test fun twentyPercentFewerLateFramesKeepsTheDrop() {
        val g = dropped(); busy(g, start = 64_000_000_000L, jank = { it % 5 != 0 })
        assertEquals("check ENHANCED>PERFORMANCE route=home before=100 after=80 kept=true", g.takeVerdict())
        toSettings(g, 90_000_000_000L)
        assertNull(g.takeRestore(92_000_000_000L))
    }
    @Test fun lessThanTwentyPercentBetterIsNotEnough() {
        val g = observer(); busy(g, jank = { it % 2 == 0 }); transition(g)
        assertEquals(VisualQualityTier.PERFORMANCE, g.takeReduction(62_000_000_000L))
        g.context(63_000_000_000L, true, "home", false, VisualQualityTier.PERFORMANCE)
        busy(g, start = 64_000_000_000L, jank = { it % 20 < 9 })
        toSettings(g, 90_000_000_000L)
        assertEquals(VisualQualityTier.ENHANCED, g.takeRestore(92_000_000_000L)?.restored)
    }
    @Test fun windowsOnAnotherRouteDoNotCountTowardTheCheck() {
        val g = dropped()
        g.context(63_500_000_000L, true, "search", false, VisualQualityTier.PERFORMANCE)
        busy(g, start = 64_000_000_000L)
        assertNull(g.takeVerdict())
        toSettings(g, 90_000_000_000L)
        assertNull(g.takeRestore(92_000_000_000L))
    }
    @Test fun windowsWithAPopUpOpenDoNotCountTowardTheCheck() {
        val g = dropped()
        g.overlay(63_500_000_000L, true)
        busy(g, start = 64_000_000_000L)
        assertNull(g.takeVerdict())
        g.overlay(90_000_000_000L, false)
        busy(g, start = 91_000_000_000L, jank = { it % 5 != 0 })
        assertEquals("check ENHANCED>PERFORMANCE route=home before=100 after=80 kept=true", g.takeVerdict())
    }
    @Test fun framesBeforeTheLowerTierIsAppliedDoNotCount() {
        val g = dropped()
        g.context(63_500_000_000L, true, "home", false, VisualQualityTier.ENHANCED)
        busy(g, start = 64_000_000_000L)
        assertNull(g.takeVerdict())
    }
    @Test fun aPopUpOpeningMidWindowResetsIt() {
        val g = observer()
        repeat(1_300) { i ->
            val now = 31_000_000_000L + i * 16_666_667L
            if (i % 240 == 0) g.overlay(now, (i / 240) % 2 == 1)
            g.frame(now, true)
        }
        transition(g)
        assertNull(g.takeReduction(62_000_000_000L))
    }
    @Test fun noEvidenceWithinTenMinutesKeepsTheDrop() {
        val g = dropped()
        toSettings(g, 64_000_000_000L)
        assertNull(g.takeRestore(62_000_000_000L + AutomaticQualityGovernor.CheckTimeoutNanos + 1))
        assertEquals("check ENHANCED>PERFORMANCE route=home before=100 after=none kept=true", g.takeVerdict())
        assertFalse(g.dropsHeld)
    }
    @Test fun heldDropsMarkNoNewDrop() {
        val g = observer().apply { dropsHeld = true }
        busy(g); transition(g)
        assertNull(g.takeReduction(62_000_000_000L))
    }
    @Test fun afterARestoreNoFurtherDropIsMade() {
        val g = dropped(); busy(g, start = 64_000_000_000L)
        toSettings(g, 90_000_000_000L)
        assertNotNull(g.takeRestore(92_000_000_000L))
        g.context(93_000_000_000L, true, "home", false, VisualQualityTier.ENHANCED)
        busy(g, start = 94_000_000_000L)
        toSettings(g, 120_000_000_000L, VisualQualityTier.ENHANCED)
        assertNull(g.takeReduction(122_000_000_000L))
    }
}
