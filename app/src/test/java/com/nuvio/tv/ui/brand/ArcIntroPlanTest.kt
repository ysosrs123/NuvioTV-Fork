package com.nuvio.tv.ui.brand

import com.nuvio.tv.core.image.HomeLoadLevel
import com.nuvio.tv.core.image.homeLoadLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcIntroPlanTest {
    private val gib = 1024L * 1024 * 1024

    @Test fun lowRamFlagGoesStraightToTheStillMark() {
        val look = ArcIntroPlan.look(lowRamDevice = true, loadLevel = HomeLoadLevel.Full)
        assertFalse(look.animated)
        assertEquals("small_device", look.reason)
    }

    @Test fun smallLoadLevelGoesStraightToTheStillMark() {
        val look = ArcIntroPlan.look(lowRamDevice = false, loadLevel = HomeLoadLevel.Small)
        assertFalse(look.animated)
        assertEquals("small_device", look.reason)
    }

    @Test fun smallBoxWinsOverPreparationTime() {
        assertEquals("small_device", ArcIntroPlan.look(true, HomeLoadLevel.Small, preparingForMs = 10_000L).reason)
    }

    @Test fun reportedXiaomiTvIsASmallBox() {
        val level = homeLoadLevel((1.79 * gib).toLong(), lowRamDevice = true, cores = 4)
        assertEquals("small_device", ArcIntroPlan.look(true, level).reason)
    }

    @Test fun fireStickAndAm9KeepTheirAnimation() {
        val fire = homeLoadLevel((1.9 * gib).toLong(), lowRamDevice = false, cores = 4)
        val am9 = homeLoadLevel(4L * gib, lowRamDevice = false, cores = 4)
        assertTrue(ArcIntroPlan.look(false, fire).animated)
        assertTrue(ArcIntroPlan.look(false, am9).animated)
        assertEquals(null, ArcIntroPlan.look(false, am9).reason)
    }

    @Test fun slowestPreparationThatAnimatedOnTheBoxesStillAnimates() {
        assertTrue(ArcIntroPlan.look(false, HomeLoadLevel.Full, preparingForMs = 3_221L).animated)
        assertTrue(ArcIntroPlan.look(false, HomeLoadLevel.Full, preparingForMs = 3_395L).animated)
        assertTrue(ArcIntroPlan.look(false, HomeLoadLevel.Full, preparingForMs = 3_999L).animated)
    }

    @Test fun preparationPastTheLimitFallsBackToTheStillMark() {
        val look = ArcIntroPlan.look(false, HomeLoadLevel.Full, preparingForMs = ArcIntroPlan.PrepareLimitMs)
        assertFalse(look.animated)
        assertEquals("prepare_slow", look.reason)
        assertFalse(ArcIntroPlan.preparedInTime(12_656L))
    }

    @Test fun limitStaysInsideTheFirstFrameLimit() {
        assertTrue(ArcIntroPlan.PrepareLimitMs < com.nuvio.tv.ui.v2.profile.EntryIdentPolicy.FirstFrameLimitMs)
    }
}
