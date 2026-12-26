package com.nuvio.tv.core.sync

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

private const val PREFERENCES_NAME = "profile_settings_sync_state"
private const val LAST_USER_ID_KEY = "lastUserId"
private const val READ_MARKS_KEY = "accountReadMarks"
private const val READ_KEY_PREFIX = "accountRead_"
private const val SEQUENCE_KEY_PREFIX = "pendingSeq_"
private const val OWNER_KEY_PREFIX = "pendingOwner_"

private val profileSettingsPushRetryDelaysMs = longArrayOf(5_000L, 30_000L, 120_000L)

internal data class PendingProfileSettingsPush(
    val ownerUserId: String?,
    val sequence: Long,
    val lastLocalEditMs: Long
)

/** A pending local edit wins over the cloud copy only for the account it was made under. */
internal fun shouldPushPendingInsteadOfApplyingRemote(
    pending: PendingProfileSettingsPush?,
    currentUserId: String?
): Boolean = pending != null && currentUserId != null && pending.ownerUserId == currentUserId

/** An edit made while a push was in flight keeps the marker until its own push succeeds. */
internal fun canClearPendingAfterPush(
    pending: PendingProfileSettingsPush?,
    pushedSequence: Long
): Boolean = pending == null || pending.sequence <= pushedSequence

internal fun profileSettingsPushRetryDelayMs(attempt: Int): Long? =
    profileSettingsPushRetryDelaysMs.getOrNull(attempt)

@Singleton
class ProfileSettingsSyncStateStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val preferences: SharedPreferences by lazy {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).also(::keepProfilesInUse)
    }
    private val lock = Any()
    private val reads = MutableStateFlow(0)

    /** Changes each time an account's copy was read for a profile that had none read here before. */
    internal val accountReads: StateFlow<Int> = reads

    internal fun pending(profileId: Int): PendingProfileSettingsPush? = synchronized(lock) {
        if (!preferences.getBoolean(pendingKey(profileId), false)) return null
        PendingProfileSettingsPush(
            ownerUserId = preferences.getString(ownerKey(profileId), null)?.takeIf { it.isNotEmpty() },
            sequence = preferences.getLong(sequenceKey(profileId), 0L),
            lastLocalEditMs = preferences.getLong(lastEditKey(profileId), 0L)
        )
    }

    internal fun currentSequence(profileId: Int): Long = synchronized(lock) {
        preferences.getLong(sequenceKey(profileId), 0L)
    }

    internal fun markPending(profileId: Int, ownerUserId: String?, nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            val sequence = preferences.getLong(sequenceKey(profileId), 0L) + 1L
            preferences.edit()
                .putBoolean(pendingKey(profileId), true)
                .putString(ownerKey(profileId), ownerUserId.orEmpty())
                .putLong(sequenceKey(profileId), sequence)
                .putLong(lastEditKey(profileId), nowMs)
                .commit()
        }
    }

    internal fun clearPending(profileId: Int, pushedSequence: Long? = null): Boolean = synchronized(lock) {
        val current = pending(profileId) ?: return true
        if (pushedSequence != null && !canClearPendingAfterPush(current, pushedSequence)) return false
        preferences.edit()
            .remove(pendingKey(profileId))
            .remove(ownerKey(profileId))
            .commit()
        true
    }

    /**
     * True once this box has read [userId]'s copy of the profile's settings, or sent its own as the first one. Until
     * then what is saved here may be little more than defaults, so it must not replace the account's copy.
     */
    internal fun accountRead(profileId: Int, userId: String): Boolean = synchronized(lock) {
        preferences.getString(readKey(profileId), null) == userId
    }

    internal fun markAccountRead(profileId: Int, userId: String) = synchronized(lock) {
        if (preferences.getString(readKey(profileId), null) != userId) {
            preferences.edit().putString(readKey(profileId), userId).commit()
            reads.update { it + 1 }
        }
    }

    /** The viewer restored these settings themselves, so they go to the account even if it was never read here. */
    internal fun markRestored(profileId: Int, userId: String?) {
        if (!userId.isNullOrEmpty()) markAccountRead(profileId, userId)
        markPending(profileId, userId)
    }

    /**
     * Once, on a box that synced before these marks existed: a profile edited here before counts as read for the
     * account its unsent edit belongs to, else for the account that made the last edit on this box.
     */
    private fun keepProfilesInUse(saved: SharedPreferences) {
        if (saved.getBoolean(READ_MARKS_KEY, false)) return
        val edit = saved.edit().putBoolean(READ_MARKS_KEY, true)
        val lastAccount = saved.getString(LAST_USER_ID_KEY, null)
        saved.all.keys.filter { it.startsWith(SEQUENCE_KEY_PREFIX) }.forEach { key ->
            val profile = key.removePrefix(SEQUENCE_KEY_PREFIX)
            val account = saved.getString("$OWNER_KEY_PREFIX$profile", null)?.takeIf { it.isNotEmpty() } ?: lastAccount
            if (!account.isNullOrEmpty()) edit.putString("$READ_KEY_PREFIX$profile", account)
        }
        edit.commit()
    }

    internal var lastUserId: String?
        get() = synchronized(lock) { preferences.getString(LAST_USER_ID_KEY, null)?.takeIf { it.isNotEmpty() } }
        set(value) {
            synchronized(lock) {
                val stored = preferences.getString(LAST_USER_ID_KEY, null)?.takeIf { it.isNotEmpty() }
                val wanted = value?.takeIf { it.isNotEmpty() }
                if (stored == wanted) return
                if (wanted == null) {
                    preferences.edit().remove(LAST_USER_ID_KEY).apply()
                } else {
                    preferences.edit().putString(LAST_USER_ID_KEY, wanted).apply()
                }
            }
        }

    /** The owner of an edit made while the sign-in is still being restored. */
    internal fun restoringOwner(): String? = lastUserId ?: AccountPendingChanges.lastAccount(context)

    companion object {
        /** A deleted profile's id is used again, so its marks go with its settings. */
        fun forgetProfile(context: Context, profileId: Int) {
            context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
                .remove(pendingKey(profileId)).remove(ownerKey(profileId)).remove(sequenceKey(profileId))
                .remove(lastEditKey(profileId)).remove(readKey(profileId)).commit()
        }

        /** The box's settings were cleared: nothing here is unsent, and no account's copy has been read. */
        fun clearAll(context: Context) {
            context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
                .clear().putBoolean(READ_MARKS_KEY, true).commit()
        }

        private fun pendingKey(profileId: Int) = "pendingPush_$profileId"
        private fun ownerKey(profileId: Int) = "$OWNER_KEY_PREFIX$profileId"
        private fun sequenceKey(profileId: Int) = "$SEQUENCE_KEY_PREFIX$profileId"
        private fun lastEditKey(profileId: Int) = "lastLocalEditMs_$profileId"
        private fun readKey(profileId: Int) = "$READ_KEY_PREFIX$profileId"
    }
}
