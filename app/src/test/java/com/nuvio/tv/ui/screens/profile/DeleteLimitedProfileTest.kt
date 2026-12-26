package com.nuvio.tv.ui.screens.profile

import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.profile.LocalProfileAvatars
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.ratinglimit.RatingLimit
import com.nuvio.tv.core.ratinglimit.RatingLimitGate
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.data.remote.supabase.ProfileBackgroundRepository
import com.nuvio.tv.data.repository.MemberAccessRepository
import com.nuvio.tv.domain.model.MemberAccess
import com.nuvio.tv.domain.model.UserProfile
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class DeleteLimitedProfileTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Before
    fun setUp() {
        mockkStatic(Dispatchers::class)
        every { Dispatchers.IO } returns mainDispatcherRule.dispatcher
    }

    @After
    fun tearDown() {
        unmockkStatic(Dispatchers::class)
    }

    @Test
    fun `a limited profile takes the main PIN, with or without one of its own`() {
        for (ownPin in listOf(true, false, null)) {
            assertEquals(DeletePin.MAIN, deletePin(limited = true, ownerHasPin = true, ownPin = ownPin))
        }
    }

    @Test
    fun `what is not known asks for the main PIN`() {
        assertEquals(DeletePin.MAIN, deletePin(limited = null, ownerHasPin = true, ownPin = false))
        assertEquals(DeletePin.MAIN, deletePin(limited = true, ownerHasPin = null, ownPin = false))
        assertEquals(DeletePin.MAIN, deletePin(limited = null, ownerHasPin = null, ownPin = null))
        assertEquals(DeletePin.OWN, deletePin(limited = false, ownerHasPin = true, ownPin = null))
    }

    @Test
    fun `without a limit, or without a main PIN, it stays as it was`() {
        assertEquals(DeletePin.NONE, deletePin(limited = false, ownerHasPin = true, ownPin = false))
        assertEquals(DeletePin.OWN, deletePin(limited = false, ownerHasPin = true, ownPin = true))
        assertEquals(DeletePin.NONE, deletePin(limited = true, ownerHasPin = false, ownPin = false))
        assertEquals(DeletePin.OWN, deletePin(limited = true, ownerHasPin = false, ownPin = true))
    }

    @Test
    fun `the page asks by what is saved, and asks when that cannot be read`() = runTest(mainDispatcherRule.dispatcher) {
        val pins = flowOf(mapOf(1 to true, 2 to true))
        assertEquals(DeletePin.MAIN, answer(pins) { RatingLimit.PG })
        assertEquals(DeletePin.OWN, answer(pins) { null })
        assertEquals(DeletePin.MAIN, answer(pins) { throw IllegalStateException("unreadable") })
        assertEquals(DeletePin.MAIN, answer(flow { throw IOException("unreadable") }) { RatingLimit.PG })
        assertEquals(DeletePin.NONE, answer(flowOf(emptyMap())) { RatingLimit.PG })
    }

    private fun kotlinx.coroutines.test.TestScope.answer(
        savedPins: Flow<Map<Int, Boolean>>,
        limit: () -> RatingLimit?
    ): DeletePin? {
        val lockStates = mockk<ProfileLockStateDataStore>(relaxed = true)
        every { lockStates.pinEnabled } returns flowOf(emptyMap())
        val viewModel = ProfileSelectionViewModel(
            mockk<ProfileManager>(relaxed = true) {
                every { activeProfileId } returns MutableStateFlow(1)
                every { profiles } returns MutableStateFlow((1..2).map { UserProfile(it, "Profile $it", "#1E88E5") })
            },
            mockk<ProfileSyncService>(relaxed = true) { coEvery { pullProfileLockStates() } returns Result.success(emptyMap()) },
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk<ProfileBackgroundRepository>(relaxed = true) { every { catalog } returns MutableStateFlow(emptyList()) },
            mockk<MemberAccessRepository>(relaxed = true) { every { access } returns MutableStateFlow(MemberAccess.None) },
            lockStates,
            mockk<LocalProfileAvatars>(relaxed = true) {
                every { avatars } returns MutableStateFlow(emptyMap())
                every { catalog } returns emptyList()
                every { shown(any()) } answers { firstArg() }
            },
            mockk<RatingLimitGate>(relaxed = true) {
                every { limits } returns MutableStateFlow(emptyMap())
                every { limitFor(1) } returns null
                every { limitFor(2) } answers { limit() }
            },
            mockk(relaxed = true), mockk(relaxed = true),
            mockk<com.nuvio.tv.core.profile.ProfilePinMarks>(relaxed = true) { coEvery { refresh() } returns true }
        )
        // The page itself still knows nothing; only the saved state answers.
        every { lockStates.pinEnabled } returns savedPins
        var got: DeletePin? = null
        viewModel.deletePin(2, ownerId = 1) { got = it }
        runCurrent()
        return got
    }
}
