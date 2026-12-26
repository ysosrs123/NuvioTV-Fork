package com.nuvio.tv.core.profile

import android.util.Log
import com.nuvio.tv.core.logging.forLog
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** Which profiles have a PIN, as the account says. */
@Singleton
class ProfilePinMarks @Inject constructor(
    private val profileSyncService: ProfileSyncService,
    private val lockStates: ProfileLockStateDataStore,
    private val profileManager: ProfileManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val writes = Mutex()
    private val changesHere = AtomicLong()

    /**
     * Reads the marks. When the open profile has got a PIN on another device, this box opened it without asking, so the
     * profile page comes up; not during playback, but after it. False when they were not read, or a PIN was changed
     * here meanwhile.
     */
    suspend fun refresh(): Boolean {
        val seen = changesHere.get()
        val states = profileSyncService.pullProfileLockStates().getOrElse { return false }
        // Whole or not at all: the caller is often a page that closes just as a profile is picked.
        return withContext(NonCancellable) {
            writes.withLock {
                if (changesHere.get() != seen) return@withLock false
                try {
                    askToPickAgain(lockStates.replaceAll(states))
                    true
                } catch (e: Exception) {
                    Log.w("ProfilePinMarks", "Failed to save profile PIN states", e.forLog())
                    false
                }
            }
        }
    }

    /** Runs [change], which sets or removes a PIN on this box, so an older answer cannot undo it. */
    suspend fun <T> changing(change: suspend () -> T): T = writes.withLock {
        changesHere.incrementAndGet()
        try {
            change()
        } finally {
            changesHere.incrementAndGet()
        }
    }

    private suspend fun askToPickAgain(newlyLocked: Set<Int>) {
        if (newlyLocked.isEmpty()) return
        if (!PlayerSessionTracker.isOpenNow) {
            profileManager.askToPickAgain(newlyLocked)
            return
        }
        val pick = profileManager.profileSelectionRevision.value
        scope.launch {
            PlayerSessionTracker.isSessionOpen.first { open -> !open }
            profileManager.askToPickAgain(newlyLocked, pick)
        }
    }
}
