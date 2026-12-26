package com.nuvio.tv.core.ratinglimit

import android.content.Context
import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.R
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.data.remote.supabase.SupabaseProfilePinVerifyResult
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.ui.screens.account.SignOutPinViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SignOutPinTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule(kotlinx.coroutines.test.UnconfinedTestDispatcher())

    private val main = UserProfile(id = 1, name = "Alex", avatarColorHex = "#000000")
    private val child = UserProfile(id = 2, name = "Robin", avatarColorHex = "#000000")
    private val sync = mockk<ProfileSyncService>()

    private fun gate(
        limits: Map<Int, RatingLimit> = mapOf(2 to RatingLimit.PG),
        pins: Flow<Map<Int, Boolean>> = flowOf(mapOf(1 to true)),
        signedIn: Boolean = true
    ) = SignOutPinGate(
        mockk<AuthManager> { every { holdsSession } returns signedIn },
        mockk<ProfileManager> { every { profiles } returns MutableStateFlow(listOf(main, child)) },
        mockk<RatingLimitGate> {
            every { this@mockk.limits } returns MutableStateFlow(limits)
            every { activeLimit() } returns null
        },
        mockk<ProfileLockStateDataStore> { every { pinEnabled } returns pins },
        sync
    )

    private fun answer(unlocked: Boolean, wait: Int = 0) =
        Result.success(SupabaseProfilePinVerifyResult(unlocked = unlocked, retryAfterSeconds = wait))

    @Test
    fun `a limit on any profile needs the main PIN, whichever profile is open`() = runBlocking {
        assertEquals(SignOutPin(main, "Robin"), gate().needed())
    }

    @Test
    fun `no limit, no main PIN or no sign-in asks nothing`() = runBlocking {
        assertNull(gate(limits = emptyMap()).needed())
        assertNull(gate(pins = flowOf(mapOf(1 to false))).needed())
        assertNull(gate(signedIn = false).needed())
    }

    @Test
    fun `an unknown PIN state is asked for, and without an answer the PIN is needed`() = runBlocking {
        for (pins in listOf<Flow<Map<Int, Boolean>>>(flowOf(emptyMap()), flow { throw IOException("damaged") })) {
            coEvery { sync.pullProfileLockStates() } returns Result.success(mapOf(2 to true))
            assertNull(gate(pins = pins).needed())
            coEvery { sync.pullProfileLockStates() } returns Result.success(mapOf(1 to true))
            assertEquals(main, gate(pins = pins).needed()?.owner)
            coEvery { sync.pullProfileLockStates() } returns Result.failure(IOException("offline"))
            assertEquals(main, gate(pins = pins).needed()?.owner)
        }
    }

    private val context = mockk<Context> {
        every { getString(R.string.source_pin_wrong) } returns "wrong"
        every { getString(R.string.scout_question_error_network) } returns "check the connection"
        every { getString(R.string.profile_pin_locked, *anyVararg()) } returns "wait"
    }

    @Test
    fun `only the right PIN signs out, and it counts once`() = runBlocking<Unit> {
        val page = SignOutPinViewModel(context, gate())
        var signedOut = 0
        page.before { signedOut++ }
        withTimeout(5_000) { page.asked.first { it != null } }
        assertEquals(0, signedOut)

        coEvery { sync.verifyProfilePin(1, "1111") } returns answer(false)
        page.submit("1111")
        assertEquals("wrong", page.error.value)
        coEvery { sync.verifyProfilePin(1, "1111") } returns answer(false, wait = 30)
        page.submit("1111")
        assertEquals("wait", page.error.value)
        coEvery { sync.verifyProfilePin(1, "1111") } returns Result.failure(IOException("offline"))
        page.submit("1111")
        assertEquals("check the connection", page.error.value)
        assertEquals(0, signedOut)

        coEvery { sync.verifyProfilePin(1, "2222") } returns answer(true)
        page.submit("2222")
        assertEquals(1, signedOut)
        assertNull(page.asked.value)

        page.before { signedOut++ }
        withTimeout(5_000) { page.asked.first { it != null } }
        assertEquals(1, signedOut)
        coVerify(exactly = 0) { sync.verifyProfilePin(2, any()) }
    }

    @Test
    fun `leaving the PIN page signs nothing out`() = runBlocking<Unit> {
        val page = SignOutPinViewModel(context, gate())
        var signedOut = false
        page.before { signedOut = true }
        withTimeout(5_000) { page.asked.first { it != null } }
        page.cancel()
        coEvery { sync.verifyProfilePin(1, "2222") } returns answer(true)
        page.submit("2222")
        assertFalse(signedOut)
    }

    @Test
    fun `with nothing signed in the way on is not held up`() {
        var gone = false
        SignOutPinViewModel(context, gate(signedIn = false)).before { gone = true }
        assertTrue(gone)
    }

    @Test
    fun `every way to sign out goes through the question`() {
        val pages = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
            .resolve("com/nuvio/tv/ui").walkTopDown().filter { it.extension == "kt" && !it.name.endsWith("ViewModel.kt") }
        val ways = Regex("""(?<!@)\b\w*[vV]iewModel(::|\.)(signOut|continueWithoutAccount|connectDiscoveredServer|useOfficialServer)\b""")
        val found = pages.flatMap { file ->
            val lines = file.readLines()
            lines.indices.filter { ways.containsMatchIn(lines[it]) }.map { file.name to lines.subList(maxOf(0, it - 1), it + 1).joinToString(" ") }
        }.toList()
        assertEquals(6, found.size)
        val open = found.filterNot { (_, text) -> "signOutPin.before" in text || "onSignOut = viewModel::signOut" in text }
        assertEquals(emptyList<Pair<String, String>>(), open)
    }
}
