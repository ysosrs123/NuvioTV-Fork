package com.nuvio.tv.core.sync

import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.logging.forLog
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.remote.supabase.SupabaseHomeCatalogSettingsBlob
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.WatchedTitlesMode
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.repository.AddonRepository
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "HomeCatalogSettingsSyncService"
private const val HOME_CATALOG_SHARED_SYNC_PLATFORM = "home_catalog_shared"
private const val PAYLOAD_SAMPLE_LIMIT = 5
private const val HIDE_UNRELEASED_CONTENT_KEY = "hide_unreleased_content"
private const val WATCHED_TITLES_MODE_KEY = "watched_titles_mode"
private const val HIDE_PLAN_TO_WATCH_KEY = "hide_plan_to_watch"
private const val HIDE_WATCHING_KEY = "hide_watching"

@Serializable
data class SyncCatalogItem(
    @SerialName("addon_id") val addonId: String,
    val type: String,
    @SerialName("catalog_id") val catalogId: String,
    val enabled: Boolean = true,
    val order: Int = 0,
    @SerialName("custom_title") val customTitle: String = "",
    @SerialName("is_collection") val isCollection: Boolean = false,
    @SerialName("collection_id") val collectionId: String = "",
)

@Serializable
data class SyncHomeCatalogPayload(
    @SerialName("hide_unreleased_content") val hideUnreleasedContent: Boolean = false,
    @SerialName("watched_titles_mode") val watchedTitlesMode: String = WatchedTitlesMode.SHOW.name,
    @SerialName(HIDE_PLAN_TO_WATCH_KEY) val hidePlanToWatch: Boolean = false,
    @SerialName(HIDE_WATCHING_KEY) val hideWatching: Boolean = false,
    val items: List<SyncCatalogItem> = emptyList(),
)

private data class HomeCatalogSyncScope(
    val userId: String,
    val profileId: Int
)

private data class CachedSharedSettings(
    val scope: HomeCatalogSyncScope,
    val settingsJson: JsonObject
)

internal fun mergeHomeCatalogSettingsJson(
    remoteJson: JsonObject?,
    localJson: JsonObject
): JsonObject = buildJsonObject {
    remoteJson?.forEach { (key, value) -> put(key, value) }
    localJson.forEach { (key, value) -> put(key, value) }
}

internal fun decodeHomeCatalogPayloadPreservingLocal(
    json: Json,
    settingsJson: JsonObject,
    localPayload: SyncHomeCatalogPayload
): SyncHomeCatalogPayload {
    val decoded = json.decodeFromJsonElement(SyncHomeCatalogPayload.serializer(), settingsJson)
    return decoded.copy(
        hideUnreleasedContent = if (settingsJson.containsKey(HIDE_UNRELEASED_CONTENT_KEY)) {
            decoded.hideUnreleasedContent
        } else {
            localPayload.hideUnreleasedContent
        },
        watchedTitlesMode = if (settingsJson.containsKey(WATCHED_TITLES_MODE_KEY)) {
            decoded.watchedTitlesMode
        } else {
            localPayload.watchedTitlesMode
        },
        hidePlanToWatch = if (settingsJson.containsKey(HIDE_PLAN_TO_WATCH_KEY)) {
            decoded.hidePlanToWatch
        } else {
            localPayload.hidePlanToWatch
        },
        hideWatching = if (settingsJson.containsKey(HIDE_WATCHING_KEY)) {
            decoded.hideWatching
        } else {
            localPayload.hideWatching
        }
    )
}

@Singleton
class HomeCatalogSettingsSyncService @Inject constructor(
    private val postgrest: Postgrest,
    private val authManager: AuthManager,
    private val layoutPreferenceDataStore: LayoutPreferenceDataStore,
    private val profileManager: ProfileManager,
    private val addonRepository: AddonRepository,
    private val collectionsDataStore: CollectionsDataStore,
    private val syncClientIdentity: SyncClientIdentity,
    private val pendingChanges: AccountPendingChanges
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    var isSyncingFromRemote: Boolean = false

    private var pushJob: Job? = null
    private val listLock = Mutex()
    @Volatile
    private var cachedSharedSettings: CachedSharedSettings? = null

    private suspend fun <T> withJwtRefreshRetry(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: Exception) {
            if (!authManager.refreshSessionIfJwtExpired(e)) throw e
            block()
        }
    }

    /** Until this box has the account's rows, an order made from the starting ones is not sent over them. */
    suspend fun pushToRemote(reason: String = "unspecified"): Result<Unit> = withContext(Dispatchers.IO) {
        listLock.withLock {
            val scope = currentScope(profileManager.activeProfileId.value)
            if (scope != null && !pendingChanges.accountRead(AccountSurface.HOME_LAYOUT, scope.profileId, scope.userId)) {
                pull(sendIfNone = true).map { }
            } else {
                send(reason)
            }
        }
    }

    private suspend fun send(reason: String): Result<Unit> {
        return try {
            val profileId = profileManager.activeProfileId.value
            val syncScope = currentScope(profileId)
                ?: return Result.success(Unit)
            val sequence = pendingChanges.sequence(AccountSurface.HOME_LAYOUT, profileId)
            val payload = loadLocalPayload()
            Log.d(TAG, "Push start profile=$profileId reason=$reason ${payload.summary()}")
            pushPayload(syncScope, payload)
            pendingChanges.clear(AccountSurface.HOME_LAYOUT, profileId, sequence)

            Log.d(TAG, "Push success profile=$profileId reason=$reason")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Push failed reason=$reason", e.forLog())
            Result.failure(e)
        }
    }

    suspend fun pullFromRemote(): Result<Boolean> = withContext(Dispatchers.IO) { listLock.withLock { pull(sendIfNone = false) } }

    private suspend fun pull(sendIfNone: Boolean): Result<Boolean> {
        return try {
            val profileId = profileManager.activeProfileId.value
            val syncScope = currentScope(profileId)
                ?: return Result.success(false)
            val sequence = pendingChanges.sequence(AccountSurface.HOME_LAYOUT, profileId)
            val alreadyRead = pendingChanges.accountRead(AccountSurface.HOME_LAYOUT, profileId, syncScope.userId)
            fun takenOver() {
                if (currentScope(profileId) == syncScope) {
                    pendingChanges.markAccountRead(AccountSurface.HOME_LAYOUT, profileId, syncScope.userId)
                }
            }
            val localState = layoutPreferenceDataStore.getHomeCatalogSettingsState()
            Log.d(TAG, "Pull start profile=$profileId ${localState.summary()}")

            if (localState.disabledKeys.any(::hasLegacyHomeCatalogDisabledKeyFormat)) {
                val localPayload = loadLocalPayload()
                if (localPayload.items.isNotEmpty()) {
                    isSyncingFromRemote = true
                    try {
                        layoutPreferenceDataStore.applyCatalogSettingsFromRemote(localPayload)
                    } finally {
                        isSyncingFromRemote = false
                    }
                    Log.i(TAG, "Migrated legacy local keys profile=$profileId ${localPayload.summary()} (no startup push)")
                    return Result.success(true)
                }
            }

            val localPayload = loadLocalPayload(withAbsentRows = false)
            val remoteBlob = fetchRemoteBlob(profileId)
            if (currentScope(profileId) != syncScope) {
                return Result.success(false)
            }
            cachedSharedSettings = CachedSharedSettings(
                scope = syncScope,
                settingsJson = remoteBlob?.settingsJson ?: buildJsonObject { }
            )
            val changedHere = pushLocalInsteadOfRemote(pendingChanges.pending(AccountSurface.HOME_LAYOUT, profileId), syncScope.userId)
            if (changedHere && alreadyRead) {
                Log.d(TAG, "Home layout changed here and not sent yet profile=$profileId; sending it")
                send(reason = "pendingLocalChange")
                return Result.success(false)
            }
            if (remoteBlob == null) {
                Log.d(TAG, "No remote row profile=$profileId; preserving local")
                takenOver()
                if (changedHere || sendIfNone) send(reason = "firstRead").getOrThrow()
                return Result.success(false)
            }

            val remotePayload = decodePayloadPreservingLocalDefaults(remoteBlob.settingsJson, localPayload)
            if (remotePayload == null) {
                Log.w(TAG, "The account's Home rows can't be read, so this box sends none of its own profile=$profileId")
                return Result.success(false)
            }
            Log.d(TAG, "Pull remote payload profile=$profileId ${remotePayload.summary()}")

            if (remotePayload.items.isEmpty()) {
                Log.d(TAG, "Remote payload empty profile=$profileId; preserving local")
                takenOver()
                if (changedHere || sendIfNone) send(reason = "firstRead").getOrThrow()
                return Result.success(false)
            }

            isSyncingFromRemote = true
            try {
                layoutPreferenceDataStore.applyCatalogSettingsFromRemote(remotePayload)
            } finally {
                isSyncingFromRemote = false
            }

            takenOver()
            if (changedHere) pendingChanges.clear(AccountSurface.HOME_LAYOUT, profileId, sequence)
            Log.d(TAG, "Pull apply success profile=$profileId ${remotePayload.summary()}")
            Result.success(true)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pull home catalog settings", e.forLog())
            Result.failure(e)
        }
    }

    fun triggerPush() {
        if (isSyncingFromRemote) return
        pendingChanges.mark(AccountSurface.HOME_LAYOUT, profileManager.activeProfileId.value, pendingChanges.ownerFor(authManager.authState.value))
        if (!authManager.isAuthenticated) return
        pushJob?.cancel()
        pushJob = scope.launch {
            delay(500)
            // The change belongs to the profile it was made in, which may no longer be the open one.
            val profileId = profileManager.activeProfileId.value
            if (pendingChanges.unsent(AccountSurface.HOME_LAYOUT, profileId, authManager.currentUserId)) pushToRemote(reason = "triggerPush")
        }
    }

    private suspend fun loadLocalPayload(withAbsentRows: Boolean = true): SyncHomeCatalogPayload {
        val installed = addonRepository.getInstalledAddons().first()
        val collections = collectionsDataStore.getCurrentCollections()
        val absentRows = if (withAbsentRows && installed.anyWithoutRows()) rowsOfAbsentAddons(accountRows(), installed) else emptyList()
        return layoutPreferenceDataStore.exportCatalogSettingsToSyncPayload(installed.enabledAddons(), collections, absentRows)
    }

    /** Fails when the account has rows that can't be read: sending without them would take them away. */
    private suspend fun accountRows(): List<SyncCatalogItem> {
        val scope = currentScope(profileManager.activeProfileId.value) ?: return emptyList()
        val settings = cachedSharedSettings?.takeIf { it.scope == scope }?.settingsJson
            ?: (fetchRemoteBlob(scope.profileId)?.settingsJson ?: buildJsonObject { }).also {
                if (currentScope(scope.profileId) == scope) cachedSharedSettings = CachedSharedSettings(scope, it)
            }
        return try {
            json.decodeFromJsonElement(SyncHomeCatalogPayload.serializer(), settings).items
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "The account's Home rows can't be read, so none are sent while an add-on is off or unread profile=${scope.profileId}")
            throw e
        }
    }

    private suspend fun pushPayload(syncScope: HomeCatalogSyncScope, payload: SyncHomeCatalogPayload) {
        val jsonElement = mergedSharedPayloadJson(syncScope, payload)

        val params = buildJsonObject {
            put("p_profile_id", syncScope.profileId)
            put("p_settings_json", jsonElement)
            put("p_platform", HOME_CATALOG_SHARED_SYNC_PLATFORM)
            putSyncOriginClientId(syncClientIdentity)
        }

        withJwtRefreshRetry {
            postgrest.rpc("sync_push_home_catalog_settings", params)
        }
        cachedSharedSettings = CachedSharedSettings(scope = syncScope, settingsJson = jsonElement)
    }

    private suspend fun fetchRemoteBlob(profileId: Int): SupabaseHomeCatalogSettingsBlob? {
        val params = buildJsonObject {
            put("p_profile_id", profileId)
            put("p_platform", HOME_CATALOG_SHARED_SYNC_PLATFORM)
        }
        val response = withJwtRefreshRetry {
            postgrest.rpc("sync_pull_home_catalog_settings", params)
        }
        return response.decodeList<SupabaseHomeCatalogSettingsBlob>().firstOrNull()
    }

    private fun decodePayloadPreservingLocalDefaults(
        settingsJson: JsonObject,
        localPayload: SyncHomeCatalogPayload
    ): SyncHomeCatalogPayload? = runCatching {
        decodeHomeCatalogPayloadPreservingLocal(json, settingsJson, localPayload)
    }.getOrNull()

    private fun mergedSharedPayloadJson(
        syncScope: HomeCatalogSyncScope,
        payload: SyncHomeCatalogPayload
    ): JsonObject {
        val localJson = json.encodeToJsonElement(SyncHomeCatalogPayload.serializer(), payload).jsonObject
        val remoteJson = cachedSharedSettings
            ?.takeIf { cached -> cached.scope == syncScope }
            ?.settingsJson
        return mergeHomeCatalogSettingsJson(remoteJson, localJson)
    }

    private fun currentScope(profileId: Int): HomeCatalogSyncScope? {
        val state = authManager.authState.value as? AuthState.FullAccount ?: return null
        if (profileManager.activeProfileId.value != profileId) return null
        return HomeCatalogSyncScope(userId = state.userId, profileId = profileId)
    }

}

private fun LocalHomeCatalogSettingsState.summary(): String {
    val orderSample = orderKeys.take(PAYLOAD_SAMPLE_LIMIT)
    val disabledSample = disabledKeys.take(PAYLOAD_SAMPLE_LIMIT)
    val titleSample = customTitles.keys.take(PAYLOAD_SAMPLE_LIMIT)
    return "localState(order=${orderKeys.size}, disabled=${disabledKeys.size}, titles=${customTitles.size}, orderSample=$orderSample, disabledSample=$disabledSample, titleSample=$titleSample)"
}

private fun SyncHomeCatalogPayload.summary(): String {
    val disabledCount = items.count { !it.enabled }
    val collectionCount = items.count { it.isCollection }
    val sample = items.take(PAYLOAD_SAMPLE_LIMIT).joinToString(separator = " | ") { item ->
        if (item.isCollection) {
            "collection:${item.collectionId},enabled=${item.enabled},order=${item.order}"
        } else {
            "catalog:${item.addonId}/${item.type}/${item.catalogId},enabled=${item.enabled},order=${item.order}"
        }
    }
    return "payload(items=${items.size}, disabled=$disabledCount, collections=$collectionCount, hideUnreleased=$hideUnreleasedContent, watchedTitles=$watchedTitlesMode, sample=[$sample])"
}
