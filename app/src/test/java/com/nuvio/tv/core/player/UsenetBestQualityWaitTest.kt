package com.nuvio.tv.core.player

import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.core.usenet.BuiltInUsenetService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsenetBestQualityWaitTest {

    private fun hold(
        mode: StreamAutoPlayMode = StreamAutoPlayMode.QUALITY_RANK,
        timeoutSeconds: Int = 3,
        searched: Boolean = true,
        selectable: Boolean = true
    ) = UsenetBestQualityWait.holdUntilMs(mode, timeoutSeconds, searched, selectable)

    @Test
    fun bestQualityWithUsenetHoldsUpToTheCap() {
        assertEquals(UsenetBestQualityWait.CAP_MS, hold())
        assertEquals(UsenetBestQualityWait.CAP_MS, hold(timeoutSeconds = 1))
        assertEquals(UsenetBestQualityWait.CAP_MS, hold(timeoutSeconds = PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_UNLIMITED))
    }

    @Test
    fun otherModesNeverHold() {
        for (mode in listOf(StreamAutoPlayMode.MANUAL, StreamAutoPlayMode.FIRST_STREAM, StreamAutoPlayMode.REGEX_MATCH)) {
            assertEquals(0L, hold(mode = mode))
        }
    }

    @Test
    fun noUsenetSearchOrUsenetLeftOutNeverHolds() {
        assertEquals(0L, hold(searched = false))
        assertEquals(0L, hold(selectable = false))
    }

    @Test
    fun instantTimeoutNeverHolds() {
        assertEquals(0L, hold(timeoutSeconds = 0))
    }

    @Test
    fun timeoutAtOrPastTheCapAlreadyCoversUsenet() {
        val capSeconds = (UsenetBestQualityWait.CAP_MS / 1_000L).toInt()
        assertEquals(UsenetBestQualityWait.CAP_MS, hold(timeoutSeconds = capSeconds - 1))
        assertEquals(0L, hold(timeoutSeconds = capSeconds))
        assertEquals(0L, hold(timeoutSeconds = 30))
    }

    @Test
    fun holdingEndsWhenUsenetAnswersOrTheCapPasses() {
        val until = UsenetBestQualityWait.CAP_MS
        assertTrue(UsenetBestQualityWait.holding(until, usenetAnswered = false, elapsedMs = 3_000L))
        assertFalse(UsenetBestQualityWait.holding(until, usenetAnswered = true, elapsedMs = 3_000L))
        assertFalse(UsenetBestQualityWait.holding(until, usenetAnswered = false, elapsedMs = until))
        assertFalse(UsenetBestQualityWait.holding(0L, usenetAnswered = false, elapsedMs = 0L))
    }

    @Test
    fun remainingIsWhatIsLeftOfTheCap() {
        val until = UsenetBestQualityWait.CAP_MS
        assertEquals(until - 3_000L, UsenetBestQualityWait.remainingMs(until, false, 3_000L))
        assertEquals(0L, UsenetBestQualityWait.remainingMs(until, true, 3_000L))
        assertEquals(0L, UsenetBestQualityWait.remainingMs(until, false, until + 500L))
        assertEquals(0L, UsenetBestQualityWait.remainingMs(0L, false, 0L))
    }

    @Test
    fun usenetIsSelectableUnlessTheSourceOrAddonChoiceLeavesItOut() {
        val name = BuiltInUsenetService.GROUP_NAME
        assertTrue(UsenetBestQualityWait.usenetSelectable(StreamAutoPlaySource.ALL_SOURCES, true, emptySet(), name))
        assertTrue(UsenetBestQualityWait.usenetSelectable(StreamAutoPlaySource.INSTALLED_ADDONS_ONLY, true, emptySet(), name))
        assertTrue(UsenetBestQualityWait.usenetSelectable(StreamAutoPlaySource.ALL_SOURCES, true, setOf(name, "AddonA"), name))
        assertFalse(UsenetBestQualityWait.usenetSelectable(StreamAutoPlaySource.ALL_SOURCES, true, setOf("AddonA"), name))
        assertFalse(UsenetBestQualityWait.usenetSelectable(StreamAutoPlaySource.ENABLED_PLUGINS_ONLY, true, emptySet(), name))
        assertTrue(UsenetBestQualityWait.usenetSelectable(StreamAutoPlaySource.ENABLED_PLUGINS_ONLY, false, emptySet(), name))
    }

    @Test
    fun usenetIsOwedOnlyWhileItCanBePickedAndHasSaidNothing() {
        assertTrue(UsenetBestQualityWait.owed(pickable = true, listed = false) { false })
        assertFalse(UsenetBestQualityWait.owed(pickable = true, listed = true) { false })
        assertFalse(UsenetBestQualityWait.owed(pickable = true, listed = false) { true })
        assertFalse(UsenetBestQualityWait.owed(pickable = false, listed = false) { false })
    }

    @Test
    fun addonOnlyAutoPlayStartsWithoutThePluginsButNotWithoutUsenet() {
        val addons = StreamAutoPlaySource.INSTALLED_ADDONS_ONLY
        assertTrue(UsenetBestQualityWait.onlyPluginsLeft(addons, hasStreams = true, allButPlugins = true, usenetOwed = false))
        assertFalse(UsenetBestQualityWait.onlyPluginsLeft(addons, hasStreams = true, allButPlugins = true, usenetOwed = true))
        assertFalse(UsenetBestQualityWait.onlyPluginsLeft(addons, hasStreams = false, allButPlugins = true, usenetOwed = false))
        assertFalse(UsenetBestQualityWait.onlyPluginsLeft(StreamAutoPlaySource.ALL_SOURCES, hasStreams = true, allButPlugins = true, usenetOwed = false))
    }
}
