package com.nuvio.tv.data.repository

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.trakt.TraktApp
import com.nuvio.tv.core.trakt.TraktApps
import com.nuvio.tv.core.trakt.TraktTokenApps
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
        ).apply { apps = oneApp }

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
        ).apply { apps = oneApp }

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

    /** One app with a secret, whatever this build was made with. */
    private val oneApp = TraktApps(TraktApp(BuildConfig.TRAKT_CLIENT_ID, "secret"), null)
    private fun service() = TraktAuthService(mockk<Context>(relaxed = true), api, store, notices).apply { apps = oneApp }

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

        coVerify(exactly = 1) { store.saveToken(renewed, 3, BuildConfig.TRAKT_CLIENT_ID) }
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

        coVerify(exactly = 1) { store.saveToken(renewed, null, BuildConfig.TRAKT_CLIENT_ID) }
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

    private val twoApps = TraktApps(TraktApp("new-app", null), TraktApp("old-app", "old-secret"))
    private fun twoAppService() = service().apply { apps = twoApps }
    private fun freshState() = authenticatedState().copy(createdAt = System.currentTimeMillis() / 1000L)

    @Test
    fun `an older sign-in is renewed with the app it was made with`() = runTest {
        coEvery { store.getCurrentState() } returns authenticatedState()
        coEvery { api.refreshToken(any(), any()) } returns Response.success(renewed)

        assertTrue(twoAppService().refreshTokenIfNeeded())

        coVerify(exactly = 1) { api.refreshToken(match { it.clientId == "old-app" && it.clientSecret == "old-secret" }, "old-app") }
        coVerify(exactly = 1) { store.saveToken(renewed, null, "old-app") }
    }

    @Test
    fun `a new sign-in is renewed with the new app and no secret`() = runTest {
        coEvery { store.getCurrentState() } returns authenticatedState().copy(clientId = "new-app")
        coEvery { api.refreshToken(any(), any()) } returns Response.success(renewed)

        assertTrue(twoAppService().refreshTokenIfNeeded())

        coVerify(exactly = 1) { api.refreshToken(match { it.clientId == "new-app" && it.clientSecret == null }, null) }
        coVerify(exactly = 1) { store.saveToken(renewed, null, "new-app") }
    }

    @Test
    fun `the only app being refused never ends a sign-in`() = runTest {
        coEvery { store.getCurrentState() } returns authenticatedState()
        coEvery { api.refreshToken(any()) } answers { Response.error(401, "{\"error\":\"invalid_client\"}".toResponseBody()) }

        assertFalse(service().refreshTokenIfNeeded())

        coVerify(exactly = 0) { store.endKeepingAccount(any()) }
        coVerify(exactly = 0) { store.clearAuth(any()) }
        coVerify(exactly = 0) { notices.markTraktAppChanged() }
    }

    @Test
    fun `a block at Trakt's front door does not touch an older sign-in`() = runTest {
        coEvery { store.getCurrentState() } returns freshState()
        coEvery { api.getLastActivities(any()) } answers { Response.error(403, "error code: 1010".toResponseBody()) }

        twoAppService().executeAuthorizedRequest { api.getLastActivities(it) }

        coVerify(exactly = 0) { api.refreshToken(any(), any()) }
        coVerify(exactly = 0) { notices.markTraktAppChanged() }
    }

    @Test
    fun `a request with an older sign-in names the older app`() = runTest {
        coEvery { store.getCurrentState() } returns freshState().copy(accessToken = "older-token")
        coEvery { api.getLastActivities(any()) } answers { Response.error(404, "".toResponseBody()) }

        twoAppService().executeAuthorizedRequest { api.getLastActivities(it) }

        assertEquals("old-app", TraktTokenApps.clientIdFor("Bearer older-token"))
        assertNull(TraktTokenApps.clientIdFor("Bearer another-token"))
        assertNull(TraktTokenApps.clientIdFor(null))
    }

    @Test
    fun `a code asked for with the older app is not used up by the new one`() = runTest {
        coEvery { store.getCurrentState() } returns TraktAuthState(deviceCode = "code", expiresAt = Long.MAX_VALUE)

        assertEquals(TraktTokenPollResult.Expired, twoAppService().pollDeviceToken())

        coVerify(exactly = 1) { store.clearDeviceFlow() }
        coVerify(exactly = 0) { api.requestDeviceToken(any()) }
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
