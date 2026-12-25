package com.nuvio.tv.core.trakt

import com.nuvio.tv.BuildConfig

/** One app registered with Trakt. [clientSecret] is null for an app that has none. */
data class TraktApp(val clientId: String, val clientSecret: String?)

/**
 * A Trakt sign-in only works with the app it was made with. New sign-ins use [current]; [previous] keeps the older
 * ones going for as long as Trakt accepts that app.
 */
data class TraktApps(val current: TraktApp, val previous: TraktApp?) {
    /** Sign-ins stored before the app was noted with them carry no id. */
    fun of(storedClientId: String?): TraktApp = when (storedClientId) {
        null -> previous ?: current
        current.clientId -> current
        previous?.clientId -> previous ?: current
        else -> TraktApp(storedClientId, null)
    }

    companion object {
        fun fromBuild() = of(
            BuildConfig.TRAKT_CLIENT_ID,
            BuildConfig.TRAKT_CLIENT_SECRET,
            BuildConfig.TRAKT_PREVIOUS_CLIENT_ID,
            BuildConfig.TRAKT_PREVIOUS_CLIENT_SECRET
        )

        internal fun of(id: String, secret: String, previousId: String, previousSecret: String) = TraktApps(
            current = TraktApp(id, secret.ifBlank { null }),
            previous = previousId.takeIf { it.isNotBlank() && it != id }?.let { TraktApp(it, previousSecret.ifBlank { null }) }
        )
    }
}

/** Which access tokens in use belong to another app than the current one, so a request names the right app. */
object TraktTokenApps {
    private const val MAX_TOKENS = 8
    private val clientIds = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > MAX_TOKENS
    }

    @Synchronized
    fun note(accessToken: String, clientId: String) {
        clientIds[accessToken] = clientId
    }

    @Synchronized
    fun clientIdFor(authorization: String?): String? = authorization?.let { clientIds[it.removePrefix("Bearer ")] }
}

/** Trakt answers an app it does not accept with this one word; a block at its front door comes with a page or an error code. */
internal fun isTraktAppRefusal(code: Int, body: String?): Boolean = code == 403 && body?.trim().equals("Forbidden", ignoreCase = true)
