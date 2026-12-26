package com.nuvio.tv.core.auth

import com.nuvio.tv.data.local.AuthSessionNoticeDataStore
import com.nuvio.tv.data.repository.AuthDiagnosticReportRepository
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.ServerConfiguration
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rating limits wait for the account whose data is cleared, so each clearing has to name the right one. */
class SignOutDataOwnerTest {
    private val auth = mockk<Auth>(relaxed = true) {
        every { sessionStatus } returns MutableStateFlow<SessionStatus>(mockk(relaxed = true))
        every { currentSessionOrNull() } returns null
    }
    private val reset = mockk<AccountLocalDataResetService>(relaxed = true)
    private val notices = mockk<AuthSessionNoticeDataStore>(relaxed = true) { coEvery { dataOwner() } returns "saved" }

    private fun signedIn(state: AuthState, block: suspend (AuthManager) -> Unit) = runBlocking {
        val config = mockk<ServerConfiguration>(relaxed = true) { every { isCustom } returns false }
        val client = OkHttpClient()
        val manager = AuthManager(
            auth, mockk(relaxed = true), client, client, notices, reset, mockk<AuthDiagnosticReportRepository>(relaxed = true),
            config, dagger.Lazy { SignOutSafetyCopy {} }, mockk(relaxed = true)
        )
        val scope = manager.javaClass.getDeclaredField("scope").apply { isAccessible = true }.get(manager) as CoroutineScope
        scope.coroutineContext[Job]!!.cancelAndJoin()
        @Suppress("UNCHECKED_CAST")
        (manager.javaClass.getDeclaredField("_authState").apply { isAccessible = true }.get(manager) as MutableStateFlow<AuthState>).value = state
        block(manager)
    }

    private val open = AuthState.FullAccount("a", "a@example.invalid")

    @Test
    fun `signing out names the account that was open`() = signedIn(open) { manager ->
        assertTrue(manager.holdsSession)
        manager.signOut()
        assertFalse(manager.holdsSession)
        coVerify(exactly = 1) { reset.clearAfterSignOut("a") }
    }

    @Test
    fun `changing the server names it too`() = signedIn(open) { manager ->
        manager.prepareForServerSwitch()
        coVerify(exactly = 1) { reset.clearAfterSignOut("a") }
    }

    @Test
    fun `a sign-in not checked yet is ended under the account the box remembers`() = signedIn(AuthState.Loading) { manager ->
        every { auth.currentSessionOrNull() } returns mockk(relaxed = true)
        assertTrue(manager.holdsSession)
        manager.continueWithoutAccount()
        coVerify(exactly = 1) { reset.clearAfterSignOut("saved") }
    }

    @Test
    fun `an account that can't be read doesn't stop the sign-out`() = signedIn(AuthState.Loading) { manager ->
        coEvery { notices.dataOwner() } throws IOException("damaged")
        manager.signOut()
        coVerify(exactly = 1) { reset.clearAfterSignOut(null) }
    }
}
