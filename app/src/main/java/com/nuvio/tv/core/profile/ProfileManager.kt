package com.nuvio.tv.core.profile

import android.content.Context
import com.nuvio.tv.R
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.ContinueWatchingSnapshotStorage
import com.nuvio.tv.domain.model.UserProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProfileManager internal constructor(
    private val profileDataStore: ProfileDataStore,
    private val factory: ProfileDataStoreFactory,
    private val credentialStores: Set<@JvmSuppressWildcards ProfileScopedCredentialStore>,
    private val context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val snapshotStorage: ContinueWatchingSnapshotStorage = ContinueWatchingSnapshotStorage(context)
) {
    @Inject
    constructor(
        profileDataStore: ProfileDataStore,
        factory: ProfileDataStoreFactory,
        credentialStores: Set<@JvmSuppressWildcards ProfileScopedCredentialStore>,
        @ApplicationContext context: Context,
        snapshotStorage: ContinueWatchingSnapshotStorage
    ) : this(profileDataStore, factory, credentialStores, context, Dispatchers.IO, snapshotStorage)

    companion object {
        const val MAX_PROFILES = 6
        private const val SWITCH_PUBLISH_WAIT_MS = 2_000L
    }

    /** Collects the profile store and runs a removed profile's data removal; tests pass their own dispatcher. */
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    // An admission stamp also catches rapid selections whose intermediate ID is conflated.
    private val _profileSelectionRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    internal val profileSelectionRevision: StateFlow<Long> get() = _profileSelectionRevision

    private val _localListChanges = kotlinx.coroutines.flow.MutableStateFlow(0L)
    /** Goes up once a profile created, changed or deleted on this box is saved, still inside the lifecycle lock. */
    internal val localListChanges: StateFlow<Long> get() = _localListChanges
    internal val profileHistoryGenerationChanges: StateFlow<Long> get() = factory.historyGenerationChanges

    val resolvedActiveProfileId: StateFlow<Int?> = profileDataStore.activeProfileId
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val _activeProfileUnpicked = kotlinx.coroutines.flow.MutableStateFlow(false)

    /**
     * The profile in use was removed and nobody picked the one that took its place, or it got a PIN on another device
     * after this box had opened it. True before [activeProfileId]
     * shows that one, so its Home never comes up in between. See [ProfileDataStore.activeProfileUnpicked].
     */
    val activeProfileUnpicked: StateFlow<Boolean> get() = _activeProfileUnpicked

    val activeProfileId: StateFlow<Int> = profileDataStore.activeProfileId
        .onEach { if (profileDataStore.activeProfileUnpicked.firstOrNull() == true) _activeProfileUnpicked.value = true }
        .stateIn(scope, SharingStarted.Eagerly, 1)

    /**
     * True once [activeProfileId] itself holds the persisted profile, so a reader that waits for it never gets the
     * default profile 1 on a cold start. Stays true after.
     */
    val activeProfileReady: StateFlow<Boolean> = combine(resolvedActiveProfileId, activeProfileId) { resolved, active ->
        resolved != null && resolved == active
    }
        .filter { it }
        .take(1)
        .stateIn(scope, SharingStarted.Eagerly, false)

    val hasEverSelectedProfile: StateFlow<Boolean> = profileDataStore.hasEverSelectedProfile
        .stateIn(scope, SharingStarted.Eagerly, false)

    val rememberLastProfileEnabled: StateFlow<Boolean> = profileDataStore.rememberLastProfileEnabled
        .stateIn(scope, SharingStarted.Eagerly, false)

    val confirmExitEnabled: StateFlow<Boolean> = profileDataStore.confirmExitEnabled
        .stateIn(scope, SharingStarted.Eagerly, false)

    val startupSplashEnabled: StateFlow<Boolean> = profileDataStore.startupSplashEnabled
        .stateIn(scope, SharingStarted.Eagerly, true)

    val profiles: StateFlow<List<UserProfile>> = profileDataStore.profilesList
        .stateIn(scope, SharingStarted.Eagerly, listOf(
            UserProfile(id = 1, name = context.getString(R.string.profile_default_name, 1), avatarColorHex = "#1E88E5")
        ))

    val activeProfile: UserProfile?
        get() = profiles.value.find { it.id == activeProfileId.value }

    val isPrimaryProfileActive: Boolean
        get() = activeProfileId.value == 1

    val canCreateProfile: Boolean
        get() = profiles.value.size < MAX_PROFILES

    suspend fun savedActiveProfileId(): Int = profileDataStore.activeProfileId.first()

    suspend fun currentPersistedActiveProfileId(): Int = savedActiveProfileId()

    /** Remember last profile and whether a profile was ever picked, as saved; the state flows start out false. */
    suspend fun savedRememberLastProfile(): Boolean =
        profileDataStore.rememberLastProfileEnabled.first() && profileDataStore.hasEverSelectedProfile.first()

    /** As saved. When true, [activeProfileUnpicked] says so too by the time this returns. */
    suspend fun savedActiveProfileUnpicked(): Boolean =
        profileDataStore.activeProfileUnpicked.first().also { if (it) _activeProfileUnpicked.value = true }

    /**
     * True from the moment [profileId]'s data starts being deleted until a profile reusing its id is created or listed.
     * Writes pinned to a profile skip it, so they cannot recreate a deleted profile's files.
     */
    fun isProfileDeleted(profileId: Int): Boolean = factory.isProfileDeleted(profileId)

    /**
     * Returns once [activeProfileId] and [resolvedActiveProfileId] hold [id], so what the caller starts next does not
     * read the profile just left. The wait has a limit: the profile page must never hang on it. False when [id] is no
     * longer listed and nothing was switched.
     */
    suspend fun setActiveProfile(id: Int): Boolean = snapshotStorage.lifecycleMutex.withLock {
        val exists = profileDataStore.profilesList.first().any { it.id == id }
        if (exists) {
            _profileSelectionRevision.update { it + 1 }
            if (snapshotStorage.reopenListedProfile(id)) factory.markProfileCreated(id)
            // Picking the profile already active changes nothing that would load its preference again,
            // so turning the early search off here would leave it off until some setting is written.
            if (activeProfileId.value != id) com.nuvio.tv.core.stream.StreamPrefetchCache.updatePolicy(id, false)
            profileDataStore.setActiveProfile(id)
            withTimeoutOrNull(SWITCH_PUBLISH_WAIT_MS) {
                activeProfileId.first { it == id }
                resolvedActiveProfileId.first { it == id }
            }
            _activeProfileUnpicked.value = false
        }
        exists
    }

    /**
     * Brings up the profile page when the open profile is one of [lockedElsewhere], opened here without its PIN. With
     * [pick], only while no profile was picked since.
     */
    internal suspend fun askToPickAgain(lockedElsewhere: Set<Int>, pick: Long? = null) = snapshotStorage.lifecycleMutex.withLock {
        if (activeProfileId.value !in lockedElsewhere) return@withLock
        if (pick != null && _profileSelectionRevision.value != pick) return@withLock
        _activeProfileUnpicked.value = true
        // Only for a restart before the pick, and then the saved PIN state asks as well.
        runCatching { profileDataStore.markActiveProfileUnpicked() }
    }

    suspend fun setRememberLastProfileEnabled(enabled: Boolean) {
        profileDataStore.setRememberLastProfileEnabled(enabled)
    }

    suspend fun setConfirmExitEnabled(enabled: Boolean) {
        profileDataStore.setConfirmExitEnabled(enabled)
    }

    suspend fun setStartupSplashEnabled(enabled: Boolean) {
        profileDataStore.setStartupSplashEnabled(enabled)
    }

    /** With a [ratingLimit] the profile only comes into being once the limit is saved. Null when it was not made. */
    suspend fun createProfile(
        name: String,
        avatarColorHex: String,
        usesPrimaryAddons: Boolean = false,
        usesPrimaryPlugins: Boolean = false,
        avatarId: String? = null,
        ratingLimit: com.nuvio.tv.core.ratinglimit.RatingLimit? = null
    ): UserProfile? = snapshotStorage.lifecycleMutex.withLock {
        val current = profileDataStore.profilesList.first()
        if (current.size >= MAX_PROFILES) return@withLock null

        val usedIds = current.map { it.id }.toSet()
        val nextId = (2..MAX_PROFILES).firstOrNull { it !in usedIds } ?: return@withLock null

        val profile = UserProfile(
            id = nextId,
            name = name.trim().ifEmpty { context.getString(R.string.profile_default_name, nextId) },
            avatarColorHex = avatarColorHex,
            usesPrimaryAddons = usesPrimaryAddons,
            usesPrimaryPlugins = usesPrimaryPlugins,
            avatarId = avatarId
        )
        // Once creation starts changing stores, complete the metadata/file-owner commit.
        withContext(NonCancellable) {
            // A restored backup may have left a limit for a profile that is gone.
            forgetLimit(nextId)
            if (ratingLimit != null && !saveNewLimit(nextId, ratingLimit)) return@withContext null
            factory.markProfileCreated(nextId)
            try {
                profileDataStore.upsertProfile(profile)
            } catch (error: Throwable) {
                if (ratingLimit != null) forgetLimit(nextId)
                throw error
            }
            _localListChanges.update { it + 1 }
            snapshotStorage.activateProfile(nextId)
            profiles.first { entries -> entries.any { it.id == nextId } }
            profile
        }
    }

    private suspend fun forgetLimit(id: Int) = withContext(dispatcher) {
        runCatching { com.nuvio.tv.core.ratinglimit.ratingLimitGate(context).forgetProfile(id) }
    }

    private suspend fun saveNewLimit(id: Int, limit: com.nuvio.tv.core.ratinglimit.RatingLimit): Boolean = withContext(dispatcher) {
        runCatching { com.nuvio.tv.core.ratinglimit.ratingLimitGate(context).saveForNewProfile(id, limit) }
            .onFailure { android.util.Log.w("ProfileManager", "Rating limit of a new profile not saved", it) }
            .getOrDefault(false)
    }

    suspend fun deleteProfile(id: Int): Boolean = snapshotStorage.lifecycleMutex.withLock {
        if (id == 1) return@withLock false
        if (profileDataStore.profilesList.first().none { it.id == id }) return@withLock false
        // A cancelled waiter cannot enter. An admitted retirement must finish its metadata cleanup, off the caller's
        // thread: callers are screens, and the removal does blocking I/O.
        withContext(NonCancellable + dispatcher) {
            removeLocalProfileData(id)
            profileDataStore.deleteProfile(id)
            _localListChanges.update { it + 1 }
            profiles.first { entries -> entries.none { it.id == id } }
            true
        }
    }

    /**
     * Replaces the profile list with the account's list from the server. Profiles missing from it
     * were deleted on another device, so their local data goes too: profile ids are reused, and
     * the next profile created with the same id would otherwise inherit it.
     */
    suspend fun replaceAllProfiles(remoteProfiles: List<UserProfile>) {
        publishRemoteProfiles(remoteProfiles) {
            profileDataStore.replaceAllProfiles(remoteProfiles)
            true
        }
    }

    /**
     * Publishes a server profile list through [write], never inside a local create or delete. Every listed id takes
     * writes before the list is visible, since a listed profile can become active at once; profiles the list no
     * longer has lose their local data. Returns false when [write] declined.
     */
    suspend fun publishRemoteProfiles(remoteProfiles: List<UserProfile>, write: suspend () -> Boolean): Boolean =
        snapshotStorage.lifecycleMutex.withLock {
            withContext(NonCancellable + dispatcher) {
                val previousIds = profileDataStore.profilesList.first().map { it.id }.toSet()
                val remoteIds = remoteProfiles.map { it.id }.toSet()
                remoteIds.forEach { id ->
                    snapshotStorage.reopenListedProfile(id)
                    factory.markProfileCreated(id)
                }
                if (!write()) {
                    (remoteIds - previousIds).forEach { id -> removeLocalProfileData(id) }
                    return@withContext false
                }
                (previousIds - remoteIds).forEach { id -> removeLocalProfileData(id) }
                runCatching { com.nuvio.tv.core.ratinglimit.ratingLimitGate(context).forgetOthers(remoteIds) }
                true
            }
        }

    /** The rating limits [account]'s profiles had on this box before it was signed out. */
    fun putLimitsBack(account: String, profileIds: Set<Int>) {
        runCatching { com.nuvio.tv.core.ratinglimit.ratingLimitGate(context).putBack(account, profileIds) }
            .onFailure { android.util.Log.w("ProfileManager", "Rating limits not put back yet", it) }
    }

    private suspend fun removeLocalProfileData(id: Int) = withContext(dispatcher) {
        if (id == 1) return@withContext
        // Credential stores write synchronously (e.g. SharedPreferences.commit()).
        credentialStores.forEach { store -> store.removeProfile(id) }
        runCatching { com.nuvio.tv.core.ratinglimit.ratingLimitGate(context).forgetProfile(id) }
        runCatching { pinAskStore(context).forgetProfile(id) }
        runCatching { com.nuvio.tv.core.sync.ProfileSettingsSyncStateStore.forgetProfile(context, id) }
        runCatching { com.nuvio.tv.core.sync.AccountPendingChanges.forgetProfile(context, id) }
        snapshotStorage.clearProfile(id, retire = true)
        deleteProfileDataAsync(id)
    }

    suspend fun updateProfile(profile: UserProfile): Boolean = snapshotStorage.lifecycleMutex.withLock {
        if (profileDataStore.profilesList.first().none { it.id == profile.id }) return@withLock false
        profileDataStore.upsertProfile(profile)
        _localListChanges.update { it + 1 }
        true
    }

    /** Runs on [dispatcher], from [removeLocalProfileData]. */
    private suspend fun deleteProfileDataAsync(profileId: Int) {
        if (profileId == 1) return

        factory.clearProfile(profileId)
        com.nuvio.tv.ui.v2.profile.ProfilePosterWall.clear(context, profileId)
        val suffixWithExtension = "_p${profileId}.preferences_pb"
        val dataStoreDir = File(context.filesDir, "datastore")
        if (dataStoreDir.exists()) {
            dataStoreDir.listFiles()?.forEach { file ->
                // Shadow copies too: a store that fails to parse is restored from its .bak.
                if (file.name.endsWith(suffixWithExtension) || file.name.endsWith("$suffixWithExtension.bak") ||
                    file.name.endsWith("$suffixWithExtension.bak.part") ||
                    com.nuvio.tv.data.local.isTrackerHistoryFile(file.name, profileId)
                ) {
                    file.delete()
                }
            }
        }

        val pluginCodeDir = File(context.filesDir, "plugin_code_p${profileId}")
        if (pluginCodeDir.exists()) {
            pluginCodeDir.deleteRecursively()
        }

        // Continue Watching cache that Home shows before its pipeline has run. Profile ids are reused,
        // so every per-profile file goes, or a new profile with this id would start with them.
        val cwCacheFiles = listOf("inprogress", "nextup", "nonextup", "premieres").map { "${it}_$profileId.json" }
        File(context.filesDir, "cw_enrichment").listFiles()?.forEach { file ->
            if (file.name in cwCacheFiles) {
                file.delete()
            }
        }
    }
}
