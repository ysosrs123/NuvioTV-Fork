package com.nuvio.tv.data.repository

import android.content.Context
import com.nuvio.tv.data.local.AuthSessionNoticeDataStore
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.local.TraktAuthState
import com.nuvio.tv.data.remote.api.TraktApi
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import com.nuvio.tv.data.remote.api.TRAKT_AUTH_URL
import com.nuvio.tv.data.remote.dto.trakt.TraktTokenResponseDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import retrofit2.http.POST

@OptIn(ExperimentalCoroutinesApi::class)
class TraktAuthServiceTest {
    @Test
    fun `refresh token 400 clears credentials and prevents another refresh`() = runTest {
        val traktApi = mockk<TraktApi>()
        val traktAuthDataStore = mockk<TraktAuthDataStore>()
        val authSessionNoticeDataStore = mockk<AuthSessionNoticeDataStore>()
        var authState = authenticatedState()

        coEvery { traktAuthDataStore.getCurrentState() } answers { authState }
        coEvery { traktAuthDataStore.clearAuth() } answers { authState = TraktAuthState() }
        coEvery { authSessionNoticeDataStore.markTraktReconnectRequired() } returns Unit
        coEvery { traktApi.refreshToken(any()) } answers { Response.error(400, "invalid_grant".toResponseBody()) }

        val service = TraktAuthService(
            context = mockk<Context>(relaxed = true),
            traktApi = traktApi,
            traktAuthDataStore = traktAuthDataStore,
            authSessionNoticeDataStore = authSessionNoticeDataStore
        )

        assertFalse(service.refreshTokenIfNeeded(force = true))
        assertEquals(2_000L, currentTime)
        assertFalse(service.refreshTokenIfNeeded(force = true))

        // A rejected refresh is retried once, two seconds later, before the credentials are cleared.
        coVerify(exactly = 2) { traktApi.refreshToken(any()) }
        coVerify(exactly = 1) { authSessionNoticeDataStore.markTraktReconnectRequired() }
        coVerify(exactly = 1) { traktAuthDataStore.clearAuth() }
    }

    @Test
    fun `a request without a Trakt account is skipped and the reason is kept once`() = runTest {
        val traktApi = mockk<TraktApi>()
        val traktAuthDataStore = mockk<TraktAuthDataStore>()
        coEvery { traktAuthDataStore.getCurrentState() } returns TraktAuthState()
        val service = TraktAuthService(
            context = mockk<Context>(relaxed = true),
            traktApi = traktApi,
            traktAuthDataStore = traktAuthDataStore,
            authSessionNoticeDataStore = mockk(relaxed = true)
        )

        repeat(3) {
            assertNull(service.executeAuthorizedRequest { header -> traktApi.getLastActivities(header) })
        }

        assertEquals(setOf("not signed in"), service.reportedFailureKinds())
        coVerify(exactly = 0) { traktApi.getLastActivities(any()) }
    }

    @Test
    fun `refresh token server error keeps credentials and allows a later retry`() = runTest {
        val traktApi = mockk<TraktApi>()
        val traktAuthDataStore = mockk<TraktAuthDataStore>()
        val authSessionNoticeDataStore = mockk<AuthSessionNoticeDataStore>()
        val authState = authenticatedState()

        coEvery { traktAuthDataStore.getCurrentState() } returns authState
        coEvery { traktApi.refreshToken(any()) } returns Response.error(503, "unavailable".toResponseBody())

        val service = TraktAuthService(
            context = mockk<Context>(relaxed = true),
            traktApi = traktApi,
            traktAuthDataStore = traktAuthDataStore,
            authSessionNoticeDataStore = authSessionNoticeDataStore
        )

        assertFalse(service.refreshTokenIfNeeded(force = true))
        assertFalse(service.refreshTokenIfNeeded(force = true))

        coVerify(exactly = 2) { traktApi.refreshToken(any()) }
        coVerify(exactly = 0) { authSessionNoticeDataStore.markTraktReconnectRequired() }
        coVerify(exactly = 0) { traktAuthDataStore.clearAuth() }
    }

    private val api = mockk<TraktApi>()
    private val store = mockk<TraktAuthDataStore>(relaxed = true)
    private val notices = mockk<AuthSessionNoticeDataStore>(relaxed = true)
    private val renewed = TraktTokenResponseDto(
        accessToken = "new-access",
        tokenType = "bearer",
        expiresIn = 604_800,
        refreshToken = "new-refresh",
        createdAt = System.currentTimeMillis() / 1000L
    )

    private fun service() = TraktAuthService(mockk<Context>(relaxed = true), api, store, notices)

    @Test
    fun `leaving the screen during a renewal still saves the new sign-in, to the profile it belongs to`() = runTest {
        val answer = CompletableDeferred<Response<TraktTokenResponseDto>>()
        coEvery { store.getCurrentState() } returns authenticatedState().copy(profileId = 3)
        coEvery { api.refreshToken(any()) } coAnswers { answer.await() }

        val screen = launch { service().refreshTokenIfNeeded() }
        runCurrent()
        screen.cancel()
        answer.complete(Response.success(renewed))
        screen.join()

        coVerify(exactly = 1) { store.saveToken(renewed, 3) }
    }

    @Test
    fun `a refusal that is not invalid_grant keeps the sign-in and pauses requests`() = runTest {
        coEvery { store.getCurrentState() } returns authenticatedState()
        coEvery { api.refreshToken(any()) } returns Response.error(403, "error code: 1010".toResponseBody())
        val service = service()

        assertFalse(service.refreshTokenIfNeeded())

        assertFalse(service.isCircuitClosed())
        coVerify(exactly = 1) { api.refreshToken(any()) }
        coVerify(exactly = 0) { store.clearAuth(any()) }
        coVerify(exactly = 0) { notices.markTraktReconnectRequired() }
    }

    @Test
    fun `a refused secret is left out on a second try`() = runTest {
        coEvery { store.getCurrentState() } returns authenticatedState()
        coEvery { api.refreshToken(match { it.clientSecret != null }) } returns
            Response.error(400, "{\"error\":\"invalid_client\"}".toResponseBody())
        coEvery { api.refreshToken(match { it.clientSecret == null }) } returns Response.success(renewed)

        assertTrue(service().refreshTokenIfNeeded())

        coVerify(exactly = 1) { store.saveToken(renewed, null) }
        coVerify(exactly = 0) { store.clearAuth(any()) }
    }

    @Test
    fun `a token another request already renewed is not renewed again`() = runTest {
        coEvery { store.getCurrentState() } returns authenticatedState().copy(
            accessToken = "new-access",
            createdAt = System.currentTimeMillis() / 1000L
        )

        assertTrue(service().refreshTokenIfNeeded(force = true, rejectedAccessToken = "access-token"))

        coVerify(exactly = 0) { api.refreshToken(any()) }
    }

    @Test
    fun `every sign-in call goes to Trakt's sign-in host and nothing else does`() {
        val paths = TraktApi::class.java.declaredMethods.mapNotNull { it.getAnnotation(POST::class.java)?.value }
        val signIn = paths.filter { "oauth/" in it }

        assertEquals(4, signIn.size)
        assertTrue(signIn.all { it.startsWith(TRAKT_AUTH_URL) })
        assertTrue((paths - signIn.toSet()).none { it.startsWith("http") })
    }

    private fun authenticatedState(): TraktAuthState {
        return TraktAuthState(
            accessToken = "access-token",
            refreshToken = "refresh-token",
            tokenType = "bearer",
            createdAt = 1L,
            expiresIn = 3600
        )
    }
}
