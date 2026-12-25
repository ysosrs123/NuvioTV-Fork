package com.nuvio.tv.core.ratinglimit

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.data.remote.supabase.SupabaseProfilePinVerifyResult
import com.nuvio.tv.domain.model.UserProfile
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart

sealed interface SourcePin {
    data object Checking : SourcePin
    data object Open : SourcePin
    data class Ask(val owner: UserProfile, val profileName: String) : SourcePin
}

/** A profile and the pick it was opened in. */
data class SourcePinOpening(val profileId: Int, val pick: Long)

/** What an answer was given for. */
data class SourcePinBasis(
    val profileId: Int,
    val pick: Long,
    val limit: RatingLimit?,
    val opened: SourcePinOpening?
)

data class SourcePinAnswer(val pin: SourcePin, val basis: SourcePinBasis?) {
    companion object {
        val CHECKING = SourcePinAnswer(SourcePin.Checking, null)
    }
}

/** [ownerHasPin] null: not known on this box, so the PIN is asked for. */
internal fun sourcePin(
    limit: RatingLimit?,
    activeId: Int,
    profiles: List<UserProfile>,
    ownerHasPin: Boolean?,
    opened: SourcePinOpening?,
    pick: Long
): SourcePin {
    if (limit == null || opened == SourcePinOpening(activeId, pick)) return SourcePin.Open
    val owner = profiles.firstOrNull { it.isPrimary } ?: return SourcePin.Checking
    if (owner.id == activeId || ownerHasPin == false) return SourcePin.Open
    return SourcePin.Ask(owner, profiles.firstOrNull { it.id == activeId }?.name.orEmpty())
}

/**
 * Asks for the main profile's PIN before a profile with a rating limit adds or changes a place to play from. One right
 * PIN lasts until [lock] or the next profile pick.
 */
@Singleton
class SourcePinGate internal constructor(
    private val profileManager: ProfileManager,
    private val limits: RatingLimitGate,
    private val locks: ProfileLockStateDataStore,
    private val profileSync: ProfileSyncService,
    io: CoroutineDispatcher
) {
    @Inject
    constructor(
        profileManager: ProfileManager,
        limits: RatingLimitGate,
        locks: ProfileLockStateDataStore,
        profileSync: ProfileSyncService
    ) : this(profileManager, limits, locks, profileSync, Dispatchers.IO)

    private val opened = MutableStateFlow<SourcePinOpening?>(null)

    val state: Flow<SourcePinAnswer> = combine(
        combine(profileManager.activeProfileId, profileManager.profiles, ::Pair),
        limits.limits.onStart { limits.activeLimit() },
        locks.pinEnabled,
        opened,
        profileManager.profileSelectionRevision
    ) { (activeId, profiles), _, pins, opening, pick ->
        val limit = limits.limitFor(activeId)
        SourcePinAnswer(
            sourcePin(limit, activeId, profiles, pins[profiles.firstOrNull { it.isPrimary }?.id], opening, pick),
            SourcePinBasis(activeId, pick, limit, opening)
        )
    }.distinctUntilChanged().flowOn(io)

    /** [answer] as it counts now: an open from before a lock, another profile or another limit no longer does. */
    fun current(answer: SourcePinAnswer): SourcePin = when (answer.pin) {
        SourcePin.Checking -> startValue()
        SourcePin.Open -> if (answer.basis == basisNow()) SourcePin.Open else startValue()
        is SourcePin.Ask -> answer.pin
    }

    private fun basisNow(): SourcePinBasis {
        val activeId = profileManager.activeProfileId.value
        return SourcePinBasis(activeId, profileManager.profileSelectionRevision.value, limits.limits.value[activeId], opened.value)
    }

    /** Answered from memory, so a profile without a limit never waits for a page. */
    fun startValue(): SourcePin =
        if (limits.knownWithoutLimit(profileManager.activeProfileId.value)) SourcePin.Open else SourcePin.Checking

    /** Waits until the PIN state is known. */
    suspend fun asks(): Boolean = state.first { it.pin != SourcePin.Checking }.pin is SourcePin.Ask

    suspend fun verify(owner: UserProfile, pin: String, remember: Boolean): Result<SupabaseProfilePinVerifyResult> {
        val opening = SourcePinOpening(profileManager.activeProfileId.value, profileManager.profileSelectionRevision.value)
        return profileSync.verifyProfilePin(owner.id, pin).onSuccess { if (it.unlocked && remember) opened.value = opening }
    }

    fun lock() {
        opened.value = null
    }

    companion object {
        /** Whether a right PIN still counts on [route]: anywhere in Settings, but not once a title is opened from there. */
        fun staysOpen(route: String?, settingsBehind: Boolean, sourcePages: Set<String>): Boolean = when {
            route == null || route in sourcePages -> true
            route.startsWith("detail/") || route.startsWith("stream/") || route.startsWith("player/") -> false
            else -> settingsBehind
        }
    }
}
