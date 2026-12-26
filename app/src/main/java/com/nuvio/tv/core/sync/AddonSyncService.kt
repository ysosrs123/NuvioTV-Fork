package com.nuvio.tv.core.sync

import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.logging.forLog
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.util.canonicalizeAddonUrl
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.remote.supabase.SupabaseAddon
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.addJsonObject
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "AddonSyncService"

@Singleton
class AddonSyncService @Inject constructor(
    private val postgrest: Postgrest,
    private val authManager: AuthManager,
    private val addonPreferences: AddonPreferences,
    private val profileManager: ProfileManager,
    private val syncClientIdentity: SyncClientIdentity,
    private val pendingChanges: AccountPendingChanges
) {
    private val listLock = Mutex()

    @Volatile
    private var lastRead: AccountListRead? = null

    /** The account's add-ons in their order. Tests set it. */
    internal var accountAddons: suspend (userId: String, profileId: Int) -> List<SupabaseAddon> = { userId, profileId ->
        postgrest.from("addons")
            .select { filter {
                eq("user_id", userId)
                eq("profile_id", profileId)
            } }
            .decodeList<SupabaseAddon>()
    }

    private suspend fun readAccountAddons(userId: String, profileId: Int): List<SupabaseAddon> =
        withJwtRefreshRetry { accountAddons(userId, profileId) }.sortedBy { it.sortOrder }

    /** An empty list only counts as "the account has none" once the server has just accepted the sign-in. */
    private suspend fun firstReadOf(profileId: Int): List<SupabaseAddon> =
        readAccountAddons(accountOwner(), profileId).ifEmpty {
            authManager.clearEffectiveUserIdCache()
            readAccountAddons(accountOwner(), profileId)
        }

    private suspend fun <T> withJwtRefreshRetry(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: Exception) {
            if (!authManager.refreshSessionIfJwtExpired(e)) throw e
            block()
        }
    }

    /**
     * Push local addon URLs to Supabase via RPC.
     * Uses a SECURITY DEFINER function to handle RLS for linked devices.
     */
    suspend fun pushToRemote(): Result<Unit> = withContext(Dispatchers.IO) { listLock.withLock { send() } }

    /**
     * Until this box has the account's list, only what was added here is sent, after the account's own add-ons: the
     * server deletes what a push leaves out.
     */
    private suspend fun send(): Result<Unit> {
        return try {
            val activeProfile = profileManager.activeProfile
            val profileId = profileManager.activeProfileId.value
            val sequence = pendingChanges.sequence(AccountSurface.ADDONS, profileId)
            Log.d(TAG, "pushToRemote: activeProfile=${activeProfile?.id} isPrimary=${activeProfile?.isPrimary} usesPrimaryAddons=${activeProfile?.usesPrimaryAddons} profileId=$profileId")

            if (activeProfile != null && !activeProfile.isPrimary && activeProfile.usesPrimaryAddons) {
                Log.d(TAG, "Profile ${activeProfile.id} uses primary addons, skipping push")
                pendingChanges.clear(AccountSurface.ADDONS, profileId, sequence)
                return Result.success(Unit)
            }

            val userId = authManager.currentUserId
            val firstRead = userId != null && !pendingChanges.accountRead(AccountSurface.ADDONS, profileId, userId)
            val accountAddons = if (firstRead) firstReadOf(profileId) else emptyList()
            val localUrls = addonPreferences.installedAddonUrls.first()
            val userSetNames = addonPreferences.userSetNames.first()
            val enabledStates = addonPreferences.addonEnabledStates.first()
            Log.d(TAG, "pushToRemote: localUrls count=${localUrls.size} for profile $profileId")
            val inAccount = accountAddons.map { urlKey(it.url) }.toSet()
            val sentUrls = if (accountAddons.isEmpty()) localUrls else localUrls.filter { url ->
                urlKey(url) !in inAccount && urlKey(url) !in startingAddons
            }
            if (accountAddons.isNotEmpty() && sentUrls.isEmpty()) {
                Log.d(TAG, "pushToRemote: nothing new for profile $profileId before its first read")
                pendingChanges.clear(AccountSurface.ADDONS, profileId, sequence)
                return Result.success(Unit)
            }

            val params = buildJsonObject {
                put("p_addons", buildJsonArray {
                    accountAddons.forEachIndexed { index, addon ->
                        addJsonObject {
                            put("url", addon.url)
                            put("sort_order", index)
                            put("enabled", addon.enabled)
                            if (!addon.name.isNullOrBlank()) put("name", addon.name)
                        }
                    }
                    sentUrls.forEachIndexed { index, url ->
                        val canonicalUrl = canonicalizeUrl(url)
                        addJsonObject {
                            put("url", url)
                            put("sort_order", accountAddons.size + index)
                            put("enabled", enabledStates[canonicalUrl] ?: true)
                            val name = userSetNames[canonicalUrl] ?: userSetNames[url]
                            if (!name.isNullOrBlank()) {
                                put("name", name)
                            }
                        }
                    }
                })
                put("p_profile_id", profileId)
                putSyncOriginClientId(syncClientIdentity)
            }
            Log.d(TAG, "pushToRemote: calling RPC sync_push_addons with profile_id=$profileId")
            withJwtRefreshRetry {
                postgrest.rpc("sync_push_addons", params)
            }

            pendingChanges.clear(AccountSurface.ADDONS, profileId, sequence)
            if (firstRead && accountAddons.isEmpty()) pendingChanges.markAccountRead(AccountSurface.ADDONS, profileId, userId)
            Log.d(TAG, "Pushed ${accountAddons.size + sentUrls.size} addons to remote for profile $profileId")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push addons to remote", e.forLog())
            Result.failure(e)
        }
    }

    /**
     * Fetches the remote addon list and, as a side effect, immediately applies
     * the remote user-set names and enabled/disabled states to local
     * preferences. Returns the remote URLs (sorted) for the caller to
     * reconcile installs against.
     *
     * All callers rely on the local write (nothing else applies the
     * name/enabled maps), so the apply stays fused with the fetch. Note:
     * names/enabled states are only applied when the remote list is non-empty, so an emptied remote does not clear them.
     */
    suspend fun fetchAndApplyRemoteAddonUrls(): Result<List<String>> =
        withContext(Dispatchers.IO) { listLock.withLock { fetchAndApply() } }

    private suspend fun accountOwner(): String = authManager.getEffectiveUserId(fallbackToOwnIdOnFailure = false)
        ?: throw IllegalStateException("Unable to resolve sync owner for addon sync")

    private suspend fun fetchAndApply(): Result<List<String>> {
        return try {
            lastRead = null
            val effectiveUserId = accountOwner()

            val activeProfile = profileManager.activeProfile
            val usesPrimary = activeProfile != null && !activeProfile.isPrimary && activeProfile.usesPrimaryAddons
            val ownProfileId = profileManager.activeProfileId.value
            if (usesPrimary) pendingChanges.clear(AccountSurface.ADDONS, ownProfileId, pendingChanges.sequence(AccountSurface.ADDONS, ownProfileId))
            if (!usesPrimary && pushLocalInsteadOfRemote(pendingChanges.pending(AccountSurface.ADDONS, ownProfileId), authManager.currentUserId)) {
                Log.d(TAG, "Addons changed here and not sent yet for profile $ownProfileId; sending them")
                val sent = send()
                if (authManager.currentUserId?.let { pendingChanges.accountRead(AccountSurface.ADDONS, ownProfileId, it) } == true) {
                    return Result.success(addonPreferences.installedAddonUrls.first())
                }
                sent.getOrThrow()
            }
            val profileId = if (usesPrimary) 1 else ownProfileId

            val read = authManager.currentUserId?.let { pendingChanges.accountRead(AccountSurface.ADDONS, profileId, it) } == true
            val remoteAddons = if (read) readAccountAddons(effectiveUserId, profileId) else firstReadOf(profileId)

            val nameMap = mutableMapOf<String, String>()
            val enabledMap = mutableMapOf<String, Boolean>()
            remoteAddons.forEach { addon ->
                val canonicalUrl = canonicalizeUrl(addon.url)
                if (!addon.name.isNullOrBlank()) {
                    nameMap[canonicalUrl] = addon.name
                }
                enabledMap[canonicalUrl] = addon.enabled
            }
            if (remoteAddons.isNotEmpty()) {
                addonPreferences.setUserSetNames(nameMap)
                addonPreferences.setAddonEnabledStates(enabledMap)
            }

            lastRead = authManager.currentUserId?.takeIf { !usesPrimary }?.let { AccountListRead(ownProfileId, it) }
            Result.success(remoteAddons.map { it.url })
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get remote addon URLs", e.forLog())
            Result.failure(e)
        }
    }

    /** The list handed out last is on this box now, so what is here can replace the account's from here on. */
    fun listTakenOver() {
        val taken = lastRead ?: return
        lastRead = null
        if (profileManager.activeProfileId.value != taken.profileId || authManager.currentUserId != taken.userId) return
        pendingChanges.markAccountRead(AccountSurface.ADDONS, taken.profileId, taken.userId)
    }

    /** Whether the open profile has a change that was not sent yet. */
    fun hasUnsentChange(): Boolean =
        pendingChanges.unsent(AccountSurface.ADDONS, profileManager.activeProfileId.value, authManager.currentUserId)

    /** Called for every add-on change made on this box, signed in or not. */
    fun markLocalChange() {
        val activeProfile = profileManager.activeProfile
        if (activeProfile != null && !activeProfile.isPrimary && activeProfile.usesPrimaryAddons) return
        pendingChanges.mark(AccountSurface.ADDONS, profileManager.activeProfileId.value, pendingChanges.ownerFor(authManager.authState.value))
    }

    // Canonicalisation lives in core.util - one implementation
    // shared with AddonRepositoryImpl and AddonPreferences.
    private fun canonicalizeUrl(url: String): String = canonicalizeAddonUrl(url)

    private fun urlKey(url: String): String = canonicalizeUrl(url).lowercase()

    private val startingAddons = AddonPreferences.STARTING_ADDONS.map(::urlKey).toSet()
}
