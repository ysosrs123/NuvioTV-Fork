package com.nuvio.tv.core.sync

import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.logging.forLog
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.remote.supabase.SupabaseCollectionBlob
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "CollectionSyncService"

@Singleton
class CollectionSyncService @Inject constructor(
    private val postgrest: Postgrest,
    private val authManager: AuthManager,
    private val collectionsDataStore: CollectionsDataStore,
    private val profileManager: ProfileManager,
    private val syncClientIdentity: SyncClientIdentity,
    private val pendingChanges: AccountPendingChanges
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var isSyncingFromRemote: Boolean = false

    private var pushJob: Job? = null
    private val listLock = Mutex()

    private suspend fun <T> withJwtRefreshRetry(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: Exception) {
            if (!authManager.refreshSessionIfJwtExpired(e)) throw e
            block()
        }
    }

    /**
     * Push local collections JSON to Supabase via RPC.
     * Uses a SECURITY DEFINER function to handle RLS for linked devices.
     */
    suspend fun pushToRemote(): Result<Unit> = withContext(Dispatchers.IO) { listLock.withLock { send() } }

    /** Until this box has the account's collections, what was made here is sent after them instead of over them. */
    private suspend fun send(): Result<Unit> {
        return try {
            val profileId = profileManager.activeProfileId.value
            val sequence = pendingChanges.sequence(AccountSurface.COLLECTIONS, profileId)
            val json = collectionsDataStore.exportCurrentProfileJson()

            var collectionsJsonElement = if (json.isNullOrBlank()) {
                JsonArray(emptyList())
            } else {
                Json.parseToJsonElement(json)
            }
            val userId = authManager.currentUserId
            val firstRead = userId != null && !pendingChanges.accountRead(AccountSurface.COLLECTIONS, profileId, userId)
            val inAccount = if (firstRead) readAccountCollections(profileId)?.collectionsJson as? JsonArray else null
            if (!inAccount.isNullOrEmpty()) {
                val joined = collectionsWithNewOnes(inAccount, collectionsJsonElement as? JsonArray ?: JsonArray(emptyList()))
                if (joined == null) {
                    pendingChanges.clear(AccountSurface.COLLECTIONS, profileId, sequence)
                    return Result.success(Unit)
                }
                collectionsJsonElement = joined
            }

            val params = buildJsonObject {
                put("p_profile_id", profileId)
                put("p_collections_json", collectionsJsonElement)
                putSyncOriginClientId(syncClientIdentity)
            }

            withJwtRefreshRetry {
                postgrest.rpc("sync_push_collections", params)
            }

            pendingChanges.clear(AccountSurface.COLLECTIONS, profileId, sequence)
            if (firstRead && inAccount.isNullOrEmpty()) pendingChanges.markAccountRead(AccountSurface.COLLECTIONS, profileId, userId)
            Log.d(TAG, "Pushed collections to remote for profile $profileId")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push collections to remote", e.forLog())
            Result.failure(e)
        }
    }

    /**
     * Pull remote collections JSON and apply locally.
     * Returns true if local state was updated.
     */
    suspend fun pullFromRemote(): Result<Boolean> = withContext(Dispatchers.IO) { listLock.withLock { pull() } }

    private suspend fun readAccountCollections(profileId: Int): SupabaseCollectionBlob? {
        val params = buildJsonObject {
            put("p_profile_id", profileId)
        }
        val response = withJwtRefreshRetry {
            postgrest.rpc("sync_pull_collections", params)
        }
        return response.decodeList<SupabaseCollectionBlob>().firstOrNull()
    }

    private suspend fun pull(): Result<Boolean> {
        return try {
            val profileId = profileManager.activeProfileId.value
            if (pushLocalInsteadOfRemote(pendingChanges.pending(AccountSurface.COLLECTIONS, profileId), authManager.currentUserId)) {
                Log.d(TAG, "Collections changed here and not sent yet for profile $profileId; sending them")
                val sent = send()
                if (authManager.currentUserId?.let { pendingChanges.accountRead(AccountSurface.COLLECTIONS, profileId, it) } == true) {
                    return Result.success(false)
                }
                sent.getOrThrow()
            }

            val userId = authManager.currentUserId
            fun takenOver() {
                if (userId != null && authManager.currentUserId == userId && profileManager.activeProfileId.value == profileId) {
                    pendingChanges.markAccountRead(AccountSurface.COLLECTIONS, profileId, userId)
                }
            }
            val blob = readAccountCollections(profileId)
            if (blob == null) {
                Log.d(TAG, "No remote collections for profile $profileId; keeping local")
                takenOver()
                return Result.success(false)
            }

            val remoteJson = blob.collectionsJson.toString()
            val remoteCollections = collectionsDataStore.importFromJson(remoteJson)

            // Preserve local if remote is empty but local has data
            val localCollections = collectionsDataStore.getCurrentCollections()
            if (remoteCollections.isEmpty() && localCollections.isNotEmpty()) {
                Log.w(TAG, "Remote collections empty while local has ${localCollections.size}; preserving local")
                takenOver()
                return Result.success(false)
            }

            // Check if different
            val localJson = collectionsDataStore.exportCurrentProfileJson() ?: ""
            if (remoteJson == localJson) {
                Log.d(TAG, "Remote collections already match local for profile $profileId")
                takenOver()
                return Result.success(false)
            }

            isSyncingFromRemote = true
            try {
                collectionsDataStore.setCollections(remoteCollections)
            } finally {
                isSyncingFromRemote = false
            }
            takenOver()

            Log.d(TAG, "Applied ${remoteCollections.size} remote collections for profile $profileId")
            Result.success(true)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pull collections from remote", e.forLog())
            Result.failure(e)
        }
    }

    /**
     * Trigger a debounced push to remote after a local change.
     */
    fun triggerPush() {
        if (isSyncingFromRemote) return
        pendingChanges.mark(AccountSurface.COLLECTIONS, profileManager.activeProfileId.value, pendingChanges.ownerFor(authManager.authState.value))
        if (!authManager.isAuthenticated) return
        pushJob?.cancel()
        pushJob = scope.launch {
            delay(500)
            // The change belongs to the profile it was made in, which may no longer be the open one.
            if (pendingChanges.unsent(AccountSurface.COLLECTIONS, profileManager.activeProfileId.value, authManager.currentUserId)) pushToRemote()
        }
    }
}
