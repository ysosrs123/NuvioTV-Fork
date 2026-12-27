package com.nuvio.tv.ui.screens.profile

import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.profile.LocalProfileAvatars
import com.nuvio.tv.core.profile.ProfileManager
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileGonePickTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val listed = MutableStateFlow((1..2).map { UserProfile(it, "Profile $it", "#1E88E5") })

    private fun viewModel(activeHasPin: Boolean): ProfileSelectionViewModel {
        val profileManager = mockk<ProfileManager>(relaxed = true) {
            every { activeProfileId } returns MutableStateFlow(1)
            every { profiles } returns listed
            coEvery { setActiveProfile(any()) } answers { listed.value.any { it.id == firstArg<Int>() } }
        }
        val pins = mapOf(1 to activeHasPin)
        return ProfileSelectionViewModel(
            profileManager,
            mockk<ProfileSyncService>(relaxed = true) { coEvery { pullProfileLockStates() } returns Result.success(pins) },
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk<ProfileBackgroundRepository>(relaxed = true) { every { catalog } returns MutableStateFlow(emptyList()) },
            mockk<MemberAccessRepository>(relaxed = true) { every { access } returns MutableStateFlow(MemberAccess.None) },
            mockk<ProfileLockStateDataStore>(relaxed = true) { every { pinEnabled } returns flowOf(pins) },
            mockk<LocalProfileAvatars>(relaxed = true) {
                every { avatars } returns MutableStateFlow(emptyMap())
                every { catalog } returns emptyList()
                every { shown(any()) } answers { firstArg() }
            },
            mockk<RatingLimitGate>(relaxed = true) { every { limits } returns MutableStateFlow(emptyMap()) },
            mockk(relaxed = true), mockk(relaxed = true),
            mockk<com.nuvio.tv.core.profile.ProfilePinMarks>(relaxed = true) { coEvery { refresh() } returns true },
                mockk(relaxed = true)
        )
    }

    private fun pickGoneProfile(activeHasPin: Boolean) = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(activeHasPin)
        runCurrent()
        listed.value = listed.value.filter { it.id == 1 }
        val calls = mutableListOf<String>()

        viewModel.selectProfile(2, onComplete = { calls += "opened" }, onFailure = { calls += "try again" })
        runCurrent()

        assertEquals(listOf("try again"), calls)
        assertEquals(listOf(1), viewModel.profiles.value.map { it.id })
        assertFalse(viewModel.isSelectingProfile)

        viewModel.selectProfile(1, onComplete = { calls += "opened" })
        runCurrent()
        assertEquals(listOf("try again", "opened"), calls)
    }

    @Test
    fun `a picked profile that is gone opens nothing while the active one has a PIN`() = pickGoneProfile(activeHasPin = true)

    @Test
    fun `a picked profile that is gone opens nothing while the active one has no PIN`() = pickGoneProfile(activeHasPin = false)
}
