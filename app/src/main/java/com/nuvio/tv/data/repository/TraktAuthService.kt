package com.nuvio.tv.data.repository

import android.content.Context
import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.core.trakt.TraktApps
import com.nuvio.tv.core.trakt.TraktTokenApps
import com.nuvio.tv.core.trakt.isTraktAppRefusal
import com.nuvio.tv.data.local.AuthSessionNoticeDataStore
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.local.TraktAuthState
import com.nuvio.tv.data.remote.api.TraktApi
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceCodeRequestDto
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceCodeResponseDto
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceTokenRequestDto
import com.nuvio.tv.data.remote.dto.trakt.TraktRefreshTokenRequestDto
import com.nuvio.tv.data.remote.dto.trakt.TraktRevokeRequestDto
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

sealed interface TraktTokenPollResult {
    data object Pending : TraktTokenPollResult
    data object AlreadyUsed : TraktTokenPollResult
    data object Expired : TraktTokenPollResult
    data object Denied : TraktTokenPollResult
    data class SlowDown(val pollIntervalSeconds: Int) : TraktTokenPollResult
    data class Approved(val username: String?) : TraktTokenPollResult
    data class Failed(val reason: String) : TraktTokenPollResult
}

internal enum class TraktRefreshRefusal { SIGN_IN_ENDED, CLIENT_REFUSED, OTHER_REFUSAL }

/** Only invalid_grant means the sign-in is over. A block at Trakt's front door or a refused app leaves it in place. */
internal fun traktRefreshRefusal(code: Int, errorBody: String?): TraktRefreshRefusal? {
    if (code != 400 && code != 401 && code != 403) return null
    val body = errorBody.orEmpty()
    return when {
        "invalid_grant" in body -> TraktRefreshRefusal.SIGN_IN_ENDED
        "invalid_client" in body -> TraktRefreshRefusal.CLIENT_REFUSED
        else -> TraktRefreshRefusal.OTHER_REFUSAL
    }
}

@Singleton
class TraktAuthService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val traktApi: TraktApi,
    private val traktAuthDataStore: TraktAuthDataStore,
    private val authSessionNoticeDataStore: AuthSessionNoticeDataStore
) {
    @androidx.annotation.VisibleForTesting
    internal var apps: TraktApps = TraktApps.fromBuild()

    private val refreshLeewaySeconds = 60L
    private val refreshFatalRetryDelayMs = 2_000L
    private val writeRequestMutex = Mutex()
    private val tokenRefreshMutex = Mutex()
    private var lastWriteRequestAtMs = 0L
    private val minWriteIntervalMs = 1_000L
    private val transientRetryStatusCodes = setOf(502, 503, 504, 520, 521, 522)
    private val nonRetryableStatusCodes = setOf(400, 403, 404, 405, 409, 412, 420, 422, 423, 426)

    @Volatile private var circuitOpenUntilMs = 0L
    private val circuitFailures = AtomicInteger(0)
    private val circuitBaseCooldownMs = 5 * 60_000L
    private val circuitMaxCooldownMs = 60 * 60_000L

    private val rateLimitWindowMs = 5 * 60_000L
    private val rateLimitMaxCalls = 900
    private val getRequestTimestamps = ArrayDeque<Long>()
    private val rateLimitMutex = Mutex()

    private fun isCircuitOpen(): Boolean {
        return System.currentTimeMillis() < circuitOpenUntilMs
    }

    fun isCircuitClosed(): Boolean = !isCircuitOpen()

    private fun tripCircuit(reason: String) {
        val failures = circuitFailures.incrementAndGet()
        val cooldownMs = (circuitBaseCooldownMs shl (failures - 1).coerceAtMost(4))
            .coerceAtMost(circuitMaxCooldownMs)
        circuitOpenUntilMs = System.currentTimeMillis() + cooldownMs
        Log.w("TraktAuthService",
            "Circuit breaker OPEN: $reason (failures=$failures, cooldown=${cooldownMs / 1000}s)")
    }

    private fun resetCircuit() {
        if (circuitFailures.get() > 0) {
            trace("Circuit breaker reset after successful request")
        }
        circuitFailures.set(0)
        circuitOpenUntilMs = 0L
    }

    private suspend fun acquireGetRateSlot() {
        rateLimitMutex.withLock {
            val now = System.currentTimeMillis()
            val windowStart = now - rateLimitWindowMs
            while (getRequestTimestamps.isNotEmpty() && getRequestTimestamps.first() < windowStart) {
                getRequestTimestamps.removeFirst()
            }
            if (getRequestTimestamps.size >= rateLimitMaxCalls) {
                val oldestInWindow = getRequestTimestamps.first()
                val waitMs = oldestInWindow + rateLimitWindowMs - now + 100L
                if (waitMs > 0) {
                    Log.w("TraktAuthService",
                        "GET rate limit approaching (${getRequestTimestamps.size}/$rateLimitMaxCalls in window), delaying ${waitMs}ms")
                    delay(waitMs)
                }
                val afterDelay = System.currentTimeMillis()
                val newWindowStart = afterDelay - rateLimitWindowMs
                while (getRequestTimestamps.isNotEmpty() && getRequestTimestamps.first() < newWindowStart) {
                    getRequestTimestamps.removeFirst()
                }
            }
            getRequestTimestamps.addLast(System.currentTimeMillis())
        }
    }

    private fun trace(message: String) {
        if (BuildConfig.DEBUG) {
            Log.d("TraktAuthService", message)
        }
    }

    private fun traktRedirectUri(): String {
        return BuildConfig.TRAKT_REDIRECT_URI.ifBlank { "urn:ietf:wg:oauth:2.0:oob" }
    }

    fun hasRequiredCredentials(): Boolean {
        return apps.current.clientId.isNotBlank()
    }

    suspend fun getCurrentAuthState(): TraktAuthState = traktAuthDataStore.getCurrentState()

    suspend fun startDeviceAuth(): Result<TraktDeviceCodeResponseDto> {
        if (!hasRequiredCredentials()) {
            return Result.failure(IllegalStateException(context.getString(R.string.trakt_error_missing_credentials)))
        }

        // Reuse an existing, still-valid device flow if one is already active.
        // This avoids re-hitting /oauth/device/code (which is tightly rate-limited
        // by Trakt) when the user navigates back to the login screen or taps the
        // Connect button twice in a row — see issue #1197.
        val state = getCurrentAuthState()
        val existingExpiresAt = state.expiresAt
        val existingCode = state.deviceCode
        if (
            !existingCode.isNullOrBlank() &&
            existingExpiresAt != null &&
            System.currentTimeMillis() < existingExpiresAt &&
            apps.of(state.deviceClientId) == apps.current
        ) {
            return Result.success(
                TraktDeviceCodeResponseDto(
                    deviceCode = existingCode,
                    userCode = state.userCode.orEmpty(),
                    verificationUrl = state.verificationUrl.orEmpty(),
                    expiresIn = ((existingExpiresAt - System.currentTimeMillis()) / 1000L)
                        .coerceAtLeast(0L)
                        .toInt(),
                    interval = state.pollInterval ?: 5
                )
            )
        }

        // Issue a request, auto-retrying once on a transient 429 using the
        // Retry-After header when the server supplies a short back-off.
        suspend fun requestOnce(): Response<TraktDeviceCodeResponseDto> =
            traktApi.requestDeviceCode(
                TraktDeviceCodeRequestDto(clientId = apps.current.clientId)
            )

        var response = try {
            requestOnce()
        } catch (e: IOException) {
            return Result.failure(IllegalStateException(context.getString(R.string.trakt_error_network_retry)))
        }

        if (response.code() == 429) {
            val retryAfterSeconds = response.headers()["Retry-After"]?.toLongOrNull()
            if (retryAfterSeconds != null && retryAfterSeconds in 1L..10L) {
                delay(retryAfterSeconds * 1000L)
                response = try {
                    requestOnce()
                } catch (e: IOException) {
                    return Result.failure(IllegalStateException(context.getString(R.string.trakt_error_network_retry)))
                }
            }
        }

        val body = response.body()
        if (response.isSuccessful && body != null) {
            traktAuthDataStore.saveDeviceFlow(body, apps.current.clientId)
            return Result.success(body)
        }

        if (response.code() == 429) {
            val retryAfter = response.headers()["Retry-After"]?.toLongOrNull()
            val minutes = ((retryAfter ?: 300L) + 59L) / 60L
            return Result.failure(
                IllegalStateException(context.getString(R.string.trakt_error_rate_limited_minutes, minutes))
            )
        }

        return Result.failure(
            IllegalStateException(context.getString(R.string.trakt_error_failed_start_code, response.code()))
        )
    }

    suspend fun pollDeviceToken(): TraktTokenPollResult {
        if (!hasRequiredCredentials()) {
            return TraktTokenPollResult.Failed(context.getString(R.string.trakt_error_missing_credentials))
        }

        val state = getCurrentAuthState()
        val deviceCode = state.deviceCode
        if (deviceCode.isNullOrBlank()) {
            return TraktTokenPollResult.Failed(context.getString(R.string.trakt_error_no_active_device_code))
        }
        if (apps.of(state.deviceClientId) != apps.current) {
            traktAuthDataStore.clearDeviceFlow()
            return TraktTokenPollResult.Expired
        }

        val response = try {
            traktApi.requestDeviceToken(
                TraktDeviceTokenRequestDto(
                    code = deviceCode,
                    clientId = apps.current.clientId,
                    clientSecret = apps.current.clientSecret
                )
            )
        } catch (e: IOException) {
            return TraktTokenPollResult.Failed(context.getString(R.string.trakt_error_network_will_retry))
        }

        val tokenBody = response.body()
        if (response.isSuccessful && tokenBody != null) {
            resetCircuit()
            // Not while the sign-in this one replaces is being renewed, or that renewal would be written over it.
            withContext(NonCancellable) {
                tokenRefreshMutex.withLock {
                    traktAuthDataStore.startSignIn(tokenBody, state.profileId, apps.current.clientId)
                }
                authSessionNoticeDataStore.markTraktAuthenticated()
            }
            traktAuthDataStore.clearDeviceFlow()
            val user = fetchUserSettings()
            return TraktTokenPollResult.Approved(user)
        }

        return when (response.code()) {
            400 -> TraktTokenPollResult.Pending
            409 -> {
                traktAuthDataStore.clearDeviceFlow()
                TraktTokenPollResult.AlreadyUsed
            }
            404 -> {
                traktAuthDataStore.clearDeviceFlow()
                TraktTokenPollResult.Failed(context.getString(R.string.trakt_error_invalid_device_code))
            }
            410 -> {
                traktAuthDataStore.clearDeviceFlow()
                TraktTokenPollResult.Expired
            }
            418 -> {
                traktAuthDataStore.clearDeviceFlow()
                TraktTokenPollResult.Denied
            }
            429 -> {
                val nextInterval = ((state.pollInterval ?: 5) + 5).coerceAtMost(60)
                traktAuthDataStore.updatePollInterval(nextInterval)
                TraktTokenPollResult.SlowDown(nextInterval)
            }
            else -> TraktTokenPollResult.Failed(
                context.getString(R.string.trakt_error_token_polling_failed_code, response.code())
            )
        }
    }

    /**
     * [rejectedAccessToken] is the token Trakt just refused. When another request has renewed it since, that
     * one is used and nothing is renewed again.
     */
    suspend fun refreshTokenIfNeeded(force: Boolean = false, rejectedAccessToken: String? = null): Boolean {
        if (!hasRequiredCredentials()) return false

        return tokenRefreshMutex.withLock {
            val state = getCurrentAuthState()
            if (state.refreshToken == null) return@withLock false
            val alreadyRenewed = rejectedAccessToken != null && state.accessToken != rejectedAccessToken
            if ((!force || alreadyRenewed) && !isTokenExpiredOrExpiring(state)) {
                trace("refreshTokenIfNeeded: token still valid, skip refresh")
                return@withLock true
            }
            // Trakt ends the old refresh token as it answers, so leaving the screen that asked must not lose the new one.
            withContext(NonCancellable) { renewToken(state, state.refreshToken) }
        }
    }

    private suspend fun renewToken(state: TraktAuthState, refreshToken: String): Boolean {
        val app = apps.of(state.clientId)
        val otherApp = app.clientId.takeIf { app != apps.current }
        var clientSecret = app.clientSecret
        var refusals = 0
        while (true) {
            val response = try {
                traktApi.refreshToken(
                    TraktRefreshTokenRequestDto(
                        refreshToken = refreshToken,
                        clientId = app.clientId,
                        clientSecret = clientSecret,
                        redirectUri = traktRedirectUri()
                    ),
                    otherApp
                )
            } catch (e: IOException) {
                Log.w("TraktAuthService", "Network error while refreshing token", e)
                return false
            }

            val tokenBody = response.body()
            if (response.isSuccessful && tokenBody != null) {
                traktAuthDataStore.saveToken(tokenBody, state.profileId, app.clientId)
                authSessionNoticeDataStore.markTraktAuthenticated()
                resetCircuit()
                trace("refreshTokenIfNeeded: success")
                return true
            }

            val code = response.code()
            val errorBody = response.errorBody()?.string()
            when (traktRefreshRefusal(code, errorBody)) {
                TraktRefreshRefusal.SIGN_IN_ENDED -> {
                    refusals++
                    if (refusals < 2) {
                        delay(refreshFatalRetryDelayMs)
                        continue
                    }
                    Log.w("TraktAuthService", "Token refresh refused with HTTP $code invalid_grant; signing out")
                    if (otherApp != null) endOlderSignIn(code, state.profileId) else invalidateCredentials(code, state.profileId)
                    return false
                }
                TraktRefreshRefusal.CLIENT_REFUSED -> if (clientSecret != null) {
                    Log.w("TraktAuthService", "Token refresh refused with HTTP $code invalid_client; trying without the secret")
                    clientSecret = null
                    continue
                } else if (otherApp != null) {
                    tellAppRefusedOnce(state.profileId)
                }
                TraktRefreshRefusal.OTHER_REFUSAL, null -> Unit
            }
            Log.w("TraktAuthService", "Token refresh failed with HTTP $code; keeping credentials")
            if (otherApp != null && isTraktAppRefusal(code, errorBody)) tellAppRefusedOnce(state.profileId)
            if (code == 400 || code == 401 || code == 403) tripCircuit("Token refresh returned $code")
            return false
        }
    }

    /** Waits for a renewal already under way, which would otherwise sign the viewer back in. */
    suspend fun revokeAndLogout() = tokenRefreshMutex.withLock {
        val state = getCurrentAuthState()
        if (hasRequiredCredentials()) {
            val app = apps.of(state.clientId)
            state.accessToken?.let { accessToken ->
                runCatching {
                    traktApi.revokeToken(
                        TraktRevokeRequestDto(
                            token = accessToken,
                            clientId = app.clientId,
                            clientSecret = app.clientSecret
                        ),
                        app.clientId.takeIf { app != apps.current }
                    )
                }
            }
        }
        authSessionNoticeDataStore.markTraktExplicitLogout()
        traktAuthDataStore.clearAuth()
    }

    suspend fun fetchUserSettings(): String? {
        val response = executeAuthorizedRequest { authHeader ->
            traktApi.getUserSettings(authorization = authHeader)
        } ?: return null

        if (!response.isSuccessful) return null

        val username = response.body()?.user?.username
        val slug = response.body()?.user?.ids?.slug
        traktAuthDataStore.saveUser(username = username, userSlug = slug)
        return username
    }

    // Each kind of failure is logged once until a request succeeds again; polls repeat them every few minutes.
    private val reportedFailures: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    @androidx.annotation.VisibleForTesting
    internal fun reportedFailureKinds(): Set<String> = reportedFailures.toSet()

    private fun reportFailure(kind: String, error: Throwable? = null) {
        if (reportedFailures.add(kind)) Log.w("TraktAuthService", "Authorized request failed: $kind", error)
    }

    suspend fun <T> executeAuthorizedRequest(
        call: suspend (authorizationHeader: String) -> Response<T>
    ): Response<T>? = executeAuthorizedRequest(retryRateLimit = true, call = call)

    internal suspend fun <T> executeAuthorizedRequest(
        retryRateLimit: Boolean,
        call: suspend (authorizationHeader: String) -> Response<T>
    ): Response<T>? {
        if (isCircuitOpen()) {
            trace("authorized request: circuit breaker is OPEN, skipping request")
            reportFailure("circuit breaker open")
            return null
        }

        if (getCurrentAuthState().accessToken.isNullOrBlank()) {
            reportFailure("not signed in")
            return null
        }
        var signIn = getValidSignIn() ?: run {
            reportFailure("token refresh failed")
            return null
        }
        var token = signIn.accessToken.orEmpty()
        val previousApp = apps.of(signIn.clientId) != apps.current
        var retriedAuth = false
        var retriedRateLimit = false
        var retriedTransient = false
        var retriedNetwork = false

        while (true) {
            acquireGetRateSlot()

            val response = try {
                call("Bearer $token")
            } catch (e: IOException) {
                if (!retriedNetwork) {
                    trace("authorized request: network error, retrying once")
                    delay(1_000L)
                    retriedNetwork = true
                    continue
                }
                reportFailure("network ${e.javaClass.simpleName}", e)
                return null
            }

            val code = response.code()

            if (response.isSuccessful) {
                resetCircuit()
                reportedFailures.clear()
                if (signIn.appRefused) traktAuthDataStore.setAppRefused(false, signIn.profileId)
                return response
            }
            reportFailure("HTTP $code ${response.raw().request.url.encodedPath}")

            if (code == 403) {
                if (previousApp && !signIn.appRefused && isTraktAppRefusal(code, response.errorTextKept())) {
                    tellAppRefusedOnce(signIn.profileId, token)
                }
                tripCircuit("403 Forbidden (invalid API key or unapproved app) for ${responseTarget(response)}")
                return response
            }

            if (code == 423) {
                tripCircuit("423 Locked User Account for ${responseTarget(response)}")
                return response
            }

            if (code in nonRetryableStatusCodes) {
                trace("authorized request: non-retryable $code for ${responseTarget(response)}")
                return response
            }

            if (code == 401 && !retriedAuth) {
                val refreshed = refreshTokenIfNeeded(force = true, rejectedAccessToken = token)
                if (refreshed) {
                    trace("authorized request: 401 for ${responseTarget(response)}, retrying after token refresh")
                    signIn = getCurrentAuthState().also(::noteApp)
                    token = signIn.accessToken ?: return response
                    retriedAuth = true
                    continue
                }
                tripCircuit("401 Unauthorized and token refresh failed for ${responseTarget(response)}")
                return response
            }

            if (retryRateLimit && code == 429 && !retriedRateLimit) {
                val waitSeconds = delayForRetryAfter(response = response, fallbackSeconds = 2L, maxSeconds = 60L)
                trace("authorized request: 429 for ${responseTarget(response)}, retrying in ${waitSeconds}s")
                retriedRateLimit = true
                continue
            }

            if (code in transientRetryStatusCodes && !retriedTransient) {
                val waitSeconds = delayForRetryAfter(response = response, fallbackSeconds = 30L, maxSeconds = 30L)
                trace("authorized request: transient $code for ${responseTarget(response)}, retrying in ${waitSeconds}s")
                retriedTransient = true
                continue
            }

            return response
        }
    }

    suspend fun <T> executePublicRequest(
        call: suspend () -> Response<T>
    ): Response<T>? {
        if (isCircuitOpen()) {
            trace("public request: circuit breaker is OPEN, skipping request")
            return null
        }

        var retriedRateLimit = false
        var retriedTransient = false
        var retriedNetwork = false

        while (true) {
            acquireGetRateSlot()

            val response = try {
                call()
            } catch (e: IOException) {
                if (!retriedNetwork) {
                    trace("public request: network error, retrying once")
                    delay(1_000L)
                    retriedNetwork = true
                    continue
                }
                Log.w("TraktAuthService", "Network error during public request", e)
                return null
            }

            val code = response.code()

            if (response.isSuccessful) {
                resetCircuit()
                return response
            }

            if (code == 423) {
                tripCircuit("423 Locked User Account for ${responseTarget(response)}")
                return response
            }

            if (code == 401 || code == 403 || code in nonRetryableStatusCodes) {
                trace("public request: non-retryable $code for ${responseTarget(response)}")
                return response
            }

            if (code == 429 && !retriedRateLimit) {
                val waitSeconds = delayForRetryAfter(response = response, fallbackSeconds = 2L, maxSeconds = 60L)
                trace("public request: 429 for ${responseTarget(response)}, retrying in ${waitSeconds}s")
                retriedRateLimit = true
                continue
            }

            if (code in transientRetryStatusCodes && !retriedTransient) {
                val waitSeconds = delayForRetryAfter(response = response, fallbackSeconds = 30L, maxSeconds = 30L)
                trace("public request: transient $code for ${responseTarget(response)}, retrying in ${waitSeconds}s")
                retriedTransient = true
                continue
            }

            return response
        }
    }

    suspend fun <T> executeAuthorizedWriteRequest(
        call: suspend (authorizationHeader: String) -> Response<T>
    ): Response<T>? {
        writeRequestMutex.withLock {
            val now = System.currentTimeMillis()
            val waitMs = (lastWriteRequestAtMs + minWriteIntervalMs - now).coerceAtLeast(0L)
            if (waitMs > 0L) delay(waitMs)
            lastWriteRequestAtMs = System.currentTimeMillis()
        }
        return executeAuthorizedRequest(call)
    }

    private suspend fun getValidSignIn(): TraktAuthState? {
        val state = getCurrentAuthState()
        if (state.accessToken.isNullOrBlank()) return null
        if (refreshTokenIfNeeded(force = false)) {
            return getCurrentAuthState().takeIf { it.accessToken != null }?.also(::noteApp)
        }
        return null
    }

    private fun noteApp(state: TraktAuthState) {
        val app = apps.of(state.clientId)
        if (app != apps.current) state.accessToken?.let { TraktTokenApps.note(it, app.clientId) }
    }

    /** Reads the start of a refusal without using it up for the caller. */
    private fun Response<*>.errorTextKept(): String? = runCatching {
        errorBody()?.source()?.peek()?.let { source ->
            source.request(MAX_REFUSAL_BYTES)
            source.readUtf8(source.buffer.size.coerceAtMost(MAX_REFUSAL_BYTES))
        }
    }.getOrNull()

    /** The sign-in stays and is tried again later. [refusedToken] is left out of it when a newer sign-in took its place. */
    private suspend fun tellAppRefusedOnce(profileId: Int?, refusedToken: String? = null) {
        if (traktAuthDataStore.setAppRefused(true, profileId, refusedToken)) authSessionNoticeDataStore.markTraktAppChanged()
    }

    private suspend fun endOlderSignIn(statusCode: Int, profileId: Int?) {
        authSessionNoticeDataStore.markTraktAppChanged()
        traktAuthDataStore.endKeepingAccount(profileId)
        tripCircuit("Token refresh returned $statusCode")
    }

    private fun isTokenExpiredOrExpiring(state: TraktAuthState): Boolean {
        val createdAt = state.createdAt ?: return true
        val expiresIn = state.expiresIn ?: return true
        val expiresAt = createdAt + expiresIn
        val nowSeconds = System.currentTimeMillis() / 1000L
        return nowSeconds >= (expiresAt - refreshLeewaySeconds)
    }

    private suspend fun delayForRetryAfter(
        response: Response<*>,
        fallbackSeconds: Long,
        maxSeconds: Long
    ): Long {
        val retryAfterSeconds = response.headers()["Retry-After"]
            ?.toLongOrNull()
            ?.coerceIn(1L, maxSeconds)
            ?: fallbackSeconds
        delay(retryAfterSeconds * 1000L)
        return retryAfterSeconds
    }

    private fun responseTarget(response: Response<*>): String {
        val requestUrl = response.raw().request.url
        return buildString {
            append(requestUrl.encodedPath)
            requestUrl.encodedQuery?.let {
                append('?')
                append(it)
            }
        }
    }

    private suspend fun invalidateCredentials(statusCode: Int, profileId: Int?) {
        authSessionNoticeDataStore.markTraktReconnectRequired()
        traktAuthDataStore.clearAuth(profileId)
        tripCircuit("Token refresh returned $statusCode")
    }

    private companion object {
        const val MAX_REFUSAL_BYTES = 256L
    }
}
