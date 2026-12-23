package com.nuvio.tv.ui.streamchoice

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.formatcheck.FormatCheckStore
import com.nuvio.tv.core.network.GeneralNetworkSpeedTest
import com.nuvio.tv.core.streamrules.DeviceFacts
import com.nuvio.tv.core.streamrules.DeviceFactsSource
import com.nuvio.tv.core.streamrules.LiveDeviceProbe
import com.nuvio.tv.core.streamrules.SoundSystem
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.data.local.StreamChoiceSettings
import com.nuvio.tv.data.local.StreamChoiceSettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The speed test inside Check this TV. */
sealed interface SpeedCheck {
    data object Idle : SpeedCheck
    data object Running : SpeedCheck
    data object Failed : SpeedCheck
    data class Done(val mbps: Double) : SpeedCheck
}

@HiltViewModel
class StreamChoiceSettingsViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val store: StreamChoiceSettingsDataStore,
    private val deviceFacts: DeviceFactsSource
) : ViewModel() {
    val settings: StateFlow<StreamChoiceSettings> = store.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StreamChoiceSettings())

    val facts: StateFlow<DeviceFacts?> = deviceFacts.facts

    val probe: StateFlow<LiveDeviceProbe?> = deviceFacts.probe

    /** When the Format check last ran on this box, or null. */
    val formatCheckAtMs: StateFlow<Long?> = FormatCheckStore.results(context).map { it?.atMs }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val speedState = MutableStateFlow<SpeedCheck>(SpeedCheck.Idle)
    val speed: StateFlow<SpeedCheck> = speedState.asStateFlow()

    init {
        deviceFacts.refresh()
    }

    fun setStyle(style: ViewingStyle) = viewModelScope.launch { store.setStyle(style) }

    fun setSound(sound: SoundSystem) = viewModelScope.launch { store.setSound(sound) }

    fun setListExtras(on: Boolean) = viewModelScope.launch { store.setListExtras(on) }

    fun setStayWithinSpeed(on: Boolean) = viewModelScope.launch { store.setStayWithinSpeed(on) }

    fun runSpeedTest() {
        if (speedState.value == SpeedCheck.Running) return
        speedState.value = SpeedCheck.Running
        deviceFacts.refresh()
        viewModelScope.launch {
            val result = runCatching { GeneralNetworkSpeedTest.run(onLatency = {}, onDownloading = {}) }.getOrNull()
            val finished = result?.takeIf { it.failure == null }
            val mbps = finished?.mbps?.takeIf { it > 0.0 }
            if (finished == null || mbps == null) {
                speedState.value = SpeedCheck.Failed
                return@launch
            }
            deviceFacts.saveSpeed(mbps, steady = finished.failedWorkers == 0)
            speedState.value = SpeedCheck.Done(mbps)
        }
    }
}
