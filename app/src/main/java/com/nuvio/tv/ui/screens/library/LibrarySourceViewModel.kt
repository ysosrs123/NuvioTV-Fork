package com.nuvio.tv.ui.screens.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.tracking.TrackingProviderRegistry
import com.nuvio.tv.core.tracking.TrackingSourceController
import com.nuvio.tv.core.tracking.availableLibrarySourceModes
import com.nuvio.tv.domain.model.LibrarySourceMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The Library page's own way to the Library source setting under Tracking. */
@HiltViewModel
class LibrarySourceViewModel @Inject constructor(
    private val providers: TrackingProviderRegistry,
    private val controller: TrackingSourceController
) : ViewModel() {
    /** Nuvio's own library and every signed-in service that has one. */
    val modes: StateFlow<List<LibrarySourceMode>> = combine(providers.providers().map { it.isAuthenticated }) { read() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), availableLibrarySourceModes(emptySet()))

    private fun read() = availableLibrarySourceModes(providers.connectedProviderIds())

    fun choose(mode: LibrarySourceMode) {
        viewModelScope.launch { controller.selectLibrarySourceMode(mode) }
    }
}
