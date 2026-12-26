package com.nuvio.tv.core.ratinglimit

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.data.remote.supabase.SupabaseProfilePinVerifyResult
import com.nuvio.tv.domain.model.UserProfile
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Whose PIN a sign-out needs, and a profile with a limit that is the reason. */
data class SignOutPin(val owner: UserProfile, val limitedName: String)

/**
 * Signing out takes the profiles, PINs and rating limits off the box, so it needs the main profile's PIN while one of
 * the profiles has a limit, whichever profile is open. A right PIN counts for one sign-out.
 */
@Singleton
class SignOutPinGate @Inject constructor(
    private val authManager: AuthManager,
    private val profileManager: ProfileManager,
    private val limits: RatingLimitGate,
    private val locks: ProfileLockStateDataStore,
    private val profileSync: ProfileSyncService
) {
    /** Without a sign-in nothing is taken off the box. */
    val mayAsk: Boolean get() = authManager.holdsSession

    /** As far as it has been read; [limitOnBox] reads it. */
    val limitSeen: Boolean get() = (limits.limits.value.keys - PRIMARY).isNotEmpty()

    suspend fun limitOnBox(): Boolean = limitedIds().isNotEmpty()

    private suspend fun limitedIds(): Set<Int> = withContext(Dispatchers.IO) {
        limits.activeLimit()
        limits.limits.value.keys - PRIMARY
    }

    /** Null when no PIN is needed. A PIN state this box doesn't know is asked for; if that fails too, the PIN is needed. */
    suspend fun needed(): SignOutPin? {
        if (!mayAsk) return null
        val limited = limitedIds()
        if (limited.isEmpty()) return null
        val profiles = profileManager.profiles.first { list -> list.any { it.isPrimary } }
        val owner = profiles.first { it.isPrimary }
        val known = try {
            locks.pinEnabled.first()[owner.id]
        } catch (_: IOException) {
            null
        }
        val hasPin = known ?: profileSync.pullProfileLockStates().getOrNull()?.let { it[owner.id] ?: false }
        if (hasPin == false) return null
        return SignOutPin(owner, profiles.firstOrNull { it.id in limited }?.name.orEmpty())
    }

    suspend fun verify(owner: UserProfile, pin: String): Result<SupabaseProfilePinVerifyResult> =
        profileSync.verifyProfilePin(owner.id, pin)

    private companion object {
        const val PRIMARY = 1
    }
}
