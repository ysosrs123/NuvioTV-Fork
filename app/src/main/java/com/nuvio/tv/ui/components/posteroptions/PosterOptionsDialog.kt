package com.nuvio.tv.ui.components.posteroptions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.R
import com.nuvio.tv.core.tracking.TrackingMembershipRemovalImpact
import com.nuvio.tv.core.tracking.TrackingMembershipRemovalConfirmation
import com.nuvio.tv.core.tracking.providerId
import com.nuvio.tv.core.tracking.supportsMembershipFor
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.PanelActionRow

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PosterOptionsDialog(
    title: String,
    isInLibrary: Boolean,
    isLibraryPending: Boolean,
    isWatched: Boolean,
    isWatchedPending: Boolean,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onToggleLibrary: () -> Unit,
    onManageLists: () -> Unit,
    onToggleWatched: () -> Unit,
    scoutTitle: com.nuvio.tv.domain.model.ScoutTitle? = null,
    scoutAddonBaseUrl: String? = null,
    scoutAliasId: String? = null,
    onMoreLike: (() -> Unit)? = null,
    mixItem: com.nuvio.tv.domain.model.MetaPreview? = null
) {
    val primaryFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        primaryFocusRequester.requestFocus()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = title,
        subtitle = stringResource(R.string.home_poster_dialog_subtitle)
    ) {
        PanelActionRow(
            label = stringResource(R.string.cw_action_go_to_details),
            onClick = onDetails,
            focusRequester = primaryFocusRequester
        )

        PanelActionRow(
            label = if (isInLibrary) {
                stringResource(R.string.hero_remove_from_library)
            } else {
                stringResource(R.string.hero_add_to_library)
            },
            onClick = onToggleLibrary,
            enabled = !isLibraryPending
        )

        PanelActionRow(
            label = stringResource(R.string.library_manage_lists),
            onClick = onManageLists,
            enabled = !isLibraryPending
        )

        PanelActionRow(
            label = if (isWatched) {
                stringResource(R.string.hero_mark_unwatched)
            } else {
                stringResource(R.string.hero_mark_watched)
            },
            onClick = onToggleWatched,
            enabled = !isWatchedPending
        )

        if (onMoreLike != null) {
            PanelActionRow(label = stringResource(R.string.scout_pick_more_like), onClick = onMoreLike)
        }

        scoutTitle?.let {
            com.nuvio.tv.ui.scout.ScoutPosterRateLine(it, addonBaseUrl = scoutAddonBaseUrl, aliasId = scoutAliasId, onDone = onDismiss)
        }
        mixItem?.let { com.nuvio.tv.ui.screens.scout.ScoutAddToMixLine(it, onDone = onDismiss) }
    }
}

@Composable
fun PosterOptionsHost(
    state: PosterOptionsState,
    controller: PosterOptionsController,
    onNavigateToDetail: (id: String, type: String, addonBaseUrl: String) -> Unit,
    onMoreLike: ((com.nuvio.tv.domain.model.MetaPreview) -> Unit)? = null
) {
    val target = state.target
    if (target != null) {
        val isSeries = isSeriesLikeType(target.apiType)
        PosterOptionsDialog(
            title = target.name,
            isInLibrary = state.isInLibrary,
            isLibraryPending = state.isLibraryPending,
            isWatched = state.isWatched,
            isWatchedPending = state.isWatchedPending,
            scoutTitle = com.nuvio.tv.domain.model.ScoutTitle(target.id, target.apiType, target.name, target.poster),
            scoutAddonBaseUrl = state.addonBaseUrl.takeIf { it.isNotBlank() },
            scoutAliasId = state.originalItemId,
            mixItem = target,
            onMoreLike = onMoreLike?.let { more -> { more(target); controller.dismiss() } },
            onDismiss = { controller.dismiss() },
            onDetails = {
                onNavigateToDetail(target.id, target.apiType, state.addonBaseUrl)
                controller.dismiss()
            },
            onToggleLibrary = {
                controller.toggleLibrary()
                controller.dismiss()
            },
            onManageLists = { controller.openListPicker() },
            onToggleWatched = {
                if (isSeries) {
                    controller.toggleSeriesWatched()
                } else {
                    controller.toggleMovieWatched()
                }
                controller.dismiss()
            }
        )
    }

    if (state.listPickerActive) {
        val contentType = state.listPickerContentType.orEmpty()
        val destinationTabs = state.libraryListTabs.filter { tab ->
            tab.supportsMembershipFor(contentType)
        }
        PosterListPickerDialog(
            title = state.listPickerTitle.orEmpty(),
            tabs = destinationTabs,
            membership = state.listPickerMembership,
            isPending = state.listPickerPending,
            error = state.listPickerError,
            onToggle = { key -> controller.toggleListMembership(key) },
            onSave = { controller.saveListPicker() },
            onDismiss = { controller.dismissListPicker() },
            preferredSourceId = state.librarySourceMode.providerId?.storageId
        )
    }

    val confirmations = state.removalConfirmations
    if (confirmations.isNotEmpty()) {
        TrackingRemovalConfirmationDialog(
            itemTitle = state.listPickerTitle.orEmpty(),
            confirmations = confirmations,
            isPending = state.listPickerPending || state.isLibraryPending,
            onConfirm = controller::confirmDestructiveRemoval,
            onDismiss = controller::cancelDestructiveRemoval
        )
    }
}

@Composable
fun TrackingRemovalConfirmationDialog(
    itemTitle: String,
    confirmations: List<TrackingMembershipRemovalConfirmation>,
    isPending: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val providers = confirmations.joinToString { confirmation ->
        confirmation.providerId.storageId.replaceFirstChar(Char::uppercase)
    }
    val impacts = confirmations.flatMapTo(linkedSetOf()) { confirmation -> confirmation.impacts }
    val impact = when (impacts) {
        setOf(TrackingMembershipRemovalImpact.WATCHED_HISTORY) ->
            stringResource(R.string.tracking_removal_impact_history)
        setOf(TrackingMembershipRemovalImpact.RATING) ->
            stringResource(R.string.tracking_removal_impact_rating)
        else -> stringResource(R.string.tracking_removal_impact_history_rating)
    }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.tracking_removal_title, providers),
        subtitle = stringResource(R.string.tracking_removal_message, itemTitle, providers, impact),
        width = 560.dp,
        suppressFirstKeyUp = false
    ) {
        PanelActionRow(
            label = stringResource(R.string.action_remove_anyway),
            onClick = onConfirm,
            enabled = !isPending
        )
        PanelActionRow(
            label = stringResource(R.string.action_cancel),
            onClick = onDismiss
        )
    }
}
