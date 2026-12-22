package com.nuvio.tv

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchIntentReplayTest {

    @Test
    fun `fresh launch from the Continue Watching row is handled`() {
        assertTrue(isFreshLaunchIntent(hasSavedInstanceState = false, intentFlags = 0))
    }

    @Test
    fun `activity recreated after process death does not replay the launch`() {
        assertFalse(isFreshLaunchIntent(hasSavedInstanceState = true, intentFlags = 0))
    }

    @Test
    fun `relaunch from Recents does not replay the launch`() {
        assertFalse(
            isFreshLaunchIntent(
                hasSavedInstanceState = false,
                intentFlags = Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY or Intent.FLAG_ACTIVITY_NEW_TASK
            )
        )
    }

    @Test
    fun `a link that opened the app is followed`() {
        assertEquals("nuvio://scout-ask", launchDeepLink(" nuvio://scout-ask ", hasSavedInstanceState = false, intentFlags = 0))
    }

    @Test
    fun `a recreate after a language change does not follow the old link again`() {
        assertNull(launchDeepLink("nuvio://scout-ask", hasSavedInstanceState = true, intentFlags = 0))
    }

    @Test
    fun `a relaunch from Recents does not follow the old link again`() {
        assertNull(launchDeepLink("nuvio://scout-ask", hasSavedInstanceState = false, intentFlags = Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
    }

    @Test
    fun `a launch without a link has none`() {
        assertNull(launchDeepLink(null, hasSavedInstanceState = false, intentFlags = 0))
        assertNull(launchDeepLink("  ", hasSavedInstanceState = false, intentFlags = 0))
    }
}
