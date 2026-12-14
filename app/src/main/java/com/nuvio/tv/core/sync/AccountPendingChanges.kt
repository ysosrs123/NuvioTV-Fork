package com.nuvio.tv.core.sync

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.domain.model.AuthState
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

private const val PREFERENCES_NAME = "account_pending_changes"
private const val LAST_ACCOUNT_KEY = "lastAccount"

/** Account data that is kept on the box and copied to the account. */
enum class AccountSurface(internal val key: String) {
    ADDONS("addons"),
    COLLECTIONS("collections"),
    PLUGINS("plugins"),
    HOME_LAYOUT("home"),
    PROVIDER_KEYS("keys")
}

internal data class AccountPendingChange(val ownerUserId: String, val sequence: Long)

/**
 * The account a change made now belongs to. While the sign-in is still being restored at start, that is the account
 * that was signed in last; once signed out, nobody.
 */
internal fun accountEditOwner(state: AuthState, lastAccount: String?): String? = when (state) {
    is AuthState.FullAccount -> state.userId
    AuthState.Loading -> lastAccount
    AuthState.SignedOut -> null
}

/** A change that has not reached the account yet is sent instead of taking the account's copy, for its own account only. */
internal fun pushLocalInsteadOfRemote(pending: AccountPendingChange?, currentUserId: String?): Boolean =
    pending != null && currentUserId != null && pending.ownerUserId == currentUserId

/**
 * Remembers which account data was changed on this box and not yet sent, so the next pull sends it instead of
 * replacing it with the account's older copy.
 */
@Singleton
class AccountPendingChanges @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val preferences: SharedPreferences by lazy { preferences(context) }
    private val lock = Any()

    var lastAccount: String?
        get() = synchronized(lock) { preferences.getString(LAST_ACCOUNT_KEY, null)?.takeIf { it.isNotEmpty() } }
        set(value) = synchronized(lock) {
            val wanted = value?.takeIf { it.isNotEmpty() }
            if (preferences.getString(LAST_ACCOUNT_KEY, null) == wanted) return@synchronized
            preferences.edit().apply { if (wanted == null) remove(LAST_ACCOUNT_KEY) else putString(LAST_ACCOUNT_KEY, wanted) }.apply()
        }

    internal fun pending(surface: AccountSurface, profileId: Int? = null): AccountPendingChange? = synchronized(lock) {
        val owner = preferences.getString(ownerKey(surface, profileId), null)?.takeIf { it.isNotEmpty() } ?: return null
        AccountPendingChange(owner, preferences.getLong(sequenceKey(surface, profileId), 0L))
    }

    /** Marks a change for [ownerUserId]; with no owner the change belongs to no account and nothing is marked. */
    fun mark(surface: AccountSurface, profileId: Int?, ownerUserId: String?, writeNow: Boolean = false) {
        val owner = ownerUserId?.takeIf { it.isNotEmpty() } ?: return
        synchronized(lock) {
            val sequence = preferences.getLong(sequenceKey(surface, profileId), 0L) + 1L
            val edit = preferences.edit()
                .putString(ownerKey(surface, profileId), owner)
                .putLong(sequenceKey(surface, profileId), sequence)
            if (writeNow) edit.commit() else edit.apply()
        }
    }

    /** The number a push should hand back to [clear], read before the data it sends. */
    fun sequence(surface: AccountSurface, profileId: Int? = null): Long = synchronized(lock) {
        preferences.getLong(sequenceKey(surface, profileId), 0L)
    }

    /** Clears the mark once a push has sent everything up to [pushedSequence]; a later change keeps it. */
    fun clear(surface: AccountSurface, profileId: Int?, pushedSequence: Long) {
        synchronized(lock) {
            if (preferences.getLong(sequenceKey(surface, profileId), 0L) > pushedSequence) return
            preferences.edit().remove(ownerKey(surface, profileId)).apply()
        }
    }

    fun hasPending(surface: AccountSurface, profileId: Int? = null): Boolean = pending(surface, profileId) != null

    fun ownerFor(state: AuthState): String? = accountEditOwner(state, lastAccount)

    companion object {
        private fun preferences(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

        /** The account last signed in on this box, for code that has no instance at hand. */
        fun lastAccount(context: Context): String? =
            preferences(context).getString(LAST_ACCOUNT_KEY, null)?.takeIf { it.isNotEmpty() }

        /** Signing out with the box's data cleared drops every mark. */
        fun clearAll(context: Context) {
            preferences(context).edit().clear().commit()
        }

        private fun ownerKey(surface: AccountSurface, profileId: Int?) =
            "owner_${surface.key}" + (profileId?.let { "_$it" } ?: "")

        private fun sequenceKey(surface: AccountSurface, profileId: Int?) =
            "seq_${surface.key}" + (profileId?.let { "_$it" } ?: "")
    }
}
