package com.nuvio.tv.ui.brand

import com.nuvio.tv.ui.brand.IntroSurfaceGuard.LastIntro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IntroSurfaceGuardTest {
    private fun decide(renderer: String?, sdk: Int = 30, last: LastIntro = LastIntro.Clean) =
        IntroSurfaceGuard.decide(renderer, sdk, last)

    @Test fun maliUtgardGetsTheStillMark() {
        for (renderer in listOf("Mali-400 MP", "Mali-450 MP", "Mali-470 MP", "Mali-300", "mali-450 mp")) {
            val decision = decide(renderer)
            assertFalse(renderer, decision.surface)
            assertEquals(IntroSurfaceGuard.MaliUtgard, decision.reason)
        }
    }

    @Test fun newerMaliAndOtherGpusKeepTheSurface() {
        for (renderer in listOf("Mali-G52", "Mali-G31", "Mali-G57", "Mali-T820", "Mali-T720", "Adreno (TM) 610", "PowerVR Rogue GE8300", "NVIDIA Tegra")) {
            val decision = decide(renderer)
            assertTrue(renderer, decision.surface)
            assertEquals(null, decision.reason)
        }
    }

    @Test fun unreadableRendererKeepsTheSurface() {
        assertTrue(decide(null).surface)
    }

    @Test fun unfinishedLastIntroGetsTheStillMark() {
        val decision = decide("Mali-G52", last = LastIntro.Unfinished)
        assertFalse(decision.surface)
        assertEquals(IntroSurfaceGuard.UnfinishedBefore, decision.reason)
        assertFalse(decide(null, last = LastIntro.Unfinished).surface)
    }

    @Test fun utgardReasonWinsOverAnUnfinishedIntro() {
        assertEquals(IntroSurfaceGuard.MaliUtgard, decide("Mali-450 MP", last = LastIntro.Unfinished).reason)
    }

    @Test fun androidNineAndNewerKeepTheSurface() {
        assertTrue(decide("Mali-G52", sdk = 28).surface)
        assertTrue(decide("Mali-G52", sdk = 24).surface)
    }

    @Test fun androidWithoutHardwareCanvasGetsTheStillMark() {
        assertEquals(IntroSurfaceGuard.OldAndroid, decide("Mali-G52", sdk = 22).reason)
    }

    @Test fun introStillPlayingWhenTheAppDiedCountsAsUnfinished() {
        assertEquals(LastIntro.Unfinished, IntroSurfaceGuard.lastIntro(startedVersion = 1700, unfinishedVersion = 0, version = 1700))
    }

    @Test fun anEarlierUnfinishedIntroOfThisVersionStaysUnfinished() {
        assertEquals(LastIntro.Unfinished, IntroSurfaceGuard.lastIntro(startedVersion = 0, unfinishedVersion = 1700, version = 1700))
    }

    @Test fun anUpdateTriesTheSurfaceAgain() {
        assertEquals(LastIntro.Clean, IntroSurfaceGuard.lastIntro(startedVersion = 0, unfinishedVersion = 1699, version = 1700))
        assertEquals(LastIntro.Clean, IntroSurfaceGuard.lastIntro(startedVersion = 1699, unfinishedVersion = 0, version = 1700))
    }

    @Test fun finishedIntroIsClean() {
        assertEquals(LastIntro.Clean, IntroSurfaceGuard.lastIntro(startedVersion = 0, unfinishedVersion = 0, version = 1700))
    }
}
