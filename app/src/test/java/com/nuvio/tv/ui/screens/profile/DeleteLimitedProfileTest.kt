package com.nuvio.tv.ui.screens.profile

import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.profile.LocalProfileAvatars
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.ratinglimit.RatingLimit
import com.nuvio.tv.core.ratinglimit.RatingLimitGate
import com.nuvio.tv.core.ratinglimit.SignOutPinGate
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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceTimeBy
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
        for (account in listOf(Result.success(mapOf(1 to true)), Result.failure(IOException("offline")))) {
            assertEquals(DeletePin.MAIN, answer(flow { throw IOException("unreadable") }, account) { RatingLimit.PG })
        }
        assertEquals(DeletePin.NONE, answer(flowOf(emptyMap())) { RatingLimit.PG })
    }

    @Test
    fun `a main PIN this box has not heard of yet still counts`() = runTest(mainDispatcherRule.dispatcher) {
        val onAccount = Result.success(mapOf(1 to true))
        val offline = Result.failure<Map<Int, Boolean>>(IOException("offline"))
        for (account in listOf(onAccount, offline)) {
            assertEquals(DeletePin.MAIN, answer(flowOf(emptyMap()), account) { RatingLimit.PG })
            assertEquals(true, asked(account) { page, got -> page.addingNeedsPin(1, got) })
            assertEquals(true, asked(account) { page, got -> page.ownerHasPin(1, got) })
        }
        val noPin = Result.success(mapOf(2 to true))
        assertEquals(false, asked(noPin) { page, got -> page.addingNeedsPin(1, got) })
        assertEquals(false, asked(noPin) { page, got -> page.ownerHasPin(1, got) })
    }

    @Test
    fun `a slow answer shows that Arc is asking, and without one the PIN is asked for`() = runTest(mainDispatcherRule.dispatcher) {
        val sync = mockk<ProfileSyncService>(relaxed = true) { coEvery { pullProfileLockStates() } coAnswers { awaitCancellation() } }
        val lockStates = mockk<ProfileLockStateDataStore>(relaxed = true) { every { pinEnabled } returns flowOf(emptyMap()) }
        val page = page(lockStates, Result.success(emptyMap()), mapOf(2 to RatingLimit.PG), sync = sync) { null }
        var got: Boolean? = null
        page.addingNeedsPin(1) { got = it }
        runCurrent()
        assertEquals(false, page.askingAccount.value)
        advanceTimeBy(1_000)
        assertEquals(true, page.askingAccount.value)
        assertEquals(null, got)
        advanceTimeBy(8_000)
        assertEquals(true, got)
        assertEquals(false, page.askingAccount.value)
    }

    @Test
    fun `adding asks nothing while no profile has a limit`() = runTest(mainDispatcherRule.dispatcher) {
        val onAccount = Result.success(mapOf(1 to true))
        assertEquals(false, asked(onAccount, emptyMap()) { page, got -> page.addingNeedsPin(1, got) })
    }

    @Test
    fun `without a sign-in there is no PIN to ask for`() = runTest(mainDispatcherRule.dispatcher) {
        val offline = Result.failure<Map<Int, Boolean>>(IOException("no account"))
        assertEquals(false, asked(offline, signedIn = false) { page, got -> page.addingNeedsPin(1, got) })
    }

    @Test
    fun `a profile that was made is never called failed, only its copy`() = runTest(mainDispatcherRule.dispatcher) {
        val sync = mockk<ProfileSyncService>(relaxed = true) { coEvery { pushToRemote() } throws IllegalStateException("broken") }
        val lockStates = mockk<ProfileLockStateDataStore>(relaxed = true) { every { pinEnabled } returns flowOf(emptyMap()) }
        val made = UserProfile(3, "Mia", "#1E88E5")
        for (copyFrom in listOf(null, 1)) {
            val page = page(lockStates, Result.success(emptyMap()), sync = sync, made = made) { null }
            var got: CreateProfileResult? = null
            page.createProfile("Mia", "#1E88E5", copyFromProfileId = copyFrom, ratingLimit = RatingLimit.PG) { got = it }
            runCurrent()
            val created = got as CreateProfileResult.Created
            assertEquals(made, created.profile)
            assertEquals(copyFrom?.let { true }, created.settingsCopyResult?.isFailure)
        }
        var none: CreateProfileResult? = null
        page(lockStates, Result.success(emptyMap()), sync = sync, made = null) { null }
            .createProfile("Mia", "#1E88E5", ratingLimit = RatingLimit.PG) { none = it }
        runCurrent()
        assertEquals(CreateProfileResult.Failed, none)
    }

    private fun kotlinx.coroutines.test.TestScope.asked(
        account: Result<Map<Int, Boolean>>,
        limited: Map<Int, RatingLimit> = mapOf(2 to RatingLimit.PG),
        signedIn: Boolean = true,
        ask: (ProfileSelectionViewModel, (Boolean) -> Unit) -> Unit
    ): Boolean? {
        var got: Boolean? = null
        ask(page(mockk(relaxed = true) { every { pinEnabled } returns flowOf(emptyMap()) }, account, limited, signedIn) { null }) { got = it }
        runCurrent()
        return got
    }

    private fun kotlinx.coroutines.test.TestScope.answer(
        savedPins: Flow<Map<Int, Boolean>>,
        account: Result<Map<Int, Boolean>> = Result.success(emptyMap()),
        limit: () -> RatingLimit?
    ): DeletePin? {
        val lockStates = mockk<ProfileLockStateDataStore>(relaxed = true)
        every { lockStates.pinEnabled } returns flowOf(emptyMap())
        val viewModel = page(lockStates, account, limit = limit)
        // The page itself still knows nothing; only the saved state answers.
        every { lockStates.pinEnabled } returns savedPins
        var got: DeletePin? = null
        viewModel.deletePin(2, ownerId = 1) { got = it }
        runCurrent()
        return got
    }

    private fun page(
        lockStates: ProfileLockStateDataStore,
        account: Result<Map<Int, Boolean>>,
        limited: Map<Int, RatingLimit> = emptyMap(),
        signedIn: Boolean = true,
        sync: ProfileSyncService = mockk(relaxed = true) { coEvery { pullProfileLockStates() } returns account },
        made: UserProfile? = null,
        limit: () -> RatingLimit?
    ): ProfileSelectionViewModel {
        val manager = mockk<ProfileManager>(relaxed = true) {
            every { activeProfileId } returns MutableStateFlow(1)
            coEvery { createProfile(any(), any(), any(), any(), any(), any()) } returns made
            every { profiles } returns MutableStateFlow((1..2).map { UserProfile(it, "Profile $it", "#1E88E5") })
        }
        val gate = mockk<RatingLimitGate>(relaxed = true) {
            every { limits } returns MutableStateFlow(limited)
            every { limitFor(1) } returns null
            every { limitFor(2) } answers { limit() }
        }
        return ProfileSelectionViewModel(
            manager,
            sync,
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk<ProfileBackgroundRepository>(relaxed = true) { every { catalog } returns MutableStateFlow(emptyList()) },
            mockk<MemberAccessRepository>(relaxed = true) { every { access } returns MutableStateFlow(MemberAccess.None) },
            lockStates,
            mockk<LocalProfileAvatars>(relaxed = true) {
                every { avatars } returns MutableStateFlow(emptyMap())
                every { catalog } returns emptyList()
                every { shown(any()) } answers { firstArg() }
            },
            gate,
            mockk(relaxed = true), mockk(relaxed = true),
            mockk<com.nuvio.tv.core.profile.ProfilePinMarks>(relaxed = true) { coEvery { refresh() } returns true },
            SignOutPinGate(mockk { every { holdsSession } returns signedIn }, manager, gate, lockStates, sync)
        )
    }
}
