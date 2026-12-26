package com.nuvio.tv.core.sync

import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.logging.forLog
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.PluginDataStore
import com.nuvio.tv.data.local.PluginSyncProfile
import com.nuvio.tv.data.local.effectivePluginProfileId
import com.nuvio.tv.data.remote.supabase.SupabasePlugin
import com.nuvio.tv.domain.model.RemotePluginInfo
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

private const val TAG = "PluginSyncService"

@Singleton
class PluginSyncService @Inject constructor(
    private val postgrest: Postgrest,
    private val authManager: AuthManager,
    private val pluginDataStore: PluginDataStore,
    private val profileManager: ProfileManager,
    private val syncClientIdentity: SyncClientIdentity,
    private val pendingChanges: AccountPendingChanges
) {
    private val listLock = Mutex()

    @Volatile
    private var lastRead: AccountListRead? = null

    /** The account's sources in their order. Tests set it. */
    internal var accountPlugins: suspend (userId: String, profileId: Int) -> List<SupabasePlugin> = { userId, profileId ->
        postgrest.from("plugins")
            .select { filter {
                eq("user_id", userId)
                eq("profile_id", profileId)
            } }
            .decodeList<SupabasePlugin>()
    }

    private suspend fun readAccountPlugins(userId: String, profileId: Int): List<SupabasePlugin> =
        withJwtRefreshRetry { accountPlugins(userId, profileId) }.sortedBy { it.sortOrder }

    /** An empty list only counts as "the account has none" once the server has just accepted the sign-in. */
    private suspend fun firstReadOf(profileId: Int): List<SupabasePlugin> =
        readAccountPlugins(accountOwner(), profileId).ifEmpty {
            authManager.clearEffectiveUserIdCache()
            readAccountPlugins(accountOwner(), profileId)
        }

    /** Whether the profile whose sources are open has a change that was not sent yet. */
    fun hasUnsentChange(): Boolean =
        pendingChanges.unsent(AccountSurface.PLUGINS, pluginProfileId(), authManager.currentUserId)

    /** A source is saved with or without its manifest file name, and with either scheme. */
    private fun urlKey(url: String): String =
        url.trim().substringAfter("://").trimEnd('/').lowercase().removeSuffix("/manifest.json")

    /**
     * The list handed out last is on this box now, but for [missing], which could not be added. What is here can replace
     * the account's from here on, with those kept.
     */
    fun listTakenOver(missing: List<String>) {
        val taken = lastRead ?: return
        lastRead = null
        if (pluginProfileId() != taken.profileId || authManager.currentUserId != taken.userId) return
        pendingChanges.setNotTakenOver(AccountSurface.PLUGINS, taken.profileId, missing.map(::urlKey).toSet())
        pendingChanges.markAccountRead(AccountSurface.PLUGINS, taken.profileId, taken.userId)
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
     * Push local plugin repository URLs to Supabase via RPC.
     * Uses a SECURITY DEFINER function to handle RLS for linked devices.
     */
    private fun pluginProfileId(): Int {
        PluginSyncProfile.current()?.let { return it }
        val activeProfile = profileManager.activeProfile
        return effectivePluginProfileId(
            usesPrimaryPlugins = activeProfile?.usesPrimaryPlugins == true,
            activeProfileId = profileManager.activeProfileId.value
        )
    }

    private fun pushSkipped(): Boolean {
        val activeProfile = profileManager.activeProfile
        return PluginSyncProfile.current() == null &&
            activeProfile != null &&
            !activeProfile.isPrimary &&
            activeProfile.usesPrimaryPlugins
    }

    /** Called for every plugin repository change made on this box, signed in or not. */
    fun markLocalChange() {
        if (pushSkipped()) return
        pendingChanges.mark(AccountSurface.PLUGINS, pluginProfileId(), pendingChanges.ownerFor(authManager.authState.value))
    }

    suspend fun pushToRemote(): Result<Unit> = withContext(Dispatchers.IO) { listLock.withLock { send() } }

    /**
     * Until this box has the account's list, only what was added here is sent, after the account's own sources: the
     * server deletes what a push leaves out. A source this box could not add stays in the account for the same reason.
     */
    private suspend fun send(): Result<Unit> {
        return try {
            val activeProfile = profileManager.activeProfile
            val profileId = pluginProfileId()
            val sequence = pendingChanges.sequence(AccountSurface.PLUGINS, profileId)
            Log.d(TAG, "pushToRemote: activeProfile=${activeProfile?.id} isPrimary=${activeProfile?.isPrimary} usesPrimaryPlugins=${activeProfile?.usesPrimaryPlugins} profileId=$profileId")

            if (pushSkipped()) {
                Log.d(TAG, "Profile ${activeProfile?.id} uses primary plugins, skipping push")
                return Result.success(Unit)
            }

            val userId = authManager.currentUserId
            val firstRead = userId != null && !pendingChanges.accountRead(AccountSurface.PLUGINS, profileId, userId)
            val notHere = pendingChanges.notTakenOver(AccountSurface.PLUGINS, profileId)
            val accountPlugins = when {
                firstRead -> firstReadOf(profileId)
                notHere.isNotEmpty() -> readAccountPlugins(accountOwner(), profileId)
                else -> emptyList()
            }
            val localRepos = pluginDataStore.repositories.first()
            Log.d(TAG, "pushToRemote: localRepos count=${localRepos.size} for profile $profileId")
            val here = localRepos.map { urlKey(it.url) }.toSet()
            val inAccount = accountPlugins.map { urlKey(it.url) }.toSet()
            val kept = if (firstRead) accountPlugins else accountPlugins.filter { urlKey(it.url) in notHere && urlKey(it.url) !in here }
            val sentRepos = if (firstRead) localRepos.filter { urlKey(it.url) !in inAccount } else localRepos
            if (firstRead && accountPlugins.isNotEmpty() && sentRepos.isEmpty()) {
                Log.d(TAG, "pushToRemote: nothing new for profile $profileId before its first read")
                pendingChanges.clear(AccountSurface.PLUGINS, profileId, sequence)
                return Result.success(Unit)
            }
            val firstPlace = if (firstRead) kept.size else 0
            val keptPlace = if (firstRead) 0 else sentRepos.size

            val params = buildJsonObject {
                put("p_plugins", buildJsonArray {
                    sentRepos.forEachIndexed { index, repo ->
                        addJsonObject {
                            put("url", repo.url)
                            put("name", repo.name)
                            put("enabled", repo.enabled)
                            put("sort_order", firstPlace + index)
                            put("repo_type", repo.type.name)
                        }
                    }
                    kept.forEachIndexed { index, plugin ->
                        addJsonObject {
                            put("url", plugin.url)
                            put("name", plugin.name)
                            put("enabled", plugin.enabled)
                            put("sort_order", keptPlace + index)
                            put("repo_type", plugin.repoType)
                        }
                    }
                })
                put("p_profile_id", profileId)
                putSyncOriginClientId(syncClientIdentity)
            }
            Log.d(TAG, "pushToRemote: calling RPC sync_push_plugins with profile_id=$profileId")
            withJwtRefreshRetry {
                postgrest.rpc("sync_push_plugins", params)
            }

            pendingChanges.clear(AccountSurface.PLUGINS, profileId, sequence)
            if (firstRead && accountPlugins.isEmpty()) pendingChanges.markAccountRead(AccountSurface.PLUGINS, profileId, userId)
            Log.d(TAG, "Pushed ${sentRepos.size + kept.size} plugin repos to remote for profile $profileId")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push plugins to remote", e.forLog())
            Result.failure(e)
        }
    }

    suspend fun getRemoteRepoUrls(): Result<List<RemotePluginInfo>> =
        withContext(Dispatchers.IO) { listLock.withLock { fetch() } }

    private suspend fun accountOwner(): String = authManager.getEffectiveUserId(fallbackToOwnIdOnFailure = false)
        ?: throw IllegalStateException("Unable to resolve sync owner for plugin sync")

    private suspend fun fetch(): Result<List<RemotePluginInfo>> {
        return try {
            lastRead = null
            val effectiveUserId = accountOwner()

            val profileId = pluginProfileId()
            if (!pushSkipped() && pushLocalInsteadOfRemote(pendingChanges.pending(AccountSurface.PLUGINS, profileId), authManager.currentUserId)) {
                Log.d(TAG, "Plugin repos changed here and not sent yet for profile $profileId; sending them")
                val sent = send()
                if (authManager.currentUserId?.let { pendingChanges.accountRead(AccountSurface.PLUGINS, profileId, it) } == true) {
                    return Result.success(
                        pluginDataStore.repositories.first().map { RemotePluginInfo(url = it.url, repoType = it.type.name) }
                    )
                }
                sent.getOrThrow()
            }

            val read = authManager.currentUserId?.let { pendingChanges.accountRead(AccountSurface.PLUGINS, profileId, it) } == true
            val remotePlugins = if (read) readAccountPlugins(effectiveUserId, profileId) else firstReadOf(profileId)
            lastRead = authManager.currentUserId?.let { AccountListRead(profileId, it) }
            Result.success(remotePlugins.map { RemotePluginInfo(url = it.url, repoType = it.repoType) })
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get remote repo URLs", e.forLog())
            Result.failure(e)
        }
    }
}
