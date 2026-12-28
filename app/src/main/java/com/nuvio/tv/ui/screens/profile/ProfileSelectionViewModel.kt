package com.nuvio.tv.ui.screens.profile

import com.nuvio.tv.core.logging.forLog
import com.nuvio.tv.core.util.StartupLatencyTrace

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.party.PartyAvatars
import com.nuvio.tv.core.profile.LocalProfileAvatars
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.ProfileServersCopier
import com.nuvio.tv.core.sync.ProfileSettingsSyncService
import com.nuvio.tv.core.sync.shouldCopyServers
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.core.sync.SetProfilePinResult
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.data.remote.supabase.AvatarCatalogItem
import com.nuvio.tv.data.remote.supabase.AvatarRepository
import com.nuvio.tv.data.remote.supabase.ProfileBackgroundCatalogItem
import com.nuvio.tv.data.remote.supabase.ProfileBackgroundRepository
import com.nuvio.tv.data.remote.supabase.SupabaseProfilePinVerifyResult
import com.nuvio.tv.data.repository.MemberAccessRepository
import com.nuvio.tv.domain.model.CosmeticEntitlement
import com.nuvio.tv.domain.model.UserProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

private const val ASKING_SHOWS_AFTER_MS = 400L

sealed interface CreateProfileResult {
    data class Created(
        val profile: UserProfile,
        val settingsCopyResult: Result<Unit>?
    ) : CreateProfileResult

    data object Failed : CreateProfileResult
}

@HiltViewModel
class ProfileSelectionViewModel @Inject constructor(
    private val profileManager: ProfileManager,
    private val profileSyncService: ProfileSyncService,
    private val profileSettingsSyncService: ProfileSettingsSyncService,
    private val profileServersCopier: ProfileServersCopier,
    private val avatarRepository: AvatarRepository,
    private val profileBackgroundRepository: ProfileBackgroundRepository,
    memberAccessRepository: MemberAccessRepository,
    private val profileLockStateDataStore: ProfileLockStateDataStore,
    private val localAvatars: LocalProfileAvatars,
    private val ratingLimits: com.nuvio.tv.core.ratinglimit.RatingLimitGate,
    private val pinAskStore: com.nuvio.tv.core.profile.PinAskStore,
    private val atmosphereDataStore: com.nuvio.tv.data.local.AtmosphereDataStore,
    private val profilePinMarks: com.nuvio.tv.core.profile.ProfilePinMarks,
    private val ownerPin: com.nuvio.tv.core.ratinglimit.SignOutPinGate
) : ViewModel() {
    val pinAsks: StateFlow<Map<Int, com.nuvio.tv.core.profile.PinAsk>> get() = pinAskStore.asks

    fun setPinAsk(profileId: Int, ask: com.nuvio.tv.core.profile.PinAsk) = pinAskStore.set(profileId, ask)

    fun forgetPinAsk(profileId: Int) = pinAskStore.forgetProfile(profileId)

    suspend fun atmosphereSettingsFor(profileIds: List<Int>): Map<Int, com.nuvio.tv.domain.model.AtmosphereSettings> =
        withContext(Dispatchers.IO) {
            profileIds.associateWith { id ->
                try {
                    atmosphereDataStore.settingsFor(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    com.nuvio.tv.domain.model.AtmosphereSettings(mode = com.nuvio.tv.domain.model.AtmosphereMode.OFF)
                }
            }
        }

    val activeProfileId: StateFlow<Int> = profileManager.activeProfileId

    val profileRatingLimits: StateFlow<Map<Int, com.nuvio.tv.core.ratinglimit.RatingLimit>> = ratingLimits.limits
        .also { viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { ratingLimits.limitFor(profileManager.activeProfileId.value) } }

    /** Which PIN deleting [profileId] asks for. Read here and now, so the answer never rests on what the page has loaded. */
    internal fun deletePin(profileId: Int, ownerId: Int?, onAnswer: (DeletePin) -> Unit) {
        viewModelScope.launch {
            val limited = readOrNull { withContext(Dispatchers.IO) { ratingLimits.limitFor(profileId) != null } }
            val pins = readOrNull { profileLockStateDataStore.pinEnabled.first() }
            onAnswer(
                deletePin(
                    limited = limited,
                    ownerHasPin = ownerId != null && limited != false && askedOwnerHasPin(ownerId),
                    ownPin = pins?.let { it[profileId] == true }
                )
            )
        }
    }

    /** Whether changing a rating limit needs the main profile's PIN. */
    fun ownerHasPin(ownerId: Int, onAnswer: (Boolean) -> Unit) {
        viewModelScope.launch { onAnswer(askedOwnerHasPin(ownerId)) }
    }

    /** A new profile has no limit, so while another profile has one it takes the main profile's PIN. */
    fun addingNeedsPin(ownerId: Int?, onAnswer: (Boolean) -> Unit) {
        if (askingToAdd?.isActive == true) return
        askingToAdd = viewModelScope.launch {
            onAnswer(ownerId != null && ownerPin.limitOnBox() && askedOwnerHasPin(ownerId))
        }
    }

    private var askingToAdd: kotlinx.coroutines.Job? = null

    private val _askingAccount = MutableStateFlow(false)

    /** The account takes a moment to say whether there is a PIN. */
    val askingAccount: StateFlow<Boolean> = _askingAccount.asStateFlow()

    private suspend fun askedOwnerHasPin(ownerId: Int): Boolean = coroutineScope {
        val sign = launch {
            delay(ASKING_SHOWS_AFTER_MS)
            _askingAccount.value = true
        }
        try {
            ownerPin.ownerHasPin(ownerId)
        } finally {
            sign.cancel()
            _askingAccount.value = false
        }
    }

    private suspend fun <T : Any> readOrNull(read: suspend () -> T): T? = try {
        read()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.e("ProfileSelectionVM", "Failed to read what deleting a profile asks for", error.forLog())
        null
    }

    fun setRatingLimit(profileId: Int, limit: com.nuvio.tv.core.ratinglimit.RatingLimit?) = ratingLimits.setLimit(profileId, limit)
    val profiles: StateFlow<List<UserProfile>> = combine(profileManager.profiles, localAvatars.avatars) { list, _ ->
        list.map(localAvatars::shown)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, profileManager.profiles.value.map(localAvatars::shown))

    /** Avatars from the built-in set chosen on this box, by profile id. */
    val localAvatarIds: StateFlow<Map<Int, String>> = localAvatars.avatars

    val canAddProfile: Boolean
        get() = profileManager.canCreateProfile

    private val _avatarCatalog = MutableStateFlow(localAvatars.catalog)
    val avatarCatalog: StateFlow<List<AvatarCatalogItem>> = _avatarCatalog.asStateFlow()

    val hasProfileAvatarAccess: StateFlow<Boolean> = memberAccessRepository.access
        .map { access -> access.entitlements.includes(CosmeticEntitlement.PROFILE_AVATARS) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val hasProfileBackgroundAccess: StateFlow<Boolean> = memberAccessRepository.access
        .map { access -> access.entitlements.includes(CosmeticEntitlement.PROFILE_BACKGROUNDS) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val profileBackgroundCatalog: StateFlow<List<ProfileBackgroundCatalogItem>> = combine(
        profileBackgroundRepository.catalog,
        hasProfileBackgroundAccess
    ) { catalog, hasAccess -> if (hasAccess) catalog else emptyList() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _isCreating = MutableStateFlow(false)
    val isCreating: StateFlow<Boolean> = _isCreating.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _isCopyingSettings = MutableStateFlow(false)
    val isCopyingSettings: StateFlow<Boolean> = _isCopyingSettings.asStateFlow()

    val profilePinEnabled: StateFlow<Map<Int, Boolean>> = profileLockStateDataStore.pinEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val _isPinOperationInProgress = MutableStateFlow(false)
    val isPinOperationInProgress: StateFlow<Boolean> = _isPinOperationInProgress.asStateFlow()

    // Declared before init: the theme collector below can emit synchronously on
    // Main.immediate when the theme stores are already cached.
    private val _profileThemes = MutableStateFlow<Map<Int, com.nuvio.tv.domain.model.AppTheme>>(emptyMap())
    val profileThemes: StateFlow<Map<Int, com.nuvio.tv.domain.model.AppTheme>> = _profileThemes.asStateFlow()

    init {
        refreshProfilePinStates()
        viewModelScope.launch {
            hasProfileAvatarAccess.collectLatest { hasAccess ->
                loadAvatarCatalog(hasAccess)
            }
        }
        viewModelScope.launch {
            hasProfileBackgroundAccess.collectLatest { hasAccess ->
                if (hasAccess) {
                    profileBackgroundRepository.ensureLoaded()
                } else {
                    profileBackgroundRepository.invalidateCache()
                }
            }
        }
    }

    fun loadAvatarCatalog() {
        viewModelScope.launch {
            loadAvatarCatalog(hasProfileAvatarAccess.value)
        }
    }

    private suspend fun loadAvatarCatalog(hasMemberAccess: Boolean) {
        try {
            _avatarCatalog.value = avatarRepository.getAvatarCatalog(hasMemberAccess) + localAvatars.catalog
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e("ProfileSelectionVM", "Failed to load avatar catalog", error.forLog())
        }
    }

    fun getAvatarImageUrl(avatarId: String?): String? {
        if (avatarId == null) return null
        if (LocalProfileAvatars.isLocal(avatarId)) return PartyAvatars.imageUri(avatarId)
        return avatarRepository.getAvatarImageUrl(avatarId, _avatarCatalog.value)
    }

    fun loadProfileBackground(id: String) {
        if (hasProfileBackgroundAccess.value) profileBackgroundRepository.loadSelectedAndPreload(id)
    }

    fun preloadProfileBackgrounds() {
        if (hasProfileBackgroundAccess.value) profileBackgroundRepository.preloadImages()
    }

    var isSelectingProfile = false
        private set

    fun selectProfile(id: Int, onComplete: (Int) -> Unit, onFailure: () -> Unit = {}) {
        if (isSelectingProfile) return
        StartupLatencyTrace.begin("profile_tap")
        isSelectingProfile = true
        viewModelScope.launch {
            try {
                if (!profileManager.setActiveProfile(id)) {
                    onFailure()
                    return@launch
                }
                StartupLatencyTrace.mark("profile_active_set")
                onComplete(id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("ProfileSelectionVM", "Failed to select profile", error.forLog())
                onFailure()
            } finally {
                isSelectingProfile = false
            }
        }
    }


    fun createProfile(
        name: String,
        avatarColorHex: String,
        avatarId: String? = null,
        copyFromProfileId: Int? = null,
        copyProviderCredentials: Boolean = false,
        copyServerSignIns: Boolean = false,
        ratingLimit: com.nuvio.tv.core.ratinglimit.RatingLimit? = null,
        onComplete: (CreateProfileResult) -> Unit = {}
    ) {
        if (_isCreating.value) return
        viewModelScope.launch {
            _isCreating.value = true
            val result = try {
                val local = avatarId?.takeIf(LocalProfileAvatars::isLocal)
                val profile = profileManager.createProfile(
                    name = name,
                    avatarColorHex = avatarColorHex,
                    avatarId = if (local != null) null else avatarId,
                    ratingLimit = ratingLimit
                )
                if (profile != null) {
                    // The profile is there from here on, so nothing below may answer that it could not be made.
                    val copyResult = try {
                        localAvatars.set(profile.id, local)
                        profileSyncService.pushToRemote()
                        copyFromProfileId?.let { sourceProfileId ->
                            copySetup(sourceProfileId, profile.id, copyProviderCredentials, copyServerSignIns)
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.e("ProfileSelectionVM", "Failed to finish the new profile", error.forLog())
                        copyFromProfileId?.let { Result.failure<Unit>(error) }
                    }
                    refreshProfilePinStates()
                    CreateProfileResult.Created(profile, copyResult)
                } else {
                    CreateProfileResult.Failed
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("ProfileSelectionVM", "Failed to create profile", error.forLog())
                CreateProfileResult.Failed
            } finally {
                _isCreating.value = false
            }
            onComplete(result)
        }
    }

    private suspend fun copySetup(
        sourceProfileId: Int,
        targetProfileId: Int,
        copyProviderCredentials: Boolean,
        copyServerSignIns: Boolean
    ): Result<Unit> {
        val settings = profileSettingsSyncService.copyProfileSetup(
            sourceProfileId = sourceProfileId,
            targetProfileId = targetProfileId,
            copyProviderCredentials = copyProviderCredentials
        )
        val limited = withContext(Dispatchers.IO) {
            ratingLimits.limitFor(targetProfileId) != null
        }
        if (settings.isFailure || !shouldCopyServers(copyProviderCredentials, limited)) return settings
        return profileServersCopier.copy(sourceProfileId, targetProfileId, withSignIns = copyServerSignIns)
    }

    fun copyProfileSettings(
        sourceProfileId: Int,
        targetProfileId: Int,
        copyProviderCredentials: Boolean,
        copyServerSignIns: Boolean = false,
        onComplete: (Result<Unit>) -> Unit
    ) {
        if (_isCopyingSettings.value) return
        viewModelScope.launch {
            _isCopyingSettings.value = true
            val result = try {
                copySetup(sourceProfileId, targetProfileId, copyProviderCredentials, copyServerSignIns)
            } finally {
                _isCopyingSettings.value = false
            }
            onComplete(result)
        }
    }

    fun updateProfile(profile: UserProfile) {
        if (_isSaving.value) return
        viewModelScope.launch {
            _isSaving.value = true
            val stored = profileManager.profiles.value.firstOrNull { it.id == profile.id }
            val local = profile.avatarId?.takeIf(LocalProfileAvatars::isLocal)
            val hadLocal = localAvatars.get(profile.id) != null
            val saved = when {
                local != null -> profile.copy(avatarId = stored?.avatarId, avatarUrl = stored?.avatarUrl)
                hadLocal && profile.avatarId == null && profile.avatarUrl == null ->
                    profile.copy(avatarId = stored?.avatarId, avatarUrl = stored?.avatarUrl)
                LocalProfileAvatars.isLocalImage(profile.avatarUrl) -> profile.copy(avatarUrl = stored?.avatarUrl)
                else -> profile
            }
            localAvatars.set(profile.id, local)
            profileManager.updateProfile(saved)
            profileSyncService.pushToRemote()
            refreshProfilePinStates()
            _isSaving.value = false
        }
    }

    fun deleteProfile(id: Int) {
        viewModelScope.launch {
            // Not cancellable as a whole: Back mid-delete cancels this scope, and a delete that stops after
            // its local half leaves the profile on the server, so the next pull lists it again, empty.
            withContext(NonCancellable) {
                profileManager.deleteProfile(id)
                profileSyncService.deleteProfileData(id)
                profileSyncService.pushToRemote()
            }
            refreshProfilePinStates()
        }
    }

    fun refreshProfilePinStates() {
        viewModelScope.launch {
            var attempt = 0
            while (attempt < 4) {
                if (profilePinMarks.refresh()) return@launch
                Log.w("ProfileSelectionVM", "Profile PIN states not refreshed (attempt=$attempt)")
                attempt++
                delay(2000L * attempt)
            }
        }
    }

    fun isProfilePinEnabled(profileId: Int): Boolean {
        return profilePinEnabled.value[profileId] == true
    }

    fun setProfilePin(
        profileId: Int,
        pin: String,
        currentPin: String? = null,
        onComplete: (SetProfilePinResult) -> Unit
    ) {
        if (_isPinOperationInProgress.value) return
        viewModelScope.launch {
            _isPinOperationInProgress.value = true
            val result = profilePinMarks.changing {
                profileSyncService.setProfilePin(profileId, pin, currentPin).also {
                    // Server reporting CurrentPinRequired means a PIN exists remotely —
                    // reconcile local cache so we never forget it again.
                    if (it is SetProfilePinResult.Success || it is SetProfilePinResult.CurrentPinRequired) {
                        profileLockStateDataStore.setPinEnabled(profileId, true)
                    }
                }
            }
            _isPinOperationInProgress.value = false
            onComplete(result)
        }
    }

    fun clearProfilePin(profileId: Int, currentPin: String? = null, onComplete: (Boolean) -> Unit) {
        if (_isPinOperationInProgress.value) return
        viewModelScope.launch {
            _isPinOperationInProgress.value = true
            val success = profilePinMarks.changing {
                profileSyncService.clearProfilePin(profileId, currentPin).isSuccess.also {
                    if (it) profileLockStateDataStore.setPinEnabled(profileId, false)
                }
            }
            _isPinOperationInProgress.value = false
            onComplete(success)
        }
    }

    fun verifyProfilePin(profileId: Int, pin: String, onComplete: (Result<SupabaseProfilePinVerifyResult>) -> Unit) {
        if (_isPinOperationInProgress.value) return
        viewModelScope.launch {
            _isPinOperationInProgress.value = true
            val result = profileSyncService.verifyProfilePin(profileId, pin)
            _isPinOperationInProgress.value = false
            onComplete(result)
        }
    }
}
