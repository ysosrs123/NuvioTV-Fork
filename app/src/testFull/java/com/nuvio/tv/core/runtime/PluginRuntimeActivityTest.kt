package com.nuvio.tv.core.runtime

import android.app.Activity
import com.lagradost.cloudstream3.AcraApplication
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PluginRuntimeActivityTest {

    @After
    fun tearDown() = AcraApplication.setActivity(null)

    @Test
    fun `an older screen closing later leaves the newer screen in place`() {
        val older = mockk<Activity>(relaxed = true)
        val newer = mockk<Activity>(relaxed = true)
        PluginRuntimeHooks.onActivityCreate(older)
        PluginRuntimeHooks.onActivityCreate(newer)

        PluginRuntimeHooks.onActivityDestroy(older)

        assertSame(newer, AcraApplication.getActivity())
    }

    @Test
    fun `the screen that is set clears it when it closes`() {
        val screen = mockk<Activity>(relaxed = true)
        PluginRuntimeHooks.onActivityCreate(screen)

        PluginRuntimeHooks.onActivityDestroy(screen)

        assertNull(AcraApplication.getActivity())
    }
}
