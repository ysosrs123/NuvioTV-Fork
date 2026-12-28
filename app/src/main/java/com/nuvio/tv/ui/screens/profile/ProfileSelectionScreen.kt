package com.nuvio.tv.ui.screens.profile

import androidx.compose.ui.draw.drawWithContent
import com.nuvio.tv.ui.light.paintedFill
import com.nuvio.tv.ui.light.movingWidth
import com.nuvio.tv.ui.light.movingHeight
import com.nuvio.tv.ui.light.PaintedText
import com.nuvio.tv.core.profile.LocalProfileAvatars
import com.nuvio.tv.core.atmosphere.AtmosphereClock
import com.nuvio.tv.core.atmosphere.motion.AtmosMotions
import com.nuvio.tv.domain.model.AtmosphereTheme
import com.nuvio.tv.ui.v2.atmosphere.AvatarDecorations
import com.nuvio.tv.ui.v2.components.ArcOwnButton
import com.nuvio.tv.ui.v2.components.arcDrawsControl
import com.nuvio.tv.ui.v2.components.v2GlassSource
import com.nuvio.tv.ui.util.towardEnd
import com.nuvio.tv.ui.util.isRtlLayout
import androidx.tv.material3.MaterialTheme
import com.nuvio.tv.ui.theme.NuvioPrimitives
import com.nuvio.tv.ui.util.contentTextDirection

import com.nuvio.tv.ui.theme.NuvioMotion

import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.smallText
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.nuvioGlass
import com.nuvio.tv.ui.v2.components.GlassRole
import com.nuvio.tv.ui.v2.profile.V2ProfileLanding

import android.graphics.Rect
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import com.nuvio.tv.ui.v2.appearance.PureBlackLook
import com.nuvio.tv.ui.v2.appearance.pureBlackPill
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.arcInset
import com.nuvio.tv.ui.v2.components.arcControlSurface
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.arcPageColor
import com.nuvio.tv.ui.v2.components.arcSurface
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.tv.material3.Text
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.core.sync.ProfileServersCopyException
import com.nuvio.tv.core.sync.SetProfilePinResult
import com.nuvio.tv.data.remote.supabase.AvatarCatalogItem
import com.nuvio.tv.data.remote.supabase.ProfileBackgroundCatalogItem
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.ui.components.AvatarPickerGrid
import com.nuvio.tv.ui.components.CustomProfileBackgroundImage
import com.nuvio.tv.ui.components.MemberBrandWordmark
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.PanelActionRow
import com.nuvio.tv.ui.components.ProfileBackgroundImage
import com.nuvio.tv.ui.components.ProfileBackgroundPicker
import com.nuvio.tv.ui.components.ProfileAvatarCircle
import com.nuvio.tv.ui.components.ProfileEditorTab
import com.nuvio.tv.ui.components.ProfileEditorTabs
import com.nuvio.tv.ui.components.ScrollingRatingLimitPicker
import com.nuvio.tv.ui.membership.Membership
import com.nuvio.tv.ui.util.rememberLongPressKeyTracker
import com.nuvio.tv.domain.model.ProfileBackgroundSelection
import com.nuvio.tv.domain.model.resolveProfileBackgroundSelection
import kotlinx.coroutines.delay

private object ProfileSelectionSpacing {
    val ScreenPaddingHorizontal = NuvioTheme.spacing.huge
    val ScreenPaddingVertical = NuvioTheme.spacing.xxxl
    val LogoHeight = 44.dp
    val LogoToHeading = 28.dp
    val HeadingToSubheading = NuvioTheme.spacing.md
    val GridItemGap = 28.dp
    val CompactGridItemGap = NuvioTheme.spacing.md
    val CardWidth = 152.dp
    val CompactCardWidth = 128.dp
    val CardPaddingHorizontal = 10.dp
    val CardPaddingVertical = NuvioTheme.spacing.sm
    val AvatarContainer = 126.dp
    val CompactAvatarContainer = 104.dp
    val CompactAvatarSize = 82.dp
    val CompactFocusedAvatarSize = 88.dp
    val CompactOuterAvatarSize = 98.dp
    val CompactFocusedOuterAvatarSize = 104.dp
    val AvatarToName = NuvioTheme.spacing.md
    val CompactAvatarToName = 10.dp
    val NameToMeta = NuvioTheme.spacing.sm
    val MetaSlotHeight = NuvioTheme.spacing.lg
    val EditorPanelMaxWidth = 980.dp
    val EditorPanelGap = 28.dp
    val EditorPreviewWidth = 280.dp
    val EditorPreviewAvatarSize = 112.dp
    val EditorFieldRadius = 14.dp
    val EditorPreviewTopOffset = 28.dp
    val EditorDividerHeight = 320.dp
    val EditorLowScreen = 600.dp
    val EditorDividerSpacing = 18.dp
    val PinKickerToHeading = 14.dp
    val PinHeadingToBoxes = 42.dp
    val PinBoxesToSupport = 26.dp
    val PinBoxSize = 118.dp
    val PinBoxGap = 14.dp
    val PinSupportMaxWidth = 720.dp
}

private sealed interface ProfileBackgroundArtwork {
    data class Catalog(val background: ProfileBackgroundCatalogItem) : ProfileBackgroundArtwork
    data class Custom(val url: String) : ProfileBackgroundArtwork
}

private val ProfileCardFocusEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private const val ProfilePinLength = 4

enum class ProfileSelectionMode {
    Selection,
    Management
}

/** Accounts brought into a profile with a rating limit need the main profile's PIN, as adding them there does. */
internal fun copyNeedsPin(
    withAccounts: Boolean,
    targetLimit: com.nuvio.tv.core.ratinglimit.RatingLimit?,
    ownerHasPin: Boolean?
): Boolean = withAccounts && targetLimit != null && ownerHasPin != false

internal enum class DeletePin { NONE, OWN, MAIN }

/**
 * A profile's rating limit goes when it is deleted, so that takes the main profile's PIN, like changing the limit.
 * That PIN is then enough, also for a profile with one of its own. Null is not known, which asks.
 */
internal fun deletePin(limited: Boolean?, ownerHasPin: Boolean?, ownPin: Boolean?): DeletePin = when {
    limited != false && ownerHasPin != false -> DeletePin.MAIN
    ownPin != false -> DeletePin.OWN
    else -> DeletePin.NONE
}

internal sealed interface ProfilePinOverlayState {
    val profile: UserProfile

    data class Unlock(override val profile: UserProfile) : ProfilePinOverlayState
    data class Set(
        override val profile: UserProfile,
        val currentPin: String? = null,
        val support: String? = null
    ) : ProfilePinOverlayState
    data class VerifyCurrentForChange(override val profile: UserProfile) : ProfilePinOverlayState
    data class VerifyCurrentForRemove(override val profile: UserProfile, val warning: String? = null) : ProfilePinOverlayState
    data class VerifyCurrentForDelete(override val profile: UserProfile) : ProfilePinOverlayState
    data class Ask(override val profile: UserProfile, val heading: String, val support: String) : ProfilePinOverlayState
}

private enum class ProfilePinEntryStage {
    Create,
    Confirm
}

private data class KeyboardVisibilityState(
    val isVisible: Boolean,
    val bottomPx: Int
)

@Composable
fun ProfileSelectionScreen(
    onProfileSelected: (Int) -> Unit,
    screenMode: ProfileSelectionMode = ProfileSelectionMode.Selection,
    onBackPress: (() -> Unit)? = null,
    onProfileFocusSettled: (Int?) -> Unit = {},
    viewModel: ProfileSelectionViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    var v2Management by remember { mutableStateOf(false) }
    val profiles by viewModel.profiles.collectAsState()
    val localAvatarIds by viewModel.localAvatarIds.collectAsState()
    val activeProfileId by viewModel.activeProfileId.collectAsState()
    val avatarCatalog by viewModel.avatarCatalog.collectAsState()
    val profileBackgroundCatalog by viewModel.profileBackgroundCatalog.collectAsState()
    val hasProfileBackgroundAccess by viewModel.hasProfileBackgroundAccess.collectAsState()
    val isCreating by viewModel.isCreating.collectAsState()
    val isSaving by viewModel.isSaving.collectAsState()
    val askingAccount by viewModel.askingAccount.collectAsState()
    val isCopyingSettings by viewModel.isCopyingSettings.collectAsState()
    val profilePinEnabled by viewModel.profilePinEnabled.collectAsState()
    val isPinOperationInProgress by viewModel.isPinOperationInProgress.collectAsState()
    val avatarImageUrlsById = remember(avatarCatalog, profiles) {
        buildMap {
            avatarCatalog.forEach { avatar -> put(avatar.id, avatar.imageUrl) }
            profiles.mapNotNull(UserProfile::avatarId).forEach { avatarId ->
                viewModel.getAvatarImageUrl(avatarId)?.let { imageUrl -> putIfAbsent(avatarId, imageUrl) }
            }
        }
    }
    val profileBackgroundsById = remember(profileBackgroundCatalog) {
        profileBackgroundCatalog.associateBy { it.id }
    }
    val memberAccess = Membership.access
    var focusedAvatarColor by remember { mutableStateOf(NuvioPrimitives.blue500) }
    var focusedProfileId by remember { mutableStateOf<Int?>(null) }
    var showCreateProfile by remember { mutableStateOf(false) }
    val createOverlayVisibility = remember { MutableTransitionState(false) }
    createOverlayVisibility.targetState = showCreateProfile
    var longPressedProfile by remember { mutableStateOf<UserProfile?>(null) }
    var suppressOptionsDialogFirstKeyUp by remember { mutableStateOf(true) }
    var profileToDelete by remember { mutableStateOf<UserProfile?>(null) }
    var profileToEdit by remember { mutableStateOf<UserProfile?>(null) }
    val ratingLimits by viewModel.profileRatingLimits.collectAsState()
    var pendingRatingLimit by remember { mutableStateOf<Triple<UserProfile, UserProfile, com.nuvio.tv.core.ratinglimit.RatingLimit?>?>(null) }
    var pendingAddProfile by remember { mutableStateOf(false) }
    var createDraft by remember { mutableStateOf(CreateProfileDraft()) }
    var pendingCreate by remember { mutableStateOf<NewProfile?>(null) }
    var pendingDelete by remember { mutableStateOf<UserProfile?>(null) }
    var pendingCopy by remember { mutableStateOf<(() -> Unit)?>(null) }
    val pinAsks by viewModel.pinAsks.collectAsState()
    var pendingPinAsk by remember { mutableStateOf(false) }
    var pinAskFor by remember { mutableStateOf<UserProfile?>(null) }
    var settingsCopyTarget by remember { mutableStateOf<UserProfile?>(null) }
    var settingsCopyError by remember { mutableStateOf<String?>(null) }
    var pinOverlayState by remember { mutableStateOf<ProfilePinOverlayState?>(null) }
    var pinOverlayError by remember { mutableStateOf<String?>(null) }
    var profileActionMessage by remember { mutableStateOf<String?>(null) }
    val onProfileFocusedChange = remember {
        { profile: UserProfile? ->
            focusedProfileId = profile?.id
            focusedAvatarColor = profile?.avatarColorHex?.let(::parseProfileColor) ?: Color(0xFF555555)
        }
    }
    val focusedProfile = profiles.firstOrNull { it.id == focusedProfileId }
    LaunchedEffect(focusedProfileId) {
        delay(PROFILE_FOCUS_SETTLE_MS)
        onProfileFocusSettled(focusedProfileId)
    }
    val isManagementMode = screenMode == ProfileSelectionMode.Management || v2Management
    val screenTitle = if (isManagementMode) {
        stringResource(R.string.profile_manage_title)
    } else {
        stringResource(R.string.profile_selection_title)
    }
    val screenSubtitle = if (isManagementMode) {
        stringResource(R.string.profile_manage_subtitle)
    } else {
        stringResource(R.string.profile_selection_subtitle)
    }
    val screenHint = if (isManagementMode) {
        stringResource(R.string.profile_manage_hint)
    } else {
        stringResource(R.string.profile_selection_hint)
    }

    if (onBackPress != null) {
        BackHandler(onBack = onBackPress)
    }
    BackHandler(enabled = v2Management) { v2Management = false }

    LaunchedEffect(profiles, activeProfileId) {
        val targetProfile = profiles.firstOrNull { it.id == focusedProfileId }
            ?: profiles.firstOrNull { it.id == activeProfileId }
            ?: profiles.firstOrNull()
        targetProfile?.let { profile ->
            focusedProfileId = profile.id
            focusedAvatarColor = parseProfileColor(profile.avatarColorHex)
        }
    }

    LaunchedEffect(profileToEdit, hasProfileBackgroundAccess) {
        if (profileToEdit != null && hasProfileBackgroundAccess) {
            viewModel.preloadProfileBackgrounds()
        }
    }

    fun askForNewLimit(owner: UserProfile, new: NewProfile) {
        pinOverlayState = ProfilePinOverlayState.Ask(
            profile = owner,
            heading = context.getString(R.string.rating_limit_change_heading, owner.name),
            support = context.getString(R.string.rating_limit_change_support, new.name, new.ratingLimit?.label.orEmpty())
        )
    }

    fun create(new: NewProfile) = viewModel.createProfile(
        name = new.name,
        avatarColorHex = new.colorHex,
        avatarId = new.avatarId,
        copyFromProfileId = new.copyFromProfileId,
        copyProviderCredentials = new.copyProviderCredentials,
        copyServerSignIns = new.copyServerSignIns,
        ratingLimit = new.ratingLimit
    ) { result ->
        if (pendingCreate != null) {
            pendingCreate = null
            pinOverlayState = null
            pinOverlayError = null
        }
        when (result) {
            is CreateProfileResult.Created -> {
                showCreateProfile = false
                val sourceName = profiles.firstOrNull { it.id == new.copyFromProfileId }?.name
                if (result.settingsCopyResult?.isFailure == true) {
                    profileActionMessage = context.getString(
                        if (result.settingsCopyResult.exceptionOrNull() is ProfileServersCopyException) {
                            R.string.profile_copy_servers_error
                        } else {
                            R.string.profile_copy_settings_created_error
                        }
                    )
                } else if (new.ratingLimit != null) {
                    profileActionMessage = listOfNotNull(
                        createDraft.pinSetFor?.let { context.getString(R.string.profile_pin_saved_for_profile, it) },
                        context.getString(R.string.rating_limit_saved, result.profile.name, new.ratingLimit.label)
                    ).joinToString("\n")
                } else if (result.settingsCopyResult != null && sourceName != null) {
                    profileActionMessage = context.getString(R.string.profile_copy_settings_created_success, sourceName)
                }
            }
            CreateProfileResult.Failed -> {
                showCreateProfile = true
                profileActionMessage = context.getString(R.string.profile_create_error)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val overlayProfileColor = pinOverlayState?.profile?.avatarColorHex?.let(::parseProfileColor)
        // The full-screen backdrop follows the focus once it rests, so moving across several profiles costs one change.
        var backdropProfileId by remember { mutableStateOf<Int?>(null) }
        LaunchedEffect(focusedProfileId) {
            if (backdropProfileId != null) delay(PICKER_BACKDROP_SETTLE_MS)
            backdropProfileId = focusedProfileId
        }
        val backdropProfile = profiles.firstOrNull { it.id == backdropProfileId }
        val backdropColor = backdropProfile?.avatarColorHex?.let(::parseProfileColor) ?: focusedAvatarColor
        val backgroundProfile = pinOverlayState?.profile ?: backdropProfile
        val backgroundSelection = resolveProfileBackgroundSelection(
            profile = backgroundProfile,
            entitlements = memberAccess.entitlements
        )
        LaunchedEffect(backgroundSelection) {
            val selectedId = (backgroundSelection as? ProfileBackgroundSelection.Catalog)?.id
            if (selectedId != null) viewModel.loadProfileBackground(selectedId)
        }
        val profileBackground = when (backgroundSelection) {
            is ProfileBackgroundSelection.Catalog -> profileBackgroundsById[backgroundSelection.id]
                ?.takeIf { it.imageFile != null }
                ?.let {
                ProfileBackgroundArtwork.Catalog(it)
            }
            is ProfileBackgroundSelection.Custom -> ProfileBackgroundArtwork.Custom(backgroundSelection.url)
            null -> null
        }
        val pickerRowScrolling = remember { mutableStateOf(false) }
        val pickerEffectsOn = LocalV2Appearance.current != null &&
            com.nuvio.tv.ui.v2.profile.pickerAtmosphere()?.moving == true
        val pickerHatThemes = if (LocalV2Appearance.current != null && AtmosMotions.decorationsReady()) {
            val ids = profiles.map { it.id }
            produceState(emptyMap<Int, AtmosphereTheme>(), ids) {
                value = AvatarDecorations.hatThemes(viewModel.atmosphereSettingsFor(ids), AtmosphereClock.now())
            }.value
        } else emptyMap()
        ProfileSelectionBackground(
            focusedAvatarColor = overlayProfileColor ?: backdropColor,
            profileBackground = profileBackground,
            posterProfileId = backgroundProfile?.id,
            posterSnapshotVersion = profiles.hashCode(),
            warmProfileIds = remember(profiles) { profiles.map { it.id } },
            atmosphereStopped = {
                pinOverlayState != null || pinAskFor != null || showCreateProfile || profileToEdit != null ||
                    longPressedProfile != null || profileToDelete != null || settingsCopyTarget != null
            },
            rowScrolling = { pickerRowScrolling.value }
        )

        val mainContentInteractive = !showCreateProfile && profileToEdit == null && longPressedProfile == null &&
            profileToDelete == null && settingsCopyTarget == null
        val slideRtl = isRtlLayout()
        // The editor's panel is glass in some looks, so the page's own words and faces go while it is open.
        val pageShown = animateFloatAsState(
            targetValue = if (showCreateProfile || profileToEdit != null) 0f else 1f,
            animationSpec = tween(if (showCreateProfile || profileToEdit != null) 150 else 200),
            label = "profilePageShown"
        )
        AnimatedContent(
            targetState = pinOverlayState,
            transitionSpec = {
                val entering = fadeIn(tween(240)) + slideInHorizontally(
                    animationSpec = tween(320, easing = ProfileCardFocusEasing),
                    initialOffsetX = { fullWidth ->
                        (if (targetState == null) -fullWidth / 10 else fullWidth / 12).towardEnd(slideRtl)
                    }
                )
                val exiting = fadeOut(tween(NuvioMotion.tokens.durations.fast)) + slideOutHorizontally(
                    animationSpec = tween(240),
                    targetOffsetX = { fullWidth ->
                        (if (targetState == null) fullWidth / 12 else -fullWidth / 12).towardEnd(slideRtl)
                    }
                )
                entering togetherWith exiting
            },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = pageShown.value }
                .focusGroup()
                .focusProperties {
                    onEnter = { if (!mainContentInteractive) cancelFocusChange() }
                },
            label = "profilePinTransition"
        ) { activePinOverlay ->
            if (activePinOverlay == null) {
                ProfileSelectionMainContent(
                    screenTitle = screenTitle,
                    screenSubtitle = screenSubtitle,
                    screenHint = screenHint,
                    isManagementMode = isManagementMode,
                    enabled = !createOverlayVisibility.currentState &&
                        !createOverlayVisibility.targetState && profileToEdit == null,
                    profiles = profiles,
                    activeProfileId = activeProfileId,
                    initialFocusId = focusedProfileId ?: activeProfileId,
                    canAddProfile = viewModel.canAddProfile,
                    profilePinEnabled = profilePinEnabled,
                    avatarImageUrlsById = avatarImageUrlsById,
                    onProfileFocused = onProfileFocusedChange,
                    onProfileSelected = { profile ->
                        if (isManagementMode) {
                            suppressOptionsDialogFirstKeyUp = false
                            longPressedProfile = profile
                        } else {
                            if ((pinAsks[profile.id] ?: com.nuvio.tv.core.profile.PinAsk.EVERY_TIME).toOpen(profilePinEnabled[profile.id] == true)) {
                                pinOverlayError = null
                                pinOverlayState = ProfilePinOverlayState.Unlock(profile)
                            } else {
                                viewModel.selectProfile(profile.id, onComplete = onProfileSelected,
                                                onFailure = { profileActionMessage = context.getString(R.string.account_error_generic_retry) })
                            }
                        }
                    },
                    onProfileLongPress = { profile ->
                        suppressOptionsDialogFirstKeyUp = true
                        longPressedProfile = profile
                    },
                    onAddProfileClick = {
                        val owner = profiles.firstOrNull { it.isPrimary }
                        viewModel.addingNeedsPin(owner?.id) { needsPin ->
                            if (owner != null && needsPin) {
                                pendingAddProfile = true
                                pinOverlayError = null
                                pinOverlayState = ProfilePinOverlayState.Ask(
                                    profile = owner,
                                    heading = context.getString(R.string.rating_limit_add_heading, owner.name),
                                    support = context.getString(R.string.rating_limit_add_support)
                                )
                            } else {
                                createDraft = CreateProfileDraft()
                                showCreateProfile = true
                            }
                        }
                    },
                    onManage = {
                        if (screenMode == ProfileSelectionMode.Management) onBackPress?.invoke()
                        else v2Management = !v2Management
                    },
                    interactive = mainContentInteractive,
                    rowScrolling = pickerRowScrolling.takeIf { pickerEffectsOn },
                    hatThemes = pickerHatThemes
                )
            } else {
                ProfilePinOverlay(
                    state = activePinOverlay,
                    isWorking = isPinOperationInProgress || isCreating,
                    workingText = if (isCreating) stringResource(R.string.profile_creating) else null,
                    errorMessage = pinOverlayError,
                    onClearError = { pinOverlayError = null },
                    onDismiss = dismiss@{
                        if (isCreating) return@dismiss
                        pinOverlayState = null
                        pinOverlayError = null
                        if (pendingCreate != null) showCreateProfile = true
                        pendingCreate = null
                        pendingRatingLimit?.let { profileToEdit = it.first }
                        pendingRatingLimit = null
                        pendingAddProfile = false
                        pendingDelete = null
                        pendingCopy = null
                        pendingPinAsk = false
                    },
                    onSubmit = { pin ->
                        when (activePinOverlay) {
                            is ProfilePinOverlayState.Ask -> {
                                viewModel.verifyProfilePin(activePinOverlay.profile.id, pin) { result ->
                                    result.onSuccess { verify ->
                                        val pending = pendingRatingLimit
                                        val new = pendingCreate
                                        if (verify.unlocked && new != null) {
                                            pinOverlayError = null
                                            createDraft.pinGiven = true
                                            create(new)
                                        } else if (verify.unlocked && pendingPinAsk) {
                                            pinOverlayError = null
                                            pinOverlayState = null
                                            pendingPinAsk = false
                                            pinAskFor = activePinOverlay.profile
                                        } else if (verify.unlocked && pendingCopy != null) {
                                            pinOverlayError = null
                                            pinOverlayState = null
                                            pendingCopy?.invoke()
                                            pendingCopy = null
                                        } else if (verify.unlocked && pendingDelete != null) {
                                            pinOverlayError = null
                                            pinOverlayState = null
                                            profileToDelete = pendingDelete
                                            pendingDelete = null
                                        } else if (verify.unlocked && pendingAddProfile) {
                                            pinOverlayError = null
                                            pinOverlayState = null
                                            pendingAddProfile = false
                                            createDraft = CreateProfileDraft(pinGiven = true)
                                            showCreateProfile = true
                                        } else if (verify.unlocked && pending != null) {
                                            pinOverlayError = null
                                            pinOverlayState = null
                                            pendingRatingLimit = null
                                            viewModel.setRatingLimit(pending.first.id, pending.third)
                                            viewModel.updateProfile(pending.second)
                                            profileActionMessage = context.getString(
                                                R.string.rating_limit_saved,
                                                pending.first.name,
                                                pending.third?.label ?: context.getString(R.string.rating_limit_none)
                                            )
                                        } else {
                                            pinOverlayError = if (verify.retryAfterSeconds > 0) {
                                                context.getString(R.string.profile_pin_locked, verify.retryAfterSeconds)
                                            } else {
                                                context.getString(R.string.profile_pin_incorrect)
                                            }
                                        }
                                    }.onFailure {
                                        pinOverlayError = context.getString(R.string.profile_pin_verify_error)
                                    }
                                }
                            }

                            is ProfilePinOverlayState.Set -> {
                                viewModel.setProfilePin(
                                    activePinOverlay.profile.id,
                                    pin,
                                    activePinOverlay.currentPin
                                ) { result ->
                                    when (result) {
                                        is SetProfilePinResult.Success -> {
                                            if (activePinOverlay.currentPin == null) viewModel.forgetPinAsk(activePinOverlay.profile.id)
                                            val new = pendingCreate
                                            pinOverlayError = null
                                            if (new != null) {
                                                createDraft.pinGiven = true
                                                createDraft.pinSetFor = activePinOverlay.profile.name
                                                create(new)
                                            } else {
                                                pinOverlayState = null
                                                profileActionMessage = context.getString(R.string.profile_pin_saved_for_profile, activePinOverlay.profile.name)
                                            }
                                        }
                                        is SetProfilePinResult.CurrentPinRequired -> {
                                            val new = pendingCreate
                                            if (new != null) {
                                                pinOverlayError = null
                                                askForNewLimit(activePinOverlay.profile, new)
                                            } else {
                                                pinOverlayState = ProfilePinOverlayState.VerifyCurrentForChange(
                                                    activePinOverlay.profile
                                                )
                                                pinOverlayError = context.getString(R.string.profile_pin_current_required)
                                            }
                                        }
                                        is SetProfilePinResult.Failure -> {
                                            pinOverlayError = context.getString(R.string.profile_pin_save_error)
                                        }
                                    }
                                }
                            }

                            is ProfilePinOverlayState.Unlock -> {
                                viewModel.verifyProfilePin(activePinOverlay.profile.id, pin) { result ->
                                    result.onSuccess { verify ->
                                        if (verify.unlocked) {
                                            pinOverlayError = null
                                            pinOverlayState = null
                                            viewModel.selectProfile(
                                                activePinOverlay.profile.id,
                                                onComplete = onProfileSelected,
                                                onFailure = { profileActionMessage = context.getString(R.string.account_error_generic_retry) }
                                            )
                                        } else {
                                            pinOverlayError = if (verify.retryAfterSeconds > 0) {
                                                context.getString(R.string.profile_pin_locked, verify.retryAfterSeconds)
                                            } else {
                                                context.getString(R.string.profile_pin_invalid)
                                            }
                                        }
                                    }.onFailure {
                                        pinOverlayError = context.getString(R.string.profile_pin_verify_error)
                                    }
                                }
                            }

                            is ProfilePinOverlayState.VerifyCurrentForChange -> {
                                viewModel.verifyProfilePin(activePinOverlay.profile.id, pin) { result ->
                                    result.onSuccess { verify ->
                                        if (verify.unlocked) {
                                            pinOverlayError = null
                                            pinOverlayState = ProfilePinOverlayState.Set(
                                                profile = activePinOverlay.profile,
                                                currentPin = pin
                                            )
                                        } else {
                                            pinOverlayError = if (verify.retryAfterSeconds > 0) {
                                                context.getString(R.string.profile_pin_locked, verify.retryAfterSeconds)
                                            } else {
                                                context.getString(R.string.profile_pin_incorrect)
                                            }
                                        }
                                    }.onFailure {
                                        pinOverlayError = context.getString(R.string.profile_pin_verify_error)
                                    }
                                }
                            }

                            is ProfilePinOverlayState.VerifyCurrentForRemove -> {
                                viewModel.clearProfilePin(
                                    profileId = activePinOverlay.profile.id,
                                    currentPin = pin
                                ) { success ->
                                    if (success) {
                                        pinOverlayError = null
                                        pinOverlayState = null
                                        viewModel.forgetPinAsk(activePinOverlay.profile.id)
                                        profileActionMessage = context.getString(R.string.profile_pin_lock_removed_for_profile, activePinOverlay.profile.name)
                                    } else {
                                        pinOverlayError = context.getString(R.string.profile_pin_incorrect)
                                    }
                                }
                            }

                            is ProfilePinOverlayState.VerifyCurrentForDelete -> {
                                viewModel.verifyProfilePin(activePinOverlay.profile.id, pin) { result ->
                                    result.onSuccess { verify ->
                                        if (verify.unlocked) {
                                            pinOverlayError = null
                                            pinOverlayState = null
                                            profileToDelete = activePinOverlay.profile
                                        } else {
                                            pinOverlayError = if (verify.retryAfterSeconds > 0) {
                                                context.getString(R.string.profile_pin_locked, verify.retryAfterSeconds)
                                            } else {
                                                context.getString(R.string.profile_pin_incorrect)
                                            }
                                        }
                                    }.onFailure {
                                        pinOverlayError = context.getString(R.string.profile_pin_verify_error)
                                    }
                                }
                            }
                        }
                    }
                )
            }
        }

        // Create Profile Overlay
        AnimatedVisibility(
            visibleState = createOverlayVisibility,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(150))
        ) {
            val draft = createDraft
            CreateProfileOverlay(
                draft = draft,
                profiles = profiles,
                avatarCatalog = avatarCatalog,
                isCreating = isCreating,
                ratingLimitOwner = profiles.firstOrNull { it.isPrimary }?.name,
                onDismiss = { if (!isCreating) showCreateProfile = false },
                onCreateProfile = { new ->
                    val owner = profiles.firstOrNull { it.isPrimary }
                    if (owner == null || new.ratingLimit == null || draft.pinGiven) {
                        create(new)
                    } else viewModel.ownerHasPin(owner.id) { hasPin ->
                        // Left meanwhile, or pressed twice.
                        if (!showCreateProfile || createDraft !== draft || isCreating) return@ownerHasPin
                        when (createStep(new.ratingLimit, draft.pinGiven, hasPin)) {
                            CreateStep.CREATE -> create(new)
                            CreateStep.ENTER_PIN -> {
                                pendingCreate = new
                                draft.startOnCreate = true
                                pinOverlayError = null
                                askForNewLimit(owner, new)
                                showCreateProfile = false
                            }
                            CreateStep.SET_PIN -> {
                                pendingCreate = new
                                draft.startOnCreate = true
                                pinOverlayError = null
                                pinOverlayState = ProfilePinOverlayState.Set(
                                    owner,
                                    support = context.getString(R.string.rating_limit_needs_pin, owner.name)
                                )
                                showCreateProfile = false
                            }
                        }
                    }
                }
            )
        }

        // Edit Profile Overlay
        profileToEdit?.let { profile ->
            EditProfileOverlay(
                profile = profile,
                localAvatarId = localAvatarIds[profile.id],
                avatarCatalog = avatarCatalog,
                profileBackgroundCatalog = profileBackgroundCatalog,
                hasProfileBackgroundAccess = hasProfileBackgroundAccess,
                isSaving = isSaving,
                avatarUrlResolver = { avatarId -> viewModel.getAvatarImageUrl(avatarId) },
                onDismiss = { profileToEdit = null },
                ratingLimit = ratingLimits[profile.id],
                ratingLimitOwner = profiles.firstOrNull { it.isPrimary }?.name?.takeIf { !profile.isPrimary },
                onSaveProfile = { updated, limit ->
                    val owner = profiles.firstOrNull { it.isPrimary }
                    if (limit == ratingLimits[profile.id] || owner == null) {
                        viewModel.updateProfile(updated)
                        profileToEdit = null
                    } else viewModel.ownerHasPin(owner.id) { hasPin ->
                        when {
                            // Left meanwhile.
                            profileToEdit?.id != profile.id -> Unit
                            hasPin -> {
                                pendingRatingLimit = Triple(profile, updated, limit)
                                profileToEdit = null
                                pinOverlayError = null
                                pinOverlayState = ProfilePinOverlayState.Ask(
                                    profile = owner,
                                    heading = context.getString(R.string.rating_limit_change_heading, owner.name),
                                    support = context.getString(
                                        R.string.rating_limit_change_support,
                                        profile.name,
                                        limit?.label ?: context.getString(R.string.rating_limit_none)
                                    )
                                )
                            }
                            limit == null -> {
                                viewModel.setRatingLimit(profile.id, null)
                                viewModel.updateProfile(updated)
                                profileToEdit = null
                                profileActionMessage = context.getString(
                                    R.string.rating_limit_saved, profile.name, context.getString(R.string.rating_limit_none)
                                )
                            }
                            else -> profileActionMessage = context.getString(R.string.rating_limit_needs_pin, owner.name)
                        }
                    }
                }
            )
        }

        LaunchedEffect(profileActionMessage) {
            if (profileActionMessage != null) {
                delay(2600)
                profileActionMessage = null
            }
        }

        AnimatedVisibility(
            visible = profileActionMessage != null || askingAccount,
            enter = fadeIn(tween(NuvioMotion.tokens.durations.fast)),
            exit = fadeOut(tween(NuvioMotion.tokens.durations.fast)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            (profileActionMessage ?: if (askingAccount) stringResource(R.string.backup_pin_checking) else null)?.let { message ->
                com.nuvio.tv.ui.components.NuvioNoticePill(
                    text = message,
                    maxLines = 2,
                    solid = true,
                    modifier = Modifier.padding(bottom = 34.dp)
                )
            }
        }

        // Long-press options dialog (Edit / Delete)
        longPressedProfile?.let { profile ->
            val primaryDialogFocusRequester = remember(profile.id) { FocusRequester() }
            LaunchedEffect(profile.id) {
                repeat(2) { withFrameNanos { } }
                runCatching { primaryDialogFocusRequester.requestFocus() }
            }
            NuvioDialog(
                onDismiss = { longPressedProfile = null },
                title = profile.name.ifBlank { stringResource(R.string.profile_selection_options_title) },
                width = 360.dp,
                suppressFirstKeyUp = suppressOptionsDialogFirstKeyUp,
                solidWithoutBlur = true
            ) {
                ProfileDialogButton(
                    label = stringResource(R.string.profile_edit_label),
                    onClick = {
                        longPressedProfile = null
                        profileToEdit = profile
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(primaryDialogFocusRequester)
                )

                if (profiles.size > 1) {
                    ProfileDialogButton(
                        label = stringResource(R.string.profile_copy_settings_label),
                        onClick = {
                            longPressedProfile = null
                            settingsCopyError = null
                            settingsCopyTarget = profile
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                ProfileDialogButton(
                    label = stringResource(if (profilePinEnabled[profile.id] == true) R.string.profile_pin_change else R.string.profile_pin_set),
                    onClick = {
                        longPressedProfile = null
                        pinOverlayError = null
                        pinOverlayState = if (profilePinEnabled[profile.id] == true) {
                            ProfilePinOverlayState.VerifyCurrentForChange(profile)
                        } else {
                            ProfilePinOverlayState.Set(profile)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                if (profilePinEnabled[profile.id] == true) {
                    ProfileDialogButton(
                        label = stringResource(R.string.profile_pin_remove),
                        onClick = {
                            longPressedProfile = null
                            pinOverlayError = null
                            pinOverlayState = ProfilePinOverlayState.VerifyCurrentForRemove(
                                profile,
                                warning = context.getString(R.string.source_pin_remove_warning)
                                    .takeIf { profile.isPrimary && ratingLimits.isNotEmpty() }
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    ProfileDialogButton(
                        label = stringResource(
                            R.string.profile_pin_ask_label,
                            pinAskName(pinAsks[profile.id] ?: com.nuvio.tv.core.profile.PinAsk.EVERY_TIME)
                        ),
                        onClick = {
                            longPressedProfile = null
                            pinOverlayError = null
                            pendingPinAsk = true
                            pinOverlayState = ProfilePinOverlayState.Ask(
                                profile = profile,
                                heading = context.getString(R.string.profile_pin_ask_verify, profile.name),
                                support = context.getString(R.string.profile_pin_overlay_unlock_support)
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (!profile.isPrimary) {
                    ProfileDialogButton(
                        label = stringResource(R.string.profile_delete),
                        onClick = {
                            longPressedProfile = null
                            val owner = profiles.firstOrNull { it.isPrimary }
                            viewModel.deletePin(profile.id, owner?.id) { pin ->
                                pinOverlayError = null
                                if (pin == DeletePin.MAIN && owner != null) {
                                    pendingDelete = profile
                                    pinOverlayState = ProfilePinOverlayState.Ask(
                                        profile = owner,
                                        heading = context.getString(R.string.rating_limit_delete_heading, owner.name),
                                        support = context.getString(R.string.source_pin_why, profile.name)
                                    )
                                } else if (pin == DeletePin.OWN) {
                                    pinOverlayState = ProfilePinOverlayState.VerifyCurrentForDelete(profile)
                                } else {
                                    profileToDelete = profile
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        rest = lerp(NuvioTheme.colors.BackgroundCard, NuvioTheme.colors.Error, DeleteTint),
                        danger = true
                    )
                }
            }
        }

        pinAskFor?.let { profile ->
            PinAskDialog(
                profile = profile,
                selected = pinAsks[profile.id] ?: com.nuvio.tv.core.profile.PinAsk.EVERY_TIME,
                onDismiss = { pinAskFor = null },
                onSelected = { ask ->
                    pinAskFor = null
                    viewModel.setPinAsk(profile.id, ask)
                    profileActionMessage = context.getString(R.string.profile_pin_ask_saved, profile.name, context.getString(pinAskNameRes(ask)))
                }
            )
        }

        settingsCopyTarget?.let { targetProfile ->
            CopyProfileSettingsDialog(
                profiles = profiles,
                targetProfile = targetProfile,
                isCopying = isCopyingSettings,
                errorMessage = settingsCopyError,
                onDismiss = {
                    settingsCopyError = null
                    settingsCopyTarget = null
                },
                onCopy = { sourceProfileId, copyProviderCredentials, copyServerSignIns ->
                    settingsCopyError = null
                    val sourceName = profiles.firstOrNull { it.id == sourceProfileId }?.name.orEmpty()
                    val copy: () -> Unit = {
                        settingsCopyTarget = targetProfile
                        viewModel.copyProfileSettings(
                            sourceProfileId = sourceProfileId,
                            targetProfileId = targetProfile.id,
                            copyProviderCredentials = copyProviderCredentials,
                            copyServerSignIns = copyServerSignIns
                        ) { result ->
                            if (result.isSuccess) {
                                settingsCopyTarget = null
                                profileActionMessage = context.getString(
                                    R.string.profile_copy_settings_success,
                                    sourceName,
                                    targetProfile.name
                                )
                            } else {
                                settingsCopyError = context.getString(
                                    if (result.exceptionOrNull() is ProfileServersCopyException) {
                                        R.string.profile_copy_servers_error
                                    } else {
                                        R.string.profile_copy_settings_error
                                    }
                                )
                            }
                        }
                    }
                    val owner = profiles.firstOrNull { it.isPrimary }
                    if (owner != null && copyNeedsPin(copyProviderCredentials, ratingLimits[targetProfile.id], profilePinEnabled[owner.id])) {
                        settingsCopyTarget = null
                        pendingCopy = copy
                        pinOverlayError = null
                        pinOverlayState = ProfilePinOverlayState.Ask(
                            profile = owner,
                            heading = context.getString(R.string.source_pin_copy_heading, owner.name, targetProfile.name),
                            support = context.getString(R.string.source_pin_why, targetProfile.name)
                        )
                    } else {
                        copy()
                    }
                }
            )
        }

        // Delete confirmation dialog
        profileToDelete?.let { profile ->
            val primaryDialogFocusRequester = remember(profile.id) { FocusRequester() }
            LaunchedEffect(profile.id) {
                repeat(2) { withFrameNanos { } }
                runCatching { primaryDialogFocusRequester.requestFocus() }
            }
            NuvioDialog(
                onDismiss = { profileToDelete = null },
                title = stringResource(R.string.profile_delete_confirm_title),
                width = 420.dp,
                suppressFirstKeyUp = false,
                solidWithoutBlur = true
            ) {
                DialogProfileName(profile, avatarImageUrlsById)

                val warning = stringResource(R.string.profile_delete_confirm_subtitle)
                Text(
                    text = warning,
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = warning.contentTextDirection()),
                    color = NuvioTheme.colors.TextSecondary
                )

                // First and focused, so a double press on Delete in the options ends here.
                ProfileDialogButton(
                    label = stringResource(R.string.profile_cancel),
                    onClick = { profileToDelete = null },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(primaryDialogFocusRequester)
                )

                ProfileDialogButton(
                    label = stringResource(R.string.profile_delete_btn),
                    onClick = {
                        viewModel.deleteProfile(profile.id)
                        profileToDelete = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    rest = lerp(NuvioTheme.colors.BackgroundCard, NuvioTheme.colors.Error, DeleteTint),
                    danger = true
                )
            }
        }
    }
}

private const val DeleteTint = .28f

private fun pinAskNameRes(ask: com.nuvio.tv.core.profile.PinAsk): Int = when (ask) {
    com.nuvio.tv.core.profile.PinAsk.EVERY_TIME -> R.string.profile_pin_ask_every
    com.nuvio.tv.core.profile.PinAsk.NOT_AT_START -> R.string.profile_pin_ask_not_start
    com.nuvio.tv.core.profile.PinAsk.LIMITS_ONLY -> R.string.profile_pin_ask_limits
}

@Composable
private fun pinAskName(ask: com.nuvio.tv.core.profile.PinAsk): String = stringResource(pinAskNameRes(ask))

@Composable
private fun PinAskDialog(
    profile: UserProfile,
    selected: com.nuvio.tv.core.profile.PinAsk,
    onDismiss: () -> Unit,
    onSelected: (com.nuvio.tv.core.profile.PinAsk) -> Unit
) {
    val firstFocus = remember(profile.id) { FocusRequester() }
    LaunchedEffect(profile.id) {
        repeat(2) { withFrameNanos { } }
        runCatching { firstFocus.requestFocus() }
    }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.profile_pin_ask_heading, profile.name),
        width = 560.dp,
        solidWithoutBlur = true
    ) {
        com.nuvio.tv.core.profile.PinAsk.choicesFor(profile.isPrimary).forEach { ask ->
            com.nuvio.tv.ui.components.ChoiceOption(
                title = pinAskName(ask),
                subtitle = when (ask) {
                    com.nuvio.tv.core.profile.PinAsk.EVERY_TIME -> stringResource(R.string.profile_pin_ask_every_sub)
                    com.nuvio.tv.core.profile.PinAsk.NOT_AT_START -> stringResource(R.string.profile_pin_ask_not_start_sub, profile.name)
                    com.nuvio.tv.core.profile.PinAsk.LIMITS_ONLY -> stringResource(R.string.profile_pin_ask_limits_sub, profile.name)
                },
                note = if (ask == com.nuvio.tv.core.profile.PinAsk.LIMITS_ONLY) stringResource(R.string.profile_pin_ask_limits_warn, profile.name) else null,
                isSelected = ask == selected,
                onClick = { onSelected(ask) },
                modifier = if (ask == selected) Modifier.focusRequester(firstFocus) else Modifier
            )
        }
    }
}

/** Says which profile is about to go. The profile page behind the pop-up is blurred. */
@Composable
private fun DialogProfileName(profile: UserProfile, avatarImageUrlsById: Map<String, String>) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        ProfileAvatarCircle(
            name = profile.name,
            colorHex = profile.avatarColorHex,
            size = 40.dp,
            avatarImageUrl = profile.avatarUrl?.takeIf { it.isNotBlank() } ?: profile.avatarId?.let(avatarImageUrlsById::get)
        )
        Text(
            text = profile.name,
            style = MaterialTheme.typography.titleMedium.copy(textDirection = profile.name.contentTextDirection()),
            color = NuvioTheme.colors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ProfileDialogButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    rest: Color = NuvioTheme.colors.BackgroundCard,
    danger: Boolean = false
) {
    if (LocalV2Appearance.current != null) {
        PanelActionRow(label = label, onClick = onClick, modifier = modifier)
        return
    }
    val drawn = arcDrawsControl()
    ArcOwnButton(
        onClick = onClick,
        rest = if (drawn) NuvioTheme.colors.BackgroundCard else rest,
        ink = if (drawn && danger) NuvioTheme.colors.Error else NuvioTheme.colors.TextPrimary,
        modifier = modifier
    ) { Text(label) }
}

@Composable
private fun ProfileSelectionBackground(
    focusedAvatarColor: Color,
    profileBackground: ProfileBackgroundArtwork?,
    posterProfileId: Int?,
    posterSnapshotVersion: Int,
    warmProfileIds: List<Int>,
    atmosphereStopped: () -> Boolean,
    rowScrolling: () -> Boolean
) {
    val v2 = LocalV2Appearance.current != null
    val wallSwapping = if (v2 && com.nuvio.tv.ui.v2.profile.pickerAtmosphere()?.moving == true) {
        remember { mutableStateOf(false) }
    } else null
    val memberBackground by rememberUpdatedState(profileBackground != null)
    if (v2 && profileBackground == null) {
        com.nuvio.tv.ui.v2.profile.V2ProfileBackdrop(focusedAvatarColor, posterProfileId, posterSnapshotVersion, wallSwapping,
            warmProfileIds)
    } else {
        ProfileSelectionArtworkBackground(focusedAvatarColor, profileBackground)
    }
    if (v2) com.nuvio.tv.ui.v2.profile.V2ProfileAtmosphere(
        stopped = { atmosphereStopped() || memberBackground },
        rowScrolling = rowScrolling,
        wallSwapping = { wallSwapping?.value == true }
    )
}

@Composable
private fun ProfileSelectionArtworkBackground(
    focusedAvatarColor: Color,
    profileBackground: ProfileBackgroundArtwork?
) {
    val animatedAvatarColor = animateColorAsState(
        targetValue = focusedAvatarColor,
        animationSpec = tween(durationMillis = 520),
        label = "focusedAvatarColor"
    )
    val raised = NuvioTheme.colors.BackgroundElevated
    val page = NuvioTheme.colors.Background

    AnimatedContent(
        targetState = profileBackground,
        transitionSpec = {
            fadeIn(tween(320)) togetherWith fadeOut(tween(240))
        },
        contentKey = { background ->
            when (background) {
                is ProfileBackgroundArtwork.Catalog -> "catalog:${background.background.id}"
                is ProfileBackgroundArtwork.Custom -> "custom:${background.url}"
                null -> null
            }
        },
        modifier = Modifier.fillMaxSize().v2GlassSource(),
        label = "profileBackground"
    ) { background ->
        when (background) {
            is ProfileBackgroundArtwork.Catalog -> ProfileBackgroundImage(
                background = background.background,
                contentDescription = null,
                modifier = Modifier.fillMaxSize()
            )
            is ProfileBackgroundArtwork.Custom -> CustomProfileBackgroundImage(
                imageUrl = background.url,
                contentDescription = null,
                modifier = Modifier.fillMaxSize()
            )
            null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawBehind {
                            val tint = animatedAvatarColor.value
                            drawRect(
                                Brush.verticalGradient(0f to lerp(raised, tint, 0.3f), 0.42f to lerp(page, tint, 0.14f), 1f to page)
                            )
                            drawRect(
                                Brush.horizontalGradient(
                                    0f to tint.copy(alpha = 0.26f),
                                    0.45f to tint.copy(alpha = 0.08f),
                                    0.72f to Color.Transparent,
                                    1f to Color.Transparent
                                )
                            )
                        }
                )
            }
        }
    }
}

@Composable
private fun ProfileSelectionMainContent(
    screenTitle: String,
    screenSubtitle: String,
    screenHint: String,
    isManagementMode: Boolean,
    enabled: Boolean,
    profiles: List<UserProfile>,
    activeProfileId: Int,
    initialFocusId: Int,
    canAddProfile: Boolean,
    profilePinEnabled: Map<Int, Boolean>,
    avatarImageUrlsById: Map<String, String>,
    onProfileFocused: (UserProfile?) -> Unit,
    onProfileSelected: (UserProfile) -> Unit,
    onProfileLongPress: (UserProfile) -> Unit,
    onAddProfileClick: () -> Unit,
    onManage: () -> Unit,
    interactive: Boolean,
    rowScrolling: MutableState<Boolean>?,
    hatThemes: Map<Int, AtmosphereTheme>
) {
    if (LocalV2Appearance.current != null) {
        V2ProfileLanding(
            title = screenTitle, hint = screenHint, profiles = profiles, activeProfileId = activeProfileId,
            initialFocusId = initialFocusId,
            avatarUrls = avatarImageUrlsById, canAdd = canAddProfile, management = isManagementMode,
            onFocused = onProfileFocused, onSelect = onProfileSelected, onLongPress = onProfileLongPress,
            onAdd = onAddProfileClick, onManage = onManage, interactive = interactive,
            rowScrolling = rowScrolling, hatThemes = hatThemes
        )
        return
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                horizontal = ProfileSelectionSpacing.ScreenPaddingHorizontal,
                vertical = ProfileSelectionSpacing.ScreenPaddingVertical
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        MemberBrandWordmark(
            height = ProfileSelectionSpacing.LogoHeight,
            contentDescription = stringResource(R.string.cd_nuvio_logo)
        )

        Spacer(modifier = Modifier.height(ProfileSelectionSpacing.LogoToHeading))

        Text(
            text = screenTitle,
            color = NuvioTheme.colors.TextPrimary,
            fontSize = 44.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp
        )

        Spacer(modifier = Modifier.height(ProfileSelectionSpacing.HeadingToSubheading))

        Text(
            text = screenSubtitle,
            color = NuvioTheme.colors.TextSecondary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium
        )

        Spacer(modifier = Modifier.weight(1f, fill = true))

        ProfileGrid(
            profiles = profiles,
            activeProfileId = activeProfileId,
            isManagementMode = isManagementMode,
            enabled = enabled,
            canAddProfile = canAddProfile,
            profilePinEnabled = profilePinEnabled,
            avatarImageUrlsById = avatarImageUrlsById,
            onProfileFocused = onProfileFocused,
            onProfileSelected = onProfileSelected,
            onProfileLongPress = onProfileLongPress,
            onAddProfileClick = onAddProfileClick
        )

        Spacer(modifier = Modifier.weight(1f, fill = true))

        Text(
            text = screenHint,
            color = NuvioTheme.colors.TextTertiary.copy(alpha = 0.9f),
            fontSize = smallText(14.sp),
            fontWeight = FontWeight.Medium
        )
    }
}

/** Compact cards share the row when it is narrower than all of them, or the last one takes what is left. */
internal fun profileCardWidth(compact: Boolean, itemCount: Int, maxWidth: Dp, itemGap: Dp): Dp {
    if (!compact) return ProfileSelectionSpacing.CardWidth
    val share = (maxWidth - itemGap * (itemCount - 1)) / itemCount.coerceAtLeast(1)
    return minOf(ProfileSelectionSpacing.CompactCardWidth, share)
}

/** The theme's focus ring, growing in with [progress]. */
private fun Modifier.profileRing(ring: Brush, progress: () -> Float): Modifier = drawWithContent {
    drawContent()
    val width = androidx.compose.ui.unit.lerp(NuvioTheme.spacing.hairline, 3.dp, progress()).toPx()
    drawCircle(ring, (size.minDimension - width) / 2f, alpha = progress(), style = Stroke(width))
}

/** The picture shrinks with a card too narrow for it, or its circle turns oval. */
internal fun profilePictureFit(compact: Boolean, cardWidth: Dp): Float {
    if (!compact) return 1f
    return minOf(1f, (cardWidth - ProfileSelectionSpacing.CardPaddingHorizontal * 2) / ProfileSelectionSpacing.CompactAvatarContainer)
}

@Composable
internal fun ProfileGrid(
    profiles: List<UserProfile>,
    activeProfileId: Int,
    isManagementMode: Boolean,
    enabled: Boolean,
    canAddProfile: Boolean,
    profilePinEnabled: Map<Int, Boolean>,
    avatarImageUrlsById: Map<String, String>,
    onProfileFocused: (UserProfile?) -> Unit,
    onProfileSelected: (UserProfile) -> Unit,
    onProfileLongPress: (UserProfile) -> Unit,
    onAddProfileClick: () -> Unit
) {
    val totalItems = profiles.size + if (canAddProfile) 1 else 0
    val initialFocusIndex = remember(profiles, activeProfileId, canAddProfile) {
        profiles.indexOfFirst { it.id == activeProfileId }
            .takeIf { it >= 0 }
            ?: if (profiles.isNotEmpty()) 0 else if (canAddProfile) 0 else -1
    }
    val focusRequesters = remember(totalItems) {
        List(totalItems) { FocusRequester() }
    }
    var lastFocusedIndex by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(totalItems, initialFocusIndex, isManagementMode, enabled) {
        repeat(2) { withFrameNanos { } }
        val focusIndex = lastFocusedIndex?.takeIf { it in focusRequesters.indices } ?: initialFocusIndex
        if (enabled && focusIndex in focusRequesters.indices) {
            runCatching { focusRequesters[focusIndex].requestFocus() }
        }
    }

    if (profiles.isEmpty() && !canAddProfile) {
        Text(
            text = stringResource(R.string.profile_selection_empty),
            color = NuvioTheme.colors.TextSecondary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium
        )
    } else {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val defaultGridWidth = profileGridWidth(
                itemCount = totalItems,
                cardWidth = ProfileSelectionSpacing.CardWidth,
                itemGap = ProfileSelectionSpacing.GridItemGap
            )
            val fullSizeTightGridWidth = profileGridWidth(
                itemCount = totalItems,
                cardWidth = ProfileSelectionSpacing.CardWidth,
                itemGap = ProfileSelectionSpacing.CompactGridItemGap
            )
            val useCompactCards = defaultGridWidth > maxWidth && fullSizeTightGridWidth > maxWidth
            val gridItemGap = if (defaultGridWidth > maxWidth) {
                ProfileSelectionSpacing.CompactGridItemGap
            } else {
                ProfileSelectionSpacing.GridItemGap
            }
            val cardWidth = profileCardWidth(useCompactCards, totalItems, maxWidth, gridItemGap)

            Row(
                horizontalArrangement = Arrangement.spacedBy(gridItemGap),
                verticalAlignment = Alignment.Top
            ) {
                profiles.forEachIndexed { index, profile ->
                    ProfileCard(
                        profile = profile,
                        avatarImageUrl = profile.avatarUrl?.takeIf { it.isNotBlank() }
                            ?: profile.avatarId?.let(avatarImageUrlsById::get),
                        focusRequester = focusRequesters[index],
                        enabled = enabled,
                        compact = useCompactCards,
                        cardWidth = cardWidth,
                        onFocused = {
                            lastFocusedIndex = index
                            onProfileFocused(profile)
                        },
                        onClick = { onProfileSelected(profile) },
                        onLongPress = { onProfileLongPress(profile) }
                    )
                }
                if (canAddProfile) {
                    AddProfileCard(
                        focusRequester = focusRequesters[profiles.size],
                        enabled = enabled,
                        compact = useCompactCards,
                        cardWidth = cardWidth,
                        onFocused = {
                            lastFocusedIndex = profiles.size
                            onProfileFocused(null)
                        },
                        onClick = onAddProfileClick
                    )
                }
            }
        }
    }
}

private fun profileGridWidth(
    itemCount: Int,
    cardWidth: Dp,
    itemGap: Dp
): Dp {
    if (itemCount <= 0) return 0.dp
    val gapCount = itemCount - 1
    return (cardWidth.value * itemCount + itemGap.value * gapCount).dp
}

@Composable
private fun ProfileCard(
    profile: UserProfile,
    avatarImageUrl: String?,
    focusRequester: FocusRequester,
    enabled: Boolean,
    compact: Boolean,
    cardWidth: Dp,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongPress: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    var longPressTriggered by remember { mutableStateOf(false) }
    val longPressKeyTracker = rememberLongPressKeyTracker()
    val interactionSource = remember { MutableInteractionSource() }
    val focusProgress = animateFloatAsState(
        targetValue = if (isFocused) 1f else 0f,
        animationSpec = tween(durationMillis = 210, easing = ProfileCardFocusEasing),
        label = "profileFocusProgress"
    )
    val fit = profilePictureFit(compact, cardWidth)
    val restingAvatar = (if (compact) ProfileSelectionSpacing.CompactAvatarSize else 96.dp) * fit
    val focusedAvatar = (if (compact) ProfileSelectionSpacing.CompactFocusedAvatarSize else 102.dp) * fit
    val outerAvatarSize = {
        androidx.compose.ui.unit.lerp(
            if (compact) ProfileSelectionSpacing.CompactOuterAvatarSize else 114.dp,
            if (compact) ProfileSelectionSpacing.CompactFocusedOuterAvatarSize else 122.dp,
            focusProgress.value
        ) * fit
    }
    val ring = NuvioTheme.focusRing.brush()
    val cutRing = com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing()
    val restingName = NuvioTheme.colors.TextSecondary
    val focusedName = NuvioTheme.colors.TextPrimary
    val nameWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Medium

    Column(
        modifier = Modifier
            .width(cardWidth)
            .graphicsLayer {
                scaleX = 1f + 0.04f * focusProgress.value
                scaleY = scaleX
            }
            .focusRequester(focusRequester)
            .focusProperties { canFocus = enabled }
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (native.action == AndroidKeyEvent.ACTION_DOWN) {
                    if (native.keyCode == AndroidKeyEvent.KEYCODE_MENU) {
                        longPressTriggered = true
                        onLongPress()
                        return@onPreviewKeyEvent true
                    }
                }
                if (longPressKeyTracker.handle(native, ::isProfileSelectKey) {
                        longPressTriggered = true
                        onLongPress()
                    }
                ) {
                    if (native.action == AndroidKeyEvent.ACTION_UP) {
                        longPressTriggered = false
                    }
                    return@onPreviewKeyEvent true
                }
                if (native.action == AndroidKeyEvent.ACTION_UP &&
                    longPressTriggered &&
                    (isProfileSelectKey(native.keyCode) || native.keyCode == AndroidKeyEvent.KEYCODE_MENU)
                ) {
                    longPressTriggered = false
                    return@onPreviewKeyEvent true
                }
                false
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .semantics { role = Role.Button }
            .padding(
                horizontal = ProfileSelectionSpacing.CardPaddingHorizontal,
                vertical = ProfileSelectionSpacing.CardPaddingVertical
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(
                if (compact) ProfileSelectionSpacing.CompactAvatarContainer * fit
                else ProfileSelectionSpacing.AvatarContainer
            ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .movingWidth(outerAvatarSize)
                    .movingHeight(outerAvatarSize)
                    .clip(CircleShape)
                    .border(
                        width = NuvioTheme.spacing.hairline,
                        color = NuvioTheme.colors.Border.copy(alpha = 0.75f),
                        shape = CircleShape
                    )
                    .then(if (cutRing) Modifier else Modifier.profileRing(ring) { focusProgress.value })
                    .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) {
                        Modifier.originalCutRing(CircleShape, { isFocused }, cutRing)
                    }),
                contentAlignment = Alignment.Center
            ) {
                ProfileAvatarCircle(
                    name = profile.name,
                    colorHex = profile.avatarColorHex,
                    size = focusedAvatar,
                    modifier = Modifier.graphicsLayer {
                        scaleX = (restingAvatar + (focusedAvatar - restingAvatar) * focusProgress.value) / focusedAvatar
                        scaleY = scaleX
                    },
                    avatarImageUrl = avatarImageUrl
                )
            }

            if (profile.isPrimary) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = NuvioTheme.spacing.xxs, y = NuvioTheme.spacing.hairline)
                        .size(if (compact) 22.dp else 26.dp)
                        .clip(CircleShape)
                        .background(NuvioTheme.colors.Warning, CircleShape)
                        .border(
                            width = NuvioTheme.spacing.xxs,
                            color = NuvioTheme.colors.Background,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "\u2605",
                        color = Color.White,
                        fontSize = smallText(if (compact) 12.sp else 14.sp),
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        Spacer(
            modifier = Modifier.height(
                if (compact) ProfileSelectionSpacing.CompactAvatarToName
                else ProfileSelectionSpacing.AvatarToName
            )
        )

        PaintedText(
            text = profile.name,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = smallText(if (compact) 15.sp else 17.sp),
                fontWeight = nameWeight,
                textAlign = TextAlign.Center,
                textDirection = profile.name.contentTextDirection()
            ),
            color = { lerp(restingName, focusedName, focusProgress.value) },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(ProfileSelectionSpacing.NameToMeta))

        Box(
            modifier = Modifier.height(ProfileSelectionSpacing.MetaSlotHeight),
            contentAlignment = Alignment.TopCenter
        ) {
            if (profile.isPrimary) {
                Text(
                    text = stringResource(R.string.profile_selection_primary_badge),
                    color = NuvioTheme.colors.Warning,
                    fontSize = smallText(11.sp),
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
            }
        }
    }
}

private fun parseProfileColor(colorHex: String): Color {
    return runCatching { Color(android.graphics.Color.parseColor(colorHex)) }
        .getOrDefault(NuvioPrimitives.blue500)
}

@Composable
private fun AddProfileCard(
    focusRequester: FocusRequester,
    enabled: Boolean,
    compact: Boolean,
    cardWidth: Dp,
    onFocused: () -> Unit,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val focusProgress = animateFloatAsState(
        targetValue = if (isFocused) 1f else 0f,
        animationSpec = tween(durationMillis = 210, easing = ProfileCardFocusEasing),
        label = "addFocusProgress"
    )
    val fit = profilePictureFit(compact, cardWidth)
    val outerAvatarSize = {
        androidx.compose.ui.unit.lerp(
            if (compact) ProfileSelectionSpacing.CompactOuterAvatarSize else 114.dp,
            if (compact) ProfileSelectionSpacing.CompactFocusedOuterAvatarSize else 122.dp,
            focusProgress.value
        ) * fit
    }
    val ring = NuvioTheme.focusRing.brush()
    val restingName = NuvioTheme.colors.TextTertiary
    val focusedName = NuvioTheme.colors.TextPrimary
    val plusColor = { lerp(restingName, Color.White, focusProgress.value) }

    Column(
        modifier = Modifier
            .width(cardWidth)
            .graphicsLayer {
                scaleX = 1f + 0.04f * focusProgress.value
                scaleY = scaleX
            }
            .focusRequester(focusRequester)
            .focusProperties { canFocus = enabled }
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .semantics { role = Role.Button }
            .padding(
                horizontal = ProfileSelectionSpacing.CardPaddingHorizontal,
                vertical = ProfileSelectionSpacing.CardPaddingVertical
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(
                if (compact) ProfileSelectionSpacing.CompactAvatarContainer * fit
                else ProfileSelectionSpacing.AvatarContainer
            ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .movingWidth(outerAvatarSize)
                    .movingHeight(outerAvatarSize)
                    .clip(CircleShape)
                    .border(
                        width = NuvioTheme.spacing.hairline,
                        color = NuvioTheme.colors.Border.copy(alpha = 0.5f),
                        shape = CircleShape
                    )
                    .profileRing(ring) { focusProgress.value }
                    .paintedFill(CircleShape) { Color.White.copy(alpha = 0.06f + 0.06f * focusProgress.value) },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier.size(if (compact) 30.dp else 34.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(if (compact) 22.dp else 26.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .paintedFill(plusColor)
                    )
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(if (compact) 22.dp else 26.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .paintedFill(plusColor)
                    )
                }
            }
        }

        Spacer(
            modifier = Modifier.height(
                if (compact) ProfileSelectionSpacing.CompactAvatarToName
                else ProfileSelectionSpacing.AvatarToName
            )
        )

        PaintedText(
            text = stringResource(R.string.profile_add_new),
            style = androidx.tv.material3.LocalTextStyle.current.copy(
                fontSize = smallText(if (compact) 15.sp else 17.sp),
                fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Medium,
                textAlign = TextAlign.Center
            ),
            color = { lerp(restingName, focusedName, focusProgress.value) },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(ProfileSelectionSpacing.NameToMeta))
        Box(modifier = Modifier.height(ProfileSelectionSpacing.MetaSlotHeight))
    }
}

@Composable
internal fun CreateProfileOverlay(
    draft: CreateProfileDraft,
    profiles: List<UserProfile>,
    avatarCatalog: List<AvatarCatalogItem>,
    isCreating: Boolean,
    ratingLimitOwner: String?,
    onDismiss: () -> Unit,
    onCreateProfile: (NewProfile) -> Unit
) {
    BackHandler(onBack = onDismiss)

    var focusedAvatarName by remember { mutableStateOf<String?>(null) }
    var showSettingsSourceDialog by remember { mutableStateOf(false) }
    val selectedAvatar = remember(avatarCatalog, draft.avatarId) {
        avatarCatalog.find { it.id == draft.avatarId }
    }
    val nameFocusRequester = remember { FocusRequester() }
    val createFocusRequester = remember { FocusRequester() }
    val settingsFocusRequester = remember { FocusRequester() }
    val limitFocusRequester = remember { FocusRequester() }
    val avatarFocusRequester = remember { FocusRequester() }
    var leftPanelFocusRequester by remember { mutableStateOf(nameFocusRequester) }
    val pageFocused = remember { booleanArrayOf(false) }

    val onLimitTab = ratingLimitOwner != null && draft.tab == ProfileEditorTab.RatingLimit
    val rightPanelFocusRequester = when {
        onLimitTab -> limitFocusRequester
        avatarCatalog.isNotEmpty() -> avatarFocusRequester
        else -> null
    }

    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        runCatching { (if (draft.startOnCreate) createFocusRequester else nameFocusRequester).requestFocus() }
        draft.startOnCreate = false
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(editorScrim())
            .closeOnBack(onDismiss)
            .onFocusChanged { pageFocused[0] = it.hasFocus }
            .pointerInput(Unit) {
                detectTapGestures { onDismiss() }
            },
        contentAlignment = Alignment.Center
    ) {
        val low = maxHeight < ProfileSelectionSpacing.EditorLowScreen
        Column(
            modifier = Modifier
                .padding(vertical = NuvioTheme.spacing.md)
                .fillMaxWidth(0.92f)
                .widthIn(max = ProfileSelectionSpacing.EditorPanelMaxWidth)
                .clip(RoundedCornerShape(20.dp))
                .editorPanel()
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(NuvioTheme.spacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header row: title left, create button right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = NuvioTheme.spacing.xl),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.profile_create_title),
                    color = NuvioTheme.colors.TextPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                    OverlayButton(
                        text = stringResource(R.string.profile_cancel),
                        isPrimary = false,
                        enabled = !isCreating,
                        onClick = onDismiss
                    )
                    OverlayButton(
                        text = if (isCreating) stringResource(R.string.profile_creating)
                               else stringResource(R.string.profile_create_btn),
                        isPrimary = true,
                        modifier = Modifier.focusRequester(createFocusRequester),
                        enabled = draft.name.isNotBlank() && !isCreating,
                        onClick = {
                            onCreateProfile(draft.asked())
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))

            Row(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .heightIn(min = 360.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier
                        .width(ProfileSelectionSpacing.EditorPreviewWidth)
                        .padding(
                            start = NuvioTheme.spacing.xl,
                            top = if (low) NuvioTheme.spacing.none else NuvioTheme.spacing.md,
                            end = NuvioTheme.spacing.xl,
                            bottom = if (low) NuvioTheme.spacing.none else NuvioTheme.spacing.md
                        ),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ProfileAvatarCircle(
                        name = draft.name.ifEmpty { "?" },
                        colorHex = draft.colorHex,
                        size = ProfileSelectionSpacing.EditorPreviewAvatarSize,
                        avatarImageUrl = selectedAvatar?.imageUrl
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                    ) {
                        Text(
                            text = draft.name.ifBlank { stringResource(R.string.profile_name_placeholder) },
                            style = MaterialTheme.typography.labelLarge.copy(
                                textDirection = draft.name.contentTextDirection()
                            ),
                            color = if (draft.name.isBlank()) NuvioTheme.colors.TextSecondary else NuvioTheme.colors.TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        draft.ratingLimit?.let { limit ->
                            Text(
                                text = limit.label,
                                color = NuvioTheme.colors.TextSecondary,
                                fontSize = smallText(13.sp),
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    ProfileNameField(
                        value = draft.name,
                        onValueChange = { if (it.length <= 20) draft.name = it },
                        focusRequester = nameFocusRequester,
                        rightFocusRequester = rightPanelFocusRequester,
                        pageHasFocus = { pageFocused[0] },
                        onFocused = { leftPanelFocusRequester = nameFocusRequester }
                    )

                    val selectedCopySource = profiles.firstOrNull { it.id == draft.copyFromProfileId }
                    OverlayButton(
                        text = if (selectedCopySource == null) {
                            stringResource(R.string.profile_copy_settings_create_fresh)
                        } else {
                            stringResource(
                                R.string.profile_copy_settings_create_source,
                                selectedCopySource.name
                            )
                        },
                        isPrimary = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(settingsFocusRequester)
                            .focusProperties {
                                if (rightPanelFocusRequester != null) end = rightPanelFocusRequester
                            }
                            .onFocusChanged {
                                if (it.isFocused) leftPanelFocusRequester = settingsFocusRequester
                            },
                        enabled = !isCreating,
                        wraps = true,
                        onClick = { showSettingsSourceDialog = true }
                    )

                }

                Spacer(modifier = Modifier.width(ProfileSelectionSpacing.EditorDividerSpacing))
                EditorSectionDivider()
                Spacer(modifier = Modifier.width(ProfileSelectionSpacing.EditorDividerSpacing))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
                ) {
                    if (ratingLimitOwner != null) {
                        ProfileEditorTabs(
                            selectedTab = draft.tab,
                            showBackgroundTab = false,
                            onTabSelected = { draft.tab = it },
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                            showRatingLimitTab = true
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.profile_choose_avatar),
                            modifier = Modifier.fillMaxWidth(),
                            color = NuvioTheme.colors.TextSecondary,
                            fontSize = smallText(13.sp),
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                    }

                    if (onLimitTab) {
                        ScrollingRatingLimitPicker(
                            selected = draft.ratingLimit,
                            ownerName = ratingLimitOwner.orEmpty(),
                            onSelected = { if (!isCreating) draft.ratingLimit = it },
                            entryFocusRequester = limitFocusRequester,
                            leftFocusRequester = if (isCreating) nameFocusRequester else leftPanelFocusRequester,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.profile_custom_avatar_web_panel_note),
                            modifier = Modifier.fillMaxWidth(),
                            color = NuvioTheme.colors.TextTertiary,
                            fontSize = smallText(12.sp),
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )

                        if (avatarCatalog.isNotEmpty()) {
                            AvatarPickerGrid(
                                avatars = avatarCatalog,
                                selectedAvatarId = draft.avatarId,
                                onAvatarSelected = { avatar ->
                                    if (draft.avatarId == avatar.id) {
                                        draft.avatarId = null
                                        draft.colorHex = NEW_PROFILE_COLOR
                                    } else {
                                        draft.avatarId = avatar.id
                                        avatar.bgColor?.let { draft.colorHex = it }
                                    }
                                },
                                onAvatarFocused = { avatar ->
                                    focusedAvatarName = avatar?.displayName
                                },
                                entryFocusRequester = avatarFocusRequester,
                                leftFocusRequester = if (isCreating) nameFocusRequester else leftPanelFocusRequester,
                                modifier = Modifier.weight(1f, fill = false).heightIn(max = 320.dp)
                            )

                            Text(
                                text = focusedAvatarName ?: stringResource(R.string.profile_avatar_focus_hint),
                                modifier = Modifier.fillMaxWidth(),
                                color = if (focusedAvatarName != null) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextTertiary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .arcInset(RoundedCornerShape(18.dp), NuvioTheme.colors.BackgroundCard)
                                    .border(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border, RoundedCornerShape(18.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.profile_choose_avatar),
                                    color = NuvioTheme.colors.TextTertiary,
                                    fontSize = smallText(15.sp)
                                )
                            }
                        }
                    }
                }
            }

            if (!low) Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))
        }
    }

    if (showSettingsSourceDialog) {
        ProfileSettingsSourceDialog(
            profiles = profiles,
            selectedSourceProfileId = draft.copyFromProfileId,
            copyProviderCredentials = draft.copyProviderCredentials,
            copyServerSignIns = draft.copyServerSignIns,
            onDismiss = { showSettingsSourceDialog = false },
            onConfirm = { sourceProfileId, shouldCopyProviderCredentials, shouldCopyServerSignIns ->
                draft.copyFromProfileId = sourceProfileId
                draft.copyProviderCredentials = shouldCopyProviderCredentials
                draft.copyServerSignIns = shouldCopyServerSignIns
                showSettingsSourceDialog = false
            }
        )
    }
}

private fun isProfileSelectKey(keyCode: Int): Boolean {
    return keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER
}

private fun keyCodeToDigit(keyCode: Int): Char? {
    return when (keyCode) {
        AndroidKeyEvent.KEYCODE_0,
        AndroidKeyEvent.KEYCODE_NUMPAD_0 -> '0'
        AndroidKeyEvent.KEYCODE_1,
        AndroidKeyEvent.KEYCODE_NUMPAD_1 -> '1'
        AndroidKeyEvent.KEYCODE_2,
        AndroidKeyEvent.KEYCODE_NUMPAD_2 -> '2'
        AndroidKeyEvent.KEYCODE_3,
        AndroidKeyEvent.KEYCODE_NUMPAD_3 -> '3'
        AndroidKeyEvent.KEYCODE_4,
        AndroidKeyEvent.KEYCODE_NUMPAD_4 -> '4'
        AndroidKeyEvent.KEYCODE_5,
        AndroidKeyEvent.KEYCODE_NUMPAD_5 -> '5'
        AndroidKeyEvent.KEYCODE_6,
        AndroidKeyEvent.KEYCODE_NUMPAD_6 -> '6'
        AndroidKeyEvent.KEYCODE_7,
        AndroidKeyEvent.KEYCODE_NUMPAD_7 -> '7'
        AndroidKeyEvent.KEYCODE_8,
        AndroidKeyEvent.KEYCODE_NUMPAD_8 -> '8'
        AndroidKeyEvent.KEYCODE_9,
        AndroidKeyEvent.KEYCODE_NUMPAD_9 -> '9'
        else -> null
    }
}

@Composable
private fun rememberKeyboardVisibilityState(): KeyboardVisibilityState {
    val view = LocalView.current
    var state by remember(view) { mutableStateOf(KeyboardVisibilityState(isVisible = false, bottomPx = 0)) }

    DisposableEffect(view) {
        val rect = Rect()
        val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            view.getWindowVisibleDisplayFrame(rect)
            val rootHeight = view.rootView.height
            val obscuredHeight = (rootHeight - rect.height()).coerceAtLeast(0)
            val rootInsets = ViewCompat.getRootWindowInsets(view)
            val imeInsets = rootInsets?.getInsets(WindowInsetsCompat.Type.ime())
            val imeVisible = rootInsets?.isVisible(WindowInsetsCompat.Type.ime()) == true
            val threshold = (rootHeight * 0.12f).toInt()
            val keyboardVisible = imeVisible || obscuredHeight > threshold
            val bottomPx = when {
                imeVisible && imeInsets != null -> imeInsets.bottom
                keyboardVisible -> obscuredHeight
                else -> 0
            }
            state = KeyboardVisibilityState(
                isVisible = keyboardVisible,
                bottomPx = bottomPx
            )
        }

        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        listener.onGlobalLayout()
        onDispose {
            view.viewTreeObserver.removeOnGlobalLayoutListener(listener)
        }
    }

    return state
}

@Composable
internal fun EditProfileOverlay(
    profile: UserProfile,
    localAvatarId: String?,
    avatarCatalog: List<AvatarCatalogItem>,
    profileBackgroundCatalog: List<ProfileBackgroundCatalogItem>,
    hasProfileBackgroundAccess: Boolean,
    isSaving: Boolean,
    avatarUrlResolver: (String?) -> String?,
    onDismiss: () -> Unit,
    ratingLimit: com.nuvio.tv.core.ratinglimit.RatingLimit?,
    ratingLimitOwner: String?,
    onSaveProfile: (UserProfile, com.nuvio.tv.core.ratinglimit.RatingLimit?) -> Unit
) {
    BackHandler(onBack = onDismiss)
    var selectedRatingLimit by remember(profile.id, ratingLimit) { mutableStateOf(ratingLimit) }

    var profileName by remember { mutableStateOf(profile.name) }
    var selectedColorHex by remember { mutableStateOf(profile.avatarColorHex) }
    val originalAvatarId = localAvatarId ?: profile.avatarId
    var selectedAvatarId by remember(profile.id, originalAvatarId) {
        mutableStateOf(originalAvatarId)
    }
    var selectedBackgroundId by remember(profile.id, profile.profileBackgroundId) {
        mutableStateOf(profile.profileBackgroundId)
    }
    var selectedBackgroundUrl by remember(profile.id, profile.profileBackgroundUrl) {
        mutableStateOf(profile.profileBackgroundUrl?.takeIf { it.isNotBlank() })
    }
    var selectedEditorTab by remember(profile.id) { mutableStateOf(ProfileEditorTab.Avatar) }
    var focusedAvatarName by remember { mutableStateOf<String?>(null) }
    val selectedAvatar = remember(avatarCatalog, selectedAvatarId) {
        avatarCatalog.find { it.id == selectedAvatarId }
    }
    val hasChangedAvatarSelection = selectedAvatarId != originalAvatarId
    val previewAvatarImageUrl = when {
        selectedAvatar != null -> selectedAvatar.imageUrl
        !hasChangedAvatarSelection -> profile.avatarUrl?.takeIf { it.isNotBlank() }
            ?: avatarUrlResolver(profile.avatarId)
        else -> null
    }
    val nameFocusRequester = remember { FocusRequester() }
    val cancelFocusRequester = remember { FocusRequester() }
    val avatarFocusRequester = remember { FocusRequester() }
    val limitFocusRequester = remember { FocusRequester() }
    val rightPanelFocusRequester = when (selectedEditorTab) {
        ProfileEditorTab.Avatar -> avatarFocusRequester.takeIf { avatarCatalog.isNotEmpty() }
        ProfileEditorTab.RatingLimit -> limitFocusRequester
        ProfileEditorTab.Background -> null
    }
    var leftPanelFocusRequester by remember { mutableStateOf(nameFocusRequester) }
    val pageFocused = remember { booleanArrayOf(false) }

    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        runCatching { nameFocusRequester.requestFocus() }
    }

    LaunchedEffect(hasProfileBackgroundAccess) {
        if (!hasProfileBackgroundAccess) selectedEditorTab = ProfileEditorTab.Avatar
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(editorScrim())
            .closeOnBack(onDismiss)
            .onFocusChanged { pageFocused[0] = it.hasFocus }
            .pointerInput(Unit) {
                detectTapGestures { onDismiss() }
            },
        contentAlignment = Alignment.Center
    ) {
        val low = maxHeight < ProfileSelectionSpacing.EditorLowScreen
        Column(
            modifier = Modifier
                .padding(vertical = NuvioTheme.spacing.md)
                .fillMaxWidth(0.92f)
                .widthIn(max = ProfileSelectionSpacing.EditorPanelMaxWidth)
                .clip(RoundedCornerShape(20.dp))
                .editorPanel()
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(NuvioTheme.spacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header row: title left, save button right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = NuvioTheme.spacing.xl),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)) {
                    Text(
                        text = stringResource(R.string.profile_edit_header),
                        color = NuvioTheme.colors.TextSecondary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.labelLarge.copy(
                            textDirection = profile.name.contentTextDirection()
                        ),
                        color = NuvioTheme.colors.TextPrimary,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Black
                    )
                }
                OverlayButton(
                    text = if (isSaving) stringResource(R.string.profile_saving)
                           else stringResource(R.string.profile_save),
                    isPrimary = true,
                    enabled = profileName.isNotBlank() && !isSaving,
                    onClick = {
                        onSaveProfile(
                            profile.copy(
                                name = profileName,
                                avatarColorHex = selectedColorHex,
                                avatarId = selectedAvatarId,
                                avatarUrl = if (hasChangedAvatarSelection) null else profile.avatarUrl,
                                profileBackgroundId = selectedBackgroundId,
                                profileBackgroundUrl = selectedBackgroundUrl
                            ),
                            selectedRatingLimit
                        )
                    }
                )
            }

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))

            Row(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .heightIn(min = 360.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier
                        .width(ProfileSelectionSpacing.EditorPreviewWidth)
                        .padding(
                            start = NuvioTheme.spacing.xl,
                            top = if (low) NuvioTheme.spacing.none else NuvioTheme.spacing.xl + ProfileSelectionSpacing.EditorPreviewTopOffset,
                            end = NuvioTheme.spacing.xl,
                            bottom = if (low) NuvioTheme.spacing.none else NuvioTheme.spacing.xl
                        ),
                    verticalArrangement = Arrangement.spacedBy(if (low) NuvioTheme.spacing.md else 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ProfileAvatarCircle(
                        name = profileName.ifEmpty { "?" },
                        colorHex = selectedColorHex,
                        size = ProfileSelectionSpacing.EditorPreviewAvatarSize,
                        avatarImageUrl = previewAvatarImageUrl
                    )

                    Text(
                        text = profileName.ifBlank { stringResource(R.string.profile_name_placeholder) },
                        style = MaterialTheme.typography.labelLarge.copy(
                            textDirection = profileName.contentTextDirection()
                        ),
                        color = if (profileName.isBlank()) NuvioTheme.colors.TextSecondary else NuvioTheme.colors.TextPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (LocalProfileAvatars.isLocal(selectedAvatarId)) {
                        Text(
                            text = stringResource(R.string.profile_local_avatar_note),
                            color = NuvioTheme.colors.TextTertiary,
                            fontSize = smallText(12.sp),
                            textAlign = TextAlign.Center
                        )
                    }

                    ProfileNameField(
                        value = profileName,
                        onValueChange = { if (it.length <= 20) profileName = it },
                        focusRequester = nameFocusRequester,
                        rightFocusRequester = rightPanelFocusRequester,
                        pageHasFocus = { pageFocused[0] },
                        onFocused = { leftPanelFocusRequester = nameFocusRequester }
                    )

                    OverlayButton(
                        text = stringResource(R.string.profile_cancel),
                        isPrimary = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(cancelFocusRequester)
                            .focusProperties {
                                if (rightPanelFocusRequester != null) end = rightPanelFocusRequester
                            }
                            .onFocusChanged {
                                if (it.isFocused) leftPanelFocusRequester = cancelFocusRequester
                            },
                        onClick = onDismiss
                    )
                }

                Spacer(modifier = Modifier.width(ProfileSelectionSpacing.EditorDividerSpacing))
                EditorSectionDivider()
                Spacer(modifier = Modifier.width(ProfileSelectionSpacing.EditorDividerSpacing))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
                ) {
                    ProfileEditorTabs(
                        selectedTab = selectedEditorTab,
                        showBackgroundTab = hasProfileBackgroundAccess,
                        onTabSelected = { selectedEditorTab = it },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        showRatingLimitTab = ratingLimitOwner != null
                    )

                    when (selectedEditorTab) {
                        ProfileEditorTab.Avatar -> {
                            Text(
                                text = stringResource(R.string.profile_choose_avatar),
                                modifier = Modifier.fillMaxWidth(),
                                color = NuvioTheme.colors.TextTertiary,
                                fontSize = smallText(13.sp),
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            )

                            Text(
                                text = stringResource(R.string.profile_custom_avatar_web_panel_note),
                                modifier = Modifier.fillMaxWidth(),
                                color = NuvioTheme.colors.TextTertiary,
                                fontSize = smallText(12.sp),
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            )

                            if (avatarCatalog.isNotEmpty()) {
                                AvatarPickerGrid(
                                    avatars = avatarCatalog,
                                    selectedAvatarId = selectedAvatarId,
                                    onAvatarSelected = { avatar ->
                                        if (selectedAvatarId == avatar.id) {
                                            selectedAvatarId = null
                                            selectedColorHex = profile.avatarColorHex
                                        } else {
                                            selectedAvatarId = avatar.id
                                            avatar.bgColor?.let { selectedColorHex = it }
                                        }
                                    },
                                    onAvatarFocused = { avatar ->
                                        focusedAvatarName = avatar?.displayName
                                    },
                                    entryFocusRequester = avatarFocusRequester,
                                    leftFocusRequester = leftPanelFocusRequester,
                                    modifier = Modifier.weight(1f, fill = false).heightIn(max = 280.dp)
                                )

                                Text(
                                    text = focusedAvatarName ?: stringResource(R.string.profile_avatar_focus_hint),
                                    modifier = Modifier.fillMaxWidth(),
                                    color = if (focusedAvatarName != null) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextTertiary,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(160.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .arcInset(RoundedCornerShape(18.dp), NuvioTheme.colors.BackgroundCard)
                                        .border(
                                            NuvioTheme.spacing.hairline,
                                            NuvioTheme.colors.Border,
                                            RoundedCornerShape(18.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(R.string.profile_choose_avatar),
                                        color = NuvioTheme.colors.TextTertiary,
                                        fontSize = smallText(15.sp)
                                    )
                                }
                            }
                        }

                        ProfileEditorTab.Background -> {
                            Text(
                                text = stringResource(R.string.profile_choose_background),
                                modifier = Modifier.fillMaxWidth(),
                                color = NuvioTheme.colors.TextSecondary,
                                fontSize = smallText(13.sp),
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            )

                            Text(
                                text = stringResource(R.string.profile_background_member_note),
                                modifier = Modifier.fillMaxWidth(),
                                color = NuvioTheme.colors.TextTertiary,
                                fontSize = smallText(12.sp),
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            )

                            ProfileBackgroundPicker(
                                backgrounds = profileBackgroundCatalog,
                                selectedBackgroundId = selectedBackgroundId,
                                customBackgroundUrl = profile.profileBackgroundUrl,
                                selectedBackgroundUrl = selectedBackgroundUrl,
                                standardBackgroundColor = parseProfileColor(selectedColorHex),
                                onStandardBackgroundSelected = {
                                    selectedBackgroundId = null
                                    selectedBackgroundUrl = null
                                },
                                onBackgroundSelected = { background ->
                                    selectedBackgroundId = if (
                                        selectedBackgroundUrl == null &&
                                        selectedBackgroundId == background.id
                                    ) {
                                        null
                                    } else {
                                        background.id
                                    }
                                    selectedBackgroundUrl = null
                                },
                                onCustomBackgroundSelected = {
                                    val customUrl = profile.profileBackgroundUrl
                                        ?.takeIf { it.isNotBlank() }
                                    if (
                                        selectedBackgroundId == null &&
                                        selectedBackgroundUrl == customUrl
                                    ) {
                                        selectedBackgroundUrl = null
                                    } else {
                                        selectedBackgroundId = null
                                        selectedBackgroundUrl = customUrl
                                    }
                                }
                            )
                        }

                        ProfileEditorTab.RatingLimit -> {
                            ScrollingRatingLimitPicker(
                                selected = selectedRatingLimit,
                                ownerName = ratingLimitOwner.orEmpty(),
                                onSelected = { selectedRatingLimit = it },
                                entryFocusRequester = limitFocusRequester,
                                leftFocusRequester = leftPanelFocusRequester,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                    }
                }
            }

            if (!low) Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))
        }
    }
}

@Composable
internal fun ProfilePinOverlay(
    state: ProfilePinOverlayState,
    isWorking: Boolean,
    errorMessage: String?,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
    workingText: String? = null
) {
    val keyboardState = rememberKeyboardVisibilityState()
    val focusRequester = remember(state) { FocusRequester() }
    val isSingleEntryMode = state !is ProfilePinOverlayState.Set
    var pin by remember(state) { mutableStateOf("") }
    var draftPin by remember(state) { mutableStateOf<String?>(null) }
    var entryStage by remember(state) { mutableStateOf(ProfilePinEntryStage.Create) }
    var internalErrorMessage by remember(state) { mutableStateOf<String?>(null) }
    val shakeOffset = remember(state) { androidx.compose.animation.core.Animatable(0f) }
    val cursorAlpha = rememberInfiniteTransition(label = "pinCursor").animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(520),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pinCursorAlpha"
    )
    val resolvedErrorMessage = if (isSingleEntryMode) errorMessage else internalErrorMessage ?: errorMessage
    val isErrorState = !resolvedErrorMessage.isNullOrEmpty()
    val mismatchMessage = stringResource(R.string.profile_pin_overlay_mismatch)
    val shouldUseCompactLayout = keyboardState.isVisible
    val headerFontSize by animateFloatAsState(
        targetValue = if (shouldUseCompactLayout) 28f else 42f,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinHeaderFontSize"
    )
    val headerLineHeight by animateFloatAsState(
        targetValue = if (shouldUseCompactLayout) 34f else 48f,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinHeaderLineHeight"
    )
    val supportFontSize by animateFloatAsState(
        targetValue = if (shouldUseCompactLayout) 16f else 18f,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinSupportFontSize"
    )
    val topPadding by animateDpAsState(
        targetValue = if (shouldUseCompactLayout) 40.dp else NuvioTheme.spacing.none,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinOverlayTopPadding"
    )
    val headingGap by animateDpAsState(
        targetValue = if (shouldUseCompactLayout) 10.dp else ProfileSelectionSpacing.PinKickerToHeading,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinHeadingGap"
    )
    val boxesGap by animateDpAsState(
        targetValue = if (shouldUseCompactLayout) NuvioTheme.spacing.xl else ProfileSelectionSpacing.PinHeadingToBoxes,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinBoxesGap"
    )
    val supportGap by animateDpAsState(
        targetValue = if (shouldUseCompactLayout) 18.dp else ProfileSelectionSpacing.PinBoxesToSupport,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinSupportGap"
    )
    val backHintGap by animateDpAsState(
        targetValue = if (shouldUseCompactLayout) 10.dp else 14.dp,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinBackHintGap"
    )

    BackHandler(onBack = onDismiss)

    suspend fun playErrorAnimation() {
        shakeOffset.snapTo(0f)
        listOf(-22f, 18f, -14f, 10f, -6f, 0f).forEach { offset ->
            shakeOffset.animateTo(offset, animationSpec = tween(42))
        }
    }

    LaunchedEffect(state) {
        repeat(2) { withFrameNanos { } }
        runCatching { focusRequester.requestFocus() }
    }

    LaunchedEffect(errorMessage) {
        if (!errorMessage.isNullOrEmpty()) {
            pin = ""
            playErrorAnimation()
        }
    }

    LaunchedEffect(pin, entryStage, isWorking) {
        if (pin.length != ProfilePinLength || isWorking) return@LaunchedEffect
        // Clear pin before dispatching so the effect can't re-trigger with the
        // same input after isWorking flips back to false at the end of the RPC.
        if (isSingleEntryMode) {
            val submitted = pin
            pin = ""
            onSubmit(submitted)
        } else {
            if (entryStage == ProfilePinEntryStage.Create) {
                draftPin = pin
                pin = ""
                internalErrorMessage = null
                entryStage = ProfilePinEntryStage.Confirm
            } else if (draftPin == pin) {
                val submitted = pin
                pin = ""
                onSubmit(submitted)
            } else {
                pin = ""
                draftPin = null
                entryStage = ProfilePinEntryStage.Create
                internalErrorMessage = mismatchMessage
                playErrorAnimation()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { runCatching { focusRequester.requestFocus() } }
            }
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (native.action != AndroidKeyEvent.ACTION_DOWN) {
                    return@onPreviewKeyEvent false
                }
                when (native.keyCode) {
                    AndroidKeyEvent.KEYCODE_BACK,
                    AndroidKeyEvent.KEYCODE_ESCAPE -> {
                        onDismiss()
                        true
                    }

                    AndroidKeyEvent.KEYCODE_DEL,
                    AndroidKeyEvent.KEYCODE_CLEAR -> {
                        if (!isWorking && pin.isNotEmpty()) {
                            pin = pin.dropLast(1)
                            if (!errorMessage.isNullOrEmpty()) onClearError()
                            if (!isSingleEntryMode) internalErrorMessage = null
                        }
                        true
                    }

                    else -> {
                        val digit = keyCodeToDigit(native.keyCode)
                        if (digit != null && !isWorking && pin.length < ProfilePinLength) {
                            pin += digit
                            if (!errorMessage.isNullOrEmpty()) onClearError()
                            if (!isSingleEntryMode) internalErrorMessage = null
                            true
                        } else {
                            false
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val headingText = when {
            state is ProfilePinOverlayState.Ask -> state.heading
            state is ProfilePinOverlayState.Unlock -> stringResource(R.string.profile_pin_overlay_unlock_heading, state.profile.name)
            state is ProfilePinOverlayState.VerifyCurrentForChange -> stringResource(R.string.profile_pin_overlay_change_verify_heading, state.profile.name)
            state is ProfilePinOverlayState.VerifyCurrentForRemove -> stringResource(R.string.profile_pin_overlay_remove_verify_heading, state.profile.name)
            state is ProfilePinOverlayState.VerifyCurrentForDelete -> stringResource(R.string.profile_pin_overlay_delete_verify_heading, state.profile.name)
            entryStage == ProfilePinEntryStage.Confirm -> stringResource(R.string.profile_pin_overlay_confirm_heading)
            else -> stringResource(R.string.profile_pin_overlay_set_heading, state.profile.name)
        }
        val supportText = when {
            !resolvedErrorMessage.isNullOrEmpty() -> resolvedErrorMessage
            isWorking && workingText != null -> workingText
            isWorking && isSingleEntryMode -> stringResource(R.string.profile_pin_verifying)
            isWorking -> stringResource(R.string.action_saving)
            state is ProfilePinOverlayState.Ask -> state.support
            state is ProfilePinOverlayState.Unlock -> stringResource(R.string.profile_pin_overlay_unlock_support)
            state is ProfilePinOverlayState.VerifyCurrentForChange -> stringResource(R.string.profile_pin_overlay_change_verify_support)
            state is ProfilePinOverlayState.VerifyCurrentForRemove ->
                state.warning ?: stringResource(R.string.profile_pin_overlay_remove_verify_support)
            state is ProfilePinOverlayState.VerifyCurrentForDelete -> stringResource(R.string.profile_pin_overlay_delete_verify_support)
            entryStage == ProfilePinEntryStage.Confirm -> stringResource(R.string.profile_pin_overlay_confirm_support)
            else -> (state as? ProfilePinOverlayState.Set)?.support ?: stringResource(R.string.profile_pin_overlay_set_support)
        }
        val supportTextColor = if (isErrorState) {
            NuvioTheme.colors.Error
        } else {
            NuvioTheme.colors.TextSecondary
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = ProfileSelectionSpacing.ScreenPaddingHorizontal),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xl),
            verticalAlignment = Alignment.CenterVertically
        ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = if (shouldUseCompactLayout) Arrangement.Top else Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(topPadding))

            Spacer(modifier = Modifier.height(headingGap))

            Text(
                text = headingText,
                color = NuvioTheme.colors.TextPrimary,
                fontSize = headerFontSize.sp,
                lineHeight = headerLineHeight.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(boxesGap))

            ProfilePinBoxes(
                value = pin,
                isWorking = isWorking,
                isErrorState = isErrorState,
                isInputFocused = true,
                cursorAlpha = cursorAlpha,
                compactMode = shouldUseCompactLayout,
                modifier = Modifier.graphicsLayer {
                    translationX = shakeOffset.value
                }
            )

            Spacer(modifier = Modifier.height(supportGap))

            Text(
                text = supportText,
                modifier = Modifier
                    .widthIn(max = ProfileSelectionSpacing.PinSupportMaxWidth)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = supportTextColor,
                fontSize = supportFontSize.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                lineHeight = 24.sp
            )

            if (state is ProfilePinOverlayState.Unlock ||
                state is ProfilePinOverlayState.Ask ||
                state is ProfilePinOverlayState.VerifyCurrentForChange ||
                state is ProfilePinOverlayState.VerifyCurrentForRemove ||
                state is ProfilePinOverlayState.VerifyCurrentForDelete
            ) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.profile_pin_overlay_forgot_hint),
                    modifier = Modifier.widthIn(max = ProfileSelectionSpacing.PinSupportMaxWidth),
                    color = NuvioTheme.colors.TextTertiary,
                    fontSize = smallText(14.sp),
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    lineHeight = 20.sp
                )
            }

            Spacer(modifier = Modifier.height(backHintGap))

            Text(
                text = stringResource(R.string.profile_pin_overlay_back_hint),
                color = NuvioTheme.colors.TextTertiary,
                fontSize = smallText(14.sp),
                fontWeight = FontWeight.Medium
            )

        }
        com.nuvio.tv.ui.components.PinPad(
            enabled = !isWorking,
            onKey = { key ->
                pin = com.nuvio.tv.ui.components.pinAfterKey(pin, key, ProfilePinLength)
                if (!errorMessage.isNullOrEmpty()) onClearError()
                if (!isSingleEntryMode) internalErrorMessage = null
            },
            startFocus = focusRequester
        )
        }
    }
}

@Composable
internal fun ProfilePinBoxes(
    value: String,
    isWorking: Boolean,
    isErrorState: Boolean,
    isInputFocused: Boolean,
    cursorAlpha: State<Float>,
    compactMode: Boolean,
    modifier: Modifier = Modifier,
    length: Int = ProfilePinLength,
    boxSizeOverride: Dp? = null
) {
    val boxSize by animateDpAsState(
        targetValue = boxSizeOverride ?: if (compactMode) 90.dp else ProfileSelectionSpacing.PinBoxSize,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinBoxSize"
    )
    val boxGap by animateDpAsState(
        targetValue = if (compactMode) 10.dp else ProfileSelectionSpacing.PinBoxGap,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinBoxGap"
    )
    val activeCursorHeight by animateDpAsState(
        targetValue = if (compactMode) 28.dp else 40.dp,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinCursorHeight"
    )
    val dotSize by animateDpAsState(
        targetValue = if (compactMode) NuvioTheme.spacing.md else NuvioTheme.spacing.lg,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "pinDotSize"
    )

    val look = arcLook()
    val body = arcPageColor(Color.Transparent)
    val error = NuvioTheme.colors.Error
    val ring = NuvioTheme.focusRing.brush()
    val pale = if (look == ArcLook.PURE_BLACK) pureBlackPill() else null
    val radius = NuvioTheme.radii.xxs
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(boxGap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(length) { index ->
            val isFilled = index < value.length
            val isActive = index == value.length.coerceAtMost(length - 1) &&
                value.length < length &&
                isInputFocused &&
                !isWorking
            val onPale = pale != null && isActive && !isErrorState
            val borderColor = animateColorAsState(
                targetValue = when {
                    isErrorState -> error
                    look == ArcLook.PURE_BLACK && !isActive -> PureBlackLook.Line
                    isFilled -> Color.White.copy(alpha = 0.92f)
                    isActive -> Color.White
                    else -> Color.White.copy(alpha = 0.72f)
                },
                animationSpec = tween(140),
                label = "pinBoxBorder"
            )
            val backgroundColor = animateColorAsState(
                targetValue = when {
                    isErrorState -> error.copy(alpha = 0.18f)
                    onPale -> pale!!
                    body.alpha > 0f -> body
                    isFilled -> Color.White.copy(alpha = 0.07f)
                    isActive -> Color.White.copy(alpha = 0.04f)
                    else -> Color.Transparent
                },
                animationSpec = tween(140),
                label = "pinBoxBackground"
            )
            val borderWidth = animateDpAsState(
                targetValue = if (isActive || isErrorState) NuvioTheme.spacing.xxs else NuvioTheme.spacing.hairline,
                animationSpec = tween(140),
                label = "pinBoxBorderWidth"
            )
            val ringed = isActive && !isErrorState && !onPale

            Box(
                modifier = Modifier
                    .size(boxSize)
                    .clip(RoundedCornerShape(radius))
                    .drawBehind {
                        val corner = CornerRadius(radius.toPx())
                        drawRoundRect(backgroundColor.value, cornerRadius = corner)
                        val width = borderWidth.value.toPx()
                        if (width > 0f && !onPale) {
                            val inset = width / 2f
                            val box = Size(size.width - width, size.height - width)
                            val edge = CornerRadius((radius.toPx() - inset).coerceAtLeast(0f))
                            if (ringed) drawRoundRect(ring, Offset(inset, inset), box, edge, style = Stroke(width))
                            else drawRoundRect(borderColor.value, Offset(inset, inset), box, edge, style = Stroke(width))
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                when {
                    isFilled -> {
                        Box(
                            modifier = Modifier
                                .size(dotSize)
                                .clip(CircleShape)
                                .background(if (onPale) PureBlackLook.PillText else Color.White)
                        )
                    }

                    isActive -> {
                        Box(
                            modifier = Modifier
                                .width(NuvioTheme.spacing.xxs)
                                .height(activeCursorHeight)
                                .drawBehind { drawRect((if (onPale) PureBlackLook.PillText else Color.White).copy(alpha = cursorAlpha.value)) }
                        )
                    }
                }
            }
        }
    }
    }
}

/** The dim behind the editor. The glass looks' own is made for a film and is too light over the poster wall. */
@Composable
private fun editorScrim(): Color = com.nuvio.tv.ui.v2.components.arcScrim(0.85f).let { it.copy(alpha = it.alpha.coerceAtLeast(EDITOR_SCRIM)) }

private const val EDITOR_SCRIM = .5f

/** The editor's panel in the look, with the look's own edge. */
@Composable
private fun Modifier.editorPanel(): Modifier =
    arcSurface(SurfaceKind.POPUP, RoundedCornerShape(20.dp), NuvioTheme.colors.BackgroundElevated)

/**
 * Closes the page when Back is let go, if it was pressed here as well: the press that left the PIN page before it
 * ends on this one.
 */
@Composable
private fun Modifier.closeOnBack(onDismiss: () -> Unit): Modifier {
    val pressedHere = remember { booleanArrayOf(false) }
    return onPreviewKeyEvent { event ->
        val native = event.nativeKeyEvent
        if (native.keyCode != AndroidKeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
        if (native.action == AndroidKeyEvent.ACTION_DOWN) {
            if (native.repeatCount == 0) pressedHere[0] = true
            false
        } else {
            if (pressedHere[0]) onDismiss()
            pressedHere[0] = false
            true
        }
    }
}

@Composable
private fun EditorSectionDivider() {
    Box(
        modifier = Modifier
            .padding(top = ProfileSelectionSpacing.EditorPreviewTopOffset)
            .width(NuvioTheme.spacing.hairline)
            .height(ProfileSelectionSpacing.EditorDividerHeight)
            .background(NuvioTheme.colors.Border.copy(alpha = 0.9f))
    )
}

/** A press counts only where it also began: the OK that closed the keyboard may be let go on the page. */
internal class WholePress {
    private var began = false

    fun forget() { began = false }

    /** True for the key going up after its own first key down. */
    fun endsWith(action: Int, repeatCount: Int): Boolean {
        if (action == AndroidKeyEvent.ACTION_DOWN) {
            if (repeatCount == 0) began = true
            return false
        }
        val whole = action == AndroidKeyEvent.ACTION_UP && began
        began = false
        return whole
    }
}

/**
 * Closing the keyboard can take the focus off the page altogether. The field's frame takes it then, without opening the
 * keyboard again; OK does that.
 */
@Composable
private fun ProfileNameField(
    value: String,
    onValueChange: (String) -> Unit,
    focusRequester: FocusRequester,
    pageHasFocus: () -> Boolean,
    rightFocusRequester: FocusRequester? = null,
    onFocused: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isV2 = LocalV2Appearance.current != null
    var isTyping by remember { mutableStateOf(false) }
    val frameFocusRequester = remember { FocusRequester() }
    var frameTakesFocus by remember { mutableStateOf(false) }
    var frameFocused by remember { mutableStateOf(false) }
    var timesLeft by remember { mutableIntStateOf(0) }
    val framePress = remember { WholePress() }
    val isFocused = isTyping || frameFocused
    val focusManager = LocalFocusManager.current
    val isRtl = isRtlLayout()
    val moveToAvatarsKey = if (isRtl) AndroidKeyEvent.KEYCODE_DPAD_LEFT else AndroidKeyEvent.KEYCODE_DPAD_RIGHT
    val shape = RoundedCornerShape(ProfileSelectionSpacing.EditorFieldRadius)
    val textColor = if (isFocused) com.nuvio.tv.ui.v2.components.arcControlFocusContent(Color.White) else Color.White
    val hintColor = if (isFocused) com.nuvio.tv.ui.v2.components.arcControlFocusContent(NuvioTheme.colors.TextTertiary)
        else NuvioTheme.colors.TextTertiary
    val paleCursor = isFocused && arcLook() == ArcLook.PURE_BLACK

    LaunchedEffect(timesLeft) {
        if (timesLeft == 0) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        if (pageHasFocus()) return@LaunchedEffect
        frameTakesFocus = true
        if (!runCatching { frameFocusRequester.requestFocus() }.getOrDefault(false)) frameTakesFocus = false
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(frameFocusRequester)
            .focusProperties {
                canFocus = frameTakesFocus
                if (rightFocusRequester != null) end = rightFocusRequester
            }
            .onFocusChanged {
                frameFocused = it.isFocused
                framePress.forget()
                if (!it.isFocused) frameTakesFocus = false
            }
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (!frameFocused || !isProfileSelectKey(native.keyCode)) return@onPreviewKeyEvent false
                if (framePress.endsWith(native.action, native.repeatCount)) focusRequester.requestFocus()
                true
            }
            .focusable()
            .arcControlSurface(
                focused = isFocused,
                shape = shape,
                fallback = if (isFocused) NuvioTheme.colors.FocusBackground else Color.White.copy(alpha = 0.05f),
                restBorder = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border)
            )
            .padding(horizontal = NuvioTheme.spacing.lg, vertical = 14.dp)
    ) {
        if (value.isEmpty()) {
            Text(
                text = stringResource(R.string.profile_name_placeholder),
                color = hintColor,
                fontSize = 16.sp
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { event ->
                    val native = event.nativeKeyEvent
                    if (rightFocusRequester != null &&
                        native.action == AndroidKeyEvent.ACTION_DOWN &&
                        native.keyCode == moveToAvatarsKey
                    ) {
                        rightFocusRequester.requestFocus()
                    } else {
                        false
                    }
                }
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    if (!isV2 || event.nativeKeyEvent.action != AndroidKeyEvent.ACTION_DOWN) false
                    else when (event.nativeKeyEvent.keyCode) {
                        AndroidKeyEvent.KEYCODE_DPAD_UP -> focusManager.moveFocus(FocusDirection.Up)
                        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> focusManager.moveFocus(FocusDirection.Down)
                        else -> false
                    }
                }
                .focusProperties {
                    if (rightFocusRequester != null) end = rightFocusRequester
                }
                .onFocusChanged {
                    if (isTyping && !it.isFocused) timesLeft++
                    isTyping = it.isFocused
                    if (it.isFocused) onFocused()
                },
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = textColor,
                textDirection = TextDirection.Content
            ),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    focusManager.moveFocus(FocusDirection.Down)
                }
            ),
            cursorBrush = if (paleCursor) SolidColor(PureBlackLook.PillText) else NuvioTheme.focusRing.brush()
        )
    }
}

@Composable
private fun OverlayButton(
    text: String,
    isPrimary: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    wraps: Boolean = false,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(NuvioTheme.radii.md)
    val focused = isFocused && enabled
    val look = arcLook()
    // Looks that draw their own body show the primary action in the accent's text colour instead of an accent fill.
    val accentText = isPrimary && look != ArcLook.STANDARD
    val fill = when {
        !enabled -> Color.White.copy(alpha = 0.04f)
        isPrimary && focused -> NuvioTheme.colors.SecondaryVariant
        isPrimary -> NuvioTheme.colors.Secondary
        focused -> NuvioTheme.colors.FocusBackground
        else -> Color.White.copy(alpha = 0.06f)
    }
    val textColor = when {
        !enabled -> NuvioTheme.colors.TextSecondary
        accentText && focused -> com.nuvio.tv.ui.v2.components.arcControlFocusContent(NuvioTheme.colors.TextPrimary)
        accentText -> NuvioTheme.colors.Secondary
        isPrimary && focused -> NuvioTheme.colors.OnSecondaryVariant
        isPrimary -> NuvioTheme.colors.OnSecondary
        focused -> com.nuvio.tv.ui.v2.components.arcControlFocusContent(NuvioTheme.colors.FocusContent)
        else -> NuvioTheme.colors.TextPrimary
    }

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .arcControlSurface(
                focused = focused,
                shape = shape,
                fallback = fill,
                restBorder = BorderStroke(
                    NuvioTheme.spacing.hairline,
                    if (isPrimary && enabled) NuvioTheme.colors.Secondary else NuvioTheme.colors.Border
                )
            )
            .onFocusChanged { isFocused = it.isFocused }
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (enabled && native.action == AndroidKeyEvent.ACTION_UP && isProfileSelectKey(native.keyCode)) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .semantics { role = Role.Button }
            .padding(horizontal = if (wraps) NuvioTheme.spacing.md else 28.dp, vertical = if (wraps) NuvioTheme.spacing.sm else NuvioTheme.spacing.md),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = smallText(15.sp),
            fontWeight = FontWeight.SemiBold,
            maxLines = if (wraps) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

private const val PROFILE_FOCUS_SETTLE_MS = 350L
private const val PICKER_BACKDROP_SETTLE_MS = 250L
