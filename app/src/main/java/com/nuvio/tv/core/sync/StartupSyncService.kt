package com.nuvio.tv.core.sync

import com.nuvio.tv.core.report.ReportBusy
import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.logging.forLog
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.recommendations.TvRecommendationManager
import com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache
import com.nuvio.tv.data.local.StartupSyncPreferences
import com.nuvio.tv.data.local.effectivePluginProfileId
import com.nuvio.tv.data.local.WatchProgressPreferences
import com.nuvio.tv.data.repository.AddonRepositoryImpl
import com.nuvio.tv.data.repository.LibraryRepositoryImpl
import com.nuvio.tv.data.repository.WatchProgressRepositoryImpl
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.LibrarySourceMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

private const val TAG = "StartupSyncService"
private const val FORCE_RESYNC_MIN_INTERVAL_MS = 30_000L
private const val ACTIVE_PROFILE_WAIT_MS = 10_000L
private const val STARTUP_PULL_RETRY_DELAY_MS = 3_000L
private const val FULL_STARTUP_PULL_TTL_MS = 6 * 60 * 60 * 1000L
private const val FOREGROUND_ACTIVITY_PULL_DELAY_MS = 2_500L
private const val FOREGROUND_ACTIVITY_PULL_MIN_INTERVAL_MS = 2 * 60_000L
private const val FOREGROUND_PANEL_PULL_MIN_INTERVAL_MS = 15 * 60_000L
private const val PERIODIC_SURFACE_PULL_INTERVAL_MS = 15 * 60_000L
private const val PLAYER_IDLE_PULL_MS = 15 * 60_000L
private const val PROFILE_LIST_RETRY_MS = 5_000L
private const val PLUGIN_STARTUP_REFRESH_DELAY_MS = 60_000L

internal data class SurfacePullFreshness(
    val key: String? = null,
    val pulledAtMs: Long = 0L
) {
    fun isRecent(candidateKey: String, nowMs: Long, minIntervalMs: Long): Boolean {
        return key == candidateKey &&
            pulledAtMs > 0L &&
            nowMs >= pulledAtMs &&
            nowMs - pulledAtMs < minIntervalMs
    }
}

/**
 * Drops Continue Watching snapshot entries of [profileId] whose watch progress no longer exists.
 * Reads and writes target [profileId] explicitly, so a profile switch while the sync runs cannot
 * filter or overwrite the snapshots of the profile that became active. The cache filters under one
 * lock, so a snapshot the Home pipeline saves meanwhile is not overwritten with older rows.
 */
internal suspend fun evictDeletedContinueWatchingSnapshots(
    profileId: Int,
    watchProgressPreferences: WatchProgressPreferences,
    cwEnrichmentCache: ContinueWatchingEnrichmentCache
) {
    val currentContentIds = watchProgressPreferences.getAllRawEntries(profileId)
        .values.mapTo(mutableSetOf()) { it.contentId }
    cwEnrichmentCache.retainSnapshotEntries(profileId, currentContentIds)
}

@Singleton
class StartupSyncService @Inject constructor(
    private val authManager: AuthManager,
    private val pluginSyncService: PluginSyncService,
    private val addonSyncService: AddonSyncService,
    private val collectionSyncService: CollectionSyncService,
    private val homeCatalogSettingsSyncService: HomeCatalogSettingsSyncService,
    private val watchProgressSyncService: WatchProgressSyncService,
    private val librarySyncService: LibrarySyncService,
    private val watchedItemsSyncService: WatchedItemsSyncService,
    private val profileSettingsSyncService: ProfileSettingsSyncService,
    private val providerCredentialSyncService: ProviderCredentialSyncService,
    private val profileSyncService: ProfileSyncService,
    private val pluginManager: dagger.Lazy<PluginManager>,
    private val addonRepository: AddonRepositoryImpl,
    private val watchProgressRepository: WatchProgressRepositoryImpl,
    private val libraryRepository: LibraryRepositoryImpl,
    private val watchProgressPreferences: WatchProgressPreferences,
    private val profileManager: ProfileManager,
    private val startupSyncPreferences: StartupSyncPreferences,
    private val cwEnrichmentCache: com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache,
    private val profilePinMarks: com.nuvio.tv.core.profile.ProfilePinMarks
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startupPullJob: Job? = null
    private var activityPullJob: Job? = null
    private var periodicSurfacePullJob: Job? = null
    private val pluginStartupRefreshStarted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val pluginSyncGenerationLock = Any()
    private var pluginSyncGeneration = 0
    private val pluginSyncScheduler = PluginSyncScheduler(
        scope = scope,
        onReplace = {
            synchronized(pluginSyncGenerationLock) { pluginSyncGeneration++ }
        },
        currentGeneration = {
            synchronized(pluginSyncGenerationLock) { pluginSyncGeneration }
        }
    ) { profileId, generation ->
        pullPlugins(profileId, generation)
    }
    private var lastPulledKey: String? = null
    private var lastPulledIncludedProfileSettings: Boolean = false
    private var lastPulledAtMs: Long = 0L
    private var activityPullFreshness = SurfacePullFreshness()
    private var foregroundPanelPullJob: Job? = null
    private var profileListAfterPlaybackJob: Job? = null
    private val profileListMutex = Mutex()
    /** Pulls under way that go by the active profile, which a new profile list can change. */
    private val surfacePulls = AtomicInteger(0)
    private var foregroundPanelPullFreshness = SurfacePullFreshness()
    @Volatile
    private var forceSyncRequested: Boolean = false
    @Volatile
    private var forceSyncIncludesProfileSettings: Boolean = true
    @Volatile
    private var pendingResyncKey: String? = null
    @Volatile
    private var pendingResyncProfileId: Int = 1
    @Volatile
    private var pendingResyncIncludesProfileSettings: Boolean = false
    private var startupPullKey: String? = null
    /** True once a sync for another profile was asked for while the startup pull runs. */
    private val startupPullOvertaken = MutableStateFlow(false)

    init {
        scope.launch {
            com.nuvio.tv.core.util.AppUiStarted.started.first { it }
            profileManager.activeProfileReady.first { ready -> ready }
            if (authManager.authState.first { it !is AuthState.Loading } !is AuthState.FullAccount) {
                refreshPluginRepositoriesOnce()
            }
        }
        scope.launch {
            com.nuvio.tv.core.util.AppUiStarted.started.first { it }
            authManager.authState.collect { state ->
                when (state) {
                    is AuthState.FullAccount -> {
                        profileManager.activeProfileReady.first { it }
                        val force = forceSyncRequested
                        val includeProfileSettings = if (force) forceSyncIncludesProfileSettings else true
                        val started = scheduleStartupPull(
                            userId = state.userId,
                            force = force,
                            includeProfileSettings = includeProfileSettings
                        )
                        if (force && started) forceSyncRequested = false
                    }
                    is AuthState.SignedOut -> {
                        startupPullJob?.cancel()
                        startupPullJob = null
                        activityPullJob?.cancel()
                        activityPullJob = null
                        foregroundPanelPullJob?.cancel()
                        foregroundPanelPullJob = null
                        periodicSurfacePullJob?.cancel()
                        periodicSurfacePullJob = null
                        profileListAfterPlaybackJob?.cancel()
                        profileListAfterPlaybackJob = null
                        pluginSyncScheduler.cancel()
                        lastPulledKey = null
                        lastPulledIncludedProfileSettings = false
                        lastPulledAtMs = 0L
                        activityPullFreshness = SurfacePullFreshness()
                        foregroundPanelPullFreshness = SurfacePullFreshness()
                        forceSyncRequested = false
                        forceSyncIncludesProfileSettings = true
                        pendingResyncKey = null
                        pendingResyncIncludesProfileSettings = false
                    }
                    is AuthState.Loading -> Unit
                }
            }
        }
    }

    fun startPeriodicSurfacePulls() {
        if (periodicSurfacePullJob?.isActive == true) return
        periodicSurfacePullJob = scope.launch {
            while (true) {
                delay(PERIODIC_SURFACE_PULL_INTERVAL_MS)
                scheduleActivityPull(reason = "periodic")
            }
        }
    }

    fun stopPeriodicSurfacePulls() {
        periodicSurfacePullJob?.cancel()
        periodicSurfacePullJob = null
    }

    /** [profileId] is the profile just chosen, for a caller that knows it; otherwise the active one is synced. */
    fun requestSyncNow(includeProfileSettings: Boolean = true, profileId: Int? = null) {
        forceSyncRequested = true
        forceSyncIncludesProfileSettings = forceSyncIncludesProfileSettings || includeProfileSettings
        when (val state = authManager.authState.value) {
            is AuthState.FullAccount -> {
                val started = scheduleStartupPull(
                    userId = state.userId,
                    profileId = profileId ?: profileManager.activeProfileId.value,
                    force = true,
                    includeProfileSettings = includeProfileSettings
                )
                if (started) forceSyncRequested = false
            }
            else -> Unit
        }
    }

    fun requestForegroundSync() {
        scheduleActivityPull(
            reason = "foreground",
            delayMs = FOREGROUND_ACTIVITY_PULL_DELAY_MS,
            minIntervalMs = FOREGROUND_ACTIVITY_PULL_MIN_INTERVAL_MS
        )
        scheduleForegroundPanelPull()
    }

    /** In-app navigation never resumes the activity, so it asks for the same throttled pull. */
    fun requestNavigationSync() {
        scheduleActivityPull(
            reason = "navigation",
            delayMs = FOREGROUND_ACTIVITY_PULL_DELAY_MS,
            minIntervalMs = FOREGROUND_ACTIVITY_PULL_MIN_INTERVAL_MS
        )
    }

    /**
     * Pulls the panel-owned data (addons, profile settings, home catalog settings) when the app
     * comes back to the foreground, so changes made from the web panel are applied without a
     * cold start. Throttled per profile so a simple return does not trigger a pull every time.
     */
    private fun scheduleForegroundPanelPull() {
        val state = authManager.authState.value as? AuthState.FullAccount ?: return
        val key = pullKey(state.userId)
        val now = SystemClock.elapsedRealtime()
        if (
            startupPullJob?.isActive == true ||
            foregroundPanelPullJob?.isActive == true ||
            foregroundPanelPullFreshness.isRecent(key, now, FOREGROUND_PANEL_PULL_MIN_INTERVAL_MS)
        ) {
            return
        }

        foregroundPanelPullJob = scope.launch {
            delay(FOREGROUND_ACTIVITY_PULL_DELAY_MS)
            PlayerSessionTracker.settled.first { it }
            val currentState = authManager.authState.value as? AuthState.FullAccount ?: return@launch
            if (pullKey(currentState.userId) != key || startupPullJob?.isActive == true) return@launch
            val profileId = profileManager.activeProfileId.value
            val succeeded = withFreshProfileList(currentState.userId, profileId) {
                Log.d(TAG, "Foreground panel sync started profile=$profileId")
                coroutineScope {
                    val addons = async { pullRealtimeAddons(profileId) }
                    val profileSettings = async {
                        profileSettingsSyncService.pullCurrentProfileFromRemote()
                            .onSuccess { applied ->
                                Log.d(TAG, "Foreground profile settings pull completed profile=$profileId applied=$applied")
                            }
                            .onFailure { error ->
                                Log.e(TAG, "Foreground profile settings pull failed profile=$profileId", error.forLog())
                            }
                            .isSuccess
                    }
                    val homeCatalogs = async {
                        homeCatalogSettingsSyncService.pullFromRemote()
                            .onSuccess { applied ->
                                Log.d(TAG, "Foreground home catalog pull completed profile=$profileId applied=$applied")
                            }
                            .onFailure { error ->
                                Log.e(TAG, "Foreground home catalog pull failed profile=$profileId", error.forLog())
                            }
                            .isSuccess
                    }
                    addons.await() && profileSettings.await() && homeCatalogs.await()
                }
            } ?: return@launch
            if (succeeded) {
                foregroundPanelPullFreshness = SurfacePullFreshness(
                    key = key,
                    pulledAtMs = SystemClock.elapsedRealtime()
                )
            }
            Log.d(TAG, "Foreground panel sync completed profile=$profileId succeeded=$succeeded")
        }
    }

    private val _manualAddonRefreshes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits after a manual addon refresh, so screens holding catalogs can re-request them. */
    val manualAddonRefreshes: SharedFlow<Unit> = _manualAddonRefreshes.asSharedFlow()

    fun requestAddonSyncNow() {
        val profileId = profileManager.activeProfileId.value
        Log.d(TAG, "Manual addon sync enqueued for profile $profileId")
        scope.launch {
            Log.d(TAG, "Manual addon sync starting for profile $profileId")

            addonRepository.isSyncingFromRemote = true
            try {
                val remoteAddonUrls = addonSyncService.fetchAndApplyRemoteAddonUrls().getOrElse { throw it }

                addonRepository.reconcileWithRemoteAddonUrls(
                    remoteUrls = remoteAddonUrls,
                    removeMissingLocal = true
                )

                Log.d(TAG, "Manual addon sync pulled ${remoteAddonUrls.size} addons for profile $profileId")
            } catch (e: Exception) {
                Log.e(TAG, "Manual addon sync failed for profile $profileId", e.forLog())
            } finally {
                addonRepository.isSyncingFromRemote = false
                // The user asked for a refresh, so let screens holding catalogs re-request them
                // even when the addon list itself came back unchanged.
                _manualAddonRefreshes.tryEmit(Unit)
            }
        }
    }

    fun requestRealtimeSurfacePull(profileId: Int, surface: String) {
        if (!authManager.isAuthenticated) return
        if (surface != "profiles" && profileManager.activeProfileId.value != profileId) {
            Log.d(TAG, "Ignoring realtime surface=$surface for inactive profile $profileId")
            return
        }

        scope.launch {
            Log.i(TAG, "Realtime surface pull requested profile=$profileId surface=$surface")
            when (surface) {
                "addons" -> pullRealtimeAddons(profileId)
                "plugins" -> enqueuePluginSync()
                "library" -> pullNuvioLibrary(profileId)
                "watch_progress" -> {
                    syncWatchProgressDelta(
                        profileId = profileId,
                        pushUnsynced = false,
                        failureMessage = "Realtime watch progress pull failed"
                    )
                }
                "watched_items" -> {
                    if (watchProgressSyncService.shouldUseSupabaseWatchProgressSync(profileId)) {
                        pullWatchedItemsDelta(profileId = profileId, pushUnsynced = false)
                    } else {
                        watchProgressRepository.hasCompletedInitialWatchedItemsPull = true
                    }
                }
                "profile_settings" -> {
                    profileSettingsSyncService.pullCurrentProfileFromRemote()
                        .onSuccess { applied ->
                            Log.d(TAG, "Realtime profile settings pull completed profile=$profileId applied=$applied")
                        }
                        .onFailure { error ->
                            Log.e(TAG, "Realtime profile settings pull failed profile=$profileId", error.forLog())
                        }
                }
                "provider_credentials" -> {
                    providerCredentialSyncService.syncFromRemote(profileId)
                        .onSuccess { applied ->
                            Log.d(TAG, "Realtime provider credential pull completed profile=$profileId applied=$applied")
                        }
                        .onFailure { error ->
                            Log.e(TAG, "Realtime provider credential pull failed profile=$profileId", error.forLog())
                        }
                }
                "collections" -> {
                    collectionSyncService.pullFromRemote()
                        .onSuccess { applied ->
                            Log.d(TAG, "Realtime collections pull completed profile=$profileId applied=$applied")
                        }
                        .onFailure { error ->
                            Log.e(TAG, "Realtime collections pull failed profile=$profileId", error.forLog())
                        }
                }
                "home_catalog_settings" -> {
                    homeCatalogSettingsSyncService.pullFromRemote()
                        .onSuccess { applied ->
                            Log.d(TAG, "Realtime home catalog settings pull completed profile=$profileId applied=$applied")
                        }
                        .onFailure { error ->
                            Log.e(TAG, "Realtime home catalog settings pull failed profile=$profileId", error.forLog())
                        }
                }
                "profiles" -> {
                    profileSyncService.pullFromRemote(force = true)
                        .onSuccess { profiles ->
                            Log.d(TAG, "Realtime profiles pull completed count=${profiles.size}")
                        }
                        .onFailure { error ->
                            Log.e(TAG, "Realtime profiles pull failed", error.forLog())
                        }
                }
                else -> Log.w(TAG, "Unknown realtime sync surface=$surface profile=$profileId")
            }
        }
    }

    private fun scheduleActivityPull(
        reason: String,
        delayMs: Long = 0L,
        minIntervalMs: Long = 0L
    ): Boolean {
        val state = authManager.authState.value as? AuthState.FullAccount ?: return false
        val key = pullKey(state.userId)
        val now = SystemClock.elapsedRealtime()
        if (startupPullJob?.isActive == true || activityPullJob?.isActive == true) return false
        if (activityPullFreshness.isRecent(key, now, minIntervalMs)) return false

        activityPullJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            // One pull waits through a film, however many come due, and runs when the player closes or stays paused.
            PlayerSessionTracker.awaitClosedOrIdle(
                playing = TvRecommendationManager.isPlaybackActive,
                idleMs = PLAYER_IDLE_PULL_MS,
                restMs = FOREGROUND_ACTIVITY_PULL_DELAY_MS
            )
            val currentState = authManager.authState.value as? AuthState.FullAccount ?: return@launch
            if (pullKey(currentState.userId) != key || startupPullJob?.isActive == true) return@launch
            val profileId = profileManager.activeProfileId.value
            val succeeded = withFreshProfileList(currentState.userId, profileId) {
                Log.d(TAG, "Activity sync started profile=$profileId reason=$reason")
                coroutineScope {
                    val watchState = async { pullPeriodicWatchState() }
                    val library = async { pullPeriodicLibrary() }
                    watchState.await() && library.await()
                }
            } ?: return@launch
            if (succeeded) {
                activityPullFreshness = SurfacePullFreshness(
                    key = key,
                    pulledAtMs = SystemClock.elapsedRealtime()
                )
            }
            Log.d(TAG, "Activity sync completed profile=$profileId reason=$reason succeeded=$succeeded")
        }
        return true
    }

    /**
     * Reads the profile list, then runs [pull] for [profileId]; null when that profile is no longer the active one.
     * The list is left alone while another pull runs, so the active profile never changes under one.
     */
    private suspend fun <T> withFreshProfileList(userId: String, profileId: Int, pull: suspend () -> T): T? =
        ReportBusy.during(ReportBusy.SYNC) {
            val current = profileListMutex.withLock {
                if (surfacePulls.get() == 0) refreshProfileList()
                val same = !profileManager.isProfileDeleted(profileId) && isActiveProfile(profileId) &&
                    (authManager.authState.value as? AuthState.FullAccount)?.userId == userId
                if (same) surfacePulls.incrementAndGet()
                same
            }
            if (!current) return@during null
            try {
                pull()
            } finally {
                surfacePulls.decrementAndGet()
            }
        }

    /** A profile removed on another device closes here, but never during playback: then the list waits for its end. */
    private suspend fun refreshProfileList(): Boolean {
        val applied = profileSyncService.refreshProfiles { !PlayerSessionTracker.isOpenNow }
        if (!applied && PlayerSessionTracker.isOpenNow) refreshProfileListAfterPlayback()
        if (applied) scope.launch { profilePinMarks.refresh() }
        return applied
    }

    private fun refreshProfileListAfterPlayback() {
        if (profileListAfterPlaybackJob?.isActive == true) return
        profileListAfterPlaybackJob = scope.launch {
            while (true) {
                PlayerSessionTracker.isSessionOpen.first { open -> !open }
                delay(PROFILE_LIST_RETRY_MS)
                if (PlayerSessionTracker.isOpenNow) continue
                val done = profileListMutex.withLock {
                    if (surfacePulls.get() > 0 || startupPullJob?.isActive == true) return@withLock false
                    refreshProfileList() || !PlayerSessionTracker.isOpenNow
                }
                if (done) break
            }
        }
    }

    private suspend fun pullPeriodicWatchState(): Boolean {
        if (authManager.authState.value !is AuthState.FullAccount) return false

        val profileId = profileManager.activeProfileId.value
        val shouldUseSupabaseWatchProgressSync = watchProgressSyncService.shouldUseSupabaseWatchProgressSync(profileId)
        Log.d(
            TAG,
            "Periodic watch state pull: profile=$profileId shouldUseSupabaseWatchProgressSync=$shouldUseSupabaseWatchProgressSync"
        )

        if (shouldUseSupabaseWatchProgressSync) {
            val watchedItemsSucceeded = pullWatchedItemsDelta(profileId)
            val watchProgressSucceeded = syncWatchProgressDelta(
                profileId = profileId,
                pushUnsynced = true,
                failureMessage = "Periodic watch progress pull failed"
            ).isSuccess
            return watchedItemsSucceeded && watchProgressSucceeded
        } else {
            watchProgressRepository.hasCompletedInitialPull = true
            watchProgressRepository.hasCompletedInitialWatchedItemsPull = true
            Log.d(TAG, "Skipping periodic Supabase watch state pull for profile $profileId because a tracking provider is active")
            return true
        }
    }

    private suspend fun pullPeriodicLibrary(): Boolean {
        if (authManager.authState.value !is AuthState.FullAccount) return false

        val profileId = profileManager.activeProfileId.value
        Log.d(TAG, "Periodic library pull requested profile=$profileId")
        return pullNuvioLibrary(profileId)
    }

    private fun pullKey(userId: String, profileId: Int = profileManager.activeProfileId.value): String =
        "${userId}_p${profileId}"

    private fun scheduleStartupPull(
        userId: String,
        profileId: Int = profileManager.activeProfileId.value,
        force: Boolean = false,
        includeProfileSettings: Boolean = true
    ): Boolean {
        val key = pullKey(userId, profileId)
        val now = SystemClock.elapsedRealtime()
        val sameKey = lastPulledKey == key
        val coversProfileSettings = !includeProfileSettings || lastPulledIncludedProfileSettings
        if (!force && sameKey && coversProfileSettings) {
            return false
        }
        if (
            force &&
            sameKey &&
            coversProfileSettings &&
            startupPullJob?.isActive != true &&
            now - lastPulledAtMs < FORCE_RESYNC_MIN_INTERVAL_MS
        ) {
            return false
        }
        // Never cancel an active sync — it may be mid-write to DataStore.
        // Instead, schedule a follow-up sync after the current one finishes.
        if (startupPullJob?.isActive == true) {
            if (force) {
                pendingResyncKey = key
                pendingResyncProfileId = profileId
                if (key != startupPullKey) startupPullOvertaken.value = true
                pendingResyncIncludesProfileSettings =
                    pendingResyncIncludesProfileSettings || includeProfileSettings
            }
            return false
        }
        activityPullJob?.cancel()
        activityPullJob = null

        startupPullKey = key
        startupPullOvertaken.value = false
        startupPullJob = scope.launch {
            val maxAttempts = 3
            var syncCompleted = false
            var profileWasActive = false
            for (attempt in 1..maxAttempts) {
                if (profileManager.isProfileDeleted(profileId)) break
                profileWasActive = awaitActiveProfile(profileId) || profileWasActive
                if (startupPullOvertaken.value || profileManager.isProfileDeleted(profileId)) break
                val result = ReportBusy.during(ReportBusy.SYNC) {
                    pullRemoteData(
                        userId = userId,
                        profileId = profileId,
                        force = force,
                        includeProfileSettings = includeProfileSettings
                    )
                }
                if (result.isSuccess) {
                    lastPulledKey = key
                    lastPulledIncludedProfileSettings = includeProfileSettings
                    lastPulledAtMs = SystemClock.elapsedRealtime()
                    activityPullFreshness = SurfacePullFreshness(
                        key = key,
                        pulledAtMs = lastPulledAtMs
                    )
                    if (includeProfileSettings) {
                        foregroundPanelPullFreshness = SurfacePullFreshness(
                            key = key,
                            pulledAtMs = lastPulledAtMs
                        )
                    }
                    syncCompleted = true
                    break
                }

                Log.w(TAG, "Startup sync attempt $attempt failed for key=$key", result.exceptionOrNull()?.forLog())
                // The viewer is on another profile by now, which gets a sync of its own below.
                if (startupPullOvertaken.value || (profileWasActive && !isActiveProfile(profileId))) break
                if (attempt < maxAttempts) {
                    delay(STARTUP_PULL_RETRY_DELAY_MS)
                }
            }
            
            val resyncKey = pendingResyncKey
            if (resyncKey != null) {
                val resyncIncludesProfileSettings = pendingResyncIncludesProfileSettings
                pendingResyncKey = null
                pendingResyncIncludesProfileSettings = false
                if (!isActive) return@launch
                if (
                    !syncCompleted ||
                    resyncKey != lastPulledKey ||
                    (resyncIncludesProfileSettings && !lastPulledIncludedProfileSettings)
                ) {
                    // This job still counts as running, and a running pull only notes the next one.
                    startupPullJob = null
                    scheduleStartupPull(
                        userId = userId,
                        profileId = pendingResyncProfileId,
                        force = true,
                        includeProfileSettings = resyncIncludesProfileSettings
                    )
                }
            } else if (
                isActive && !syncCompleted && !isActiveProfile(profileId) &&
                (profileWasActive || profileManager.isProfileDeleted(profileId))
            ) {
                // Moved without a request, as when the profile was deleted on another device.
                startupPullJob = null
                scheduleStartupPull(userId = userId, force = true, includeProfileSettings = includeProfileSettings)
            }
            if (isActive) enqueuePluginSync()
        }
        return true
    }

    private fun isActiveProfile(profileId: Int): Boolean = profileManager.activeProfileId.value == profileId

    /** Waits, within a limit, for the chosen profile to be the active one. Ends early when another one is chosen. */
    private suspend fun awaitActiveProfile(profileId: Int): Boolean {
        withTimeoutOrNull(ACTIVE_PROFILE_WAIT_MS) {
            combine(profileManager.activeProfileId, startupPullOvertaken) { active, overtaken ->
                active == profileId || overtaken
            }.first { it }
        }
        return isActiveProfile(profileId)
    }

    private suspend fun pullRemoteData(
        userId: String,
        profileId: Int,
        force: Boolean,
        includeProfileSettings: Boolean
    ): Result<Unit> {
        try {
            val syncState = startupSyncPreferences.getState(profileId)
            // Decided from the saved state, so a cold start within FULL_STARTUP_PULL_TTL_MS of the last full pull
            // reads only what changed; the full pull still runs once that time has passed.
            val canUseWarmSync = !force &&
                syncState.lastFullPullUserId == userId &&
                syncState.lastFullPullAtMs > 0L &&
                System.currentTimeMillis() - syncState.lastFullPullAtMs < FULL_STARTUP_PULL_TTL_MS &&
                (!includeProfileSettings || syncState.lastFullPullIncludedProfileSettings)

            if (canUseWarmSync) {
                return pullWarmRemoteData(
                    profileId = profileId,
                    userId = userId,
                    includeProfileSettings = includeProfileSettings
                )
            }

            Log.d(TAG, "Pulling remote data for profile $profileId")
            pullBroadRemoteData(profileId, includeProfileSettings) {
                val shouldUseSupabaseWatchProgressSync = watchProgressSyncService.shouldUseSupabaseWatchProgressSync(profileId)
                Log.d(
                    TAG,
                    "Watch progress sync: shouldUseSupabaseWatchProgressSync=$shouldUseSupabaseWatchProgressSync"
                )
                if (shouldUseSupabaseWatchProgressSync) {
                    // Watched items and progress live in separate stores, so they pull side by side.
                    coroutineScope {
                        launch { pullWatchedItemsSnapshot(profileId) }
                        syncWatchProgressSnapshot(
                            profileId = profileId,
                            pushUnsynced = true,
                            failureMessage = "Failed to sync watch progress, continuing"
                        )
                    }
                } else {
                    watchProgressRepository.hasCompletedInitialPull = true
                    watchProgressRepository.hasCompletedInitialWatchedItemsPull = true
                    Log.d(TAG, "Skipping Supabase watched items and watch progress for profile $profileId because a tracking provider is active")
                }
            }
            startupSyncPreferences.markFullPull(
                profileId = profileId,
                userId = userId,
                includeProfileSettings = includeProfileSettings
            )
            return Result.success(Unit)
        } catch (e: Exception) {
            watchProgressRepository.isSyncingFromRemote = false
            libraryRepository.isSyncingFromRemote = false
            Log.e(TAG, "Startup sync failed", e.forLog())
            return Result.failure(e)
        }
    }

    private suspend fun pullWarmRemoteData(
        profileId: Int,
        userId: String,
        includeProfileSettings: Boolean
    ): Result<Unit> {
        try {
            Log.d(TAG, "Running warm remote sync for profile $profileId")
            pullBroadRemoteData(profileId, includeProfileSettings) {
                val shouldUseSupabaseWatchProgressSync = watchProgressSyncService.shouldUseSupabaseWatchProgressSync(profileId)
                Log.d(
                    TAG,
                    "Warm watch progress sync: shouldUseSupabaseWatchProgressSync=$shouldUseSupabaseWatchProgressSync"
                )
                if (shouldUseSupabaseWatchProgressSync) {
                    coroutineScope {
                        launch { pullWatchedItemsDelta(profileId) }
                        syncWatchProgressDelta(
                            profileId = profileId,
                            pushUnsynced = true,
                            failureMessage = "Failed to sync warm watch progress, continuing"
                        )
                    }
                } else {
                    watchProgressRepository.hasCompletedInitialPull = true
                    watchProgressRepository.hasCompletedInitialWatchedItemsPull = true
                    Log.d(TAG, "Skipping warm Supabase watch progress sync for profile $profileId because a tracking provider is active")
                }
            }
            return Result.success(Unit)
        } catch (e: Exception) {
            watchProgressRepository.isSyncingFromRemote = false
            libraryRepository.isSyncingFromRemote = false
            Log.e(TAG, "Warm startup sync failed", e.forLog())
            return Result.failure(e)
        }
    }

    /**
     * Settings, library, add-ons, collections and Home rows go by the active profile themselves, so they are left out
     * while that is not [profileId]. The pull then fails, and does not count as [profileId]'s sync.
     */
    private suspend fun pullBroadRemoteData(
        profileId: Int,
        includeProfileSettings: Boolean,
        pullWatchState: suspend () -> Unit
    ) {
        val leftOut = AtomicBoolean(false)
        fun isActiveOrLeftOut(): Boolean = isActiveProfile(profileId).also { if (!it) leftOut.set(true) }

        profileSyncService.pullFromRemote().getOrElse { throw it }
        Log.d(TAG, "Pulled profiles from remote")

        if (includeProfileSettings && isActiveOrLeftOut()) {
            profileSettingsSyncService.pullCurrentProfileFromRemote()
                .onSuccess { applied ->
                    Log.d(TAG, "Profile settings blob pull completed for profile $profileId (applied=$applied)")
                }
                .onFailure { e ->
                    Log.e(TAG, "Failed to pull profile settings blob, keeping local settings", e.forLog())
                }
        }

        providerCredentialSyncService.syncFromRemote(profileId)
            .onSuccess { applied ->
                Log.d(TAG, "Provider credential sync completed for profile $profileId applied=$applied")
            }
            .onFailure { error ->
                Log.e(TAG, "Failed to sync provider credentials, keeping local credentials", error.forLog())
            }

        coroutineScope {
            val libraryJob = async {
                if (!isActiveOrLeftOut()) return@async
                val isTrackingLibrary = libraryRepository.sourceMode.first() != LibrarySourceMode.LOCAL
                if (!isTrackingLibrary) {
                    libraryRepository.isSyncingFromRemote = true
                    try {
                        val result = librarySyncService.syncFromRemote(profileId).getOrElse { throw it }
                        libraryRepository.hasCompletedInitialPull = true
                        Log.d(
                            TAG,
                            "Library sync completed profile=$profileId snapshot=${result.usedSnapshot} " +
                                "upserts=${result.appliedUpserts} deletes=${result.appliedDeletes}"
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to pull library, continuing with other syncs", e.forLog())
                        libraryRepository.hasCompletedInitialPull = true
                    } finally {
                        libraryRepository.isSyncingFromRemote = false
                    }
                } else {
                    libraryRepository.hasCompletedInitialPull = true
                }
            }

            val addonJob = async {
                if (!isActiveOrLeftOut()) return@async
                addonRepository.isSyncingFromRemote = true
                try {
                    val remoteAddonUrls = addonSyncService.fetchAndApplyRemoteAddonUrls().getOrElse { throw it }
                    addonRepository.reconcileWithRemoteAddonUrls(
                        remoteUrls = remoteAddonUrls,
                        removeMissingLocal = true
                    )
                    Log.d(TAG, "Pulled ${remoteAddonUrls.size} addons from remote for profile $profileId")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to pull addons from remote, keeping local cache", e.forLog())
                } finally {
                    addonRepository.isSyncingFromRemote = false
                }
            }

            // Watch state needs the provider credentials pulled above and the addon list,
            // which Continue Watching resolves meta through. It does not wait for the
            // library or catalog pulls.
            val watchStateJob = async {
                addonJob.await()
                pullWatchState()
            }

            val collectionJob = async {
                if (!isActiveOrLeftOut()) return@async
                try {
                    collectionSyncService.pullFromRemote()
                        .onSuccess { applied ->
                            Log.d(TAG, "Collections pull completed for profile $profileId (applied=$applied)")
                        }
                        .onFailure { e ->
                            Log.e(TAG, "Failed to pull collections from remote, keeping local", e.forLog())
                        }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to pull collections from remote", e.forLog())
                }
            }

            val homeCatalogJob = async {
                if (!isActiveOrLeftOut()) return@async
                try {
                    homeCatalogSettingsSyncService.pullFromRemote()
                        .onSuccess { applied ->
                            Log.d(TAG, "Home catalog settings pull completed for profile $profileId (applied=$applied)")
                        }
                        .onFailure { e ->
                            Log.e(TAG, "Failed to pull home catalog settings from remote, keeping local", e.forLog())
                        }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to pull home catalog settings from remote", e.forLog())
                }
            }

            addonJob.await()
            collectionJob.await()
            homeCatalogJob.await()
            libraryJob.await()
            watchStateJob.await()
        }
        check(!leftOut.get() && isActiveProfile(profileId) && !startupPullOvertaken.value) {
            "profile $profileId was not the active one throughout"
        }
    }

    /**
     * Plugin reconcile downloads each repository before it returns, so it runs after the
     * startup pull has already published addons and watch state. The same effective profile
     * is pulled once more when a request arrives during the download. A different effective
     * profile cancels that download and starts its own. Profiles that use primary plugins
     * share profile 1.
     */
    private fun enqueuePluginSync() {
        if (!authManager.isAuthenticated) return
        val active = profileManager.activeProfile
        val profileId = effectivePluginProfileId(
            usesPrimaryPlugins = active?.usesPrimaryPlugins == true,
            activeProfileId = profileManager.activeProfileId.value
        )
        pluginSyncScheduler.enqueue(profileId)
    }

    private fun refreshPluginRepositoriesOnce() {
        if (!pluginStartupRefreshStarted.compareAndSet(false, true)) return
        scope.launch {
            delay(PLUGIN_STARTUP_REFRESH_DELAY_MS)
            PlayerSessionTracker.awaitClosed()
            pluginManager.get().refreshAllRepositories()
        }
    }

    private suspend fun pullPlugins(profileId: Int, generation: Int) {
        if (!authManager.isAuthenticated) return
        pluginManager.get().discardPendingSync()
        pluginManager.get().isSyncingFromRemote = true
        try {
            val remotePlugins = pluginSyncService.getRemoteRepoUrls().getOrElse { throw it }
            pluginManager.get().reconcileWithRemoteRepoUrls(
                remotePlugins = remotePlugins,
                removeMissingLocal = true
            )
            Log.d(TAG, "Pulled ${remotePlugins.size} plugin repos from remote for profile $profileId")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pull plugins from remote, keeping local cache", e.forLog())
        } finally {
            val ownsPull = synchronized(pluginSyncGenerationLock) { pluginSyncGeneration == generation }
            if (ownsPull) {
                pluginManager.get().isSyncingFromRemote = false
                if (coroutineContext.isActive) {
                    pluginManager.get().flushPendingSync()
                    refreshPluginRepositoriesOnce()
                } else {
                    pluginManager.get().discardPendingSync()
                }
            }
        }
    }

    private suspend fun pullNuvioLibrary(profileId: Int): Boolean {
        val isTrackingLibrary = libraryRepository.sourceMode.first() != LibrarySourceMode.LOCAL
        if (isTrackingLibrary) {
            libraryRepository.hasCompletedInitialPull = true
            Log.d(TAG, "Skipping Nuvio library pull for profile $profileId because a tracking library provider is active")
            return true
        }

        libraryRepository.isSyncingFromRemote = true
        return try {
            val result = librarySyncService.syncFromRemote(profileId).getOrElse { throw it }
            libraryRepository.hasCompletedInitialPull = true
            Log.d(
                TAG,
                "Library delta pull completed profile=$profileId snapshot=${result.usedSnapshot} " +
                    "upserts=${result.appliedUpserts} deletes=${result.appliedDeletes}"
            )
            true
        } catch (e: Exception) {
            libraryRepository.hasCompletedInitialPull = true
            Log.e(TAG, "Periodic Nuvio library pull failed profile=$profileId", e.forLog())
            false
        } finally {
            libraryRepository.isSyncingFromRemote = false
        }
    }

    private suspend fun pullRealtimeAddons(profileId: Int): Boolean {
        addonRepository.isSyncingFromRemote = true
        return try {
            val remoteAddonUrls = addonSyncService.fetchAndApplyRemoteAddonUrls().getOrElse { throw it }
            addonRepository.reconcileWithRemoteAddonUrls(
                remoteUrls = remoteAddonUrls,
                removeMissingLocal = true
            )
            Log.d(TAG, "Realtime addons pull reconciled ${remoteAddonUrls.size} addons for profile $profileId")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Realtime addons pull failed profile=$profileId", e.forLog())
            false
        } finally {
            addonRepository.isSyncingFromRemote = false
        }
    }

    private suspend fun pullWatchedItemsDelta(
        profileId: Int,
        pushUnsynced: Boolean = true
    ): Boolean {
        return try {
            Log.d(TAG, "Starting watched items delta sync for profile $profileId")
            val watchedItemsResult = watchedItemsSyncService.syncDeltaFromRemote(profileId).getOrElse { throw it }
            watchProgressRepository.hasCompletedInitialWatchedItemsPull = true
            Log.d(
                TAG,
                "Watched items sync applied ${watchedItemsResult.upsertedItems} upserts and ${watchedItemsResult.deletedItems} deletes (snapshot=${watchedItemsResult.usedSnapshot})"
            )
            if (pushUnsynced && watchedItemsResult.preservedLocalItems) {
                Log.d(TAG, "Detected unsynced watched items, pushing to remote")
                watchedItemsSyncService.pushToRemote(profileId)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pull watched items, continuing with other syncs", e.forLog())
            false
        }
    }

    private suspend fun pullWatchedItemsSnapshot(profileId: Int) {
        try {
            Log.d(TAG, "Starting watched items snapshot sync for profile $profileId")
            val watchedItemsResult = watchedItemsSyncService.syncSnapshotFromRemote(profileId).getOrElse { throw it }
            watchProgressRepository.hasCompletedInitialWatchedItemsPull = true
            Log.d(
                TAG,
                "Watched items snapshot applied ${watchedItemsResult.upsertedItems} upserts and ${watchedItemsResult.deletedItems} deletes (snapshot=${watchedItemsResult.usedSnapshot})"
            )
            if (watchedItemsResult.preservedLocalItems) {
                Log.d(TAG, "Detected unsynced watched items after snapshot, pushing to remote")
                watchedItemsSyncService.pushToRemote(profileId)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pull watched items snapshot, continuing with other syncs", e.forLog())
        }
    }

    private suspend fun syncWatchProgressDelta(
        profileId: Int,
        pushUnsynced: Boolean,
        failureMessage: String
    ): Result<Unit> {
        return syncWatchProgressRemote(
            profileId = profileId,
            pushUnsynced = pushUnsynced,
            failureMessage = failureMessage,
            useSnapshot = false
        )
    }

    private suspend fun syncWatchProgressSnapshot(
        profileId: Int,
        pushUnsynced: Boolean,
        failureMessage: String
    ): Result<Unit> {
        return syncWatchProgressRemote(
            profileId = profileId,
            pushUnsynced = pushUnsynced,
            failureMessage = failureMessage,
            useSnapshot = true
        )
    }

    private suspend fun syncWatchProgressRemote(
        profileId: Int,
        pushUnsynced: Boolean,
        failureMessage: String,
        useSnapshot: Boolean
    ): Result<Unit> {
        watchProgressRepository.isSyncingFromRemote = true
        try {
            val syncResult = if (useSnapshot) {
                watchProgressSyncService.syncSnapshotFromRemote(profileId).getOrElse { throw it }
            } else {
                watchProgressSyncService.syncDeltaFromRemote(profileId).getOrElse { throw it }
            }
            watchProgressRepository.hasCompletedInitialPull = true
            Log.d(
                TAG,
                "Watch progress sync applied ${syncResult.upsertedEntries} upserts and ${syncResult.deletedEntries} deletes (snapshot=${syncResult.usedSnapshot})"
            )
            // Evict deleted entries from CW enrichment cache so stale items
            // don't persist on screen via loadContinueWatching() cache restore.
            if (syncResult.deletedEntries > 0) {
                evictDeletedContinueWatchingSnapshots(profileId, watchProgressPreferences, cwEnrichmentCache)
            }
            if (pushUnsynced && syncResult.preservedLocalItems) {
                Log.d(TAG, "Detected unsynced watch progress, pushing to remote")
                watchProgressSyncService.pushToRemote(profileId)
            }
            return Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, failureMessage, e.forLog())
            return Result.failure(e)
        } finally {
            watchProgressRepository.isSyncingFromRemote = false
        }
    }
}
