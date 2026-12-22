package com.nuvio.tv.ui.screens.library

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LibraryStateMemory @Inject constructor() {
    private val states = ConcurrentHashMap<Int, LibraryUiState>()

    fun remember(profileId: Int, state: LibraryUiState) {
        val filtered = state.selectedGenre != null || state.selectedYear != null ||
            state.selectedWatchedFilter != LibraryWatchedFilter.ALL
        when {
            filtered -> states.remove(profileId)
            !state.isLoading -> states[profileId] = state
        }
    }

    fun seed(profileId: Int): LibraryUiState? = states[profileId]?.let { saved ->
        val fresh = LibraryUiState()
        saved.copy(
            isLoading = false,
            pendingOperation = false,
            showManageDialog = false,
            listEditorState = null,
            errorMessage = null,
            transientMessage = null,
            sortSelectionVersion = 0L,
            manageSelectedListKey = null,
            cloudLibrary = fresh.cloudLibrary,
            visibleCloudItems = fresh.visibleCloudItems,
            availableCloudProviders = fresh.availableCloudProviders,
            availableCloudTypes = fresh.availableCloudTypes,
            selectedCloudProviderId = fresh.selectedCloudProviderId,
            selectedCloudType = fresh.selectedCloudType,
            cloudSearchQuery = fresh.cloudSearchQuery,
            resolvingCloudFileKey = fresh.resolvingCloudFileKey,
            cloudLibrarySettingsVersion = fresh.cloudLibrarySettingsVersion
        )
    }
}
