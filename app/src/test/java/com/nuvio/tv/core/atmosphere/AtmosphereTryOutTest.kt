package com.nuvio.tv.core.atmosphere

import android.view.KeyEvent
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.AtmosphereDataStore
import com.nuvio.tv.domain.model.AtmosphereAmount
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import com.nuvio.tv.ui.screens.settings.AtmosphereSettingsViewModel
import com.nuvio.tv.ui.screens.settings.AtmosphereListPlace
import com.nuvio.tv.ui.screens.settings.appearanceTakesFirstFocus
import com.nuvio.tv.ui.screens.settings.atmosphereSampleStopped
import com.nuvio.tv.ui.screens.settings.atmosphereSectionSettings
import com.nuvio.tv.ui.screens.settings.optionsFocusGoesToMenu
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class AtmosphereTryOutTest {
    private val scope = TestScope(StandardTestDispatcher())
    private val tryOut = AtmosphereTryOut(scope, AtmosphereTryOut.SECONDS * 1000L)
    private val today = LocalDate.of(2026, 11, 28)

    @Test
    fun `the stated time is between twenty and thirty seconds`() {
        assertTrue(AtmosphereTryOut.SECONDS in 20..30)
    }

    @Test
    fun `a trial runs for the stated time and then sends the viewer back`() {
        tryOut.start(AtmosphereTheme.CHRISTMAS, today)
        tryOut.onPage(home = true)
        assertEquals(AtmosphereTheme.CHRISTMAS, tryOut.trial.value?.theme)
        scope.advanceTimeBy(AtmosphereTryOut.SECONDS * 1000L - 1)
        assertNotNull(tryOut.trial.value)
        assertFalse(tryOut.takeReturn())
        scope.advanceTimeBy(2)
        assertNull(tryOut.trial.value)
        assertTrue(tryOut.takeReturn())
        assertFalse(tryOut.takeReturn())
    }

    @Test
    fun `back ends it early and stays with the trial`() {
        tryOut.start(AtmosphereTheme.STORM, today)
        tryOut.onPage(home = true)
        scope.advanceTimeBy(5_000)
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = false, repeat = 0))
        assertNotNull(tryOut.trial.value)
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = true, repeat = 0))
        assertNull(tryOut.trial.value)
        assertTrue(tryOut.takeReturn())
        assertFalse(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = false, repeat = 0))
        assertFalse(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = true, repeat = 0))
        scope.advanceTimeBy(60_000)
        assertFalse(tryOut.takeReturn())
    }

    @Test
    fun `only the one back press that ends it is taken`() {
        assertFalse(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = false, repeat = 0))
        tryOut.start(AtmosphereTheme.STORM, today)
        tryOut.onPage(home = true)
        assertFalse(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = true, repeat = 0))
        assertNotNull(tryOut.trial.value)
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = false, repeat = 0))
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = false, repeat = 1))
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = true, repeat = 0))
        assertNull(tryOut.trial.value)
        assertFalse(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = false, repeat = 0))
        assertFalse(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = true, repeat = 0))
    }

    @Test
    fun `back held while the time runs out does not also leave settings`() {
        tryOut.start(AtmosphereTheme.STORM, today)
        tryOut.onPage(home = true)
        scope.advanceTimeBy(AtmosphereTryOut.SECONDS * 1000L - 100)
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = false, repeat = 0))
        scope.advanceTimeBy(200)
        assertNull(tryOut.trial.value)
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = true, repeat = 0))
        assertTrue(tryOut.takeReturn())
        assertFalse(tryOut.takeReturn())
        assertFalse(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = true, repeat = 0))
    }

    @Test
    fun `the row that was held gets the focus back once, unless the viewer went elsewhere`() {
        tryOut.start(AtmosphereTheme.SPOOKY, today)
        assertNull(tryOut.takeRowToFocus())
        tryOut.onPage(home = true)
        assertFalse(tryOut.rowWaiting)
        scope.advanceTimeBy(AtmosphereTryOut.SECONDS * 1000L + 1)
        assertTrue(tryOut.rowWaiting)
        assertTrue(tryOut.rowWaiting)
        assertEquals(AtmosphereTheme.SPOOKY, tryOut.takeRowToFocus())
        assertFalse(tryOut.rowWaiting)
        assertNull(tryOut.takeRowToFocus())

        tryOut.start(AtmosphereTheme.NEON, today)
        tryOut.onPage(home = true)
        tryOut.onPage(home = false)
        assertNull(tryOut.takeRowToFocus())
    }

    @Test
    fun `the held OK press that started it does not click anything on Home`() {
        tryOut.start(AtmosphereTheme.NEON, today)
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_DPAD_CENTER, up = false, repeat = 4))
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_DPAD_CENTER, up = true, repeat = 0))
        assertFalse(tryOut.takesKey(KeyEvent.KEYCODE_DPAD_CENTER, up = false, repeat = 0))
        assertFalse(tryOut.takesKey(KeyEvent.KEYCODE_DPAD_CENTER, up = true, repeat = 0))
        assertFalse(tryOut.takesKey(KeyEvent.KEYCODE_DPAD_DOWN, up = false, repeat = 0))
        assertNotNull(tryOut.trial.value)
    }

    @Test
    fun `opening another page from Home ends it there`() {
        tryOut.start(AtmosphereTheme.SAKURA, today)
        tryOut.onPage(home = false)
        assertNotNull(tryOut.trial.value)
        tryOut.onPage(home = true)
        tryOut.onPage(home = false)
        assertNull(tryOut.trial.value)
        assertFalse(tryOut.takeReturn())
    }

    @Test
    fun `a second trial starts the time again`() {
        tryOut.start(AtmosphereTheme.COSY, today)
        scope.advanceTimeBy(20_000)
        tryOut.start(AtmosphereTheme.CINEMA, today)
        scope.advanceTimeBy(20_000)
        assertEquals(AtmosphereTheme.CINEMA, tryOut.trial.value?.theme)
        scope.advanceTimeBy(5_001)
        assertNull(tryOut.trial.value)
    }

    @Test
    fun `a special day is tried inside its dates and an any-time theme today`() {
        tryOut.start(AtmosphereTheme.SPOOKY, today)
        assertEquals(LocalDate.of(2027, 10, 28), tryOut.trial.value?.moment?.toLocalDate())
        tryOut.start(AtmosphereTheme.STORM, today)
        assertNull(tryOut.trial.value?.moment)
    }

    @Test
    fun `the page keeps its own first focus away while the held row waits, however late its list loads`() {
        assertTrue(appearanceTakesFirstFocus(searchLanding = false, triedThemeWaiting = false))
        assertFalse(appearanceTakesFirstFocus(searchLanding = true, triedThemeWaiting = false))

        tryOut.start(AtmosphereTheme.LUNAR_NEW_YEAR, today)
        tryOut.onPage(home = true)
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = false, repeat = 0))
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = true, repeat = 0))
        val seenWhenThePageOpened = tryOut.rowWaiting
        assertEquals(AtmosphereTheme.LUNAR_NEW_YEAR, tryOut.takeRowToFocus())
        assertFalse(appearanceTakesFirstFocus(searchLanding = false, triedThemeWaiting = seenWhenThePageOpened))

        assertTrue(appearanceTakesFirstFocus(searchLanding = false, triedThemeWaiting = tryOut.rowWaiting))
    }

    @Test
    fun `the held row is asked until it has the focus and has kept it`() {
        val back = AtmosphereTryOut.FocusReturn(steadyFrames = 3, limitMillis = 1_000L)
        val ask = AtmosphereTryOut.FocusReturn.Step.ASK
        val watch = AtmosphereTryOut.FocusReturn.Step.WATCH
        assertEquals(ask, back.frame(rowFocused = false, viewerPressed = false, elapsedMillis = 0))
        assertEquals(ask, back.frame(rowFocused = false, viewerPressed = false, elapsedMillis = 16))
        assertEquals(watch, back.frame(rowFocused = true, viewerPressed = false, elapsedMillis = 32))
        assertEquals(watch, back.frame(rowFocused = true, viewerPressed = false, elapsedMillis = 48))
        assertEquals(ask, back.frame(rowFocused = false, viewerPressed = false, elapsedMillis = 64))
        assertEquals(watch, back.frame(rowFocused = true, viewerPressed = false, elapsedMillis = 80))
        assertEquals(watch, back.frame(rowFocused = true, viewerPressed = false, elapsedMillis = 96))
        assertEquals(AtmosphereTryOut.FocusReturn.Step.TOOK, back.frame(rowFocused = true, viewerPressed = false, elapsedMillis = 112))
    }

    @Test
    fun `the focus return stops for a key press and for a row that never comes`() {
        val pressed = AtmosphereTryOut.FocusReturn()
        assertEquals(AtmosphereTryOut.FocusReturn.Step.VIEWER_MOVED, pressed.frame(rowFocused = false, viewerPressed = true, elapsedMillis = 100))
        assertEquals(AtmosphereTryOut.FocusReturn.Step.VIEWER_MOVED, pressed.frame(rowFocused = true, viewerPressed = true, elapsedMillis = 100))
        val late = AtmosphereTryOut.FocusReturn(limitMillis = 1_000L)
        assertEquals(AtmosphereTryOut.FocusReturn.Step.ASK, late.frame(rowFocused = false, viewerPressed = false, elapsedMillis = 999))
        assertEquals(AtmosphereTryOut.FocusReturn.Step.GAVE_UP, late.frame(rowFocused = false, viewerPressed = false, elapsedMillis = 1_000))
        assertEquals(AtmosphereTryOut.FocusReturn.Step.WATCH, late.frame(rowFocused = true, viewerPressed = false, elapsedMillis = 5_000))
    }

    @Test
    fun `fresh key presses are counted, repeats and releases are not`() {
        val before = tryOut.keyPresses
        tryOut.takesKey(KeyEvent.KEYCODE_DPAD_DOWN, up = false, repeat = 0)
        tryOut.takesKey(KeyEvent.KEYCODE_DPAD_DOWN, up = false, repeat = 1)
        tryOut.takesKey(KeyEvent.KEYCODE_DPAD_DOWN, up = true, repeat = 0)
        assertEquals(before + 1, tryOut.keyPresses)
    }

    @Test
    fun `settings leaves the focus on the returning row instead of sending it to the menu`() {
        assertTrue(optionsFocusGoesToMenu(optionsHaveFocus = true, viewerWasInOptions = false, heldRowReturning = false))
        assertFalse(optionsFocusGoesToMenu(optionsHaveFocus = true, viewerWasInOptions = false, heldRowReturning = true))
        assertFalse(optionsFocusGoesToMenu(optionsHaveFocus = true, viewerWasInOptions = true, heldRowReturning = false))
        assertFalse(optionsFocusGoesToMenu(optionsHaveFocus = false, viewerWasInOptions = false, heldRowReturning = false))
    }

    @Test
    fun `settings yields to the held row only until the return is done`() {
        assertFalse(tryOut.focusReturning.value)
        tryOut.start(AtmosphereTheme.COSY, today)
        tryOut.onPage(home = true)
        assertFalse(tryOut.focusReturning.value)
        scope.advanceTimeBy(AtmosphereTryOut.SECONDS * 1000L + 1)
        assertTrue(tryOut.focusReturning.value)
        assertEquals(AtmosphereTheme.COSY, tryOut.takeRowToFocus())
        assertTrue(tryOut.focusReturning.value)
        tryOut.focusReturnDone()
        assertFalse(tryOut.focusReturning.value)
        scope.advanceTimeBy(60_000)
        assertFalse(tryOut.focusReturning.value)
    }

    @Test
    fun `the first key press after a trial ends the yielding at once`() {
        tryOut.start(AtmosphereTheme.COSY, today)
        tryOut.onPage(home = true)
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = false, repeat = 0))
        assertTrue(tryOut.takesKey(KeyEvent.KEYCODE_BACK, up = true, repeat = 0))
        assertTrue(tryOut.focusReturning.value)
        tryOut.takesKey(KeyEvent.KEYCODE_DPAD_LEFT, up = false, repeat = 3)
        tryOut.takesKey(KeyEvent.KEYCODE_DPAD_LEFT, up = true, repeat = 0)
        assertTrue(tryOut.focusReturning.value)
        assertFalse(tryOut.takesKey(KeyEvent.KEYCODE_DPAD_LEFT, up = false, repeat = 0))
        assertFalse(tryOut.focusReturning.value)
    }

    @Test
    fun `a held row nobody comes for is forgotten, so a later visit to settings is an ordinary one`() {
        tryOut.start(AtmosphereTheme.COSY, today)
        tryOut.onPage(home = true)
        scope.advanceTimeBy(AtmosphereTryOut.SECONDS * 1000L + 1)
        assertTrue(tryOut.rowWaiting)
        scope.advanceTimeBy(AtmosphereTryOut.RETURN_CAP_MILLIS - 2)
        assertTrue(tryOut.rowWaiting)
        assertTrue(tryOut.focusReturning.value)
        scope.advanceTimeBy(3)
        assertFalse(tryOut.rowWaiting)
        assertFalse(tryOut.focusReturning.value)
        assertNull(tryOut.takeRowToFocus())
    }

    @Test
    fun `leaving Home another way or starting a new trial arms nothing`() {
        tryOut.start(AtmosphereTheme.COSY, today)
        tryOut.onPage(home = true)
        tryOut.onPage(home = false)
        assertFalse(tryOut.focusReturning.value)

        tryOut.start(AtmosphereTheme.COSY, today)
        tryOut.onPage(home = true)
        scope.advanceTimeBy(AtmosphereTryOut.SECONDS * 1000L + 1)
        assertTrue(tryOut.focusReturning.value)
        tryOut.start(AtmosphereTheme.NEON, today)
        assertFalse(tryOut.focusReturning.value)
        assertFalse(tryOut.rowWaiting)
        scope.advanceTimeBy(AtmosphereTryOut.RETURN_CAP_MILLIS + 1)
        assertNotNull(tryOut.trial.value)
    }

    @Test
    fun `the settings sample stops outright while the page scrolls or the section is out of use`() {
        assertFalse(atmosphereSampleStopped(running = true, pageScrolling = false))
        assertTrue(atmosphereSampleStopped(running = true, pageScrolling = true))
        assertTrue(atmosphereSampleStopped(running = false, pageScrolling = false))
        assertTrue(atmosphereSampleStopped(running = false, pageScrolling = true))
    }

    @Test
    fun `a scroll frame that changes nothing about the list's place writes nothing`() {
        val place = AtmosphereListPlace()
        assertEquals(0, place.moved(onScreenNow = false, scrolledPastNow = 0f))
        assertEquals(AtmosphereListPlace.ON_SCREEN_CHANGED, place.moved(onScreenNow = true, scrolledPastNow = 0f))
        assertEquals(0, place.moved(onScreenNow = true, scrolledPastNow = 0f))
        assertEquals(0, place.moved(onScreenNow = true, scrolledPastNow = 0f))
        assertEquals(AtmosphereListPlace.SCROLLED_PAST_CHANGED, place.moved(onScreenNow = true, scrolledPastNow = 12f))
        assertEquals(0, place.moved(onScreenNow = true, scrolledPastNow = 12f))
        assertEquals(
            AtmosphereListPlace.ON_SCREEN_CHANGED or AtmosphereListPlace.SCROLLED_PAST_CHANGED,
            place.moved(onScreenNow = false, scrolledPastNow = 0f)
        )
        assertFalse(place.onScreen)
        assertEquals(0f, place.scrolledPast)
    }

    @Test
    fun `the theme list is built so a press recomposes none of it`() {
        val source = java.io.File(
            listOf(java.io.File("src/main"), java.io.File("app/src/main")).first { it.isDirectory },
            "java/com/nuvio/tv/ui/screens/settings/AtmosphereSettingsControls.kt"
        ).readText()
        val chooser = source.substringAfter("private fun AtmosphereThemeChooser(").substringBefore("internal class AtmosphereListPlace")
        assertTrue("val rowModifiers = remember(returningTo)" in chooser)
        assertTrue("remember { AtmosphereTheme.anyTime.filter(AtmosMotions::has) }" in chooser)
        assertTrue("remember { AtmosphereTheme.specialDays.filter(AtmosMotions::has) }" in chooser)
        assertTrue("snapshotFlow { focused.value ?: restingNow.value }" in chooser)
        assertEquals(1, Regex("""focused\.value""").findAll(chooser.substringBefore("val onRowFocused")).count())
        assertFalse("shown.value" in chooser.substringAfter("val onRowFocused"))
        assertFalse("viewModel" in source.substringAfter("private fun AtmosphereThemeChoice(").substringBefore("private fun AtmosphereGroupLabel"))
    }

    @Test
    fun `the section opens on the settings the app has already read`() {
        val stored = AtmosphereSettings(mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.COSY, greeting = false)
        assertEquals(stored, atmosphereSectionSettings(own = null, readAtStart = stored))
        assertNull(atmosphereSectionSettings(own = null, readAtStart = null))

        val sameFromTheStore = stored.copy()
        assertEquals(
            atmosphereSectionSettings(own = null, readAtStart = stored),
            atmosphereSectionSettings(own = sameFromTheStore, readAtStart = stored)
        )

        val changed = stored.copy(mode = AtmosphereMode.OFF)
        assertEquals(changed, atmosphereSectionSettings(own = changed, readAtStart = stored))
        assertEquals(changed, atmosphereSectionSettings(own = changed, readAtStart = null))
    }

    @Test
    fun `the section's own reading says nothing until the store has answered`() {
        Dispatchers.setMain(StandardTestDispatcher(scope.testScheduler))
        try {
            val dataStore = mockk<AtmosphereDataStore>(relaxed = true)
            every { dataStore.settings } returns flowOf(AtmosphereSettings(mode = AtmosphereMode.SPECIAL_DAYS))
            val profiles = mockk<ProfileManager>()
            every { profiles.profiles } returns MutableStateFlow(emptyList())
            every { profiles.activeProfileId } returns MutableStateFlow(1)
            every { profiles.activeProfile } returns null
            val viewModel = AtmosphereSettingsViewModel(dataStore, tryOut, profiles)
            assertNull(viewModel.settings.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `the viewer's own settings come back exactly as they were`() {
        val own = AtmosphereSettings(
            mode = AtmosphereMode.SPECIAL_DAYS,
            alwaysTheme = AtmosphereTheme.COSY,
            skippedSpecialDays = setOf(AtmosphereTheme.VALENTINES),
            amount = AtmosphereAmount.LESS,
            greeting = false
        )
        val before = own.copy()
        val tried = AtmosphereTryOut.settingsFor(own, AtmosphereTheme.NEW_YEAR)
        assertEquals(AtmosphereMode.ALWAYS, tried.mode)
        assertEquals(AtmosphereTheme.NEW_YEAR, tried.alwaysTheme)
        assertEquals(own.copy(mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.NEW_YEAR), tried)
        assertEquals(before, own)
        assertSame(own, AtmosphereTryOut.settingsFor(own, null))
        val off = AtmosphereSettings()
        assertEquals(AtmosphereMode.ALWAYS, AtmosphereTryOut.settingsFor(off, AtmosphereTheme.STORM).mode)
        assertSame(off, AtmosphereTryOut.settingsFor(off, null))
    }

    @Test
    fun `OK on a theme while it is off turns it on as Always with that theme, and only then`() {
        Dispatchers.setMain(StandardTestDispatcher(scope.testScheduler))
        try {
            val dataStore = mockk<AtmosphereDataStore>(relaxed = true)
            every { dataStore.settings } returns flowOf(AtmosphereSettings())
            val profiles = mockk<ProfileManager>()
            every { profiles.profiles } returns MutableStateFlow(emptyList())
            every { profiles.activeProfileId } returns MutableStateFlow(1)
            every { profiles.activeProfile } returns null
            val viewModel = AtmosphereSettingsViewModel(dataStore, tryOut, profiles)

            viewModel.chooseTheme(AtmosphereTheme.SAKURA, whileOff = true)
            scope.runCurrent()
            coVerifyOrder {
                dataStore.setAlwaysTheme(AtmosphereTheme.SAKURA)
                dataStore.setMode(AtmosphereMode.ALWAYS)
            }

            viewModel.chooseTheme(AtmosphereTheme.NEON, whileOff = false)
            scope.runCurrent()
            coVerify(exactly = 1) { dataStore.setAlwaysTheme(AtmosphereTheme.NEON) }
            coVerify(exactly = 1) { dataStore.setMode(any()) }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `trying a theme from settings never writes a setting`() {
        Dispatchers.setMain(StandardTestDispatcher(scope.testScheduler))
        try {
            val dataStore = mockk<AtmosphereDataStore>(relaxed = true)
            every { dataStore.settings } returns flowOf(AtmosphereSettings())
            val profiles = mockk<ProfileManager>()
            every { profiles.profiles } returns MutableStateFlow(emptyList())
            every { profiles.activeProfileId } returns MutableStateFlow(1)
            every { profiles.activeProfile } returns null
            val viewModel = AtmosphereSettingsViewModel(dataStore, tryOut, profiles)

            AtmosphereTheme.entries.forEach { theme ->
                viewModel.tryOnHome(theme)
                assertEquals(theme, tryOut.trial.value?.theme)
            }
            tryOut.onPage(home = true)
            scope.advanceTimeBy(AtmosphereTryOut.SECONDS * 1000L + 1)
            scope.runCurrent()
            assertNull(tryOut.trial.value)

            verify(exactly = 1) { dataStore.settings }
            confirmVerified(dataStore)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
