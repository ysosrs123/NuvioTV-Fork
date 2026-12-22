package com.nuvio.tv.core.streamrules

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nuvio.tv.core.formatcheck.FormatCheckStore
import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.core.player.DolbyVisionBaseLayerPolicy
import com.nuvio.tv.core.player.DoviBridge
import com.nuvio.tv.ui.screens.player.AudioCapabilityReport
import com.nuvio.tv.ui.screens.player.AudioOutputRouteDetector
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

private val Context.streamChoiceDeviceStore by preferencesDataStore(
    name = "stream_choice_device",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { androidx.datastore.preferences.core.emptyPreferences() }
)

/** What the live probes found: the screen, the audio output and where the sound goes. */
data class LiveDeviceProbe(
    val screen: ScreenFacts,
    val sound: SoundFacts?,
    val routeKey: String?,
    val routeLabel: String?,
    val lowMemory: Boolean,
    val atMs: Long
)

/**
 * Device facts for stream choice: the Format check, the screen and audio output reports and the last speed test.
 * Kept on this device only; a profile synced to another box gets that box's own facts.
 */
@Singleton
class DeviceFactsSource @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val speedMbpsKey = doublePreferencesKey("speed_mbps")
    private val speedSteadyKey = booleanPreferencesKey("speed_steady")
    private val speedAtKey = longPreferencesKey("speed_at_ms")
    private val newViewerKey = booleanPreferencesKey("installed_with_stream_choice")

    private val probeState = MutableStateFlow<LiveDeviceProbe?>(null)
    val probe: StateFlow<LiveDeviceProbe?> = probeState

    val speed = context.streamChoiceDeviceStore.data.map { prefs ->
        val mbps = prefs[speedMbpsKey] ?: return@map null
        SpeedFacts(mbps, prefs[speedSteadyKey] ?: true, prefs[speedAtKey] ?: 0L)
    }.distinctUntilChanged()

    val facts: StateFlow<DeviceFacts?> = combine(FormatCheckStore.results(context), speed, probeState) { check, speed, probe ->
        if (probe == null) return@combine null
        DeviceFactsBuilder.build(check, probe.screen, probe.sound, speed, probe.lowMemory, probe.atMs)
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, null)

    init {
        // Off the start-up path: the screen and audio reports are read a moment after launch.
        scope.launch {
            kotlinx.coroutines.delay(FIRST_PROBE_DELAY_MS)
            refresh()
        }
        runCatching {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audio?.registerAudioDeviceCallback(object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refresh()
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refresh()
            }, Handler(Looper.getMainLooper()))
        }
    }

    /** Reads the screen and audio output again; cheap, and safe to call when a settings page opens. */
    fun refresh() {
        scope.launch { probeState.value = runCatching { probeNow() }.getOrNull() ?: probeState.value }
    }

    suspend fun saveSpeed(mbps: Double, steady: Boolean, atMs: Long = System.currentTimeMillis()) {
        if (mbps <= 0.0) return
        context.streamChoiceDeviceStore.edit {
            it[speedMbpsKey] = mbps
            it[speedSteadyKey] = steady
            it[speedAtKey] = atMs
        }
    }

    /**
     * True on a box where Arc was first installed with stream choice in it. Read from the install and update
     * times once, then kept: an update from an older build keeps every profile on its own settings (Custom).
     */
    suspend fun installedWithStreamChoice(): Boolean {
        context.streamChoiceDeviceStore.data.first()[newViewerKey]?.let { return it }
        val fresh = runCatching {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_META_DATA)
            info.firstInstallTime == info.lastUpdateTime
        }.getOrDefault(false)
        var stored = fresh
        context.streamChoiceDeviceStore.edit { prefs ->
            stored = prefs[newViewerKey] ?: fresh.also { prefs[newViewerKey] = it }
        }
        return stored
    }

    private companion object {
        const val FIRST_PROBE_DELAY_MS = 3_000L
    }

    private suspend fun probeNow(): LiveDeviceProbe = withContext(Dispatchers.Default) {
        val policy = DolbyVisionBaseLayerPolicy.resolve(context, DoviBridge.isLibraryLoaded)
        val screen = ScreenFacts(
            known = policy.hdrCapsKnown,
            dolbyVision = policy.displayDv,
            hdr10 = policy.displayHdr10,
            hdr10Plus = policy.displayHdr10Plus,
            hlg = policy.displayHlg
        )
        val route = AudioOutputRouteDetector.detect(context)
        val direct = AudioCapabilityReport.probeDirectSupport()
        val sound = SoundFacts(
            dd = direct?.ac3,
            ddp = direct?.eac3,
            trueHd = direct?.trueHd,
            dts = direct?.dts,
            dtsHd = direct?.dtsHd,
            maxChannels = AudioCapabilityReport.readMaxPcmChannelCount(context),
            bluetooth = route?.isBluetooth == true
        )
        LiveDeviceProbe(screen, sound, route?.key, route?.label, BufferSizing.isOneGbBox(context), System.currentTimeMillis())
    }
}
