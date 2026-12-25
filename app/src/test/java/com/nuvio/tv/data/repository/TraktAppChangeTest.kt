package com.nuvio.tv.data.repository

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.di.NetworkModule
import com.nuvio.tv.core.tracking.PendingTrackerMark
import com.nuvio.tv.core.tracking.PendingTrackerMarkStore
import com.nuvio.tv.core.tracking.TrackerMarkRetryCore
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingHistoryItem
import com.nuvio.tv.core.tracking.TrackingHistoryWriter
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingMutationResult
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.core.tracking.TrackingScrobbleEvent
import com.nuvio.tv.core.tracking.TrackingScrobbleFailure
import com.nuvio.tv.core.tracking.markAccount
import com.nuvio.tv.core.tracking.takesMarks
import com.nuvio.tv.core.trakt.TraktApp
import com.nuvio.tv.core.trakt.TraktApps
import com.nuvio.tv.data.local.AuthSessionNoticeDataStore
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.remote.api.TraktApi
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceCodeResponseDto
import com.nuvio.tv.data.remote.dto.trakt.TraktLastActivitiesResponseDto
import com.nuvio.tv.data.remote.dto.trakt.TraktTokenResponseDto
import com.nuvio.tv.inMemoryStoreFactory
import com.nuvio.tv.profileManagerMock
import com.nuvio.tv.ui.screens.settings.TraktConnectionMode
import com.nuvio.tv.ui.screens.settings.traktConnectionMode
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class TraktAppChangeTest {
    private val activeProfile = MutableStateFlow(1)
    private val store = TraktAuthDataStore(inMemoryStoreFactory(), profileManagerMock(activeProfile))
    private val api = mockk<TraktApi>()
    private val notices = mockk<AuthSessionNoticeDataStore>(relaxed = true)
    private val newApp = BuildConfig.TRAKT_CLIENT_ID

    private fun service() = TraktAuthService(mockk<Context>(relaxed = true), api, store, notices).apply {
        apps = TraktApps(TraktApp(newApp, null), TraktApp("old-app", "old-secret"))
    }

    private fun token(name: String, expiresIn: Int = 604_800) = TraktTokenResponseDto(
        accessToken = name, tokenType = "bearer", expiresIn = expiresIn, refreshToken = "$name-refresh",
        createdAt = System.currentTimeMillis() / 1000L
    )

    private suspend fun olderSignIn(profileId: Int = 1, expiresIn: Int = 604_800) {
        store.startSignIn(token("old-token", expiresIn), profileId, "old-app")
        store.saveUser("Viewer", "viewer")
    }

    private fun <T> refusal(code: Int, body: String): Response<T> = Response.error(code, body.toResponseBody())

    @Test
    fun `a refused app keeps the older sign-in, tells once and recovers by itself`() = runTest {
        olderSignIn(expiresIn = 1)
        coEvery { api.refreshToken(any(), any()) } answers { refusal(401, "{\"error\":\"invalid_client\"}") }

        assertFalse(service().refreshTokenIfNeeded())
        assertFalse(service().refreshTokenIfNeeded())

        assertEquals("old-token", store.getCurrentState().accessToken)
        assertTrue(store.getCurrentState().appRefused)
        coVerify(exactly = 1) { notices.markTraktAppChanged() }

        coEvery { api.refreshToken(any(), any()) } returns Response.success(token("renewed"))
        coEvery { api.getLastActivities(any()) } returns Response.success(mockk<TraktLastActivitiesResponseDto>())
        service().executeAuthorizedRequest { api.getLastActivities(it) }

        assertEquals("renewed", store.getCurrentState().accessToken)
        assertEquals("old-app", store.getCurrentState().clientId)
        assertFalse(store.getCurrentState().appRefused)
        coVerify(exactly = 0) { notices.markTraktReconnectRequired() }
    }

    @Test
    fun `a forbidden answer keeps the older sign-in and the answer`() = runTest {
        olderSignIn()
        coEvery { api.getLastActivities(any()) } answers { refusal(403, "Forbidden") }

        val answer = service().executeAuthorizedRequest { api.getLastActivities(it) }
        service().executeAuthorizedRequest { api.getLastActivities(it) }

        assertEquals("Forbidden", answer?.errorBody()?.string())
        assertTrue(store.getCurrentState().isAuthenticated)
        assertTrue(store.getCurrentState().appRefused)
        coVerify(exactly = 1) { notices.markTraktAppChanged() }
        coVerify(exactly = 0) { api.refreshToken(any(), any()) }
    }

    @Test
    fun `an older sign-in Trakt ended is signed out but its account is remembered`() = runTest {
        olderSignIn(expiresIn = 1)
        coEvery { api.refreshToken(any(), any()) } answers { refusal(400, "{\"error\":\"invalid_grant\"}") }

        assertFalse(service().refreshTokenIfNeeded())

        assertFalse(store.getCurrentState().isAuthenticated)
        assertEquals("viewer", store.markAccount(1, ended = true))
        assertNull(store.markAccount(1, ended = false))
        coVerify(exactly = 2) { api.refreshToken(any(), any()) }
        coVerify(exactly = 1) { notices.markTraktAppChanged() }
    }

    @Test
    fun `backing out of a new sign-in leaves the older one and its message`() = runTest {
        olderSignIn()
        store.setAppRefused(true, 1)
        assertEquals(TraktConnectionMode.CONNECTED, traktConnectionMode(store.getCurrentState()))
        store.saveDeviceFlow(TraktDeviceCodeResponseDto("device", "CODE", "https://auth.trakt.tv/activate", 600, 5), newApp)
        assertEquals(TraktConnectionMode.AWAITING_APPROVAL, traktConnectionMode(store.getCurrentState()))

        store.clearDeviceFlow()

        val state = store.getCurrentState()
        assertEquals(TraktConnectionMode.CONNECTED, traktConnectionMode(state))
        assertEquals("old-token", state.accessToken)
        assertTrue(state.appRefused)
    }

    @Test
    fun `a new sign-in takes over and gets the marks of the same account`() = runTest {
        val (core, sent, marks) = marks()
        waitingMark(core)

        signInAgainAs("viewer")

        assertEquals("new-token", store.getCurrentState().accessToken)
        assertEquals(newApp, store.getCurrentState().clientId)
        assertFalse(store.getCurrentState().appRefused)
        assertNull(store.getCurrentState().deviceCode)
        assertEquals(1, core.retry())
        assertEquals(1, sent.size)
        assertTrue(marks.read().isEmpty())
    }

    @Test
    fun `a new sign-in of somebody else never gets the marks of the old account`() = runTest {
        val (core, sent, marks) = marks()
        waitingMark(core)

        signInAgainAs(null)
        assertEquals(0, core.retry())
        assertEquals("a mark waits until the new account is known", 1, marks.read().size)
        store.saveUser("Someone", "someone")
        assertEquals(0, core.retry())

        assertTrue(sent.isEmpty())
        assertTrue(marks.read().isEmpty())
    }

    @Test
    fun `two profiles on two apps each name their own app`() = runTest {
        olderSignIn(profileId = 1)
        store.startSignIn(token("new-token"), 2, newApp)
        val headers = mutableListOf<String?>()
        val http = NetworkModule.provideTraktOkHttpClient(OkHttpClient()).newBuilder().addInterceptor { chain ->
            headers += chain.request().header("trakt-api-key")
            okhttp3.Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("{}".toResponseBody()).build()
        }.build()
        coEvery { api.getLastActivities(any()) } answers {
            http.newCall(Request.Builder().url("https://api.trakt.tv/sync/last_activities").header("Authorization", firstArg<String>()).build()).execute().close()
            Response.success(mockk<TraktLastActivitiesResponseDto>())
        }
        val service = service()

        for (profile in listOf(1, 2, 1)) {
            activeProfile.value = profile
            service.executeAuthorizedRequest { api.getLastActivities(it) }
        }

        assertEquals(listOf("old-app", newApp, "old-app"), headers)
    }

    private suspend fun signInAgainAs(account: String?) {
        store.saveDeviceFlow(TraktDeviceCodeResponseDto("device", "CODE", "https://auth.trakt.tv/activate", 600, 5), newApp)
        coEvery { api.requestDeviceToken(any()) } returns Response.success(token("new-token"))
        coEvery { api.getUserSettings(any()) } answers { refusal(404, "") }
        assertTrue(service().pollDeviceToken() is TraktTokenPollResult.Approved)
        coVerify(exactly = 1) { api.requestDeviceToken(match { it.clientId == newApp && it.clientSecret == null }) }
        assertNull(store.getCurrentState().userSlug)
        if (account != null) store.saveUser(account, account)
    }

    private class Marks : PendingTrackerMarkStore {
        private var kept = emptyList<PendingTrackerMark>()
        override fun read() = kept
        override fun write(marks: List<PendingTrackerMark>) { kept = marks }
    }

    private fun marks(): Triple<TrackerMarkRetryCore, List<TrackingHistoryItem>, Marks> {
        val sent = mutableListOf<TrackingHistoryItem>()
        val writer = object : TrackingHistoryWriter {
            override val providerId = TrackingProviderId.TRAKT
            override suspend fun addToHistory(profileId: Int, items: Collection<TrackingHistoryItem>): TrackingMutationResult {
                sent += items
                return TrackingMutationResult(attemptedCount = items.size)
            }
            override suspend fun removeFromHistory(profileId: Int, items: Collection<TrackingMediaReference>) =
                TrackingMutationResult(attemptedCount = items.size)
        }
        val marks = Marks()
        val core = TrackerMarkRetryCore(
            marks, { writer }, { store.getCurrentState().isAuthenticated && store.takesMarks() }, { 1 }, System::currentTimeMillis,
            { _, profileId, ended -> store.markAccount(profileId, ended) }
        )
        return Triple(core, sent, marks)
    }

    private suspend fun waitingMark(core: TrackerMarkRetryCore) {
        olderSignIn()
        store.setAppRefused(true, 1)
        val film = TrackingMediaReference(kind = TrackingMediaKind.MOVIE, title = "Film", ids = TrackingExternalIds(imdb = "tt1"))
        core.noteFailedStops(1, TrackingScrobbleEvent(film, 95.0), listOf(TrackingScrobbleFailure(TrackingProviderId.TRAKT, RuntimeException("403"))))
        assertEquals(0, core.retry())
        assertEquals(1, core.waiting())
    }
}
