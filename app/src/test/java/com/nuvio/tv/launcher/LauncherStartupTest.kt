// Ported from abbaskip/Nuvio-ReSeq (GPL-3.0).
package com.nuvio.tv.launcher

import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LauncherStartupTest {
    @Test fun aSlowBootCanUseTheServiceOnceAfterAndroidBlockedTheReceiver() {
        val startup = HomeStartup()
        assertTrue(startup.onBootCompleted(true, true, false, 75_000))
        assertTrue(startup.onServiceConnected(true, true, 80_000))
        assertFalse(startup.onServiceConnected(true, true, 81_000))
        val stale = HomeStartup()
        assertTrue(stale.onBootCompleted(true, true, false, 75_000))
        assertFalse(stale.onServiceConnected(true, true, 135_000))
        val opened = HomeStartup()
        assertTrue(opened.onBootCompleted(true, true, false, 75_000))
        opened.onResume()
        assertFalse(opened.onServiceConnected(true, true, 80_000))
    }

    @Test fun onlyOfferRepairForAnOptedInInactiveOverride() {
        assertTrue(needsHomeRepair(true, true, false, false, false))
        assertFalse(needsHomeRepair(false, true, false, false, false))
        assertFalse(needsHomeRepair(true, false, false, false, false))
        assertFalse(needsHomeRepair(true, true, true, false, false))
        assertFalse(needsHomeRepair(true, true, false, true, false))
        assertFalse(needsHomeRepair(true, true, false, false, true))
    }

    @Test fun serviceCanCatchMissedHomeWindowButBootCannotReopenAfterResume() {
        val startup = HomeStartup()
        assertTrue(startup.onServiceConnected(true, true, 30_000))
        assertFalse(startup.onServiceConnected(true, true, 31_000))
        startup.onResume()
        assertFalse(startup.onBootCompleted(true, true, false))
    }

    @Test fun broadcastStillWorksAfterDeniedLaunchOrLateServiceConnection() {
        val denied = HomeStartup()
        assertTrue(denied.onServiceConnected(true, true, 30_000))
        assertTrue(denied.onBootCompleted(true, true, false))
        val late = HomeStartup()
        assertFalse(late.onServiceConnected(true, true, 60_000))
        assertTrue(late.onBootCompleted(true, true, false))
    }

    @Test fun bothPathsRespectStartupPreferencesAndDefaultHome() {
        val startup = HomeStartup()
        assertFalse(startup.onServiceConnected(false, true, 20_000))
        assertFalse(startup.onServiceConnected(true, false, 20_000))
        assertFalse(startup.onBootCompleted(false, true, false))
        assertFalse(startup.onBootCompleted(true, false, false))
        assertFalse(startup.onBootCompleted(true, true, true))
        startup.onResume()
        assertFalse(startup.onServiceConnected(true, true, 20_000))
        assertFalse(startup.onBootCompleted(true, true, false))
    }

    private fun app(id: String) = TvTile(id, id, id, mockk())

    @Test fun emptyResultsAtUnlockAreRetriedWithoutAnotherPackageBroadcast() = runTest {
        val apps = InstalledApps()
        val installed = listOf(app("tv"))
        var attempts = 0
        apps.refresh { if (++attempts < 3) emptyList() else installed }
        assertEquals(3, attempts)
        assertEquals(installed, apps.tiles.value)
    }

    @Test fun keepWarmRowDuringTransientEmptyScanButAllowLastAppRemoval() = runTest {
        val apps = InstalledApps()
        val installed = listOf(app("tv"))
        apps.refresh { installed }
        assertEquals(installed, apps.tiles.value)
        // A scan that suddenly answers empty while the last result still looks fresh must not
        // wipe the row.
        apps.refresh { emptyList() }
        assertEquals(installed, apps.tiles.value)
        // A forced scan that keeps answering empty must still clear the row, so removing the
        // last app takes effect.
        apps.refresh(force = true) { emptyList() }
        assertTrue(apps.tiles.value.isEmpty())
    }
}