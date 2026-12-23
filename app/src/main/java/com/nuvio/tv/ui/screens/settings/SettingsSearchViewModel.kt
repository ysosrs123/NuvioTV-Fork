package com.nuvio.tv.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.data.local.StreamChoiceSettingsDataStore
import com.nuvio.tv.data.simkl.SimklAuthRepository
import com.nuvio.tv.data.simkl.SimklConnectionMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class SettingsSearchViewModel @Inject constructor(
    simklAuth: SimklAuthRepository,
    streamChoice: StreamChoiceSettingsDataStore
) : ViewModel() {
    val simklConnected: StateFlow<Boolean> = simklAuth.state
        .map { it.mode == SimklConnectionMode.CONNECTED }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), simklAuth.state.value.mode == SimklConnectionMode.CONNECTED)

    val customStyle: StateFlow<Boolean> = streamChoice.settings
        .map { it.isCustomStyle() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)
}
