package com.nuvio.tv.core.sync

import com.nuvio.tv.core.logging.forLog
import com.nuvio.tv.core.util.StartupLatencyTrace

import android.os.SystemClock
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.calendar.CalendarSettingsDataStore
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.AmbientModeDataStore
import com.nuvio.tv.data.local.PlayerSettingsUpkeep
import com.nuvio.tv.data.local.StreamChoiceSettingsDataStore
import com.nuvio.tv.data.local.AtmosphereDataStore
import com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache
import com.nuvio.tv.data.local.ExperienceModeDataStore
import com.nuvio.tv.data.local.PluginDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.StreamBadgeSettingsDataStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.supabase.SupabaseProfileSetupCopyResult
import com.nuvio.tv.data.remote.supabase.SupabaseProfileSettingsBlob
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.domain.repository.MetaRepository
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "ProfileSettingsSyncService"
private const val SETTINGS_PUSH_DEBOUNCE_MS = 1500L
private const val FOREGROUND_PULL_DELAY_MS = 2500L
private const val FOREGROUND_PULL_MIN_INTERVAL_MS = 60_000L
private const val SETTINGS_SYNC_PLATFORM = "tv"
private const val PLAYER_SETTINGS_FEATURE = "player_settings"

private val catalogKeysExcludedFromProfileSettingsBlob = setOf(
    "home_catalog_order_keys",
    "disabled_home_catalog_keys",
    "custom_catalog_titles"
)

private val localOnlyLayoutProfileSettingsKeys = setOf(
    "last_non_off_discover_location"
)

internal val localOnlyPlayerProfileSettingsKeys = setOf(
    "player_preference",
    "internal_player_engine",
    "auto_switch_internal_player_on_error",
    "use_libass",
    "libass_render_type",
    "decoder_priority",
    "downmix_enabled",
    "audio_output_channels",
    "maintain_original_audio_on_downmix",
    "downmix_normalization_enabled",
    "tunneling_enabled",
    "audio_amplification_db",
    "center_mix_level_db",
    "persist_audio_amplification",
    "night_mode",
    "night_mode_last_on",
    "night_schedule_enabled",
    "night_schedule_level",
    "night_schedule_from_minute",
    "night_schedule_until_minute",
    "night_override_level",
    "night_override_until_ms",
    "remember_audio_delay_per_device",
    "force_optical_passthrough",
    "allow_ac3_passthrough",
    "allow_eac3_passthrough",
    "allow_truehd_passthrough",
    "allow_dts_passthrough",
    "allow_dtshd_passthrough",
    "allow_dts_hd_passthrough",
    "denied_codec_handling",
    "mat_passthrough_enabled",
    "use_system_passthrough",
    "dts_hd_tv_passthrough",
    "surround_format_mode",
    "surround_channel_target",
    "surround_tv_arc_soundbar",
    "tunnel_dead_audio_classes",
    "tunnel_dead_audio_signature",
    "tunnel_dead_audio_saved_at_ms",
    "tunnel_dead_audio_app_version",
    "experimental_dv5_to_dv81_enabled",
    "dv7_handling_mode",
    "map_dv7_to_hevc",
    "dv7_libdovi_mode_override",
    "strip_hdr10plus_sei",
    "subtitle_font_id",
    "mpv_hardware_decode_mode",
    "mpv_direct_decode_mode",
    "frame_rate_matching",
    "frame_rate_matching_mode",
    "resolution_matching_enabled",
    "afr_allow_other_sizes",
    "external_player_forward_subtitles",
    "external_player_send_skip_segments",
    "vod_cache_enabled",
    "vod_cache_size_mode",
    "vod_cache_size_mb",
    "use_parallel_connections",
    "buffer_engine_enabled",
    "parallel_network_enabled",
    "auto_speedup_enabled",
    "allow_large_target_buffer",
    "buffer_budget_managed",
    "parallel_connection_count",
    "parallel_chunk_size_mb",
    "parallel_chunk_size_kb",
    "enable_http2",
    "last_playback_diagnostics_json",
    "enable_buffer_logs",
    "resize_mode",
    "min_buffer_ms",
    "max_buffer_ms",
    "buffer_for_playback_ms",
    "buffer_for_playback_after_rebuffer_ms",
    "target_buffer_size_mb",
    "back_buffer_duration_ms",
    "retain_back_buffer_from_keyframe",
    "migration_load_control_defaults_aligned_done",
    "migration_load_control_defaults_retuned_done",
    "migration_load_control_min_buffer_retuned_done",
    "migration_vod_cache_split_done",
    "migration_back_buffer_duration_bumped_done",
    "migration_max_buffer_bumped_done",
    "migration_target_buffer_size_bumped_done",
    "migration_after_rebuffer_lowered_done",
    "migration_back_buffer_duration_reduced_done",
    "migration_target_buffer_size_reduced_done",
    "migration_allow_large_target_buffer_off_done",
    "migration_buffer_budget_managed_exo_done",
    "migration_vod_cache_back_buffer_zeroed_done",
    "nuvio_performance_mode_enabled",
    "assessment_revert_snapshot",
    "audio_rejections_seen",
    "audio_rejections_confirmed",
    "audio_rejection_reset_token",
    "migration_back_buffer_budget_done",
    "inject_hdr10_metadata_on_strip",
    "migration_profile_new_here",
    "migration_new_viewer_audio_seeded"
)

// 4K trailers depend on the device's RAM, so a choice made on one device must not reach another.
private val localOnlyTrailerProfileSettingsKeys = setOf(
    "trailer_allow_4k"
)

private val credentialProfileSettingsKeys = mapOf(
    "debrid_settings" to setOf(
        "torbox_api_key",
        "premiumize_api_key",
        "real_debrid_api_key",
        "all_debrid_api_key"
    ),
    "mdblist_settings" to setOf("mdblist_api_key"),
    "animeskip_settings" to setOf("animeskip_client_id")
)

internal fun shouldExcludePreferenceFromProfileSettingsSync(feature: String, keyName: String): Boolean {
    return when {
        feature == "layout_settings" && keyName in catalogKeysExcludedFromProfileSettingsBlob -> true
        feature == "layout_settings" && keyName in localOnlyLayoutProfileSettingsKeys -> true
        feature == "layout_settings" && keyName == "search_discover_enabled" -> true
        feature == PLAYER_SETTINGS_FEATURE && keyName in localOnlyPlayerProfileSettingsKeys -> true
        feature == "trailer_settings" && keyName in localOnlyTrailerProfileSettingsKeys -> true
        feature == PluginDataStore.FEATURE && keyName != PluginDataStore.GROUP_STREAMS_BY_REPOSITORY -> true
        feature == StreamChoiceSettingsDataStore.FEATURE && keyName == StreamChoiceSettingsDataStore.startedByArcKey.name -> true
        keyName in credentialProfileSettingsKeys[feature].orEmpty() -> true
        else -> false
    }
}

@Singleton
class ProfileSettingsSyncService @Inject constructor(
    private val authManager: AuthManager,
    private val postgrest: Postgrest,
    private val profileManager: ProfileManager,
    private val profileDataStoreFactory: ProfileDataStoreFactory,
    private val syncClientIdentity: SyncClientIdentity,
    private val providerCredentialSyncService: ProviderCredentialSyncService,
    private val mediaServerSyncService: MediaServerSyncService,
    private val tmdbSettingsDataStore: TmdbSettingsDataStore,
    private val metaRepository: MetaRepository,
    private val cwEnrichmentCache: ContinueWatchingEnrichmentCache,
    private val syncStateStore: ProfileSettingsSyncStateStore,
    private val watchedItemsPreferences: com.nuvio.tv.data.local.WatchedItemsPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    @Volatile
    private var applyingRemoteBlob: Boolean = false

    @Volatile
    private var skipNextPushSignature: String? = null

    /** The profile and its settings as the last download left them. */
    @Volatile
    private var signatureAfterImport: Pair<Int, String>? = null
    private var foregroundPullJob: Job? = null
    private var lastForegroundPullAtMs: Long = 0L
    private var pushRetryJob: Job? = null
    private var pushRetryProfileId: Int? = null

    private val syncedFeatures = listOf(
        "theme_settings",
        "layout_settings",
        ExperienceModeDataStore.FEATURE,
        PLAYER_SETTINGS_FEATURE,
        StreamBadgeSettingsDataStore.FEATURE,
        PluginDataStore.FEATURE,
        "trailer_settings",
        "tmdb_settings",
        "mdblist_settings",
        "trakt_settings",
        "debrid_settings",
        "track_preference",
        CalendarSettingsDataStore.FEATURE,
        AmbientModeDataStore.FEATURE,
        AtmosphereDataStore.FEATURE,
        StreamChoiceSettingsDataStore.FEATURE
    )

    // A device that never opened these settings uploads them empty; that must not clear another device's choices.
    private val featuresAddedLater = setOf(
        CalendarSettingsDataStore.FEATURE,
        AmbientModeDataStore.FEATURE,
        AtmosphereDataStore.FEATURE,
        StreamChoiceSettingsDataStore.FEATURE
    )

    init {
        observeLocalSettingsChangesAndSync()
    }

    private suspend fun <T> withJwtRefreshRetry(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: Exception) {
            if (!authManager.refreshSessionIfJwtExpired(e)) throw e
            block()
        }
    }

    suspend fun pushCurrentProfileToRemote(): Result<Unit> {
        val profileId = profileManager.activeProfileId.value
        if (!mayReplaceAccount(profileId)) pullCurrentProfileFromRemote().onFailure { return Result.failure(it) }
        return pushProfileSettingsToRemote(profileId)
    }

    /** False while it isn't known whose account this is: the sign-in may be back by the time an upload goes out. */
    private fun accountRead(profileId: Int): Boolean =
        currentUserIdOrNull()?.let { syncStateStore.accountRead(profileId, it) } ?: false

    /** An upload replaces the account's whole copy, so the set here must be built on that copy and undamaged. */
    private fun mayReplaceAccount(profileId: Int): Boolean = accountRead(profileId) && damagedFiles(profileId).isEmpty()

    /** This profile's settings files that were damaged and started again empty, until the account's copy was seen. */
    private fun damagedFiles(profileId: Int): List<String> = syncedFeatures
        .map { feature -> if (profileId == 1) feature else "${feature}_p$profileId" }
        .filter { it in profileDataStoreFactory.corruptedFileNames }

    /**
     * No row at all is only the answer "nothing saved" while the same account is still signed in: without a session
     * the server has no rows to show either. A row that holds something other than settings is no answer.
     */
    private fun requireAnswer(blob: JsonObject?, profileId: Int, userId: String?) {
        if (mayReplaceAccount(profileId)) return
        check(userId != null && currentUserIdOrNull() == userId && authManager.hasLiveSession()) { "The sign-in ended while the account's settings were read" }
        check(blob.isNullOrEmpty() || blob["features"] is JsonObject) { "The account's settings could not be read" }
    }

    private fun markAccountRead(profileId: Int, userId: String?) {
        if (userId != null) syncStateStore.markAccountRead(profileId, userId)
    }

    private suspend fun pushProfileSettingsToRemote(profileId: Int): Result<Unit> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            try {
                // Asked again here: the download before it may have been for the profile the viewer switched to.
                check(mayReplaceAccount(profileId)) { "The account's settings for profile $profileId were not read yet" }
                val pushedSequence = syncStateStore.currentSequence(profileId)
                pushProfileToRemote(profileId)
                syncStateStore.clearPending(profileId, pushedSequence)
                Log.d(TAG, "Pushed profile settings blob for profile $profileId")
                Result.success(Unit)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to push profile settings blob", e.forLog())
                Result.failure(e)
            }
        }
    }

    suspend fun pullCurrentProfileFromRemote(): Result<Boolean> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            try {
                StartupLatencyTrace.mark("settings_pull_start")
                val profileId = profileManager.activeProfileId.value
                val inheritedPluginSettingsApplied = pullInheritedPluginSettings(profileId)
                val pending = syncStateStore.pending(profileId)
                val currentUserId = currentUserIdOrNull()
                // Before the account's copy was read here once, a change may be Arc's own on an empty profile.
                val pendingBeforeFirstRead = pending?.takeIf {
                    shouldPushPendingInsteadOfApplyingRemote(it, currentUserId) && !mayReplaceAccount(profileId)
                }
                if (pending != null && currentUserId != null && pendingBeforeFirstRead == null) {
                    if (shouldPushPendingInsteadOfApplyingRemote(pending, currentUserId)) {
                        try {
                            pushProfileToRemote(profileId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            schedulePushRetry(profileId)
                            throw e
                        }
                        syncStateStore.clearPending(profileId, pending.sequence)
                        lastForegroundPullAtMs = SystemClock.elapsedRealtime()
                        Log.d(TAG, "Pushed pending local settings for profile $profileId instead of applying the remote blob")
                        return@withLock Result.success(inheritedPluginSettingsApplied)
                    }
                    syncStateStore.clearPending(profileId)
                }
                val blob = pullProfileFromRemote(profileId)
                lastForegroundPullAtMs = SystemClock.elapsedRealtime()
                StartupLatencyTrace.mark("settings_pull_response")
                requireAnswer(blob, profileId, currentUserId)
                if (blob == null || blob.isEmpty() && !mayReplaceAccount(profileId)) {
                    if (pendingBeforeFirstRead != null) {
                        pushProfileToRemote(profileId)
                        syncStateStore.clearPending(profileId, pendingBeforeFirstRead.sequence)
                    }
                    finishRead(profileId, currentUserId, null)
                    Log.d(TAG, "No remote profile settings blob for profile $profileId; keeping local settings")
                    return@withLock Result.success(inheritedPluginSettingsApplied)
                }

                markKnownToAccount(profileId)
                val featuresJson = blob["features"]?.jsonObject
                    ?: return@withLock Result.success(inheritedPluginSettingsApplied)
                val remoteSignature = buildSettingsSignature(featuresJson)
                val localSignature = buildSettingsSignature(profileId)
                if (remoteSignature == localSignature) {
                    finishRead(profileId, currentUserId, pendingBeforeFirstRead)
                    Log.d(TAG, "Remote profile settings already match local for profile $profileId")
                    return@withLock Result.success(inheritedPluginSettingsApplied)
                }

                applySettingsBlob(profileId, featuresJson, remoteSignature)
                finishRead(profileId, currentUserId, pendingBeforeFirstRead)
                Log.d(TAG, "Applied remote profile settings blob for profile $profileId")
                Result.success(true)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to pull profile settings blob", e.forLog())
                Result.failure(e)
            }
        }
    }

    /** The account has settings for this profile, however few, so its viewer is not a new one. */
    private suspend fun markKnownToAccount(profileId: Int) {
        val store = profileDataStoreFactory.get(profileId, PLAYER_SETTINGS_FEATURE)
        if (store.data.first()[PlayerSettingsUpkeep.newHereKey] == false) return
        store.edit { it[PlayerSettingsUpkeep.newHereKey] = false }
    }

    /** The set here now holds what the account has, so changes made from here on may go up. */
    private fun finishRead(profileId: Int, userId: String?, replaced: PendingProfileSettingsPush?) {
        markAccountRead(profileId, userId)
        damagedFiles(profileId).forEach { profileDataStoreFactory.corruptedFileNames.remove(it) }
        if (replaced != null) syncStateStore.clearPending(profileId, replaced.sequence)
    }

    suspend fun copyProfileSetup(
        sourceProfileId: Int,
        targetProfileId: Int,
        copyProviderCredentials: Boolean = false
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            syncMutex.withLock {
                try {
                    require(sourceProfileId != targetProfileId)
                    require(profileManager.profiles.value.any { it.id == sourceProfileId })
                    require(profileManager.profiles.value.any { it.id == targetProfileId })

                    val targetFeatures = if (authManager.isAuthenticated) {
                        if (
                            copyProviderCredentials &&
                            profileManager.activeProfileId.value in setOf(sourceProfileId, targetProfileId)
                        ) {
                            providerCredentialSyncService.syncFromRemote().getOrThrow()
                        }
                        val sourceBlob = if (sourceProfileId == profileManager.activeProfileId.value && accountRead(sourceProfileId)) {
                            exportSettingsBlob(sourceProfileId).also { blob ->
                                pushProfileToRemote(sourceProfileId, blob)
                            }
                        } else {
                            val userId = currentUserIdOrNull()
                            pullProfileFromRemote(sourceProfileId).also { requireAnswer(it, sourceProfileId, userId) }?.takeIf { it.isNotEmpty() }
                                ?: exportSettingsBlob(sourceProfileId).also { blob ->
                                    pushProfileToRemote(sourceProfileId, blob)
                                }
                        }
                        require(sourceBlob["features"] is JsonObject)

                        val params = buildJsonObject {
                            put("p_source_profile_id", sourceProfileId)
                            put("p_target_profile_id", targetProfileId)
                            put("p_copy_tv", true)
                            put("p_copy_mobile", false)
                            put("p_copy_desktop", false)
                            put("p_copy_provider_credentials", copyProviderCredentials)
                            put("p_replace_provider_credentials", false)
                            putSyncOriginClientId(syncClientIdentity)
                        }
                        val response = withJwtRefreshRetry {
                            postgrest.rpc("sync_copy_profile_setup", params)
                        }
                        val copyResult = response.decodeList<SupabaseProfileSetupCopyResult>().firstOrNull()
                            ?: error("Profile settings copy returned no result")
                        check(copyResult.sourceProfileId == sourceProfileId)
                        check(copyResult.targetProfileId == targetProfileId)
                        check(copyResult.tvStatus == "copied" || copyResult.tvStatus == "unchanged")
                        if (copyProviderCredentials) {
                            check(
                                copyResult.providerCredentialsStatus in setOf(
                                    "copied",
                                    "copied_partial",
                                    "kept_existing",
                                    "unchanged",
                                    "source_missing"
                                )
                            )
                        }
                        pullProfileFromRemote(targetProfileId)
                            ?.get("features")
                            ?.jsonObject
                            ?: error("Copied TV settings are unavailable")
                    } else {
                        exportSettingsBlob(sourceProfileId)["features"]?.jsonObject
                            ?: error("Source TV settings are unavailable")
                    }

                    applySettingsBlob(
                        profileId = targetProfileId,
                        featuresJson = targetFeatures,
                        signature = buildSettingsSignature(targetFeatures)
                    )
                    if (authManager.isAuthenticated) {
                        markAccountRead(targetProfileId, currentUserIdOrNull())
                        syncStateStore.clearPending(targetProfileId)
                    }
                    if (copyProviderCredentials) {
                        if (authManager.isAuthenticated) {
                            if (profileManager.activeProfileId.value == targetProfileId) {
                                providerCredentialSyncService.syncFromRemote(targetProfileId).getOrThrow()
                            }
                        } else {
                            copyProviderCredentialsLocally(sourceProfileId, targetProfileId)
                        }
                    }
                    Log.d(TAG, "Copied profile setup from $sourceProfileId to $targetProfileId")
                    Result.success(Unit)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to copy profile setup from $sourceProfileId to $targetProfileId", e.forLog())
                    Result.failure(e)
                }
            }
        }

    fun requestForegroundPull(force: Boolean = false) {
        providerCredentialSyncService.requestForegroundPull(force)
        mediaServerSyncService.requestForegroundPull(force)
        if (!authManager.isAuthenticated) return

        val now = SystemClock.elapsedRealtime()
        if (!force && foregroundPullJob?.isActive == true) return
        if (!force && now - lastForegroundPullAtMs < FOREGROUND_PULL_MIN_INTERVAL_MS) return

        foregroundPullJob = scope.launch {
            if (!force) {
                delay(FOREGROUND_PULL_DELAY_MS)
            }
            if (!authManager.isAuthenticated) return@launch

            lastForegroundPullAtMs = SystemClock.elapsedRealtime()
            pullCurrentProfileFromRemote()
        }
    }

    private suspend fun pushProfileToRemote(
        profileId: Int,
        settingsJson: JsonObject? = null
    ) {
        val userId = currentUserIdOrNull()
        val resolvedSettingsJson = settingsJson ?: exportSettingsBlob(profileId)
        val params = buildJsonObject {
            put("p_profile_id", profileId)
            put("p_settings_json", resolvedSettingsJson)
            put("p_platform", SETTINGS_SYNC_PLATFORM)
            putSyncOriginClientId(syncClientIdentity)
        }
        withJwtRefreshRetry {
            postgrest.rpc("sync_push_profile_settings_blob", params)
        }
        // The account holds this now, so a change after it is compared with this and no longer with the download.
        if (signatureAfterImport?.first == profileId) {
            val sent = buildSettingsSignature(resolvedSettingsJson.getValue("features").jsonObject)
            if (skipNextPushSignature != null) skipNextPushSignature = sent
            signatureAfterImport = profileId to sent
        }
        markAccountRead(profileId, userId)
    }

    private suspend fun pullProfileFromRemote(profileId: Int): JsonObject? {
        val params = buildJsonObject {
            put("p_profile_id", profileId)
            put("p_platform", SETTINGS_SYNC_PLATFORM)
        }
        val response = withJwtRefreshRetry {
            postgrest.rpc("sync_pull_profile_settings_blob", params)
        }
        return response.decodeList<SupabaseProfileSettingsBlob>().firstOrNull()?.settingsJson
    }

    private suspend fun applySettingsBlob(
        profileId: Int,
        featuresJson: JsonObject,
        signature: String
    ) {
        val isActiveProfile = profileManager.activeProfileId.value == profileId
        if (!isActiveProfile) {
            importSettingsBlob(profileId, featuresJson)
            return
        }
        val localSignatureBefore = buildSettingsSignature(profileId)
        signatureAfterImport = null
        skipNextPushSignature = signature
        importSettingsBlob(profileId, featuresJson)
        val localSignatureAfter = buildSettingsSignature(profileId)
        signatureAfterImport = profileId to localSignatureAfter
        if (localSignatureAfter == localSignatureBefore) {
            skipNextPushSignature = null
        }
    }

    /** The viewer changed something while what the download wrote is still being noticed. */
    private suspend fun changedSinceImport(profileId: Int): Boolean =
        signatureAfterImport?.let { (imported, signature) -> imported == profileId && buildSettingsSignature(profileId) != signature } ?: false

    private fun currentUserIdOrNull(): String? = authManager.currentUserId?.takeIf { it.isNotEmpty() }

    private fun localEditOwnerUserId(): String? {
        currentUserIdOrNull()?.let { userId ->
            syncStateStore.lastUserId = userId
            return userId
        }
        // A session still being restored at startup belongs to the account that was signed in last.
        if (authManager.authState.value is AuthState.Loading) return syncStateStore.restoringOwner()
        syncStateStore.lastUserId = null
        return null
    }

    private fun markLocalEdit(profileId: Int) {
        syncStateStore.markPending(profileId, localEditOwnerUserId())
    }

    private suspend fun pushLocalEdit(profileId: Int) {
        if (sendLocalEdit(profileId)) {
            if (pushRetryProfileId == profileId) {
                pushRetryJob?.cancel()
                pushRetryJob = null
            }
        } else {
            schedulePushRetry(profileId)
        }
    }

    /** A profile that may not replace the account's copy yet downloads it first. */
    private suspend fun sendLocalEdit(profileId: Int): Boolean = when {
        currentUserIdOrNull() == null -> false
        mayReplaceAccount(profileId) -> pushProfileSettingsToRemote(profileId).isSuccess
        profileManager.activeProfileId.value == profileId -> pullCurrentProfileFromRemote().isSuccess
        else -> false
    }

    private fun schedulePushRetry(profileId: Int) {
        pushRetryJob?.cancel()
        pushRetryProfileId = profileId
        pushRetryJob = scope.launch {
            var attempt = 0
            while (true) {
                val delayMs = profileSettingsPushRetryDelayMs(attempt++) ?: break
                delay(delayMs)
                if (profileManager.activeProfileId.value != profileId) break
                val pending = syncStateStore.pending(profileId)
                if (!shouldPushPendingInsteadOfApplyingRemote(pending, currentUserIdOrNull())) break
                if (sendLocalEdit(profileId)) break
            }
        }
    }

    private suspend fun pullInheritedPluginSettings(profileId: Int): Boolean {
        val profile = profileManager.profiles.value.firstOrNull { it.id == profileId }
        if (profileId == 1 || profile?.usesPrimaryPlugins != true) return false
        val features = pullProfileFromRemote(1)?.get("features") as? JsonObject ?: return false
        val pluginSettings = features[PluginDataStore.FEATURE] as? JsonObject ?: return false
        return importPluginSettings(1, pluginSettings)
    }

    private suspend fun importPluginSettings(profileId: Int, featureJson: JsonObject): Boolean {
        val keyName = PluginDataStore.GROUP_STREAMS_BY_REPOSITORY
        val encoded = featureJson[keyName] as? JsonObject ?: return false
        if ((encoded["type"] as? JsonPrimitive)?.contentOrNull != "boolean") return false
        val enabled = (encoded["value"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
            ?: return false
        var changed = false
        profileDataStoreFactory.get(profileId, PluginDataStore.FEATURE).edit { prefs ->
            val key = booleanPreferencesKey(keyName)
            changed = prefs[key] != enabled
            prefs[key] = enabled
        }
        return changed
    }

    private suspend fun copyProviderCredentialsLocally(sourceProfileId: Int, targetProfileId: Int) {
        credentialProfileSettingsKeys.forEach { (feature, keyNames) ->
            val sourcePreferences = profileDataStoreFactory.get(sourceProfileId, feature).data.first()
            profileDataStoreFactory.get(targetProfileId, feature).edit { targetPreferences ->
                keyNames.forEach { keyName ->
                    val key = stringPreferencesKey(keyName)
                    val sourceValue = sourcePreferences[key]?.trim().orEmpty()
                    val targetValue = targetPreferences[key]?.trim().orEmpty()
                    if (sourceValue.isNotEmpty() && targetValue.isEmpty()) {
                        targetPreferences[key] = sourceValue
                    }
                }
            }
        }
    }

    private suspend fun exportSettingsBlob(profileId: Int): JsonObject {
        val features = buildJsonObject {
            syncedFeatures.forEach { feature ->
                val prefs = profileDataStoreFactory.get(profileId, feature).data.first()
                val serialized = buildJsonObject {
                    prefs.asMap().forEach { (key, rawValue) ->
                        if (shouldExcludePreferenceFromProfileSettingsSync(feature, key.name)) return@forEach
                        val encoded = encodePreferenceValue(rawValue) ?: return@forEach
                        put(key.name, encoded)
                    }
                }
                put(feature, serialized)
            }
        }

        return buildJsonObject {
            put("version", 1)
            put("features", features)
        }
    }

    /** Nuvio Sync was chosen on another box: what this one hid for a tracker shows again, as it does when chosen here. */
    private suspend fun restoreMarksForNuvioSync(profileId: Int) {
        val source = profileDataStoreFactory.get(profileId, "trakt_settings").data.first()[stringPreferencesKey("watch_progress_source")]
        if (source == com.nuvio.tv.data.local.WatchProgressSource.NUVIO_SYNC.name) watchedItemsPreferences.restoreSetAside(profileId)
    }

    private suspend fun importSettingsBlob(profileId: Int, featuresJson: JsonObject) {
        applyingRemoteBlob = true
        try {
            if (!accountRead(profileId)) {
                profileDataStoreFactory.get(profileId, StreamChoiceSettingsDataStore.FEATURE)
                    .edit { StreamChoiceSettingsDataStore.takeBackStart(it) }
            }
            syncedFeatures.forEach { feature ->
                val featureJson = featuresJson[feature]?.jsonObject ?: return@forEach
                if (featureJson.isEmpty() && feature in featuresAddedLater) return@forEach
                if (feature == PluginDataStore.FEATURE) {
                    importPluginSettings(profileId, featureJson)
                    return@forEach
                }
                profileDataStoreFactory.get(profileId, feature).edit { mutablePrefs ->
                    val preservedEntries = captureLocalOnlyPreferenceEntries(feature, mutablePrefs) +
                        captureMissingPresentationChoices(feature, mutablePrefs, featureJson.keys)
                    val priorDiscoverLocation = if (feature == "layout_settings") {
                        mutablePrefs[stringPreferencesKey("discover_location")]
                    } else null
                    val priorLastNonOff = if (feature == "layout_settings") {
                        mutablePrefs[stringPreferencesKey("last_non_off_discover_location")]?.let {
                            runCatching { DiscoverLocation.valueOf(it) }.getOrNull()
                        }?.takeIf { it != DiscoverLocation.OFF }
                    } else null

                    mutablePrefs.clear()
                    val hasWellFormedNewDiscoverKey = feature == "layout_settings" &&
                        extractDiscoverLocationString(featureJson) != null
                    featureJson.forEach { (keyName, encodedValue) ->
                        if (shouldExcludePreferenceFromProfileSettingsSync(feature, keyName)) {
                            if (feature != "layout_settings" || keyName != "search_discover_enabled") return@forEach
                            if (!hasWellFormedNewDiscoverKey) {
                                val legacy = (encodedValue as? JsonObject)
                                    ?.get("value")?.jsonPrimitive?.contentOrNull
                                    ?.toBooleanStrictOrNull()
                                if (legacy != null) {
                                    val translated = DiscoverLocation.fromLegacySearchDiscoverEnabled(legacy)
                                    val priorLocation = priorDiscoverLocation?.let {
                                        runCatching { DiscoverLocation.valueOf(it) }.getOrNull()
                                    }
                                    val priorIsValidNonOff = priorLocation != null && priorLocation != DiscoverLocation.OFF
                                    when {
                                        translated == DiscoverLocation.OFF ->
                                            mutablePrefs[stringPreferencesKey("discover_location")] = translated.name
                                        priorIsValidNonOff -> {}
                                        priorLastNonOff != null ->
                                            mutablePrefs[stringPreferencesKey("discover_location")] = priorLastNonOff.name
                                        else ->
                                            mutablePrefs[stringPreferencesKey("discover_location")] = translated.name
                                    }
                                }
                            }
                            return@forEach
                        }
                        if (feature == "layout_settings" && keyName == "discover_location" && !hasWellFormedNewDiscoverKey) return@forEach
                        applyEncodedPreference(mutablePrefs, keyName, encodedValue)
                    }

                    restorePreferenceEntries(mutablePrefs, preservedEntries)
                    if (feature == "layout_settings" && priorDiscoverLocation != null) {
                        val discoverKey = stringPreferencesKey("discover_location")
                        if (mutablePrefs[discoverKey] == null) {
                            mutablePrefs[discoverKey] = priorDiscoverLocation
                        }
                    }
                    if (feature == "layout_settings") {
                        val finalDiscover = mutablePrefs[stringPreferencesKey("discover_location")]?.let {
                            runCatching { DiscoverLocation.valueOf(it) }.getOrNull()
                        }
                        if (finalDiscover != null && finalDiscover != DiscoverLocation.OFF) {
                            mutablePrefs[stringPreferencesKey("last_non_off_discover_location")] =
                                finalDiscover.name
                        }
                    }
                }
            }
            restoreMarksForNuvioSync(profileId)
        } finally {
            applyingRemoteBlob = false
        }
    }

    private fun observeLocalSettingsChangesAndSync() {
        scope.launch {
            profileManager.activeProfileId
                .flatMapLatest { profileId ->
                    val featureFlows = syncedFeatures.map { feature ->
                        profileDataStoreFactory.get(profileId, feature).data
                            .map { prefs ->
                                "$feature={${buildFeatureSignature(prefs, feature)}}"
                            }
                    }
                    combine(featureFlows) { signatures ->
                        profileId to signatures.joinToString(separator = "||")
                    }
                        .distinctUntilChanged()
                        // The first value is the profile's stored state, not a local edit. On a
                        // profile switch it can be older than the cloud copy that is about to be
                        // pulled, so pushing it would overwrite newer settings.
                        .drop(1)
                        // Recorded before the debounce so an edit survives the app being closed right after it.
                        .onEach { (profileId, _) ->
                            if (
                                !applyingRemoteBlob &&
                                (skipNextPushSignature == null || changedSinceImport(profileId)) &&
                                damagedFiles(profileId).isEmpty()
                            ) {
                                markLocalEdit(profileId)
                            }
                        }
                }
                .debounce(SETTINGS_PUSH_DEBOUNCE_MS)
                .collect { (profileId, signature) ->
                    if (applyingRemoteBlob) return@collect
                    val damaged = damagedFiles(profileId)
                    if (damaged.isNotEmpty()) {
                        if (!authManager.isAuthenticated) return@collect
                        Log.w(TAG, "DataStore corruption detected ($damaged) — pulling from remote instead of pushing")
                        syncStateStore.clearPending(profileId)
                        pullCurrentProfileFromRemote()
                        return@collect
                    }
                    // Asked before the settings are looked at, so a change after this keeps its note.
                    val noted = syncStateStore.currentSequence(profileId)
                    val expectedRemoteEcho = skipNextPushSignature
                    val asDownloaded = signatureAfterImport == profileId to signature
                    skipNextPushSignature = null
                    signatureAfterImport = null
                    if (signature == expectedRemoteEcho || asDownloaded) {
                        // What was noted since was taken back again, or the download went over it.
                        if (buildSettingsSignature(profileId) == signature) syncStateStore.clearPending(profileId, noted)
                        if (signature == expectedRemoteEcho || expectedRemoteEcho == null) return@collect
                        // The box kept something the account's copy lacks. That is no change of the viewer's: noted as
                        // one, a failed upload would send this box's older copy over newer ones at the next start.
                        if (authManager.isAuthenticated) pushProfileSettingsToRemote(profileId)
                        return@collect
                    }
                    markLocalEdit(profileId)
                    if (!authManager.isAuthenticated) return@collect
                    // A change debounced across a profile switch still belongs to the profile it was made on.
                    pushLocalEdit(profileId)
                }
        }
    }

    private suspend fun buildSettingsSignature(profileId: Int): String {
        val signatures = ArrayList<String>(syncedFeatures.size)
        syncedFeatures.forEach { feature ->
            val prefs = profileDataStoreFactory.get(profileId, feature).data.first()
            signatures += "$feature={${buildFeatureSignature(prefs, feature)}}"
        }
        return signatures.joinToString(separator = "||")
    }

    private fun extractDiscoverLocationString(featureJson: JsonObject): String? {
        val encoded = featureJson["discover_location"] as? JsonObject ?: return null
        val type = encoded["type"]?.jsonPrimitive?.contentOrNull
        if (type != "string") return null
        return encoded["value"]?.jsonPrimitive?.contentOrNull
    }

    private fun normalizeLayoutSettingsForSignature(featureJson: JsonObject): JsonObject {
        val hasLegacy = "search_discover_enabled" in featureJson
        val hasNewKey = "discover_location" in featureJson
        val hasLocalOnly = featureJson.keys.any { it in localOnlyLayoutProfileSettingsKeys }
        if (!hasLegacy && !hasNewKey && !hasLocalOnly) return featureJson
        val newDiscoverString = extractDiscoverLocationString(featureJson)
        if (!hasLegacy && newDiscoverString != null && !hasLocalOnly) return featureJson
        return buildJsonObject {
            featureJson.forEach { (keyName, encodedValue) ->
                when {
                    keyName == "search_discover_enabled" -> return@forEach
                    keyName == "discover_location" && newDiscoverString == null -> return@forEach
                    keyName in localOnlyLayoutProfileSettingsKeys -> return@forEach
                    else -> put(keyName, encodedValue)
                }
            }
            if (newDiscoverString == null && hasLegacy) {
                val legacy = (featureJson["search_discover_enabled"] as? JsonObject)
                    ?.get("value")?.jsonPrimitive?.contentOrNull
                    ?.toBooleanStrictOrNull()
                if (legacy != null) {
                    put(
                        "discover_location",
                        buildJsonObject {
                            put("type", "string")
                            put(
                                "value",
                                DiscoverLocation.fromLegacySearchDiscoverEnabled(legacy).name
                            )
                        }
                    )
                }
            }
        }
    }

    private fun buildSettingsSignature(featuresJson: JsonObject): String {
        return syncedFeatures.joinToString(separator = "||") { feature ->
            val featureJson = featuresJson[feature]?.jsonObject ?: JsonObject(emptyMap())
            val normalized = if (feature == "layout_settings") {
                normalizeLayoutSettingsForSignature(featureJson)
            } else {
                featureJson
            }
            "$feature={${buildFeatureSignature(normalized, feature)}}"
        }
    }

    private fun buildFeatureSignature(prefs: Preferences, feature: String = ""): String {
        return prefs.asMap()
            .entries
            .mapNotNull { (key, rawValue) ->
                if (shouldExcludePreferenceFromProfileSettingsSync(feature, key.name)) return@mapNotNull null
                encodePreferenceValue(rawValue)?.let { encoded ->
                    key.name to encoded.toString()
                }
            }
            .sortedBy { it.first }
            .joinToString(separator = "|") { (key, value) -> "$key=$value" }
    }

    private fun buildFeatureSignature(featureJson: JsonObject, feature: String = ""): String {
        return featureJson.entries
            .filterNot { (key, _) -> shouldExcludePreferenceFromProfileSettingsSync(feature, key) }
            .sortedBy { it.key }
            .joinToString(separator = "|") { (key, value) -> "$key=$value" }
    }

    private fun captureLocalOnlyPreferenceEntries(
        feature: String,
        mutablePrefs: MutablePreferences
    ): Map<Preferences.Key<*>, Any> {
        val keyNames = when (feature) {
            "layout_settings" -> catalogKeysExcludedFromProfileSettingsBlob + localOnlyLayoutProfileSettingsKeys
            PLAYER_SETTINGS_FEATURE -> localOnlyPlayerProfileSettingsKeys
            "trailer_settings" -> localOnlyTrailerProfileSettingsKeys
            else -> credentialProfileSettingsKeys[feature].orEmpty()
        }
        if (keyNames.isEmpty()) return emptyMap()
        val entries = mutableMapOf<Preferences.Key<*>, Any>()
        keyNames.forEach { keyName ->
            val stringKey = stringPreferencesKey(keyName)
            runCatching { mutablePrefs[stringKey] }.getOrNull()?.let { entries[stringKey] = it }
            val booleanKey = booleanPreferencesKey(keyName)
            runCatching { mutablePrefs[booleanKey] }.getOrNull()?.let { entries[booleanKey] = it }
            val intKey = intPreferencesKey(keyName)
            runCatching { mutablePrefs[intKey] }.getOrNull()?.let { entries[intKey] = it }
            val longKey = longPreferencesKey(keyName)
            runCatching { mutablePrefs[longKey] }.getOrNull()?.let { entries[longKey] = it }
            val floatKey = floatPreferencesKey(keyName)
            runCatching { mutablePrefs[floatKey] }.getOrNull()?.let { entries[floatKey] = it }
            val doubleKey = doublePreferencesKey(keyName)
            runCatching { mutablePrefs[doubleKey] }.getOrNull()?.let { entries[doubleKey] = it }
            val stringSetKey = stringSetPreferencesKey(keyName)
            runCatching { mutablePrefs[stringSetKey] }.getOrNull()?.let { entries[stringSetKey] = it }
        }
        return entries
    }

    @Suppress("UNCHECKED_CAST")
    private fun restorePreferenceEntries(
        mutablePrefs: MutablePreferences,
        entries: Map<Preferences.Key<*>, Any>
    ) {
        val gson = com.google.gson.Gson()
        entries.forEach { (key, value) ->
            when (value) {
                is String -> mutablePrefs[key as Preferences.Key<String>] = value
                is Boolean -> mutablePrefs[key as Preferences.Key<Boolean>] = value
                is Int -> mutablePrefs[key as Preferences.Key<Int>] = value
                is Long -> mutablePrefs[key as Preferences.Key<Long>] = value
                is Float -> mutablePrefs[key as Preferences.Key<Float>] = value
                is Double -> mutablePrefs[key as Preferences.Key<Double>] = value
                is Set<*> -> {
                    if (value.all { it is String }) {
                        // Catalog keys should be stored as JSON strings, not Sets.
                        // Convert to prevent ClassCastException on read.
                        if (key.name in catalogKeysExcludedFromProfileSettingsBlob) {
                            val jsonValue = gson.toJson((value as Set<String>).toList())
                            mutablePrefs[stringPreferencesKey(key.name)] = jsonValue
                        } else {
                            mutablePrefs[key as Preferences.Key<Set<String>>] = value as Set<String>
                        }
                    }
                }
            }
        }
    }

    private fun encodePreferenceValue(rawValue: Any?): JsonObject? {
        return when (rawValue) {
            is String -> buildJsonObject {
                put("type", "string")
                put("value", rawValue)
            }
            is Boolean -> buildJsonObject {
                put("type", "boolean")
                put("value", rawValue)
            }
            is Int -> buildJsonObject {
                put("type", "int")
                put("value", rawValue)
            }
            is Long -> buildJsonObject {
                put("type", "long")
                put("value", rawValue)
            }
            is Float -> buildJsonObject {
                put("type", "float")
                put("value", rawValue)
            }
            is Double -> buildJsonObject {
                put("type", "double")
                put("value", rawValue)
            }
            is Set<*> -> {
                val allStrings = rawValue.all { it is String }
                if (!allStrings) return null
                buildJsonObject {
                    put("type", "string_set")
                    val values = rawValue.map { it as String }.sorted()
                    put("value", JsonArray(values.map { JsonPrimitive(it) }))
                }
            }
            else -> null
        }
    }

    private fun applyEncodedPreference(
        mutablePrefs: androidx.datastore.preferences.core.MutablePreferences,
        keyName: String,
        encodedValue: JsonElement
    ) {
        val obj = encodedValue as? JsonObject ?: return
        val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: return
        val value = obj["value"] ?: JsonNull

        when (type) {
            "string" -> {
                val parsed = value.jsonPrimitive.contentOrNull ?: return
                mutablePrefs[stringPreferencesKey(keyName)] = parsed
            }
            "boolean" -> {
                val parsed = value.jsonPrimitive.contentOrNull?.toBooleanStrictOrNull() ?: return
                mutablePrefs[booleanPreferencesKey(keyName)] = parsed
            }
            "int" -> {
                val parsed = value.jsonPrimitive.intOrNull ?: return
                mutablePrefs[intPreferencesKey(keyName)] = parsed
            }
            "long" -> {
                val parsed = value.jsonPrimitive.longOrNull ?: return
                mutablePrefs[longPreferencesKey(keyName)] = parsed
            }
            "float" -> {
                val parsed = value.jsonPrimitive.floatOrNull ?: return
                mutablePrefs[floatPreferencesKey(keyName)] = parsed
            }
            "double" -> {
                val parsed = value.jsonPrimitive.doubleOrNull ?: return
                mutablePrefs[doublePreferencesKey(keyName)] = parsed
            }
            "string_set" -> {
                val parsed = value.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }.toSet()
                mutablePrefs[stringSetPreferencesKey(keyName)] = parsed
            }
        }
    }
}
