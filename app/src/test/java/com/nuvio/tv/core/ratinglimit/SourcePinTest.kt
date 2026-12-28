package com.nuvio.tv.core.ratinglimit

import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.data.remote.supabase.SupabaseProfilePinVerifyResult
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.ui.components.SourcePinViewModel
import com.nuvio.tv.ui.screens.profile.copyNeedsPin
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SourcePinTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val main = UserProfile(id = 1, name = "Alex", avatarColorHex = "#000000")
    private val child = UserProfile(id = 2, name = "Robin", avatarColorHex = "#000000")
    private val both = listOf(main, child)

    private fun pin(
        limit: RatingLimit? = RatingLimit.PG,
        active: Int = 2,
        profiles: List<UserProfile> = both,
        ownerHasPin: Boolean? = true,
        opened: SourcePinOpening? = null,
        pick: Long = 0
    ) = sourcePin(limit, active, profiles, ownerHasPin, opened, pick)

    @Test
    fun `a profile with a limit is asked for the main profile's PIN`() {
        assertEquals(SourcePin.Ask(main, "Robin"), pin())
    }

    @Test
    fun `without a limit nothing is asked, whatever else is known`() {
        assertEquals(SourcePin.Open, pin(limit = null))
        assertEquals(SourcePin.Open, pin(limit = null, profiles = emptyList(), ownerHasPin = null))
    }

    @Test
    fun `no PIN on the main profile leaves the pages open, an unknown one does not`() {
        assertEquals(SourcePin.Open, pin(ownerHasPin = false))
        assertEquals(SourcePin.Ask(main, "Robin"), pin(ownerHasPin = null))
        assertEquals(SourcePin.Checking, pin(profiles = emptyList()))
    }

    @Test
    fun `a right PIN counts for that profile until the next pick`() {
        assertEquals(SourcePin.Open, pin(opened = SourcePinOpening(2, 0)))
        assertEquals(SourcePin.Ask(main, "Robin"), pin(opened = SourcePinOpening(2, 0), pick = 1))
        assertEquals(SourcePin.Ask(main, "Robin"), pin(opened = SourcePinOpening(3, 0)))
    }

    @Test
    fun `it lasts in Settings and its pages, not once a title is opened or Settings is left`() {
        val pages = setOf("addon_manager", "plugins")
        assertTrue(SourcePinGate.staysOpen("addon_manager", false, pages))
        assertTrue(SourcePinGate.staysOpen("settings", true, pages))
        assertTrue(SourcePinGate.staysOpen("collections", true, pages))
        assertFalse(SourcePinGate.staysOpen("home", false, pages))
        assertFalse(SourcePinGate.staysOpen("detail/{itemId}/{itemType}", true, pages))
        assertFalse(SourcePinGate.staysOpen("player/{streamUrl}", true, pages))
    }

    @Test
    fun `accounts copied into a profile with a limit need the PIN`() {
        assertTrue(copyNeedsPin(true, RatingLimit.PG, true))
        assertTrue(copyNeedsPin(true, RatingLimit.PG, null))
        assertFalse(copyNeedsPin(false, RatingLimit.PG, true))
        assertFalse(copyNeedsPin(true, null, true))
        assertFalse(copyNeedsPin(true, RatingLimit.PG, false))
    }

    private val sync = mockk<ProfileSyncService>()

    private val active = MutableStateFlow(2)

    private fun gate(limit: RatingLimit?, io: CoroutineDispatcher = Dispatchers.IO): SourcePinGate = SourcePinGate(
        mockk<ProfileManager> {
            every { activeProfileId } returns active
            every { profiles } returns MutableStateFlow(both)
            every { profileSelectionRevision } returns MutableStateFlow(0L)
        },
        mockk<RatingLimitGate> {
            every { limits } returns MutableStateFlow(limit?.let { mapOf(2 to it) }.orEmpty())
            every { activeLimit() } returns limit
            every { limitFor(1) } returns null
            every { limitFor(2) } returns limit
            every { knownWithoutLimit(1) } returns true
            every { knownWithoutLimit(2) } returns (limit == null)
        },
        mockk<ProfileLockStateDataStore> { every { pinEnabled } returns MutableStateFlow(mapOf(1 to true)) },
        sync,
        io
    )

    private fun answer(unlocked: Boolean) = Result.success(SupabaseProfilePinVerifyResult(unlocked = unlocked, retryAfterSeconds = 0))

    @Test
    fun `the main profile's PIN opens the pages and leaving closes them`() = runBlocking {
        val gate = gate(RatingLimit.PG)
        coEvery { sync.verifyProfilePin(1, "1111") } returns answer(false)
        coEvery { sync.verifyProfilePin(1, "2222") } returns answer(true)
        assertEquals(SourcePin.Checking, gate.startValue())
        gate.verify(main, "1111", remember = true)
        assertTrue(gate.asks())
        gate.verify(main, "2222", remember = true)
        assertEquals(SourcePin.Open, gate.state.first().pin)
        gate.lock()
        assertTrue(gate.asks())
        coVerify(exactly = 0) { sync.verifyProfilePin(2, any()) }
    }

    @Test
    fun `a PIN given for one install link opens nothing else`() = runBlocking {
        val gate = gate(RatingLimit.PG)
        coEvery { sync.verifyProfilePin(1, "2222") } returns answer(true)
        assertTrue(gate.verify(main, "2222", remember = false).getOrThrow().unlocked)
        assertTrue(gate.asks())
    }

    private val clock get() = mainDispatcher.dispatcher

    private fun SourcePinViewModel.now() = current(state.value)

    private suspend fun SourcePinViewModel.answered() = current(state.first { it.pin != SourcePin.Checking })

    private suspend fun openedPages(gate: SourcePinGate): SourcePinViewModel {
        coEvery { sync.verifyProfilePin(1, "2222") } returns answer(true)
        gate.verify(main, "2222", remember = true)
        return SourcePinViewModel(mockk(relaxed = true), gate).also { assertEquals("after the right PIN", SourcePin.Open, it.answered()) }
    }

    @Test
    fun `an open is not kept once nobody has listened for a while`() = runTest(clock) {
        val gate = gate(RatingLimit.PG, clock)
        val pages = openedPages(gate)
        advanceTimeBy(5_001)
        runCurrent()
        gate.lock()
        assertEquals("kept answer", SourcePinAnswer.CHECKING, pages.state.value)
        assertEquals("first look", SourcePin.Checking, pages.now())
        assertEquals("fresh answer", SourcePin.Ask(main, "Robin"), pages.answered())
    }

    @Test
    fun `a lock counts at once, before the kept answer has caught up`() = runTest(clock) {
        val gate = gate(RatingLimit.PG, clock)
        val pages = openedPages(gate)
        gate.lock()
        assertEquals("kept answer", SourcePin.Open, pages.state.value.pin)
        assertEquals("first look", SourcePin.Checking, pages.now())
        runCurrent()
        assertEquals("fresh answer", SourcePin.Ask(main, "Robin"), pages.now())
    }

    @Test
    fun `an open from the main profile does not carry over to a profile with a limit`() = runTest(clock) {
        active.value = 1
        val pages = SourcePinViewModel(mockk(relaxed = true), gate(RatingLimit.PG, clock))
        assertEquals("before any answer", SourcePin.Open, pages.now())
        assertEquals("main profile", SourcePin.Open, pages.answered())
        active.value = 2
        assertEquals("kept answer", SourcePin.Open, pages.state.value.pin)
        assertEquals("first look", SourcePin.Checking, pages.now())
        runCurrent()
        assertEquals("fresh answer", SourcePin.Ask(main, "Robin"), pages.now())
    }

    @Test
    fun `only the right PIN goes on, a wrong one says so`() = runTest(clock) {
        coEvery { sync.verifyProfilePin(1, "1111") } returns answer(false)
        coEvery { sync.verifyProfilePin(1, "2222") } returns answer(true)
        val pages = SourcePinViewModel(mockk(relaxed = true) { every { getString(any()) } returns "wrong" }, gate(RatingLimit.PG, clock))
        var went = 0
        pages.submit(SourcePin.Ask(main, "Robin"), "1111", remember = false) { went++ }
        runCurrent()
        assertEquals(0, went)
        assertEquals("wrong", pages.error.value)
        pages.submit(SourcePin.Ask(main, "Robin"), "2222", remember = false) { went++ }
        runCurrent()
        assertEquals(1, went)
    }

    @Test
    fun `a profile without a limit starts open`() = runBlocking {
        assertEquals(SourcePin.Open, gate(null).startValue())
        assertFalse(gate(null).asks())
    }
}
