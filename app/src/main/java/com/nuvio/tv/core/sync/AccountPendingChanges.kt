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

    /**
     * Marks a change for [ownerUserId]; with no owner the change belongs to no account and nothing is marked. [parts]
     * names what was changed, for a surface that can send only that; null is a change that doesn't say.
     */
    fun mark(
        surface: AccountSurface,
        profileId: Int?,
        ownerUserId: String?,
        writeNow: Boolean = false,
        parts: Set<String>? = null
    ) {
        val owner = ownerUserId?.takeIf { it.isNotEmpty() } ?: return
        synchronized(lock) {
            val sequence = preferences.getLong(sequenceKey(surface, profileId), 0L) + 1L
            val sameOwner = pending(surface, profileId)?.ownerUserId == owner
            val allParts = (changedParts(surface, profileId).takeIf { sameOwner }.orEmpty() + (parts ?: setOf(ANY_PART))).toMutableSet()
            val edit = preferences.edit()
                .putString(ownerKey(surface, profileId), owner)
                .putLong(sequenceKey(surface, profileId), sequence)
                .putStringSet(partsKey(surface, profileId), allParts)
            if (writeNow) edit.commit() else edit.apply()
        }
    }

    /** What the unsent change is about; [ANY_PART] in it when some of it isn't known. Empty with nothing unsent. */
    internal fun changedParts(surface: AccountSurface, profileId: Int?): Set<String> = synchronized(lock) {
        if (pending(surface, profileId) == null) return emptySet()
        preferences.getStringSet(partsKey(surface, profileId), null)?.toSet() ?: setOf(ANY_PART)
    }

    /**
     * True once this box has taken over [userId]'s copy of the profile's list, or found that there is none. Until then
     * the list here may be little more than what every box starts with, so it must not replace the account's.
     */
    internal fun accountRead(surface: AccountSurface, profileId: Int, userId: String): Boolean = synchronized(lock) {
        preferences.getString(readKey(surface, profileId), null) == userId
    }

    internal fun markAccountRead(surface: AccountSurface, profileId: Int, userId: String, writeNow: Boolean = false) =
        synchronized(lock) {
            if (accountRead(surface, profileId, userId)) return@synchronized
            val edit = preferences.edit().putString(readKey(surface, profileId), userId)
            if (writeNow) edit.commit() else edit.apply()
        }

    /** What the account lists but this box could not take over, such as a source that didn't answer. */
    internal fun notTakenOver(surface: AccountSurface, profileId: Int): Set<String> = synchronized(lock) {
        preferences.getStringSet(missingKey(surface, profileId), null)?.toSet().orEmpty()
    }

    internal fun setNotTakenOver(surface: AccountSurface, profileId: Int, items: Set<String>) = synchronized(lock) {
        if (notTakenOver(surface, profileId) == items) return@synchronized
        preferences.edit().apply {
            if (items.isEmpty()) remove(missingKey(surface, profileId))
            else putStringSet(missingKey(surface, profileId), items.toMutableSet())
        }.apply()
    }

    /** The number a push should hand back to [clear], read before the data it sends. */
    fun sequence(surface: AccountSurface, profileId: Int? = null): Long = synchronized(lock) {
        preferences.getLong(sequenceKey(surface, profileId), 0L)
    }

    /** Clears the mark once a push has sent everything up to [pushedSequence]; a later change keeps it. */
    fun clear(surface: AccountSurface, profileId: Int?, pushedSequence: Long) {
        synchronized(lock) {
            if (preferences.getLong(sequenceKey(surface, profileId), 0L) > pushedSequence) return
            preferences.edit().remove(ownerKey(surface, profileId)).remove(partsKey(surface, profileId)).apply()
        }
    }

    fun hasPending(surface: AccountSurface, profileId: Int? = null): Boolean = pending(surface, profileId) != null

    /** Whether [userId] has a change here that was not sent yet. */
    internal fun unsent(surface: AccountSurface, profileId: Int, userId: String?): Boolean =
        pushLocalInsteadOfRemote(pending(surface, profileId), userId)

    fun ownerFor(state: AuthState): String? = accountEditOwner(state, lastAccount)

    companion object {
        internal const val ANY_PART = "*"

        private fun preferences(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

        /** The account last signed in on this box, for code that has no instance at hand. */
        fun lastAccount(context: Context): String? =
            preferences(context).getString(LAST_ACCOUNT_KEY, null)?.takeIf { it.isNotEmpty() }

        /** Signing out with the box's data cleared drops every mark. */
        fun clearAll(context: Context) {
            preferences(context).edit().clear().commit()
        }

        /** A removed profile's number is used again, and the next profile with it starts with nothing read or unsent. */
        internal fun forgetProfile(context: Context, profileId: Int) {
            preferences(context).edit().apply {
                AccountSurface.entries.forEach { surface ->
                    remove(ownerKey(surface, profileId))
                    remove(partsKey(surface, profileId))
                    remove(readKey(surface, profileId))
                    remove(missingKey(surface, profileId))
                }
            }.commit()
        }

        private fun partsKey(surface: AccountSurface, profileId: Int?) =
            "parts_${surface.key}" + (profileId?.let { "_$it" } ?: "")

        private fun readKey(surface: AccountSurface, profileId: Int) = "read_${surface.key}_$profileId"

        private fun missingKey(surface: AccountSurface, profileId: Int) = "missing_${surface.key}_$profileId"

        private fun ownerKey(surface: AccountSurface, profileId: Int?) =
            "owner_${surface.key}" + (profileId?.let { "_$it" } ?: "")

        private fun sequenceKey(surface: AccountSurface, profileId: Int?) =
            "seq_${surface.key}" + (profileId?.let { "_$it" } ?: "")
    }
}
